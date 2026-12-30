package com.ceviri.oyun

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.X509Certificate

object UnlimitedV2ApkSigner {

    private const val CHUNK_SIZE = 1024 * 1024 // 1 MB akışlı okuma bloğu
    private const val APK_SIG_BLOCK_ID_V2 = 0x7109871a
    private const val CONTENT_DIGEST_CHUNKED_SHA256 = 0x0103
    private const val SIGNATURE_RSA_PKCS1_V1_5_WITH_SHA256 = 0x0103

    fun signLargeApk(
        inputApk: File,
        outputApk: File,
        onProgress: ((Int, String) -> Unit)? = null
    ) {
        if (outputApk.exists()) outputApk.delete()
        onProgress?.invoke(88, "2048-bit RSA güvenlik anahtarı oluşturuluyor...")

        val keyGen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val keyPair = keyGen.generateKeyPair()
        val cert: X509Certificate = SelfSignedCertGenerator.generate(keyPair.private, keyPair.public)
        val certEncoded = cert.encoded
        val pubKeyEncoded = keyPair.public.encoded

        RandomAccessFile(inputApk, "r").use { raf ->
            val fileLen = raf.length()
            val eocdOffset = findEocdOffset(raf, fileLen)
            if (eocdOffset < 0L) {
                throw IllegalStateException("Geçersiz ZIP/APK sonu (EOCD bulunamadı).")
            }

            // EOCD içinden Central Directory ofsetini oku (ZIP64 desteği dahil)
            val eocdBuf = ByteArray((fileLen - eocdOffset).toInt())
            raf.seek(eocdOffset)
            raf.readFully(eocdBuf)
            val eocdBb = ByteBuffer.wrap(eocdBuf).order(ByteOrder.LITTLE_ENDIAN)

            val cdSize32 = eocdBb.getInt(12).toLong() and 0xFFFFFFFFL
            val cdOffset32 = eocdBb.getInt(16).toLong() and 0xFFFFFFFFL

            var isZip64 = false
            var zip64LocatorOffset = -1L
            var zip64EocdOffset = -1L
            var cdOffset = cdOffset32
            var cdSize = cdSize32

            if (cdOffset32 == 0xFFFFFFFFL || cdSize32 == 0xFFFFFFFFL || eocdOffset >= 20L) {
                val possibleLoc = eocdOffset - 20L
                if (possibleLoc >= 0L) {
                    raf.seek(possibleLoc)
                    val locBytes = ByteArray(20)
                    raf.readFully(locBytes)
                    val locBb = ByteBuffer.wrap(locBytes).order(ByteOrder.LITTLE_ENDIAN)
                    if (locBb.getInt(0) == 0x07064b50) {
                        isZip64 = true
                        zip64LocatorOffset = possibleLoc
                        zip64EocdOffset = locBb.getLong(8)
                        raf.seek(zip64EocdOffset)
                        val z64Bytes = ByteArray(56)
                        raf.readFully(z64Bytes)
                        val z64Bb = ByteBuffer.wrap(z64Bytes).order(ByteOrder.LITTLE_ENDIAN)
                        if (z64Bb.getInt(0) == 0x06064b50) {
                            cdSize = z64Bb.getLong(40)
                            cdOffset = z64Bb.getLong(48)
                        }
                    }
                }
            }

            val totalMb = (fileLen / (1024 * 1024)).coerceAtLeast(1)
            onProgress?.invoke(90, "64-bit SHA-256 parmak izi hesaplanıyor ($totalMb MB)...")

            // 1. Bölüm: [0 .. cdOffset)
            val section1Hashes = hashFileRegion(raf, 0L, cdOffset) { doneBytes ->
                val pct = 90 + ((doneBytes * 5) / fileLen).toInt().coerceIn(0, 5)
                onProgress?.invoke(pct, "Bölüm 1/3 doğrulanıyor: ${doneBytes / (1024 * 1024)} / $totalMb MB")
            }

            // 2. Bölüm: Central Directory [cdOffset .. cdEnd)
            val cdEnd = if (isZip64 && zip64EocdOffset > cdOffset) zip64EocdOffset else eocdOffset
            val section2Hashes = hashFileRegion(raf, cdOffset, cdEnd - cdOffset, null)

            // 3. Bölüm: EOCD (Central Directory offset alanı yeni konuma göre güncellenmiş haliyle)
            val sigBlockPlaceholder = buildV2SigningBlock(
                digest = ByteArray(32),
                signature = ByteArray(256),
                pubKey = pubKeyEncoded,
                certBytes = certEncoded
            )
            val newCdOffset = cdOffset + sigBlockPlaceholder.size.toLong()

            val updatedTailBytes = buildUpdatedEocdTail(
                raf = raf,
                cdEnd = cdEnd,
                fileLen = fileLen,
                isZip64 = isZip64,
                zip64EocdOffset = zip64EocdOffset,
                zip64LocatorOffset = zip64LocatorOffset,
                eocdOffset = eocdOffset,
                newCdOffset = newCdOffset
            )
            val section3Hashes = hashByteArray(updatedTailBytes)

            // Üst düzey APK V2 kök özeti (Root Digest)
            val totalChunks = section1Hashes.size + section2Hashes.size + section3Hashes.size
            val topDigestMd = MessageDigest.getInstance("SHA-256")
            val header = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
            header.put(0x5a.toByte())
            header.putInt(totalChunks)
            topDigestMd.update(header.array())
            section1Hashes.forEach { topDigestMd.update(it) }
            section2Hashes.forEach { topDigestMd.update(it) }
            section3Hashes.forEach { topDigestMd.update(it) }
            val rootDigest = topDigestMd.digest()

            // SignedData oluştur ve RSA-2048 ile imzala
            val signedData = buildSignedData(rootDigest, certEncoded)
            val signer = Signature.getInstance("SHA256withRSA")
            signer.initSign(keyPair.private)
            signer.update(signedData)
            val signatureBytes = signer.sign()

            val realSigBlock = buildV2SigningBlock(
                digest = rootDigest,
                signature = signatureBytes,
                pubKey = pubKeyEncoded,
                certBytes = certEncoded
            )

            // Gerçek imza bloğu boyutu farkı varsa EOCD ofsetini kesinleştir
            val finalCdOffset = cdOffset + realSigBlock.size.toLong()
            val finalTailBytes = if (finalCdOffset != newCdOffset) {
                buildUpdatedEocdTail(
                    raf = raf,
                    cdEnd = cdEnd,
                    fileLen = fileLen,
                    isZip64 = isZip64,
                    zip64EocdOffset = zip64EocdOffset,
                    zip64LocatorOffset = zip64LocatorOffset,
                    eocdOffset = eocdOffset,
                    newCdOffset = finalCdOffset
                )
            } else updatedTailBytes

            onProgress?.invoke(96, "İmzalı 64-bit APK diske yazılıyor ($totalMb MB)...")

            RandomAccessFile(outputApk, "rw").use { outRaf ->
                outRaf.setLength(0L)
                // 1) ZIP dosya içerikleri [0 .. cdOffset)
                copyRegion(raf, outRaf, 0L, cdOffset) { copied ->
                    val pct = 96 + ((copied * 3) / fileLen).toInt().coerceIn(0, 3)
                    onProgress?.invoke(pct, "Paket yazılıyor: ${copied / (1024 * 1024)} / $totalMb MB")
                }
                // 2) APK Signature Scheme v2 Bloğu
                outRaf.write(realSigBlock)
                // 3) Central Directory [cdOffset .. cdEnd)
                copyRegion(raf, outRaf, cdOffset, cdEnd - cdOffset, null)
                // 4) Güncellenmiş ZIP64 + EOCD kuyruğu
                outRaf.write(finalTailBytes)
            }
        }
    }

