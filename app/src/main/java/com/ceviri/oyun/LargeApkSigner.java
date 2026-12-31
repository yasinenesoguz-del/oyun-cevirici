package com.ceviri.oyun;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.zip.*;

/** 4 GB altındaki APK'lar için akışlı zipalign + APK Signature Scheme v2/v3. */
public final class LargeApkSigner {

    public interface Progress { void on(int percent, String message); }

    private static final int CHUNK = 1 << 20;
    private static final long ZIP32_MAX = 0xFFFFFFFEL;
    private static final int RSA_SHA256 = 0x0103;
    private static final int V2_ID = 0x7109871a;
    private static final int V3_ID = 0xf05368c0;
    private static final int STRIPPING_ATTR = 0xbeeff00d;
    private static final int V3_MIN_SDK = 28;

    public static void sign(File in, File out, PrivateKey key, X509Certificate cert, Progress p)
            throws IOException, GeneralSecurityException {
        if (in.getCanonicalFile().equals(out.getCanonicalFile()))
            throw new IOException("Girdi ve çıktı aynı dosya olamaz");
        boolean ok = false;
        try (RandomAccessFile raf = new RandomAccessFile(out, "rw")) {
            raf.setLength(0);
            long[] cd = writeAlignedZip(in, raf, p);   // {offset, size, count}
            insertSignature(raf, cd[0], cd[1], (int) cd[2], key, cert, p);
            raf.getFD().sync();
            ok = true;
        } finally {
            if (!ok) out.delete();
        }
    }

