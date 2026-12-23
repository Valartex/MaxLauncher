package ru.maxlauncher;

import android.content.SharedPreferences;
import android.util.Base64;
import java.security.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class PinStore {
    private final SharedPreferences prefs;

    PinStore(SharedPreferences prefs) { this.prefs = prefs; }

    boolean exists() { return prefs.contains("pinHash"); }

    long delay() {
        return Math.max(0, Math.min(30000, prefs.getLong("locked", 0) - System.currentTimeMillis()));
    }

    private static byte[] derive(String code, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec key = new PBEKeySpec(code.toCharArray(), salt, 100000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded();
        } finally {
            key.clearPassword();
        }
    }

    boolean save(String code) throws GeneralSecurityException {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] hash = derive(code, salt);
        return prefs.edit().putString("pinSalt", Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString("pinHash", Base64.encodeToString(hash, Base64.NO_WRAP))
                .remove("failures").remove("locked").commit();
    }

    boolean check(String code) throws GeneralSecurityException {
        if (delay() > 0) return false;
        byte[] salt = Base64.decode(prefs.getString("pinSalt", ""), Base64.NO_WRAP);
        byte[] hash = Base64.decode(prefs.getString("pinHash", ""), Base64.NO_WRAP);
        boolean ok = MessageDigest.isEqual(hash, derive(code, salt));
        int failures = ok ? 0 : prefs.getInt("failures", 0) + 1;
        prefs.edit().putInt("failures", failures % 5)
                .putLong("locked", failures >= 5 ? System.currentTimeMillis()+30000 : 0).apply();
        return ok;
    }
}