    private fun findEocdOffset(raf: RandomAccessFile, fileLen: Long): Long {
        val searchLen = minOf(fileLen, 65560L).toInt()
        val start = fileLen - searchLen
        val buf = ByteArray(searchLen)
        raf.seek(start)
        raf.readFully(buf)
        for (i in searchLen - 22 downTo 0) {
            if (buf[i] == 0x50.toByte() &&
                buf[i + 1] == 0x4b.toByte() &&
                buf[i + 2] == 0x05.toByte() &&
                buf[i + 3] == 0x06.toByte()
            ) {
                return start + i
            }
        }
        return -1L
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
        val list = ArrayList<ByteArray>()
        var pos = 0
        while (pos < data.size) {
            val len = minOf(CHUNK_SIZE, data.size - pos)
            val md = MessageDigest.getInstance("SHA-256")
            val prefix = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
            prefix.put(0xa5.toByte())
            prefix.putInt(len)
            md.update(prefix.array())
            md.update(data, pos, len)
            list.add(md.digest())
            pos += len
        }
        return list
    }

    private fun copyRegion(
        src: RandomAccessFile,
        dst: RandomAccessFile,
        offset: Long,
        length: Long,
        onStep: ((Long) -> Unit)?
    ) {
        val buf = ByteArray(CHUNK_SIZE)
        var pos = 0L
        src.seek(offset)
        while (pos < length) {
            val toRead = minOf(CHUNK_SIZE.toLong(), length - pos).toInt()
            src.readFully(buf, 0, toRead)
            dst.write(buf, 0, toRead)
            pos += toRead
            if (onStep != null && (pos % (64L * 1024L * 1024L) == 0L || pos == length)) {
                onStep(pos)
            }
        }
    }

