package app.nexiquar.carte;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Formato vault condiviso con la versione web:
 * {app:"NexiCarte",v:1,kdf:"PBKDF2-SHA256",iter:600000,salt:b64,iv:b64,ct:b64}
 * Chiave: PBKDF2WithHmacSHA256(password, salt, 600000, 256 bit), AES-256-GCM.
 * Nessuna dipendenza Android: testabile su JVM.
 */
public final class Vault {
    public static final int ITERATIONS = 600000;
    private static final SecureRandom RNG = new SecureRandom();

    private Vault() {}

    public static byte[] deriveKey(char[] password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    /** Cifra il plaintext JSON e restituisce il JSON del vault. */
    public static String encrypt(char[] password, String plaintextJson) throws Exception {
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        RNG.nextBytes(salt);
        RNG.nextBytes(iv);
        byte[] key = deriveKey(password, salt, ITERATIONS);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
        byte[] ct = cipher.doFinal(plaintextJson.getBytes(StandardCharsets.UTF_8));
        Base64.Encoder b64 = Base64.getEncoder();
        return "{\"app\":\"NexiCarte\",\"v\":1,\"kdf\":\"PBKDF2-SHA256\",\"iter\":" + ITERATIONS
                + ",\"salt\":\"" + b64.encodeToString(salt)
                + "\",\"iv\":\"" + b64.encodeToString(iv)
                + "\",\"ct\":\"" + b64.encodeToString(ct) + "\"}";
    }

    /** Decifra il JSON del vault; lancia eccezione se password errata o file corrotto. */
    public static String decrypt(char[] password, String vaultJson) throws Exception {
        String app = jsonString(vaultJson, "app");
        if (!"NexiCarte".equals(app)) throw new IllegalArgumentException("Non è un vault NexiCarte");
        int iter = jsonInt(vaultJson, "iter");
        if (iter < 100000 || iter > 5000000) throw new IllegalArgumentException("Iterazioni non valide");
        Base64.Decoder b64 = Base64.getDecoder();
        byte[] salt = b64.decode(jsonString(vaultJson, "salt"));
        byte[] iv = b64.decode(jsonString(vaultJson, "iv"));
        byte[] ct = b64.decode(jsonString(vaultJson, "ct"));
        byte[] key = deriveKey(password, salt, iter);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
    }

    public static boolean looksLikeVault(String json) {
        return json != null && json.contains("\"NexiCarte\"")
                && json.contains("\"salt\"") && json.contains("\"iv\"") && json.contains("\"ct\"");
    }

    // Estrazione minimale dei campi del vault (valori base64/numerici, niente escape).
    static String jsonString(String json, String field) {
        String needle = "\"" + field + "\"";
        int i = json.indexOf(needle);
        if (i < 0) throw new IllegalArgumentException("Campo mancante: " + field);
        int colon = json.indexOf(':', i + needle.length());
        int start = json.indexOf('"', colon + 1);
        int end = json.indexOf('"', start + 1);
        if (colon < 0 || start < 0 || end < 0) throw new IllegalArgumentException("Vault non valido");
        return json.substring(start + 1, end);
    }

    static int jsonInt(String json, String field) {
        String needle = "\"" + field + "\"";
        int i = json.indexOf(needle);
        if (i < 0) throw new IllegalArgumentException("Campo mancante: " + field);
        int colon = json.indexOf(':', i + needle.length());
        int s = colon + 1;
        while (s < json.length() && Character.isWhitespace(json.charAt(s))) s++;
        int e = s;
        while (e < json.length() && Character.isDigit(json.charAt(e))) e++;
        return Integer.parseInt(json.substring(s, e));
    }
}
