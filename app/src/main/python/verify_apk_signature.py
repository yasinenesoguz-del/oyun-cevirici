import sys, struct, hashlib, zipfile
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives import hashes, serialization
from cryptography import x509

path = sys.argv[1]
f = open(path, 'rb'); f.seek(0, 2); size = f.tell()
def rd(off, n): f.seek(off); return f.read(n)

# --- EOCD (platform: no comment, no zip64 locator) ---
eocd_off = size - 22
e = rd(eocd_off, 22)
sig, d1, d2, n1, n2, cdsz, cdoff, clen = struct.unpack('<IHHHHIIH', e)
assert sig == 0x06054b50 and clen == 0, "EOCD hatalı"
assert rd(eocd_off - 20, 4) != b'PK\x06\x07', "ZIP64 locator var!"
assert cdoff + cdsz == eocd_off, "CD, EOCD'den hemen önce değil"

# --- imza bloğu ---
footer = rd(cdoff - 24, 24)
blk_size_footer, = struct.unpack('<Q', footer[:8]); assert footer[8:] == b'APK Sig Block 42', "magic yok"
blk_off = cdoff - (blk_size_footer + 8)
blk_size_header, = struct.unpack('<Q', rd(blk_off, 8)); assert blk_size_header == blk_size_footer, "boyutlar farklı"
pairs = rd(blk_off + 8, blk_size_footer - 24)
vals = {}; p = 0
while p < len(pairs):
    l, = struct.unpack('<Q', pairs[p:p+8]); i, = struct.unpack('<I', pairs[p+8:p+12])
    vals[i] = pairs[p+12:p+8+l]; p += 8 + l
assert p == len(pairs)
print("blok çiftleri:", [hex(k) for k in vals])

# --- içerik digest'i (platform yöntemi) ---
CH = 1 << 20
def chunks_of(off, length):
    pos = 0
    while pos < length:
        n = min(CH, length - pos)
        yield rd(off + pos, n)
        pos += n
digs = []
for sec_off, sec_len in ((0, blk_off), (cdoff, cdsz)):
    for c in chunks_of(sec_off, sec_len):
        digs.append(hashlib.sha256(b'\xa5' + struct.pack('<I', len(c)) + c).digest())
end = bytearray(rd(eocd_off, 22)); struct.pack_into('<I', end, 16, blk_off)   # CD offset := blok başlangıcı
digs.append(hashlib.sha256(b'\xa5' + struct.pack('<I', 22) + bytes(end)).digest())
top = hashlib.sha256(b'\x5a' + struct.pack('<I', len(digs)) + b''.join(digs)).digest()

def lp(b, o):  # length-prefixed okuyucu
    l, = struct.unpack('<I', b[o:o+4]); return b[o+4:o+4+l], o+4+l

def check_signer(v, v3):
    signers, _ = lp(v, 0); signer, _ = lp(signers, 0)
    signed, o = lp(signer, 0)
    if v3: o += 8                                   # signer-level min/max sdk
    sigs, o = lp(signer, o); pub, o = lp(signer, o); assert o == len(signer)
    # signed data
    digests, so = lp(signed, 0); certs, so = lp(signed, so)
    if v3:
        mn, mx = struct.unpack('<II', signed[so:so+8]); so += 8
        smn, smx = struct.unpack('<II', signer[4+len(signed):4+len(signed)+8]); assert (mn, mx) == (smn, smx)
    attrs, so = lp(signed, so); assert so == len(signed)
    d1, _ = lp(digests, 0); alg, = struct.unpack('<I', d1[:4]); dg, _ = lp(d1, 4)
    assert alg == 0x0103 and dg == top, "DIGEST UYUŞMUYOR"
    c1, _ = lp(certs, 0); cert = x509.load_der_x509_certificate(c1)
    key = serialization.load_der_public_key(pub)
    assert key.public_numbers() == cert.public_key().public_numbers(), "pubkey != cert"
    s1, _ = lp(sigs, 0); salg, = struct.unpack('<I', s1[:4]); sig, _ = lp(s1, 4)
    key.verify(sig, signed, padding.PKCS1v15(), hashes.SHA256())
    return attrs

a2 = check_signer(vals[0x7109871a], False); print("V2 imza + digest DOĞRU, attrs:", a2.hex())
a3 = check_signer(vals[0xf05368c0], True);  print("V3 imza + digest DOĞRU")

# --- zip düzeyi ---
z = zipfile.ZipFile(path); bad = z.testzip(); assert bad is None, bad
names = [i.filename for i in z.infolist()]
print("girdi sayısı:", len(names)); print("META-INF:", [n for n in names if n.startswith('META-INF')])
for i in z.infolist():
    if i.compress_type == 0:
        data_off = i.header_offset + 30 + len(i.filename.encode()) + struct.unpack('<H', rd(i.header_offset+28, 2))[0]
        need = 16384 if i.filename.endswith('.so') else 4
        assert data_off % need == 0, (i.filename, data_off)
print("stored girdiler hizalı; resources.arsc method:", z.getinfo('resources.arsc').compress_type)
print("TÜM KONTROLLER GEÇTİ")
