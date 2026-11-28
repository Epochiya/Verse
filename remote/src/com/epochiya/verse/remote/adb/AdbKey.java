package com.epochiya.verse.remote.adb;

import java.io.File;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.Base64;

import javax.crypto.Cipher;

/** The RSA key this phone uses to identify itself to TVs, in the formats adbd expects. */
public final class AdbKey {
    private static final int BITS = 2048;
    // ASN.1 DigestInfo prefix for SHA-1: adbd treats the 20-byte token as an already-hashed digest.
    private static final byte[] SHA1_PREFIX = {
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};

    private final PrivateKey privateKey;
    private final BigInteger modulus;
    private final BigInteger exponent;

    private AdbKey(RSAPrivateCrtKey key) {
        privateKey = key;
        modulus = key.getModulus();
        exponent = key.getPublicExponent();
    }

    /** Loads the key from the app's private folder, creating it on first use. */
    public static AdbKey loadOrCreate(File dir) throws IOException {
        File file = new File(dir, "adbkey.pk8");
        try {
            if (file.exists()) return fromPkcs8(Files.readAllBytes(file.toPath()));
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(new RSAKeyGenParameterSpec(BITS, RSAKeyGenParameterSpec.F4));
            KeyPair pair = gen.generateKeyPair();
            byte[] encoded = pair.getPrivate().getEncoded();
            Files.write(file.toPath(), encoded);
            return fromPkcs8(encoded);
        } catch (GeneralSecurityException e) {
            throw new IOException("Can't create the pairing key", e);
        }
    }

    public static AdbKey fromPkcs8(byte[] der) throws GeneralSecurityException {
        return new AdbKey((RSAPrivateCrtKey) KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der)));
    }

    byte[] sign(byte[] token) throws IOException {
        try {
            Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            c.init(Cipher.ENCRYPT_MODE, privateKey);
            c.update(SHA1_PREFIX);
            return c.doFinal(token);
        } catch (GeneralSecurityException e) {
            throw new IOException("Can't sign the TV's challenge", e);
        }
    }

    /** adbd's own public key layout (mincrypt RSAPublicKey), base64'd, plus a name the TV shows. */
    byte[] publicKeyPayload(String name) {
        int words = BITS / 32;
        ByteBuffer b = ByteBuffer.allocate(4 + 4 + BITS / 8 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(words);
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        b.putInt(modulus.mod(r32).modInverse(r32).negate().mod(r32).intValue());
        putLittleEndian(b, modulus, BITS / 8);
        putLittleEndian(b, BigInteger.ONE.shiftLeft(BITS * 2).mod(modulus), BITS / 8);
        b.putInt(exponent.intValue());
        String text = Base64.getEncoder().encodeToString(b.array()) + " " + name + "\0";
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static void putLittleEndian(ByteBuffer b, BigInteger value, int length) {
        byte[] big = value.toByteArray();
        for (int i = 0; i < length; i++) {
            int src = big.length - 1 - i;
            b.put(src >= 0 ? big[src] : 0);
        }
    }
}
