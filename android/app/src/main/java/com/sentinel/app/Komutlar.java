package com.sentinel.app;

import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.KeyEvent;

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
            String ek = telefon(s);
            if (ek != null) return ek;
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

    /** Ses, parlaklık, zamanlayıcı, müzik, pil ve ayar ekranları. */
    private String telefon(String s) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        Matcher sayi = Pattern.compile("\\d{1,3}").matcher(s);
        Integer n = sayi.find() ? Integer.parseInt(sayi.group()) : null;

        // Zamanlayıcı: "5 dakikalık zamanlayıcı kur"
        if (s.matches(".*(zamanlayıcı|geri sayım|sayaç).*") && s.matches(".*(kur|başlat).*")) {
            int sure = 0;
            Matcher z = Pattern.compile("(\\d{1,3}) ?(saat|dakika|saniye)").matcher(s);
            while (z.find()) {
                int carpan = z.group(2).equals("saat") ? 3600 : z.group(2).equals("dakika") ? 60 : 1;
                sure += Integer.parseInt(z.group(1)) * carpan;
            }
            if (sure < 1 || sure > 86400) return "Kaç dakikalık olsun? Örneğin: 5 dakikalık zamanlayıcı kur.";
            ac(new Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, sure)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true));
            return "Zamanlayıcı kuruldu.";
        }

        // Ses seviyesi: "sesi aç", "sesi kıs", "sesi yüzde 50 yap", "sesi kapat"
        if (s.matches("(medya |müzik )?(sesi|sesini|ses seviyesini) .*")) {
            int akis = AudioManager.STREAM_MUSIC;
            int enCok = am.getStreamMaxVolume(akis);
            if (n != null && n <= 100) am.setStreamVolume(akis, Math.round(enCok * n / 100f), AudioManager.FLAG_SHOW_UI);
            else if (s.matches(".*(kapat|sustur)")) am.setStreamVolume(akis, 0, AudioManager.FLAG_SHOW_UI);
            else if (s.matches(".*(sonuna kadar|fulle|en yükseğe).*")) am.setStreamVolume(akis, enCok, AudioManager.FLAG_SHOW_UI);
            else if (s.matches(".*(kıs|azalt|düşür)")) kaydir(am, akis, -2);
            else if (s.matches(".*(aç|artır|yükselt)")) kaydir(am, akis, 2);
            else return null;
            return "-";
        }

        // Parlaklık: ilk seferde Android'den izin gerekir
        if (s.matches("(ekran )?(parlaklığı|parlaklığını) .*")) {
            if (!Settings.System.canWrite(c)) {
                ac(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + c.getPackageName())));
                return "Parlaklık için açılan ekranda izin verin, sonra tekrar söyleyin.";
            }
            int simdi = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
            int yeni;
            if (n != null && n <= 100) yeni = Math.round(255 * n / 100f);
            else if (s.matches(".*(kıs|azalt|düşür)")) yeni = simdi - 50;
            else if (s.matches(".*(aç|artır|yükselt)")) yeni = simdi + 50;
            else return null;
            Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS,
                    Math.max(5, Math.min(255, yeni)));
            return "Parlaklık ayarlandı.";
        }

        // Müzik
        if (s.matches("(müziği|şarkıyı|videoyu) (durdur|duraklat|kapat)")) return medya(am, KeyEvent.KEYCODE_MEDIA_PAUSE);
        if (s.matches("((müziğe|şarkıya) devam( et)?|(müziği|şarkıyı) (başlat|devam ettir))")) return medya(am, KeyEvent.KEYCODE_MEDIA_PLAY);
        if (s.matches("sonraki (şarkı|parça)(ya geç)?")) return medya(am, KeyEvent.KEYCODE_MEDIA_NEXT);
        if (s.matches("önceki (şarkı|parça)(ya geç)?")) return medya(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        Matcher cal = Pattern.compile("((.+) )?(çal|müzik aç)").matcher(s);
        if (cal.matches()) {
            String arama = cal.group(2) == null ? "" : cal.group(2).replaceFirst(" ?(şarkısını|şarkısı|müziği|müzik)$", "");
            ac(new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                    .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                    .putExtra(SearchManager.QUERY, arama));
            return "-";
        }

        // Pil
        if (s.matches(".*(pil|şarj).*(kaç|durumu|ne kadar|yüzde).*")) {
            BatteryManager b = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
            return "Pil yüzde " + b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + ".";
        }

        // Android uygulamaların bunları doğrudan açıp kapatmasına izin vermez, ayar ekranı açılır
        Matcher ayar = Pattern.compile("(wifi|wi-fi|bluetooth|mobil veri|uçak modu|konum)(yi|u|nu)? (aç|kapat|ayarları|ayarlarını aç)").matcher(s);
        if (ayar.matches()) {
            String ad = ayar.group(1);
            String ekran = ad.startsWith("wi") ? Settings.ACTION_WIFI_SETTINGS
                    : ad.equals("bluetooth") ? Settings.ACTION_BLUETOOTH_SETTINGS
                    : ad.equals("mobil veri") ? Settings.ACTION_DATA_ROAMING_SETTINGS
                    : ad.equals("uçak modu") ? Settings.ACTION_AIRPLANE_MODE_SETTINGS
                    : Settings.ACTION_LOCATION_SOURCE_SETTINGS;
            ac(new Intent(ekran));
            return "Ayar ekranını açtım, oradan değiştirebilirsiniz.";
        }
        return null;
    }

    private void kaydir(AudioManager am, int akis, int adim) {
        int yeni = am.getStreamVolume(akis) + adim;
        am.setStreamVolume(akis, Math.max(0, Math.min(am.getStreamMaxVolume(akis), yeni)), AudioManager.FLAG_SHOW_UI);
    }

    private String medya(AudioManager am, int tus) {
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, tus));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, tus));
        return "-";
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
