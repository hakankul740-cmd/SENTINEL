package com.sentinel.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * Yerel VPN ile seçilen uygulamaların internetini keser. Yalnızca engellenen uygulamaların
 * trafiği tünele girer ve orada bırakılır; hiçbir sunucuya gönderilmez.
 */
public class GuvenlikDuvari extends VpnService {
    static final String DUR = "com.sentinel.app.DUVAR_DUR";
    static volatile boolean calisiyor;
    private ParcelFileDescriptor tunel;

    private static SharedPreferences ayar(Context c) {
        return c.getSharedPreferences(DinlemeServisi.AYAR, Context.MODE_PRIVATE);
    }

    static Set<String> engelliler(Context c) {
        return new HashSet<>(ayar(c).getStringSet("engelli", new HashSet<>()));
    }

    static void engelle(Context c, String paket, boolean engel) {
        Set<String> s = engelliler(c);
        if (engel) s.add(paket);
        else s.remove(paket);
        ayar(c).edit().putStringSet("engelli", s).apply();
    }

    /** VPN izni verilmiş olmalı. Engellenen uygulama yoksa duvar kapanır. */
    static void yenile(Context c) {
        boolean bos = engelliler(c).isEmpty();
        ayar(c).edit().putBoolean("duvar", !bos).apply();
        if (bos && !calisiyor) return;
        Intent i = new Intent(c, GuvenlikDuvari.class);
        if (bos) i.setAction(DUR);
        c.startService(i);
    }

    static void kapat(Context c) {
        ayar(c).edit().putBoolean("duvar", false).apply();
        if (calisiyor) c.startService(new Intent(c, GuvenlikDuvari.class).setAction(DUR));
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && DUR.equals(i.getAction())) {
            tuneliKapat();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!ayar(this).getBoolean("duvar", false)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Builder b = new Builder().setSession("Sentinel Güvenlik Duvarı")
                .addAddress("10.111.222.1", 32).addRoute("0.0.0.0", 0)
                .addAddress("fd00:1:fd00:1:fd00:1:fd00:1", 128).addRoute("::", 0);
        int sayi = 0;
        for (String paket : engelliler(this)) {
            if (paket.equals(getPackageName())) continue;
            try {
                b.addAllowedApplication(paket);
                sayi++;
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        // Liste boşken tünel kurulursa bütün telefonun interneti kesilir
        if (sayi == 0) {
            tuneliKapat();
            stopSelf();
            return START_NOT_STICKY;
        }
        ParcelFileDescriptor yeni = b.establish();
        tuneliKapat();
        tunel = yeni;
        calisiyor = yeni != null;
        return START_STICKY;
    }

    private void tuneliKapat() {
        calisiyor = false;
        if (tunel == null) return;
        try {
            tunel.close();
        } catch (IOException ignored) {
        }
        tunel = null;
    }

    @Override
    public void onRevoke() {
        ayar(this).edit().putBoolean("duvar", false).apply();
        tuneliKapat();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        tuneliKapat();
        super.onDestroy();
    }
}
