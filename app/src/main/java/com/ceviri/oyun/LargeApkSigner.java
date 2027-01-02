package com.ceviri.oyun;

import com.android.apksig.ApkSigner;
import com.android.apksig.apk.ApkFormatException;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.zip.*;

/**
 * 4 GB altındaki APK'lar için akışlı zipalign + APK Signature Scheme v2/v3.
 * Çıktı her zaman düz ZIP32'dir (ZIP64 Android tarafından reddedilir).
 */
public final class LargeApkSigner {

    public interface Progress { void on(int percent, String message); }

    private interface Opener { InputStream open() throws IOException; }

    private static final class Src {
        final String name;
        final boolean stored;
        final Opener opener;
        Src(String name, boolean stored, Opener opener) {
            this.name = name; this.stored = stored; this.opener = opener;
        }
    }

    /** Orijinal oyunlarda sıkıştırılmadan kalması gereken uzantılar. */
    private static final String[] UNCOMPRESSED_EXTS = {
        ".arsc", ".so", ".ogg", ".mp3", ".wav", ".m4a", ".mp4", ".webm", ".png", ".jpg", ".jpeg",
        ".webp", ".rpa", ".xp3", ".rgssad", ".rgss2a", ".rgss3a", ".pak", ".obb"
    };

    private static final int CHUNK = 1 << 20;
    private static final long ZIP32_MAX = 0xFFFFFFFEL;
    private static final int RSA_SHA256 = 0x0103;
    private static final int V2_ID = 0x7109871a;
    private static final int V3_ID = 0xf05368c0;
    private static final int STRIPPING_ATTR = 0xbeeff00d;
    private static final int V3_MIN_SDK = 28;

