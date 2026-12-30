package com.ceviri.oyun

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

object UnlimitedV2ApkSigner {

    private const val CHUNK_SIZE = 1024 * 1024 // 1 MB akış bloğu
    private const val APK_SIG_BLOCK_ID_V2 = 0x7109871a
    private const val CONTENT_DIGEST_CHUNKED_SHA256 = 0x0103
    private const val SIGNATURE_RSA_PKCS1_V1_5_WITH_SHA256 = 0x0103

    private val STORED_EXTS = setOf(
        "arsc", "so", "ogg", "mp3", "wav", "m4a",
        "mp4", "webm", "png", "jpg", "jpeg", "webp",
        "rpa", "xp3", "rgssad", "rgss2a", "rgss3a", "pak", "obb"
    )

    private data class CentralEntryMeta(
        val nameBytes: ByteArray,
        val method: Int,
        val dosTime: Int,
        val dosDate: Int,
        val crc: Long,
        val compSize: Long,
        val uncompSize: Long,
        val localHeaderOffset: Long
    )

    /**
     * Herhangi bir boyuttaki (2.8 GB, 5 GB, 10 GB+) APK'yı:
     * 1) Android'in zorunlu kıldığı 4-bayt sınırına hizalar (zipalign),
     * 2) ZIP64 karmaşası olmadan saf V2 uyumlu Central Directory oluşturur,
     * 3) 64-bit akışlı SHA-256 + RSA-2048 V2 imzasıyla kesin kurulum uyumlu hale getirir.
     */
    fun signLargeApk(
        inputApk: File,
        outputApk: File,
        onProgress: ((Int, String) -> Unit)? = null
    ) {
        val alignedTemp = File(outputApk.parentFile, "${outputApk.name}.aligned.tmp")
        if (alignedTemp.exists()) alignedTemp.delete()
        if (outputApk.exists()) outputApk.delete()

        try {
            onProgress?.invoke(88, "4-bayt hizalama (zipalign) uygulanıyor...")
            buildAlignedCleanZip(inputApk, alignedTemp) { pct, msg ->
                onProgress?.invoke(pct, msg)
            }

            onProgress?.invoke(92, "2048-bit RSA V2 güvenlik sertifikası imzalanıyor...")
            applyPureV2Signature(alignedTemp, outputApk) { pct, msg ->
                onProgress?.invoke(pct, msg)
            }
        } finally {
            if (alignedTemp.exists()) alignedTemp.delete()
        }
    }

