package app.nexiquar.carte;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Coda locale delle spese rilevate dalle notifiche, in attesa di conferma.
 *  Il vault NexiCarte è bloccato quando arriva la notifica (niente password),
 *  quindi la coda è cifrata AES-256-GCM con chiave Android Keystore del
 *  dispositivo: in SharedPreferences va solo ciphertext, mai importi in chiaro.
 *  Allo sblocco l'utente conferma e la spesa entra nel vault cifrato;
 *  la coda viene poi svuotata. Nessun server. */
public final class PendingExpenses {
    private static final String PREFS = "nexicarte_expenses";
    private static final String ALIAS = "nexicarte_pending_expenses";
    private static final int MAX = 100;

    private PendingExpenses() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return prefs(c).getBoolean("enabled", false);
    }

    public static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean("enabled", on).apply();
        if (!on) clear(c);
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            return (SecretKey) ks.getKey(ALIAS, null);
        }
        KeyGenerator gen = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return gen.generateKey();
    }

    public static synchronized JSONArray load(Context c) {
        try {
            String ivB64 = prefs(c).getString("q_iv", "");
            String ctB64 = prefs(c).getString("q_ct", "");
            if (ivB64.isEmpty() || ctB64.isEmpty()) return new JSONArray();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, Base64.decode(ivB64, Base64.DEFAULT)));
            String plain = new String(cipher.doFinal(
                    Base64.decode(ctB64, Base64.DEFAULT)), StandardCharsets.UTF_8);
            JSONArray arr = new JSONArray(plain);
            return arr;
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static synchronized void store(Context c, JSONArray arr) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] ct = cipher.doFinal(arr.toString().getBytes(StandardCharsets.UTF_8));
        prefs(c).edit()
                .putString("q_iv", Base64.encodeToString(cipher.getIV(), Base64.DEFAULT))
                .putString("q_ct", Base64.encodeToString(ct, Base64.DEFAULT))
                .apply();
    }

    public static synchronized void clear(Context c) {
        prefs(c).edit().remove("q_iv").remove("q_ct").apply();
    }

    public static synchronized void removeAt(Context c, int index) {
        try {
            JSONArray arr = load(c);
            if (index >= 0 && index < arr.length()) {
                arr.remove(index);
                if (arr.length() == 0) clear(c); else store(c, arr);
            }
        } catch (Exception ignored) {}
    }

    static String fingerprint(String pkg, long postTime, long cents, String merchant) {
        try {
            // bucket 2 minuti: stessa notifica ripostata/aggiornata = un solo rilevamento
            String raw = pkg + "|" + (postTime / 120000L) + "|" + cents + "|"
                    + ExpenseParse.norm(merchant);
            byte[] h = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 12; i++) sb.append(String.format("%02x", h[i]));
            return sb.toString();
        } catch (Exception e) {
            return pkg + postTime + cents;
        }
    }

    /** Aggiunge se non duplicata. true se aggiunta. */
    public static synchronized boolean add(Context c, String pkg, long postTime,
                                           ExpenseParse.Result r) {
        if (!enabled(c) || r == null) return false;
        try {
            JSONArray arr = load(c);
            String fp = fingerprint(pkg, postTime, r.amountCents, r.merchant);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && fp.equals(o.optString("fp"))) return false;
            }
            JSONObject o = new JSONObject();
            o.put("fp", fp);
            o.put("amountCents", r.amountCents);
            o.put("merchant", r.merchant);
            o.put("category", r.category);
            o.put("last4", r.last4);
            o.put("source", r.source);
            o.put("confidence", r.confidence);
            o.put("ts", postTime > 0 ? postTime : System.currentTimeMillis());
            arr.put(o);
            while (arr.length() > MAX) arr.remove(0);
            store(c, arr);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
