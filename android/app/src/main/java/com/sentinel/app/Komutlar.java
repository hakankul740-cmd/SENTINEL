package com.sentinel.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.provider.AlarmClock;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Türkçe telefon komutları. Komut değilse null döner. */
final class Komutlar {
    static final String KAMERA = "kamera";
    private static final Locale TR = new Locale("tr", "TR");
    private final Context c;

    Komutlar(Context c) {
        this.c = c;
    }

    static String sade(String s) {
        return s.toLowerCase(TR).replaceAll("[.,!?'’]", "").trim()
                .replaceFirst("^(hey )?sentinel\\s*", "");
    }

    String calistir(String soz) {
        String s = sade(soz);
        try {
            if (s.matches(".*\\bfener(i|ini)?\\b.*\\b(aç|yak|kapat|söndür)")) {
                return fener(!s.matches(".*(kapat|söndür)"));
            }
            if (s.matches("(tara|bunu tara|bu ne)") || s.matches(".*\\bkamera(yla|dan| ile)\\b.*(tara|bak|oku|ne).*")) {
                return KAMERA;
            }
            Matcher alarm = Pattern.compile("(\\d{1,2})(?:[: ](\\d{2}))?").matcher(s);
            if (s.contains("alarm") && s.contains("kur") && alarm.find()) {
                int saat = Integer.parseInt(alarm.group(1));
                int dakika = alarm.group(2) == null ? 0 : Integer.parseInt(alarm.group(2));
                if (saat > 23 || dakika > 59) return "Bu saati anlayamadım.";
                ac(new Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, saat)
                        .putExtra(AlarmClock.EXTRA_MINUTES, dakika));
                return "-";
            }
            if (s.matches("[+0-9 ]{7,} (numarasını )?ara")) {
                ac(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + s.replaceAll("[^+0-9]", ""))));
                return "-";
            }
            if (s.matches("(ana ekrana (dön|git)|uygulamayı kapat)")) {
                ac(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
                return "-";
            }
            Matcher m = Pattern.compile("(.+?)( uygulamasını| uygulamayı)? (aç|kapat)").matcher(s);
            if (m.matches()) return uygulama(m.group(1), m.group(3).equals("aç"));
        } catch (Exception e) {
            return "Bunu yapamadım.";
        }
        return null;
    }

    private void ac(Intent i) {
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private String fener(boolean yak) throws Exception {
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        for (String id : cm.getCameraIdList()) {
            if (Boolean.TRUE.equals(cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                cm.setTorchMode(id, yak);
                return yak ? "Fener açıldı." : "Fener kapatıldı.";
            }
        }
        return "Bu telefonda fener bulamadım.";
    }

    private String uygulama(String istenen, boolean acilsin) {
        String hedef = istenen.replace(" ", "");
        PackageManager pm = c.getPackageManager();
        Intent ana = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        String paket = null, ad = null;
        int puan = 0;
        for (ResolveInfo r : pm.queryIntentActivities(ana, 0)) {
            String etiket = r.loadLabel(pm).toString();
            String e = etiket.toLowerCase(TR).replace(" ", "");
            int p = 0;
            if (e.equals(hedef)) p = 1000;
            else if (e.length() >= 2 && hedef.startsWith(e) && hedef.length() - e.length() <= 3) p = 500 + e.length();
            else if (hedef.length() >= 4 && e.startsWith(hedef)) p = hedef.length();
            if (p > puan) {
                puan = p;
                ad = etiket;
                paket = r.activityInfo.packageName;
            }
        }
        if (paket == null) return null;
        if (!acilsin) return "Android başka uygulamaları kapatmama izin vermiyor. Son uygulamalar ekranından kapatabilirsiniz.";
        ac(pm.getLaunchIntentForPackage(paket));
        return "-";
    }
}