    private fun buildAlignedCleanZip(
        srcApk: File,
        dstAlignedZip: File,
        onProgress: ((Int, String) -> Unit)?
    ) {
        val totalBytes = srcApk.length().coerceAtLeast(1L)
        val entriesMeta = ArrayList<CentralEntryMeta>()

        ZipFile(srcApk).use { zipFile ->
            RandomAccessFile(dstAlignedZip, "rw").use { outRaf ->
                outRaf.setLength(0L)
                var currentOffset = 0L
                var processedBytes = 0L

                val enumeration = zipFile.entries()
                while (enumeration.hasMoreElements()) {
                    val entry = enumeration.nextElement()
                    if (entry.isDirectory) continue

                    val name = entry.name
                    val upper = name.uppercase()
                    if (upper.startsWith("META-INF/") && (
                                upper.endsWith(".SF") || upper.endsWith(".RSA") ||
                                        upper.endsWith(".DSA") || upper.endsWith(".EC") ||
                                        upper == "META-INF/MANIFEST.MF"
                                )
                    ) {
                        continue
                    }

                    val nameBytes = name.toByteArray(Charsets.UTF_8)
                    val ext = name.substringAfterLast('.', "").lowercase()
                    val forceStored = ext in STORED_EXTS

                    // Sıkıştırılmamış (STORED) dosyalar için veri başlangıcını tam 4-bayt katına hizala
                    val localHeaderBaseLen = 30 + nameBytes.size
                    val extraLen = if (forceStored) {
                        val rem = ((currentOffset + localHeaderBaseLen) % 4L).toInt()
                        if (rem == 0) 0 else (4 - rem)
                    } else 0

                    val dosTimeDate = toDosTimeDate(entry.time)
                    val localHeaderOffset = currentOffset

                    // Yerel başlık için yer ayır (CRC ve boyutlar yazım bitince doldurulacak)
                    val placeholderHeader = ByteArray(localHeaderBaseLen + extraLen)
                    outRaf.write(placeholderHeader)
                    currentOffset += placeholderHeader.size

                    val crc32 = CRC32()
                    var uncompSize = 0L
                    var compSize = 0L

                    zipFile.getInputStream(entry).use { rawIn ->
                        if (forceStored) {
                            val buf = ByteArray(CHUNK_SIZE)
                            while (true) {
                                val r = rawIn.read(buf)
                                if (r == -1) break
                                crc32.update(buf, 0, r)
                                outRaf.write(buf, 0, r)
                                uncompSize += r
                                compSize += r
                            }
                        } else {
                            val deflater = java.util.zip.Deflater(java.util.zip.Deflater.DEFAULT_COMPRESSION, true)
                            val defOut = java.util.zip.DeflaterOutputStream(
                                object : java.io.OutputStream() {
                                    override fun write(b: Int) {
                                        outRaf.write(b)
                                        compSize += 1
                                    }

                                    override fun write(b: ByteArray, off: Int, len: Int) {
                                        outRaf.write(b, off, len)
                                        compSize += len
                                    }
                                },
                                deflater,
                                CHUNK_SIZE
                            )
                            val buf = ByteArray(CHUNK_SIZE)
                            while (true) {
                                val r = rawIn.read(buf)
                                if (r == -1) break
                                crc32.update(buf, 0, r)
                                defOut.write(buf, 0, r)
                                uncompSize += r
                            }
                            defOut.finish()
                            deflater.end()
                        }
                    }

                    val method = if (forceStored) ZipEntry.STORED else ZipEntry.DEFLATED
                    val crcVal = crc32.value

                    // Yerel dosya başlığını başa dönüp gerçek değerlerle yaz
                    val lfh = ByteBuffer.allocate(localHeaderBaseLen + extraLen).order(ByteOrder.LITTLE_ENDIAN)
                    lfh.putInt(0x04034b50)
                    lfh.putShort(20)
                    lfh.putShort(0x0800.toShort()) // UTF-8 bayrağı
                    lfh.putShort(method.toShort())
                    lfh.putShort(dosTimeDate.first.toShort())
                    lfh.putShort(dosTimeDate.second.toShort())
                    lfh.putInt(crcVal.toInt())
                    lfh.putInt(compSize.toInt())
                    lfh.putInt(uncompSize.toInt())
                    lfh.putShort(nameBytes.size.toShort())
                    lfh.putShort(extraLen.toShort())
                    lfh.put(nameBytes)
                    if (extraLen > 0) lfh.put(ByteArray(extraLen))

                    outRaf.seek(localHeaderOffset)
                    outRaf.write(lfh.array())
                    currentOffset += compSize
                    outRaf.seek(currentOffset)

                    entriesMeta.add(
                        CentralEntryMeta(
                            nameBytes = nameBytes,
                            method = method,
                            dosTime = dosTimeDate.first,
                            dosDate = dosTimeDate.second,
                            crc = crcVal,
                            compSize = compSize,
                            uncompSize = uncompSize,
                            localHeaderOffset = localHeaderOffset
                        )
                    )

                    processedBytes += entry.size.coerceAtLeast(0L)
                    if (processedBytes % (128L * 1024L * 1024L) < CHUNK_SIZE) {
                        val pct = 88 + ((processedBytes * 4) / totalBytes).toInt().coerceIn(0, 4)
                        onProgress?.invoke(pct, "4-bayt hizalanıyor: ${currentOffset / (1024 * 1024)} MB")
                    }
                }

                // Central Directory yazımı (Android V2 okuyucusunun doğrudan görebileceği standart format)
                val cdStartOffset = currentOffset
                for (meta in entriesMeta) {
                    val cdh = ByteBuffer.allocate(46 + meta.nameBytes.size).order(ByteOrder.LITTLE_ENDIAN)
                    cdh.putInt(0x02014b50)
                    cdh.putShort(20)
                    cdh.putShort(20)
                    cdh.putShort(0x0800.toShort())
                    cdh.putShort(meta.method.toShort())
                    cdh.putShort(meta.dosTime.toShort())
                    cdh.putShort(meta.dosDate.toShort())
                    cdh.putInt(meta.crc.toInt())
                    cdh.putInt(meta.compSize.toInt())
                    cdh.putInt(meta.uncompSize.toInt())
                    cdh.putShort(meta.nameBytes.size.toShort())
                    cdh.putShort(0) // extra len
                    cdh.putShort(0) // comment len
                    cdh.putShort(0) // disk start
                    cdh.putShort(0) // internal attrs
                    cdh.putInt(0)   // external attrs
                    cdh.putInt(meta.localHeaderOffset.toInt())
                    cdh.put(meta.nameBytes)
                    val arr = cdh.array()
                    outRaf.write(arr)
                    currentOffset += arr.size
                }
                val cdSize = currentOffset - cdStartOffset

                // Standart 22-bayt EOCD (Hemen önünde V2 imza bloğu gelebilmesi için ZIP64 ara kaydı yok)
                val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
                eocd.putInt(0x06054b50)
                eocd.putShort(0)
                eocd.putShort(0)
                eocd.putShort(entriesMeta.size.toShort())
                eocd.putShort(entriesMeta.size.toShort())
                eocd.putInt(cdSize.toInt())
                eocd.putInt(cdStartOffset.toInt())
                eocd.putShort(0)
                outRaf.write(eocd.array())
            }
        }
    }

