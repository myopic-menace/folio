#!/usr/bin/env python3
"""Print the SHA-256 fingerprint of the certificate that signed an APK.

Reads the APK Signature Scheme v3/v2 block (and falls back to a v1 META-INF
signature), using only the Python standard library, so it runs anywhere
python3 does: the build sandbox and GitHub's runners alike.

  apk-cert.py APP.apk              -> prints AA:BB:... (one line per distinct signer)
  apk-cert.py APP.apk --expect FP  -> exits 1 unless every signer is FP
"""
import hashlib, struct, sys, zipfile

V2, V3, V31 = 0x7109871A, 0xF05368C0, 0x1B93AD61


def _lp(buf, off):
    n = struct.unpack_from('<I', buf, off)[0]
    return buf[off + 4: off + 4 + n], off + 4 + n


def _seq(buf):
    out, off = [], 0
    while off < len(buf):
        item, off = _lp(buf, off)
        out.append(item)
    return out


def signing_block_certs(data):
    eocd = data.rfind(b'PK\x05\x06', max(0, len(data) - 65557))
    if eocd < 0:
        raise ValueError('not a zip file')
    cd = struct.unpack_from('<I', data, eocd + 16)[0]
    if data[cd - 16: cd] != b'APK Sig Block 42':
        return {}
    size = struct.unpack_from('<Q', data, cd - 24)[0]
    start = cd - size - 8
    off, end, found = start + 8, cd - 24, {}
    while off < end:
        ln, bid = struct.unpack_from('<QI', data, off)
        val = data[off + 12: off + 8 + ln]
        off += 8 + ln
        if bid in (V2, V3, V31):
            certs = []
            for signer in _seq(_lp(val, 0)[0]):
                signed_data = _lp(signer, 0)[0]
                _digests, o = _lp(signed_data, 0)
                cert_seq = _lp(signed_data, o)[0]
                certs.append(_seq(cert_seq)[0])
            found[bid] = certs
    return found


def v1_certs(path):
    # DER-encoded PKCS#7: pull the first certificate out with a tiny ASN.1 walk.
    out = []
    with zipfile.ZipFile(path) as z:
        for n in z.namelist():
            if n.upper().startswith('META-INF/') and n.upper().endswith(('.RSA', '.EC', '.DSA')):
                out.append(_first_cert_from_pkcs7(z.read(n)))
    return out


def _tlv(b, o):
    tag = b[o]; o += 1
    ln = b[o]; o += 1
    if ln & 0x80:
        k = ln & 0x7F
        ln = int.from_bytes(b[o:o + k], 'big'); o += k
    return tag, o, ln


def _first_cert_from_pkcs7(b):
    _, o, _ = _tlv(b, 0)            # ContentInfo SEQUENCE
    _, o, ln = _tlv(b, o); o += ln  # contentType OID
    _, o, _ = _tlv(b, o)            # [0] explicit
    _, o, _ = _tlv(b, o)            # SignedData SEQUENCE
    for _ in range(3):              # version, digestAlgorithms, contentInfo
        _, o2, ln = _tlv(b, o); o = o2 + ln
    tag, o2, ln = _tlv(b, o)        # [0] certificates
    if tag != 0xA0:
        raise ValueError('no certificates in v1 signature')
    _, c2, cl = _tlv(b, o2)
    return b[o2: c2 + cl]


def fingerprints(path):
    data = open(path, 'rb').read()
    blocks = signing_block_certs(data)
    certs = [c for k in (V31, V3, V2) for c in blocks.get(k, [])] or v1_certs(path)
    if not certs:
        raise ValueError('APK is not signed')
    fps = []
    for c in certs:
        h = hashlib.sha256(c).hexdigest().upper()
        fp = ':'.join(h[i:i + 2] for i in range(0, 64, 2))
        if fp not in fps:
            fps.append(fp)
    return fps


def norm(fp):
    return fp.replace(':', '').replace(' ', '').strip().upper()


if __name__ == '__main__':
    if len(sys.argv) not in (2, 4) or (len(sys.argv) == 4 and sys.argv[2] != '--expect'):
        sys.exit(__doc__)
    fps = fingerprints(sys.argv[1])
    for fp in fps:
        print(fp)
    if len(sys.argv) == 4:
        want = norm(sys.argv[3])
        bad = [fp for fp in fps if norm(fp) != want]
        if bad:
            print('SIGNING KEY MISMATCH: %s is signed by %s, expected %s'
                  % (sys.argv[1], ', '.join(bad), sys.argv[3]), file=sys.stderr)
            sys.exit(1)