    /** Hazır bir APK/ZIP dosyasını hizalayıp imzalar (onarım akışı için). */
    public static void sign(File in, File out, PrivateKey key, X509Certificate cert, Progress p)
            throws IOException, GeneralSecurityException {
        if (in.getCanonicalFile().equals(out.getCanonicalFile()))
            throw new IOException("Girdi ve çıktı aynı dosya olamaz");
        try (ZipFile zip = new ZipFile(in)) {
            List<Src> list = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                final ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                list.add(new Src(e.getName(), e.getMethod() == ZipEntry.STORED,
                        () -> zip.getInputStream(e)));
            }
            build(list, out, key, cert, p);
        }
    }

    /**
     * Açılmış APK klasöründen DOĞRUDAN hizalı ZIP32 + V2/V3 imzalı APK üretir.
     * Python'un (2 GB üstünde ZIP64 yazan) ara zip'i gerekmez.
     *
     * @param storedNames orijinal APK'da sıkıştırılmadan saklanan dosya yolları
     */
    public static void signDir(File workDir, Set<String> storedNames, File out,
            PrivateKey key, X509Certificate cert, Progress p)
            throws IOException, GeneralSecurityException {
        if (!workDir.isDirectory()) throw new IOException("Çalışma klasörü bulunamadı: " + workDir);
        List<Src> list = new ArrayList<>();
        collect(workDir, "", storedNames, list);
        if (list.isEmpty()) throw new IOException("Çalışma klasörü boş: " + workDir);
        build(list, out, key, cert, p);
    }

    private static void collect(File dir, String prefix, Set<String> storedNames, List<Src> out)
            throws IOException {
        File[] kids = dir.listFiles();
        if (kids == null) throw new IOException("Klasör okunamadı: " + dir);
        Arrays.sort(kids, (a, b) -> a.getName().compareTo(b.getName()));
        for (final File f : kids) {
            String name = prefix + f.getName();
            if (f.isDirectory()) {
                collect(f, name + "/", storedNames, out);
            } else if (f.isFile()) {
                boolean stored = storedNames == null ? hasUncompressedExt(name) : storedNames.contains(name);
                out.add(new Src(name, stored, () -> new FileInputStream(f)));
            }
        }
    }

    private static void build(List<Src> entries, File out, PrivateKey key, X509Certificate cert,
            Progress p) throws IOException, GeneralSecurityException {
        File parent = out.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Çıktı klasörü oluşturulamadı: " + parent);
        }
        File signed = new File(parent, out.getName() + ".signed.tmp");
        boolean ok = false;
        try {
            // Önce mevcut akışlı ZIP32 üreticisiyle içerikleri ve hizalamayı hazırla.
            try (RandomAccessFile raf = new RandomAccessFile(out, "rw")) {
                raf.setLength(0);
                writeAlignedZip(entries, raf, p);
                raf.getFD().sync();
            }

            // İmza bloklarını elle oluşturmak yerine Android'in resmî apksig
            // kütüphanesini kullan. V1 manifesti eski doğrulayıcılarla uyumluluk sağlar;
            // V2/V3 modern Android sürümleri için etkin kalır.
            ApkSigner.SignerConfig signerConfig = new ApkSigner.SignerConfig.Builder(
                    "RedGameTranslate", key, Collections.singletonList(cert)).build();
            try {
                new ApkSigner.Builder(Collections.singletonList(signerConfig))
                        .setInputApk(out)
                        .setOutputApk(signed)
                        .setV1SigningEnabled(true)
                        .setV2SigningEnabled(true)
                        .setV3SigningEnabled(true)
                        .setV4SigningEnabled(false)
                        .setMinSdkVersion(26)
                        // writeAlignedZip'in ürettiği 4-byte ve 16-KB hizalamayı koru.
                        .setAlignmentPreserved(true)
                        .build()
                        .sign();
            } catch (ApkFormatException e) {
                throw new IOException("APK biçimi apksig tarafından kabul edilmedi: " + e.getMessage(), e);
            }

            try (ZipFile apk = new ZipFile(signed)) {
                for (Src src : entries) {
                    boolean script = src.name.endsWith("00_auto_turkish.rpy") ||
                            (src.name.endsWith(".rpyc") && (src.name.contains("/x-tl/") || src.name.contains("/tl/")));
                    if (!src.name.endsWith(".so") && !script) continue;
                    ZipEntry entry = apk.getEntry(src.name);
                    if (entry == null || entry.getSize() == 0 ||
                            (src.name.endsWith(".so") && (entry.getMethod() == ZipEntry.STORED) != src.stored)) {
                        throw new IOException("APK içerik veya sıkıştırma kontrolü başarısız: " + src.name);
                    }
                    if (script) {
                        try (InputStream expected = src.opener.open();
                             InputStream actual = apk.getInputStream(entry)) {
                            if (!Arrays.equals(digestStream(expected), digestStream(actual))) {
                                throw new IOException("Ren'Py yaması paketleme sırasında değişti.");
                            }
                        }
                    }
                }
            }
            if (!out.delete()) throw new IOException("İmzasız geçici APK silinemedi.");
            if (!signed.renameTo(out)) {
                throw new IOException("İmzalanmış APK hedef konuma taşınamadı.");
            }
            ok = true;
        } finally {
            if (!ok) {
                signed.delete();
                out.delete();
            }
        }
    }

    private static byte[] digestStream(InputStream stream) throws IOException, GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[16384];
        int n;
        while ((n = stream.read(buffer)) != -1) digest.update(buffer, 0, n);
        return digest.digest();
    }

    private static boolean hasUncompressedExt(String name) {
        String low = name.toLowerCase(Locale.ROOT);
        for (String ext : UNCOMPRESSED_EXTS) if (low.endsWith(ext)) return true;
        return false;
    }

    private static long[] writeAlignedZip(List<Src> entries, RandomAccessFile out, Progress p)
            throws IOException {
        ByteArrayOutputStream central = new ByteArrayOutputStream();
        Set<String> seen = new HashSet<>();
        byte[] buf = new byte[CHUNK];
        byte[] zbuf = new byte[CHUNK];
        long offset = 0;
        int count = 0;
        int total = Math.max(1, entries.size()), index = 0, lastPct = -1;
        for (Src s : entries) {
            index++;
            String name = s.name;
            if (isV1Signature(name) || !seen.add(name)) continue;

            byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
            // Android 11+: resources.arsc sıkıştırılmamış ve 4 bayt hizalı olmak zorunda.
            boolean stored = s.stored || name.equals("resources.arsc");
            int align = !stored ? 1 : name.endsWith(".so") ? 16384 : 4;
            int pad = (int) ((align - (offset + 30 + nameBytes.length) % align) % align);
            long headerOffset = offset;
            long dataStart = offset + 30 + nameBytes.length + pad;

            out.seek(dataStart);
            CRC32 crc = new CRC32();
            long size = 0, compressed = 0;
            Deflater def = stored ? null : new Deflater(Deflater.DEFAULT_COMPRESSION, true);
            try (InputStream is = s.opener.open()) {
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
                    if (compressed > ZIP32_MAX || size > ZIP32_MAX || dataStart + compressed > ZIP32_MAX)
                        throw new IOException("APK 4 GB sınırını aşıyor; Android tek parça APK olarak kuramaz.");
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

