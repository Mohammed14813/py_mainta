package com.mikrolink.app.net;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

/** Stores connection settings. Password is kept only when "remember me" is on, encrypted at rest. */
public final class SessionManager {
    private final SharedPreferences prefs;

    public SessionManager(Context context) {
        SharedPreferences p;
        try {
            MasterKey key = new MasterKey.Builder(context.getApplicationContext())
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build();
            p = EncryptedSharedPreferences.create(context.getApplicationContext(), "mikrolink_session", key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
        } catch (Exception e) {
            // Keystore problem: never fall back to plain-text storage; just don't persist.
            p = null;
        }
        prefs = p;
    }

    public static final class Params {
        public String host = "";
        public int port = 8728;
        public String username = "";
        public String password = "";
        public boolean tls;
        public boolean trustAll;
        public boolean remember;
    }

    /** Called only after a real, successful authentication. */
    public void save(Params p) {
        if (prefs == null) return;
        SharedPreferences.Editor e = prefs.edit()
                .putString("host", p.host).putInt("port", p.port).putString("username", p.username)
                .putBoolean("tls", p.tls).putBoolean("trust_all", p.trustAll)
                .putBoolean("remember", p.remember);
        if (p.remember) e.putString("password", p.password); else e.remove("password");
        e.apply();
    }

    public Params load() {
        Params p = new Params();
        if (prefs == null) return p;
        p.host = prefs.getString("host", "");
        p.port = prefs.getInt("port", 8728);
        p.username = prefs.getString("username", "");
        p.password = prefs.getString("password", "");
        p.tls = prefs.getBoolean("tls", false);
        p.trustAll = prefs.getBoolean("trust_all", false);
        p.remember = prefs.getBoolean("remember", false);
        return p;
    }

    /** True when a full set of credentials was saved with "remember me". */
    public boolean hasSavedLogin() {
        Params p = load();
        return p.remember && !p.host.isEmpty() && !p.username.isEmpty() && !p.password.isEmpty();
    }

    public void clear() {
        if (prefs != null) prefs.edit().clear().apply();
    }
}