    private static long[] writeAlignedZip(File in, RandomAccessFile out, Progress p) throws IOException {
        ByteArrayOutputStream central = new ByteArrayOutputStream();
        Set<String> seen = new HashSet<>();
        byte[] buf = new byte[CHUNK];
        byte[] zbuf = new byte[CHUNK];
        long offset = 0;
        int count = 0;
        try (ZipFile zip = new ZipFile(in)) {
            int total = Math.max(1, zip.size()), index = 0, lastPct = -1;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                index++;
                String name = e.getName();
                if (e.isDirectory() || isV1Signature(name) || !seen.add(name)) continue;

                byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
                // Android 11+: resources.arsc sıkıştırılmamış ve 4 bayt hizalı olmak zorunda.
                boolean stored = e.getMethod() == ZipEntry.STORED || name.equals("resources.arsc");
                int align = !stored ? 1 : name.endsWith(".so") ? 16384 : 4;
                int pad = (int) ((align - (offset + 30 + nameBytes.length) % align) % align);
                long headerOffset = offset;
                long dataStart = offset + 30 + nameBytes.length + pad;

                out.seek(dataStart);
                CRC32 crc = new CRC32();
                long size = 0, compressed = 0;
                Deflater def = stored ? null : new Deflater(Deflater.DEFAULT_COMPRESSION, true);
                try (InputStream is = zip.getInputStream(e)) {
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        crc.update(buf, 0, n);
                        size += n;
                        if (stored) {
                            out.write(buf, 0, n);
                            compressed += n;
                        } else {
                            def.setInput(buf, 0, n);
                            while (!def.needsInput()) {
                                int z = def.deflate(zbuf);
                                out.write(zbuf, 0, z);
                                compressed += z;
                            }
                        }
                    }
                    if (!stored) {
                        def.finish();
                        while (!def.finished()) {
                            int z = def.deflate(zbuf);
                            out.write(zbuf, 0, z);
                            compressed += z;
                        }
                    }
                } finally {
                    if (def != null) def.end();
                }
                offset = dataStart + compressed;
                count++;
                checkLimits(offset, size, count);

                int method = stored ? 0 : 8;
                ByteBuffer local = le(30 + nameBytes.length + pad);
                local.putInt(0x04034b50).putShort((short) 20).putShort((short) 0x0800)
                        .putShort((short) method).putShort((short) 0).putShort((short) 0x21)
                        .putInt((int) crc.getValue()).putInt((int) compressed).putInt((int) size)
                        .putShort((short) nameBytes.length).putShort((short) pad).put(nameBytes);
                out.seek(headerOffset);
                out.write(local.array());

                ByteBuffer c = le(46 + nameBytes.length);
                c.putInt(0x02014b50).putShort((short) 20).putShort((short) 20).putShort((short) 0x0800)
                        .putShort((short) method).putShort((short) 0).putShort((short) 0x21)
                        .putInt((int) crc.getValue()).putInt((int) compressed).putInt((int) size)
                        .putShort((short) nameBytes.length).putShort((short) 0).putShort((short) 0)
                        .putShort((short) 0).putShort((short) 0).putInt(0).putInt((int) headerOffset)
                        .put(nameBytes);
                central.write(c.array());

                int pct = 88 + index * 4 / total;
                if (p != null && pct != lastPct) p.on(lastPct = pct, "Hizalanıyor: " + offset / CHUNK + " MB");
            }
        }
        checkLimits(offset + central.size() + 64 * 1024, 0, count);
        out.seek(offset);
        out.write(central.toByteArray());
        out.write(eocd(count, central.size(), offset));
        return new long[] {offset, central.size(), count};
    }

    private static void checkLimits(long end, long entrySize, int count) throws IOException {
        if (end > ZIP32_MAX || entrySize > ZIP32_MAX)
            throw new IOException("APK 4 GB sınırını aşıyor; Android tek parça APK olarak kuramaz.");
        if (count >= 0xFFFF)
            throw new IOException("APK 65534'ten fazla dosya içeriyor; ZIP64 gerektirir ve imzalanamaz.");
    }

    private static boolean isV1Signature(String name) {
        String u = name.toUpperCase(Locale.ROOT);
        if (!u.startsWith("META-INF/") || u.indexOf('/', 9) >= 0) return false;
        return u.equals("META-INF/MANIFEST.MF") || u.endsWith(".SF") || u.endsWith(".RSA")
                || u.endsWith(".DSA") || u.endsWith(".EC");
    }

    private static byte[] eocd(int count, long cdSize, long cdOffset) {
        return le(22).putInt(0x06054b50).putShort((short) 0).putShort((short) 0)
                .putShort((short) count).putShort((short) count)
                .putInt((int) cdSize).putInt((int) cdOffset).putShort((short) 0).array();
    }

    private static void insertSignature(RandomAccessFile raf, long cdOffset, long cdSize, int count,
            PrivateKey key, X509Certificate cert, Progress p)
            throws IOException, GeneralSecurityException {
        byte[] central = new byte[(int) cdSize];
        raf.seek(cdOffset);
        raf.readFully(central);

        List<byte[]> chunks = new ArrayList<>();
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[CHUNK];
        raf.seek(0);
        for (long pos = 0; pos < cdOffset; ) {
            int n = (int) Math.min(CHUNK, cdOffset - pos);
            raf.readFully(buf, 0, n);
            chunks.add(chunkDigest(md, buf, 0, n));
            pos += n;
            if (p != null && (pos % (64 * CHUNK) == 0 || pos == cdOffset))
                p.on(92 + (int) (pos * 5 / cdOffset), "SHA-256: " + pos / CHUNK + " MB");
        }
        for (int pos = 0; pos < central.length; pos += CHUNK)
            chunks.add(chunkDigest(md, central, pos, Math.min(CHUNK, central.length - pos)));
        // KRİTİK: özet hesaplanırken EOCD'deki ofset, imza bloğunun başlangıcını (eski cdOffset) göstermeli.
        byte[] end = eocd(count, cdSize, cdOffset);
        chunks.add(chunkDigest(md, end, 0, end.length));

        md.update((byte) 0x5a);
        md.update(u32(chunks.size()));
        for (byte[] c : chunks) md.update(c);
        byte[] block = signingBlock(md.digest(), key, cert);

        long newCdOffset = cdOffset + block.length;
        checkLimits(newCdOffset + cdSize + 22, 0, count);
        raf.seek(cdOffset);
        raf.write(block);
        raf.write(central);
        raf.write(eocd(count, cdSize, newCdOffset));
        raf.setLength(raf.getFilePointer());
    }

    private static byte[] chunkDigest(MessageDigest md, byte[] data, int off, int len) {
        md.update((byte) 0xa5);
        md.update(u32(len));
        md.update(data, off, len);
        return md.digest();
    }

    private static byte[] signingBlock(byte[] digest, PrivateKey key, X509Certificate cert)
            throws IOException, GeneralSecurityException {
        byte[] digests = lp(lp(cat(u32(RSA_SHA256), lp(digest))));
        byte[] certs = lp(lp(cert.getEncoded()));
        byte[] sdk = cat(u32(V3_MIN_SDK), u32(Integer.MAX_VALUE));
        byte[] pub = lp(cert.getPublicKey().getEncoded());

        byte[] v2Signed = cat(digests, certs, lp(lp(cat(u32(STRIPPING_ATTR), u32(3)))));
        byte[] v2 = lp(lp(cat(lp(v2Signed), signatures(v2Signed, key), pub)));
        byte[] v3Signed = cat(digests, certs, sdk, lp(new byte[0]));
        byte[] v3 = lp(lp(cat(lp(v3Signed), sdk, signatures(v3Signed, key), pub)));

        byte[] pairs = cat(pair(V2_ID, v2), pair(V3_ID, v3));
        byte[] size = le(8).putLong(pairs.length + 24L).array();
        return cat(size, pairs, size, "APK Sig Block 42".getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] signatures(byte[] signedData, PrivateKey key)
            throws IOException, GeneralSecurityException {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(key);
        s.update(signedData);
        return lp(lp(cat(u32(RSA_SHA256), lp(s.sign()))));
    }

    private static byte[] pair(int id, byte[] value) throws IOException {
        return cat(le(8).putLong(value.length + 4L).array(), u32(id), value);
    }

    private static ByteBuffer le(int n) { return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); }
    private static byte[] u32(int v) { return le(4).putInt(v).array(); }
    private static byte[] lp(byte[] b) throws IOException { return cat(u32(b.length), b); }
    private static byte[] cat(byte[]... parts) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] part : parts) o.write(part);
        return o.toByteArray();
    }
}
