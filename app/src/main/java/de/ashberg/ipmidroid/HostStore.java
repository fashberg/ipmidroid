package de.ashberg.ipmidroid;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

// Hostliste in SharedPreferences; Passwörter AES-GCM-verschlüsselt mit einem Schlüssel aus dem Android Keystore.
// Nicht gespeicherte Passwörter leben nur in SESSION_PW, solange der Prozess läuft.
public class HostStore {
    private static final String PREFS = "hosts", KEY = "list", KS_ALIAS = "ipmidroid-pw";
    private static final Map<String, String> SESSION_PW = new HashMap<>();
    private static List<Host> cache;

    public static synchronized List<Host> all(Context c) {
        if (cache != null) return cache;
        cache = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Host h = Host.fromJson(o);
                String enc = o.optString("pw", "");
                if (!enc.isEmpty()) h.password = decrypt(enc);
                else if (SESSION_PW.containsKey(h.id)) h.password = SESSION_PW.get(h.id);
                cache.add(h);
            }
        } catch (Exception e) {
            // kaputte Daten: leere Liste
        }
        return cache;
    }

    public static synchronized Host get(Context c, String id) {
        for (Host h : all(c)) if (h.id.equals(id)) return h;
        return null;
    }

    public static synchronized void put(Context c, Host h) {
        List<Host> l = all(c);
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(h.id)) { l.set(i, h); save(c); return; }
        l.add(h);
        save(c);
    }

    public static synchronized void remove(Context c, String id) {
        all(c).removeIf(h -> h.id.equals(id));
        SESSION_PW.remove(id);
        save(c);
    }

    public static synchronized void save(Context c) {
        JSONArray a = new JSONArray();
        try {
            for (Host h : all(c)) {
                String enc = null;
                if (h.savePassword && !h.password.isEmpty()) enc = encrypt(h.password);
                else SESSION_PW.put(h.id, h.password);
                a.put(h.toJson(enc));
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        prefs(c).edit().putString(KEY, a.toString()).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- Keystore
    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KS_ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(KS_ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KS_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return g.generateKey();
    }

    private static String encrypt(String s) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = c.getIV(), ct = c.doFinal(s.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
    }

    private static String decrypt(String s) {
        try {
            String[] p = s.split(":", 2);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return ""; // z. B. nach Wiederherstellung auf anderem Gerät: Schlüssel fehlt
        }
    }
}
