package com.sentinel.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** API anahtarlarını Android Keystore'daki bir anahtarla şifreleyip saklar. */
final class Kasa {
    private static final String TAKMA_AD = "sentinel_kasa";

    private Kasa() {
    }

    private static SharedPreferences ayar(Context c) {
        return c.getSharedPreferences(DinlemeServisi.AYAR, Context.MODE_PRIVATE);
    }

    private static SecretKey anahtar() throws Exception {
        KeyStore k = KeyStore.getInstance("AndroidKeyStore");
        k.load(null);
        if (!k.containsAlias(TAKMA_AD)) {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(TAKMA_AD,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build());
            g.generateKey();
        }
        return (SecretKey) k.getKey(TAKMA_AD, null);
    }

    static void sakla(Context c, String ad, String deger) {
        try {
            Cipher s = Cipher.getInstance("AES/GCM/NoPadding");
            s.init(Cipher.ENCRYPT_MODE, anahtar());
            String sifreli = Base64.encodeToString(s.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(s.doFinal(deger.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
            ayar(c).edit().putString("kasa_" + ad, sifreli).remove(ad).apply();
        } catch (Exception e) {
            throw new IllegalStateException("Anahtar şifrelenemedi", e);
        }
    }

    static String al(Context c, String ad) {
        String eski = ayar(c).getString(ad, ""); // eski sürümden kalan düz kayıt
        if (!eski.isEmpty()) {
            sakla(c, ad, eski);
            return eski;
        }
        try {
            String[] p = ayar(c).getString("kasa_" + ad, "").split(":");
            if (p.length != 2) return "";
            Cipher s = Cipher.getInstance("AES/GCM/NoPadding");
            s.init(Cipher.DECRYPT_MODE, anahtar(), new GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)));
            return new String(s.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