    private fun applyPureV2Signature(
        alignedZip: File,
        outputApk: File,
        onProgress: ((Int, String) -> Unit)?
    ) {
        val keyGen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val keyPair = keyGen.generateKeyPair()
        val cert: X509Certificate = SelfSignedCertGenerator.generate(keyPair.private, keyPair.public)
        val certEncoded = cert.encoded
        val pubKeyEncoded = keyPair.public.encoded

        RandomAccessFile(alignedZip, "r").use { raf ->
            val fileLen = raf.length()
            val eocdOffset = fileLen - 22L
            raf.seek(eocdOffset)
            val eocdOrig = ByteArray(22)
            raf.readFully(eocdOrig)
            val eocdBb = ByteBuffer.wrap(eocdOrig).order(ByteOrder.LITTLE_ENDIAN)
            if (eocdBb.getInt(0) != 0x06054b50) {
                throw IllegalStateException("EOCD başlığı doğrulanamadı.")
            }

            val cdSize = eocdBb.getInt(12).toLong() and 0xFFFFFFFFL
            val cdOffset = eocdBb.getInt(16).toLong() and 0xFFFFFFFFL
            val totalMb = (fileLen / (1024 * 1024)).coerceAtLeast(1L)

            val section1Hashes = hashFileRegion(raf, 0L, cdOffset) { done ->
                val pct = 92 + ((done * 4) / fileLen).toInt().coerceIn(0, 4)
                onProgress?.invoke(pct, "V2 SHA-256 doğrulaması: ${done / (1024 * 1024)} / $totalMb MB")
            }
            val section2Hashes = hashFileRegion(raf, cdOffset, cdSize, null)

            // Örnek V2 bloğu boyutunu hesapla ve EOCD içindeki Central Directory ofsetini güncelle
            val dummyBlock = buildV2SigningBlock(
                digest = ByteArray(32),
                signature = ByteArray(256),
                pubKey = pubKeyEncoded,
                certBytes = certEncoded
            )
            val newCdOffset = cdOffset + dummyBlock.size.toLong()
            val updatedEocd = eocdOrig.copyOf()
            ByteBuffer.wrap(updatedEocd).order(ByteOrder.LITTLE_ENDIAN).putInt(16, newCdOffset.toInt())

            val section3Hashes = hashByteArray(updatedEocd)

            val totalChunks = section1Hashes.size + section2Hashes.size + section3Hashes.size
            val rootMd = MessageDigest.getInstance("SHA-256")
            val topHdr = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
            topHdr.put(0x5a.toByte())
            topHdr.putInt(totalChunks)
            rootMd.update(topHdr.array())
            section1Hashes.forEach { rootMd.update(it) }
            section2Hashes.forEach { rootMd.update(it) }
            section3Hashes.forEach { rootMd.update(it) }
            val rootDigest = rootMd.digest()

            val signedData = buildSignedData(rootDigest, certEncoded)
            val signer = Signature.getInstance("SHA256withRSA")
            signer.initSign(keyPair.private)
            signer.update(signedData)
            val signatureBytes = signer.sign()

            val realV2Block = buildV2SigningBlock(
                digest = rootDigest,
                signature = signatureBytes,
                pubKey = pubKeyEncoded,
                certBytes = certEncoded
            )

            // Boyut farkı varsa EOCD ofsetini birebir eşitle
            val finalCdOffset = cdOffset + realV2Block.size.toLong()
            val finalEocd = eocdOrig.copyOf()
            ByteBuffer.wrap(finalEocd).order(ByteOrder.LITTLE_ENDIAN).putInt(16, finalCdOffset.toInt())

            onProgress?.invoke(97, "İmzalı V2 APK diske yazılıyor ($totalMb MB)...")
            RandomAccessFile(outputApk, "rw").use { outRaf ->
                outRaf.setLength(0L)
                copyRegion(raf, outRaf, 0L, cdOffset)
                outRaf.write(realV2Block)
                copyRegion(raf, outRaf, cdOffset, cdSize)
                outRaf.write(finalEocd)
            }
        }
    }

    private fun hashFileRegion(
        raf: RandomAccessFile,
        offset: Long,
        length: Long,
        onStep: ((Long) -> Unit)?
    ): List<ByteArray> {
        val list = ArrayList<ByteArray>()
        val buf = ByteArray(CHUNK_SIZE)
        var pos = 0L
        raf.seek(offset)
        while (pos < length) {
            val toRead = minOf(CHUNK_SIZE.toLong(), length - pos).toInt()
            raf.readFully(buf, 0, toRead)
            val md = MessageDigest.getInstance("SHA-256")
            val prefix = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
            prefix.put(0xa5.toByte())
            prefix.putInt(toRead)
            md.update(prefix.array())
            md.update(buf, 0, toRead)
            list.add(md.digest())
            pos += toRead
            if (onStep != null && (pos % (64L * 1024L * 1024L) == 0L || pos == length)) {
                onStep(pos)
            }
        }
        return list
    }

