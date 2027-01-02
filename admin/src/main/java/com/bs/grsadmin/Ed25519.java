package com.bs.grsadmin;

import java.math.BigInteger;
import java.security.MessageDigest;

// ed25519 서명 (RFC 8032). 구조물도 도우미 '인터넷 없이 쓰는 사용 코드' 발급에만 씀
final class Ed25519 {
    private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger L = BigInteger.ONE.shiftLeft(252).add(new BigInteger("27742317777372353535851937790883648493"));
    private static final BigInteger D = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P);
    private static final BigInteger I = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);
    private static final BigInteger TWO = BigInteger.valueOf(2);
    private static final BigInteger[] G;
    private static final BigInteger[] O = {BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO};

    static {
        BigInteger gy = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P);
        BigInteger gx = recoverX(gy, 0);
        G = new BigInteger[]{gx, gy, BigInteger.ONE, gx.multiply(gy).mod(P)};
    }

    private Ed25519() { }

    private static byte[] sha512(byte[]... parts) {
        try {
            MessageDigest m = MessageDigest.getInstance("SHA-512");
            for (byte[] p : parts) m.update(p);
            return m.digest();
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static BigInteger recoverX(BigInteger y, int sign) {
        BigInteger x2 = y.multiply(y).subtract(BigInteger.ONE).multiply(D.multiply(y).multiply(y).add(BigInteger.ONE).modInverse(P)).mod(P);
        if (x2.signum() == 0) return BigInteger.ZERO;
        BigInteger x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P);
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) x = x.multiply(I).mod(P);
        if (x.testBit(0) != (sign == 1)) x = P.subtract(x);
        return x;
    }

    private static BigInteger[] add(BigInteger[] p, BigInteger[] q) {
        BigInteger a = p[1].subtract(p[0]).multiply(q[1].subtract(q[0])).mod(P);
        BigInteger b = p[1].add(p[0]).multiply(q[1].add(q[0])).mod(P);
        BigInteger c = TWO.multiply(p[3]).multiply(q[3]).multiply(D).mod(P);
        BigInteger d = TWO.multiply(p[2]).multiply(q[2]).mod(P);
        BigInteger e = b.subtract(a), f = d.subtract(c), g = d.add(c), h = b.add(a);
        return new BigInteger[]{e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P)};
    }

    private static BigInteger[] mul(BigInteger s, BigInteger[] p) {
        BigInteger[] q = O;
        while (s.signum() > 0) {
            if (s.testBit(0)) q = add(q, p);
            p = add(p, p);
            s = s.shiftRight(1);
        }
        return q;
    }

    private static byte[] le(BigInteger v, int n) {
        byte[] be = v.toByteArray(), out = new byte[n];
        for (int i = 0; i < n && i < be.length; i++) out[i] = be[be.length - 1 - i];
        return out;
    }

    private static BigInteger fromLe(byte[] b, int off, int n) {
        byte[] be = new byte[n + 1];
        for (int i = 0; i < n; i++) be[n - i] = b[off + i];
        return new BigInteger(be);
    }

    private static byte[] compress(BigInteger[] p) {
        BigInteger zi = p[2].modInverse(P);
        BigInteger x = p[0].multiply(zi).mod(P), y = p[1].multiply(zi).mod(P);
        byte[] out = le(y, 32);
        if (x.testBit(0)) out[31] |= (byte) 0x80;
        return out;
    }

    private static BigInteger scalar(byte[] h) {
        byte[] a = java.util.Arrays.copyOf(h, 32);
        a[0] &= (byte) 248; a[31] &= 127; a[31] |= 64;
        return fromLe(a, 0, 32);
    }

    static byte[] publicKey(byte[] secret) {
        return compress(mul(scalar(sha512(secret)), G));
    }

    static byte[] sign(byte[] secret, byte[] msg) {
        byte[] h = sha512(secret);
        BigInteger a = scalar(h);
        byte[] prefix = java.util.Arrays.copyOfRange(h, 32, 64);
        byte[] A = compress(mul(a, G));
        BigInteger r = fromLe(sha512(prefix, msg), 0, 64).mod(L);
        byte[] R = compress(mul(r, G));
        BigInteger k = fromLe(sha512(R, A, msg), 0, 64).mod(L);
        BigInteger s = r.add(k.multiply(a)).mod(L);
        byte[] out = new byte[64];
        System.arraycopy(R, 0, out, 0, 32);
        System.arraycopy(le(s, 32), 0, out, 32, 32);
        return out;
    }

    // ---------------------------------------------------------------- 사용 코드
    static final String ALPHA = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    static String b32(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int n = 0, bits = 0;
        for (byte x : data) {
            n = (n << 8) | (x & 255); bits += 8;
            while (bits >= 5) { bits -= 5; sb.append(ALPHA.charAt((n >> bits) & 31)); }
            n &= (1 << bits) - 1;
        }
        if (bits > 0) sb.append(ALPHA.charAt((n << (5 - bits)) & 31));
        return sb.toString();
    }

    // PC 번호 (16자리) · 마지막 날 (yyyy-MM-dd, 비우면 무기한) → "SDH-XXXX-XXXX-…"
    static String offlineCode(byte[] seed, String pc, String until) throws Exception {
        String h = pc.toUpperCase().replaceAll("[^0-9A-F]", "");
        if (h.length() != 16) throw new IllegalArgumentException("pc");
        int days;
        if (until == null || until.isEmpty()) days = 0xFFFF;
        else {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            long ms = f.parse(until).getTime() - f.parse("2024-01-01").getTime();
            days = (int) (ms / 86400000L);
        }
        byte[] pl = new byte[11];
        pl[0] = 1;
        for (int i = 0; i < 8; i++) pl[1 + i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        pl[9] = (byte) (days & 255); pl[10] = (byte) ((days >> 8) & 255);
        byte[] tag = "SDH-OFF1".getBytes("US-ASCII");
        byte[] msg = new byte[tag.length + pl.length];
        System.arraycopy(tag, 0, msg, 0, tag.length); System.arraycopy(pl, 0, msg, tag.length, pl.length);
        byte[] sig = sign(seed, msg);
        byte[] all = new byte[75];
        System.arraycopy(pl, 0, all, 0, 11); System.arraycopy(sig, 0, all, 11, 64);
        String s = b32(all);
        StringBuilder out = new StringBuilder("SDH");
        for (int i = 0; i < s.length(); i += 4) out.append('-').append(s, i, Math.min(s.length(), i + 4));
        return out.toString();
    }
}
