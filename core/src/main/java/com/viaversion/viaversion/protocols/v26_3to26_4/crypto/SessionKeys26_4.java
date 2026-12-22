/*
 * This file is part of ViaVersion - https://github.com/ViaVersion/ViaVersion
 * Copyright (C) 2016-2026 ViaVersion and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.viaversion.viaversion.protocols.v26_3to26_4.crypto;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Random;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import kr.jamsuham.compat.X25519;

/**
 * Session keys of the 26.4+ login key exchange (X25519 protocol, HKDF-SHA256 keys, AES/CFB8 ciphers).
 * <p>
 * 잠수크래프트: ViaVersion 5.13.2 의 SessionKeys26_4 를 대신한다 (tools/ViaPatcher.java 의 REPLACED).
 * 원본은 자바의 XDH(KeyPairGenerator·KeyAgreement·KeyFactory "XDH", NamedParameterSpec, XECPublicKey)와
 * ByteArrayOutputStream.writeBytes 를 쓰는데 모두 안드로이드 13 부터라, X25519 계산만 {@link X25519} 로 바꿨다.
 * 공개 멤버와 키·암호를 만드는 방법은 원본과 같다 (harness kex26 이 원본 방식을 자바의 XDH 로 따라 한 값과 견준다).
 */
public final class SessionKeys26_4 {

    public static final String DEFAULT_SERVER_NAME = "server";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final byte[] HKDF_SALT = ByteBuffer.allocate(Long.BYTES * 3)
        .putLong(3195254534265565831L).putLong(8302438179253405948L).putLong(6794457759077931664L).array();
    private static final byte SEPARATOR = '+';
    private static final char[] BASE_32_HEX = "0123456789ABCDEFGHIJKLMNOPQRSTUV".toCharArray();

    private final SecretKey serverToClientKey;
    private final SecretKey clientToServerKey;
    private final byte[] integrityDigest;
    private final String authenticationDigest;
    private final IvParameterSpec serverToClientIv;
    private final IvParameterSpec clientToServerIv;

    private SessionKeys26_4(
        final SecretKey serverToClientKey, final SecretKey clientToServerKey,
        final byte[] integrityDigest, final String authenticationDigest
    ) {
        this.serverToClientKey = serverToClientKey;
        this.clientToServerKey = clientToServerKey;
        this.integrityDigest = integrityDigest;
        this.authenticationDigest = authenticationDigest;

        final Random ivRandom = new Random(Arrays.hashCode(integrityDigest));
        final byte[] serverToClientIv = new byte[16];
        final byte[] clientToServerIv = new byte[16];
        ivRandom.nextBytes(serverToClientIv);
        ivRandom.nextBytes(clientToServerIv);
        this.serverToClientIv = new IvParameterSpec(serverToClientIv);
        this.clientToServerIv = new IvParameterSpec(clientToServerIv);
    }

    public static KeyPair createKeyPair() {
        return X25519.generateKeyPair(RANDOM);
    }

    public static long createSalt() {
        return RANDOM.nextLong();
    }

    /**
     * Decodes an X.509 encoded X25519 public key as sent in the key packets.
     *
     * @param encoded encoded key
     * @return public key
     * @throws GeneralSecurityException if the key is malformed or not an X25519 key
     */
    public static PublicKey decodePublicKey(final byte[] encoded) throws GeneralSecurityException {
        return X25519.decodePublicKey(encoded);
    }