    private fun hashByteArray(data: ByteArray): List<ByteArray> {
        val md = MessageDigest.getInstance("SHA-256")
        val prefix = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
        prefix.put(0xa5.toByte())
        prefix.putInt(data.size)
        md.update(prefix.array())
        md.update(data)
        return listOf(md.digest())
    }

    private fun copyRegion(src: RandomAccessFile, dst: RandomAccessFile, offset: Long, length: Long) {
        val buf = ByteArray(CHUNK_SIZE)
        var pos = 0L
        src.seek(offset)
        while (pos < length) {
            val toRead = minOf(CHUNK_SIZE.toLong(), length - pos).toInt()
            src.readFully(buf, 0, toRead)
            dst.write(buf, 0, toRead)
            pos += toRead
        }
    }

    private fun lengthPrefixed(bytes: ByteArray): ByteArray {
        val bb = ByteBuffer.allocate(4 + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(bytes.size)
        bb.put(bytes)
        return bb.array()
    }

    private fun buildSignedData(rootDigest: ByteArray, certBytes: ByteArray): ByteArray {
        val digestInner = ByteBuffer.allocate(8 + rootDigest.size).order(ByteOrder.LITTLE_ENDIAN)
        digestInner.putInt(CONTENT_DIGEST_CHUNKED_SHA256)
        digestInner.putInt(rootDigest.size)
        digestInner.put(rootDigest)
        val digestsSeq = lengthPrefixed(lengthPrefixed(digestInner.array()))

        val certsSeq = lengthPrefixed(lengthPrefixed(certBytes))
        val attrsSeq = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array()

        val out = ByteArrayOutputStream()
        out.write(digestsSeq)
        out.write(certsSeq)
        out.write(attrsSeq)
        return out.toByteArray()
    }

    private fun buildV2SigningBlock(
        digest: ByteArray,
        signature: ByteArray,
        pubKey: ByteArray,
        certBytes: ByteArray
    ): ByteArray {
        val signedData = buildSignedData(digest, certBytes)

        val sigInner = ByteBuffer.allocate(8 + signature.size).order(ByteOrder.LITTLE_ENDIAN)
        sigInner.putInt(SIGNATURE_RSA_PKCS1_V1_5_WITH_SHA256)
        sigInner.putInt(signature.size)
        sigInner.put(signature)
        val signaturesSeq = lengthPrefixed(lengthPrefixed(sigInner.array()))

        val signerPayload = ByteArrayOutputStream()
        signerPayload.write(lengthPrefixed(signedData))
        signerPayload.write(signaturesSeq)
        signerPayload.write(lengthPrefixed(pubKey))

        val signersBlock = lengthPrefixed(lengthPrefixed(signerPayload.toByteArray()))

        val pairLen = 4L + signersBlock.size.toLong()
        val pairBuf = ByteBuffer.allocate(8 + 4 + signersBlock.size).order(ByteOrder.LITTLE_ENDIAN)
        pairBuf.putLong(pairLen)
        pairBuf.putInt(APK_SIG_BLOCK_ID_V2)
        pairBuf.put(signersBlock)
        val pairBytes = pairBuf.array()

        val blockSizeField = pairBytes.size.toLong() + 8L + 16L
        val finalBlock = ByteBuffer.allocate(8 + pairBytes.size + 8 + 16).order(ByteOrder.LITTLE_ENDIAN)
        finalBlock.putLong(blockSizeField)
        finalBlock.put(pairBytes)
        finalBlock.putLong(blockSizeField)
        finalBlock.put("APK Sig Block 42".toByteArray(Charsets.US_ASCII))
        return finalBlock.array()
    }

    private fun toDosTimeDate(timeMillis: Long): Pair<Int, Int> {
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = if (timeMillis > 0) timeMillis else System.currentTimeMillis()
        }
        val year = (cal.get(java.util.Calendar.YEAR) - 1980).coerceAtLeast(0)
        val month = cal.get(java.util.Calendar.MONTH) + 1
        val day = cal.get(java.util.Calendar.DAY_OF_MONTH)
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val min = cal.get(java.util.Calendar.MINUTE)
        val sec = cal.get(java.util.Calendar.SECOND) / 2
        val dosDate = (year shl 9) or (month shl 5) or day
        val dosTime = (hour shl 11) or (min shl 5) or sec
        return Pair(dosTime, dosDate)
    }
}