    private fun buildUpdatedEocdTail(
        raf: RandomAccessFile,
        cdEnd: Long,
        fileLen: Long,
        isZip64: Boolean,
        zip64EocdOffset: Long,
        zip64LocatorOffset: Long,
        eocdOffset: Long,
        newCdOffset: Long
    ): ByteArray {
        val tailLen = (fileLen - cdEnd).toInt()
        val tail = ByteArray(tailLen)
        raf.seek(cdEnd)
        raf.readFully(tail)
        val bb = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)

        if (isZip64 && zip64EocdOffset >= cdEnd && zip64LocatorOffset >= cdEnd) {
            val relZ64Eocd = (zip64EocdOffset - cdEnd).toInt()
            val relZ64Loc = (zip64LocatorOffset - cdEnd).toInt()
            val delta = newCdOffset - (zip64EocdOffset - (zip64EocdOffset - cdEnd))
            val origCdOff = bb.getLong(relZ64Eocd + 48)
            val shift = newCdOffset - origCdOff
            bb.putLong(relZ64Eocd + 48, newCdOffset)
            bb.putLong(relZ64Loc + 8, zip64EocdOffset + shift)
        }

        val relEocd = (eocdOffset - cdEnd).toInt()
        if (newCdOffset < 0xFFFFFFFFL) {
            bb.putInt(relEocd + 16, newCdOffset.toInt())
        } else {
            bb.putInt(relEocd + 16, -1)
        }
        return tail
    }

    private fun lengthPrefixed(bytes: ByteArray): ByteArray {
        val bb = ByteBuffer.allocate(4 + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(bytes.size)
        bb.put(bytes)
        return bb.array()
    }

    private fun buildSignedData(rootDigest: ByteArray, certBytes: ByteArray): ByteArray {
        // Digest item: [len][algo_id][len][digest_bytes]
        val digestInner = ByteBuffer.allocate(4 + 4 + rootDigest.size).order(ByteOrder.LITTLE_ENDIAN)
        digestInner.putInt(CONTENT_DIGEST_CHUNKED_SHA256)
        digestInner.putInt(rootDigest.size)
        digestInner.put(rootDigest)
        val digestsSeq = lengthPrefixed(lengthPrefixed(digestInner.array()))

        // Certificates sequence: [len][cert]
        val certsSeq = lengthPrefixed(lengthPrefixed(certBytes))

        // Additional attributes: boş [0]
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

        // Signatures sequence: [len][algo_id][len][sig_bytes]
        val sigInner = ByteBuffer.allocate(4 + 4 + signature.size).order(ByteOrder.LITTLE_ENDIAN)
        sigInner.putInt(SIGNATURE_RSA_PKCS1_V1_5_WITH_SHA256)
        sigInner.putInt(signature.size)
        sigInner.put(signature)
        val signaturesSeq = lengthPrefixed(lengthPrefixed(sigInner.array()))

        val signerPayload = ByteArrayOutputStream()
        signerPayload.write(lengthPrefixed(signedData))
        signerPayload.write(signaturesSeq)
        signerPayload.write(lengthPrefixed(pubKey))

        val signersBlock = lengthPrefixed(lengthPrefixed(signerPayload.toByteArray()))

        // ID-value pair: [uint64 pair_len][uint32 id][value]
        val pairLen = 4L + signersBlock.size.toLong()
        val pairBuf = ByteBuffer.allocate(8 + 4 + signersBlock.size).order(ByteOrder.LITTLE_ENDIAN)
        pairBuf.putLong(pairLen)
        pairBuf.putInt(APK_SIG_BLOCK_ID_V2)
        pairBuf.put(signersBlock)
        val pairBytes = pairBuf.array()

        // APK Signing Block çerçevesi: [uint64 size_of_block][pairs][uint64 size_of_block][16-byte magic]
        val blockSizeField = pairBytes.size.toLong() + 8L + 16L
        val totalAlloc = 8 + pairBytes.size + 8 + 16
        val finalBlock = ByteBuffer.allocate(totalAlloc).order(ByteOrder.LITTLE_ENDIAN)
        finalBlock.putLong(blockSizeField)
        finalBlock.put(pairBytes)
        finalBlock.putLong(blockSizeField)
        finalBlock.put("APK Sig Block 42".toByteArray(Charsets.US_ASCII))
        return finalBlock.array()
    }
}
