package kr.jamsuham.compat;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * X25519 키 교환 (RFC 7748). 마인크래프트 26.4 부터 로그인 암호화 키를 이것으로 정한다.
 * <p>
 * 자바의 XDH(KeyPairGenerator·KeyAgreement "XDH", NamedParameterSpec, XECPublicKey)는 안드로이드 13 부터라서
 * 안드로이드 8~12 를 위해 직접 계산한다. 폰·PC 모두 이 코드를 쓴다 (harness kex26 이 자바의 XDH 와 견준다).
 * 키 바이트는 자바와 같은 모양: 공개 키 X.509(SubjectPublicKeyInfo, OID 1.3.101.110), 개인 키 PKCS#8.
 * <p>
 * BigInteger 로 계산하므로 걸리는 시간이 비밀 값에 따라 조금 다르다. 접속마다 새로 만들어 한 번 쓰는 키라 받아들였다.
 */
public final class X25519 {

    public static final String ALGORITHM = "XDH";
    private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger P_MINUS_2 = P.subtract(BigInteger.valueOf(2));
    private static final BigInteger A24 = BigInteger.valueOf(121665);
    private static final byte[] X509_PREFIX = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x03, 0x21, 0x00};
    private static final byte[] PKCS8_PREFIX = {0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x04, 0x22, 0x04, 0x20};
    private static final byte[] BASE_POINT = basePoint();

    private X25519() {
    }

    private static byte[] basePoint() {
        byte[] u = new byte[32];
        u[0] = 9;
        return u;
    }

    /** RFC 7748 의 X25519(k, u): 32바이트 스칼라와 32바이트 u 좌표(작은 끝 순서) → 32바이트 */
    public static byte[] scalarMult(byte[] scalar, byte[] uCoordinate) {
        if (scalar.length != 32 || uCoordinate.length != 32) throw new IllegalArgumentException("X25519 값은 32바이트");
        byte[] k = scalar.clone();
        k[0] &= (byte) 248;
        k[31] &= 127;
        k[31] |= 64;
        BigInteger kn = littleEndian(k);
        byte[] u = uCoordinate.clone();
        u[31] &= 127;
        BigInteger x1 = littleEndian(u).mod(P);

        BigInteger x2 = BigInteger.ONE;
        BigInteger z2 = BigInteger.ZERO;
        BigInteger x3 = x1;
        BigInteger z3 = BigInteger.ONE;
        boolean swap = false;
        for (int t = 254; t >= 0; t--) {
            boolean bit = kn.testBit(t);
            if (swap != bit) {
                BigInteger tmp = x2; x2 = x3; x3 = tmp;
                tmp = z2; z2 = z3; z3 = tmp;
            }
            swap = bit;
            BigInteger a = x2.add(z2);
            BigInteger aa = a.multiply(a).mod(P);
            BigInteger b = x2.subtract(z2);
            BigInteger bb = b.multiply(b).mod(P);
            BigInteger e = aa.subtract(bb).mod(P);
            BigInteger c = x3.add(z3);
            BigInteger d = x3.subtract(z3);
            BigInteger da = d.multiply(a).mod(P);
            BigInteger cb = c.multiply(b).mod(P);
            BigInteger sum = da.add(cb);
            BigInteger diff = da.subtract(cb);
            x3 = sum.multiply(sum).mod(P);
            z3 = x1.multiply(diff.multiply(diff).mod(P)).mod(P);
            x2 = aa.multiply(bb).mod(P);
            z2 = e.multiply(aa.add(A24.multiply(e))).mod(P);
        }
        if (swap) {
            x2 = x3;
            z2 = z3;
        }
        return toLittleEndian32(x2.multiply(z2.modPow(P_MINUS_2, P)).mod(P));
    }

    /** 새 키 쌍 (개인 키 32바이트를 [random] 에서) */
    public static KeyPair generateKeyPair(SecureRandom random) {
        byte[] k = new byte[32];
        random.nextBytes(k);
        return keyPairOf(k);
    }

    /** 정한 개인 키로 키 쌍 (시험용) */
    public static KeyPair keyPairOf(byte[] privateKey) {
        byte[] k = privateKey.clone();
        return new KeyPair(new XPublicKey(scalarMult(k, BASE_POINT)), new XPrivateKey(k));
    }

    /** X.509 로 적힌 X25519 공개 키를 읽는다. 다른 곡선·모양이면 GeneralSecurityException */
    public static PublicKey decodePublicKey(byte[] encoded) throws GeneralSecurityException {
        return new XPublicKey(publicBytes(encoded));
    }

    /** 공유 비밀 X25519(내 개인 키, 상대 공개 키). 상대 키가 작은 차수의 점이라 결과가 모두 0 이면 거절한다 (자바의 XDH 와 같음) */
    public static byte[] agree(PrivateKey own, PublicKey peer) throws GeneralSecurityException {
        byte[] k = own instanceof XPrivateKey ? ((XPrivateKey) own).k.clone() : privateBytes(own.getEncoded());
        byte[] u = peer instanceof XPublicKey ? ((XPublicKey) peer).u.clone() : publicBytes(peer.getEncoded());
        byte[] secret = scalarMult(k, u);
        int acc = 0;
        for (byte x : secret) acc |= x;
        if (acc == 0) throw new InvalidKeyException("Point has small order");
        return secret;
    }

    private static byte[] publicBytes(byte[] encoded) throws GeneralSecurityException {
        if (encoded == null || encoded.length != X509_PREFIX.length + 32
            || !Arrays.equals(Arrays.copyOf(encoded, X509_PREFIX.length), X509_PREFIX)) {
            throw new InvalidKeyException("Wrong curve parameters");
        }
        return Arrays.copyOfRange(encoded, X509_PREFIX.length, encoded.length);
    }

    private static byte[] privateBytes(byte[] encoded) throws GeneralSecurityException {
        if (encoded == null || encoded.length != PKCS8_PREFIX.length + 32
            || !Arrays.equals(Arrays.copyOf(encoded, PKCS8_PREFIX.length), PKCS8_PREFIX)) {
            throw new InvalidKeyException("Not an X25519 private key");
        }
        return Arrays.copyOfRange(encoded, PKCS8_PREFIX.length, encoded.length);
    }

    private static BigInteger littleEndian(byte[] b) {
        byte[] be = new byte[b.length];
        for (int i = 0; i < b.length; i++) be[i] = b[b.length - 1 - i];
        return new BigInteger(1, be);
    }

    private static byte[] toLittleEndian32(BigInteger v) {
        byte[] be = v.toByteArray(); // 앞에 부호용 0 이 붙을 수 있다
        byte[] out = new byte[32];
        for (int i = 0; i < 32 && i < be.length; i++) out[i] = be[be.length - 1 - i];
        return out;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** X25519 공개 키. getEncoded() 는 자바의 XDH 공개 키와 같은 X.509 바이트 */
    public static final class XPublicKey implements PublicKey {
        private static final long serialVersionUID = 1L;
        private final byte[] u;

        XPublicKey(byte[] u) {
            this.u = u.clone();
        }

        /** u 좌표 32바이트 (작은 끝 순서) */
        public byte[] u() {
            return u.clone();
        }

        @Override
        public String getAlgorithm() {
            return ALGORITHM;
        }

        @Override
        public String getFormat() {
            return "X.509";
        }

        @Override
        public byte[] getEncoded() {
            return concat(X509_PREFIX, u);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof XPublicKey && Arrays.equals(u, ((XPublicKey) o).u);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(u);
        }
    }

    /** X25519 개인 키. getEncoded() 는 PKCS#8 */
    public static final class XPrivateKey implements PrivateKey {
        private static final long serialVersionUID = 1L;
        private final byte[] k;

        XPrivateKey(byte[] k) {
            this.k = k.clone();
        }

        @Override
        public String getAlgorithm() {
            return ALGORITHM;
        }

        @Override
        public String getFormat() {
            return "PKCS#8";
        }

        @Override
        public byte[] getEncoded() {
            return concat(PKCS8_PREFIX, k);
        }
    }
}
