package com.leoparbox.leoparlogin;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/** PBKDF2-HMAC-SHA256 + rastgele tuz. Biçim: pbkdf2$iterasyon$tuz$hash */
public final class PasswordHasher {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_ACCEPTED_ITERATIONS = 5_000_000;

    private final int iterations;

    public PasswordHasher(int iterations) {
        this.iterations = Math.max(10_000, iterations);
    }

    public String hash(String password) {
        try {
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            byte[] hash = derive(password.toCharArray(), salt, iterations);
            return "pbkdf2$" + iterations + "$"
                    + Base64.getEncoder().encodeToString(salt) + "$"
                    + Base64.getEncoder().encodeToString(hash);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Şifre özeti oluşturulamadı", e);
        }
    }

    public boolean verify(String password, String stored) {
        try {
            String[] p = stored.split("\\$");
            if (p.length != 4 || !p[0].equals("pbkdf2")) return false;
            int it = Integer.parseInt(p[1]);
            if (it < 1 || it > MAX_ACCEPTED_ITERATIONS) return false;
            byte[] salt = Base64.getDecoder().decode(p[2]);
            byte[] expected = Base64.getDecoder().decode(p[3]);
            byte[] actual = derive(password.toCharArray(), salt, it);
            return MessageDigest.isEqual(expected, actual); // sabit zamanlı karşılaştırma
        } catch (Exception e) {
            return false;
        }
    }

    /** Kayıtlı hash, şu anki ayardan daha zayıfsa true. */
    public boolean needsRehash(String stored) {
        try {
            String[] p = stored.split("\\$");
            return p.length == 4 && Integer.parseInt(p[1]) < iterations;
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] derive(char[] password, byte[] salt, int iterations) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }
}