    /**
     * Derives the session keys from the own key pair and the peer's public key.
     *
     * @param ownServerSide   whether the own side is the server
     * @param ownKeyPair      own key pair
     * @param ownName         own name, the player name for clients, the server id for servers
     * @param peerKey         peer public key
     * @param peerName        peer name
     * @param protocolVersion protocol version of the connection, including the snapshot bit
     * @param salt            salt sent by the server
     * @param authenticate    whether the server requested authentication
     * @return session keys
     */
    public static SessionKeys26_4 create(
        final boolean ownServerSide, final KeyPair ownKeyPair, final String ownName,
        final PublicKey peerKey, final String peerName,
        final int protocolVersion, final long salt, final boolean authenticate
    ) throws GeneralSecurityException {
        final PublicKey serverKey = ownServerSide ? ownKeyPair.getPublic() : peerKey;
        final PublicKey clientKey = ownServerSide ? peerKey : ownKeyPair.getPublic();
        final String serverName = ownServerSide ? ownName : peerName;
        final String clientName = ownServerSide ? peerName : ownName;
        final String authParams = "a=" + serverName + ";b=" + clientName;
        final String connectionParams = authParams + ";protocol=" + protocolVersion;

        final byte[] sharedSecret = X25519.agree(ownKeyPair.getPrivate(), peerKey);

        final byte[] pseudoRandomKey = hmac(concat(ByteBuffer.allocate(Long.BYTES).putLong(salt).array(), HKDF_SALT), sharedSecret);
        final SecretKey serverToClientKey = new SecretKeySpec(expand(pseudoRandomKey, "a_to_b;" + connectionParams, 16), "AES");
        final SecretKey clientToServerKey = new SecretKeySpec(expand(pseudoRandomKey, "b_to_a;" + connectionParams, 16), "AES");
        final byte[] authenticationKey = expand(pseudoRandomKey, "authenticate;" + authParams, 32);
        final byte[] integrityKey = expand(pseudoRandomKey, "verify;" + authParams, 32);

        final ByteArrayOutputStream integrityData = new ByteArrayOutputStream();
        writeAll(integrityData, ByteBuffer.allocate(Integer.BYTES).putInt(protocolVersion).array());
        integrityData.write(SEPARATOR);
        writeAll(integrityData, ByteBuffer.allocate(Long.BYTES).putLong(salt).array());
        integrityData.write(SEPARATOR);
        integrityData.write(authenticate ? 1 : 2);
        integrityData.write(SEPARATOR);
        writePeer(integrityData, serverName, serverKey);
        integrityData.write(SEPARATOR);
        writePeer(integrityData, clientName, clientKey);
        final byte[] integrityDigest = hmac(integrityKey, integrityData.toByteArray());

        final byte[] authenticationDigest = hmac(authenticationKey, concat(serverKey.getEncoded(), new byte[]{SEPARATOR}, clientKey.getEncoded()));
        return new SessionKeys26_4(serverToClientKey, clientToServerKey, integrityDigest, base32Hex(Arrays.copyOf(authenticationDigest, 25)));
    }

    public byte[] integrityDigest() {
        return integrityDigest.clone();
    }

    public String authenticationDigest() {
        return authenticationDigest;
    }

    public Cipher clientboundCipher(final int opMode) throws GeneralSecurityException {
        return cipher(opMode, serverToClientKey, serverToClientIv);
    }

    public Cipher serverboundCipher(final int opMode) throws GeneralSecurityException {
        return cipher(opMode, clientToServerKey, clientToServerIv);
    }

    private static Cipher cipher(final int opMode, final SecretKey key, final IvParameterSpec iv) throws GeneralSecurityException {
        final Cipher cipher = Cipher.getInstance("AES/CFB8/NoPadding");
        cipher.init(opMode, key, iv);
        return cipher;
    }

    private static void writePeer(final ByteArrayOutputStream output, final String name, final PublicKey key) {
        writeAll(output, name.getBytes(StandardCharsets.UTF_8));
        output.write(SEPARATOR);
        writeAll(output, key.getEncoded());
    }

    /** ByteArrayOutputStream.writeBytes(byte[]) 와 같다 (그 메서드는 안드로이드 13 부터) */
    private static void writeAll(final ByteArrayOutputStream output, final byte[] bytes) {
        output.write(bytes, 0, bytes.length);
    }

    private static byte[] expand(final byte[] pseudoRandomKey, final String info, final int length) throws GeneralSecurityException {
        return Arrays.copyOf(hmac(pseudoRandomKey, concat(info.getBytes(StandardCharsets.UTF_8), new byte[]{1})), length);
    }

    private static byte[] hmac(final byte[] key, final byte[] data) throws GeneralSecurityException {
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] concat(final byte[]... arrays) {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (final byte[] array : arrays) {
            writeAll(output, array);
        }
        return output.toByteArray();
    }

    private static String base32Hex(final byte[] data) {
        final StringBuilder builder = new StringBuilder(data.length * 8 / 5);
        for (int i = 0; i < data.length; i += 5) {
            long buffer = 0;
            for (int j = 0; j < 5; j++) {
                buffer = (buffer << 8) | (data[i + j] & 0xFF);
            }
            for (int shift = 35; shift >= 0; shift -= 5) {
                builder.append(BASE_32_HEX[(int) (buffer >> shift) & 0x1F]);
            }
        }
        return builder.toString();
    }
}
