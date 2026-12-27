package com.sentinel.app;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.KeyEvent;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;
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

    // Onay bekleyen işlem (arama, mesaj, gönder, silme)
    private static String bekleyen;
    private static long bekleyenSuresi;

    static synchronized boolean onayBekliyor() {
        return bekleyen != null && System.currentTimeMillis() < bekleyenSuresi;
    }

    /** Yapay zekadan gelen komut onay yerine geçemez. */
    static boolean onaySozu(String soz) {
        return sade(soz).matches("(evet|onayla|onaylıyorum|tamam)( .*)?");
    }

    static String notlar(Context c) {
        return c.getSharedPreferences(DinlemeServisi.AYAR, Context.MODE_PRIVATE).getString("notlar", "");
    }

    String calistir(String soz) {
        synchronized (Komutlar.class) {
            String s = sade(soz);
            if (onayBekliyor()) {
                String is = bekleyen;
                bekleyen = null;
                if (s.matches("(evet|onayla|onaylıyorum|tamam)( (ara|gönder|sil|yap))?")) {
                    if (is.equals("notları sil")) {
                        ayar().edit().remove("notlar").apply();
                        return "Notların hepsini sildim.";
                    }
                    return yap(is);
                }
                if (s.matches("(hayır|iptal|iptal et|vazgeç|vazgeçtim|yok)")) return "İptal ettim.";
            }
            bekleyen = null;
            String ozel = kendi(soz, s);
            if (ozel != null) return ozel;
            String soru = onaySorusu(s);
            if (soru != null) {
                bekleyen = soz;
                bekleyenSuresi = System.currentTimeMillis() + 30000;
                return soru + " Evet ya da hayır deyin.";
            }
            return yap(soz);
        }
    }

    private android.content.SharedPreferences ayar() {
        return c.getSharedPreferences(DinlemeServisi.AYAR, Context.MODE_PRIVATE);
    }

    private String onaySorusu(String s) {
        if (s.equals("notları sil")) return "Bütün notlar silinsin mi?";
        if (s.matches("(googleda|google|internette) .+ ara")) return null;
        if (s.matches(".+ (ara|telefon et)") || s.matches(".+ (mesaj|sms) (yaz|gönder|at)\\b.*")) {
            return "\"" + s + "\", emin misiniz?";
        }
        if (s.matches("(gönder|sil|satın al|öde|onayla|paylaş|ara)\\S*( üzerine| butonuna| düğmesine| tuşuna)? (bas|tıkla|dokun)")) {
            return "\"" + s + "\", emin misiniz?";
        }
        return null;
    }

    /** Adı, hafızası ve günaydın özeti. */
    private String kendi(String soz, String s) {
        if (s.matches("(senin )?(adın|ismin) (ne|nedir)|sen kimsin|kimsin|adını söyle")) {
            return "Adım Sentinel. Bana Nöbetçi diye de seslenebilirsiniz.";
        }
        Matcher not = Pattern.compile("(?:(?:bunu )?(?:unutma|not al|aklında tut)[:,]? (.+))|(?:(.+?)[,]? (?:bunu )?(?:unutma|not al|aklında tut))").matcher(s);
        if (not.matches()) {
            String metin = not.group(1) != null ? not.group(1) : not.group(2);
            String tum = notlar(c) + "- " + metin + "\n";
            while (tum.length() > 2000 && tum.indexOf('\n') >= 0) tum = tum.substring(tum.indexOf('\n') + 1);
            ayar().edit().putString("notlar", tum).apply();
            return "Aklımda: " + metin;
        }
        if (s.matches("(notlarım|notları oku|neleri hatırlıyorsun|neyi hatırlıyorsun)")) {
            String tum = notlar(c);
            return tum.isEmpty() ? "Henüz bir not yok." : tum.replace("- ", "").replace("\n", ". ");
        }
        Matcher sehir = Pattern.compile("(?:benim )?şehrim (.+)").matcher(s);
        if (sehir.matches()) {
            ayar().edit().putString("sehir", sehir.group(1)).apply();
            return "Şehrinizi kaydettim: " + sehir.group(1);
        }
        if (s.matches("günaydın( sentinel| nöbetçi)?")) return gunaydin();
        if (s.matches("(sistem )?durum raporu( ver)?|rapor ver")) return durumRaporu();
        return null;
    }

    private String durumRaporu() {
        BatteryManager b = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
        ConnectivityManager ag = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkCapabilities n = ag.getNetworkCapabilities(ag.getActiveNetwork());
        boolean bagli = n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        return "Efendim, saat " + new SimpleDateFormat("HH:mm", TR).format(new Date())
                + ". Pil yüzde " + b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                + (b.isCharging() ? ", şarj oluyor" : "")
                + (bagli ? ". İnternet bağlantısı var." : ". İnternet bağlantısı yok.");
    }

    private String gunaydin() {
        String zaman = new SimpleDateFormat("HH:mm, d MMMM EEEE", TR).format(new Date());
        BatteryManager b = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
        String ozet = "Günaydın! Saat " + zaman + ". Pil yüzde "
                + b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + ".";
        String sehir = ayar().getString("sehir", "");
        if (sehir.isEmpty()) return ozet + " Hava durumu için şehrim ve şehrinizin adını söyleyin.";
        final String[] hava = {" Hava durumunu alamadım."};
        Thread t = new Thread(() -> {
            try {
                JSONObject yer = new JSONObject(indir("https://geocoding-api.open-meteo.com/v1/search?count=1&language=tr&name="
                        + Uri.encode(sehir))).getJSONArray("results").getJSONObject(0);
                JSONObject h = new JSONObject(indir("https://api.open-meteo.com/v1/forecast?latitude="
                        + yer.getDouble("latitude") + "&longitude=" + yer.getDouble("longitude")
                        + "&current=temperature_2m&daily=temperature_2m_max,precipitation_probability_max&timezone=auto"));
                JSONObject gun = h.getJSONObject("daily");
                hava[0] = " " + yer.getString("name") + " şu an "
                        + Math.round(h.getJSONObject("current").getDouble("temperature_2m")) + " derece, en yüksek "
                        + Math.round(gun.getJSONArray("temperature_2m_max").getDouble(0)) + ", yağış ihtimali yüzde "
                        + gun.getJSONArray("precipitation_probability_max").getInt(0) + ".";
            } catch (Exception ignored) {
            }
        });
        t.start();
        try {
            t.join(4000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ozet + hava[0];
    }

    private static String indir(String adres) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(adres).openConnection();
        h.setConnectTimeout(2000);
        h.setReadTimeout(2000);
        try (InputStream in = h.getInputStream()) {
            return new Scanner(in, "UTF-8").useDelimiter("\\A").next();
        } finally {
            h.disconnect();
        }
    }

    private String yap(String soz) {
        // "açar mısın", "açsana" gibi söylenişleri "aç" yap
        String s = sade(soz).replaceFirst(" (açar mısın|açar mısınız|açabilir misin|açsana|açıver|aç bakalım|aç lütfen)$", " aç");
        try {
            if (s.matches(".*\\bfener(i|ini)?\\b.*\\b(aç|yak|kapat|söndür)")) {
                return fener(!s.matches(".*(kapat|söndür)"));
            }
            if (s.matches("(tara|bunu tara|bu ne)") || s.matches(".*\\bkamera(yla|dan| ile)\\b.*(tara|bak|oku|ne).*")) {
                return KAMERA;
            }
            String ekrandaki = ekran(soz, s);
            if (ekrandaki != null) return ekrandaki;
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
            Matcher web = Pattern.compile("(googleda|google|internette) (.+?) ara").matcher(s);
            if (web.matches()) {
                ac(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=" + Uri.encode(web.group(2)))));
                return "-";
            }
            String iletisim = kisiler(soz, s);
            if (iletisim != null) return iletisim;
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

    /** Erişilebilirlik izniyle yapılan işlemler. */
    private String ekran(String soz, String s) {
        int genel = 0;
        if (s.matches("geri( dön| git)?")) genel = AccessibilityService.GLOBAL_ACTION_BACK;
        else if (s.matches("son uygulamalar(ı (aç|göster))?")) genel = AccessibilityService.GLOBAL_ACTION_RECENTS;
        else if (s.matches("bildirimleri (aç|göster)")) genel = AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS;
        else if (s.matches("hızlı ayarlar(ı aç)?")) genel = AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS;
        else if (Build.VERSION.SDK_INT >= 28 && s.matches("(ekranı|telefonu) kilitle"))
            genel = AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN;
        else if (Build.VERSION.SDK_INT >= 28 && s.matches("ekran görüntüsü (al|çek)"))
            genel = AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT;

        Matcher kaydir = Pattern.compile("(aşağı|yukarı|sağa|sola) (kaydır|in|çık|geç)").matcher(s);
        Matcher bas = Pattern.compile("(.+?)( üzerine| butonuna| düğmesine| tuşuna)? (bas|tıkla|dokun)").matcher(s);
        Matcher yaz = Pattern.compile("^\\s*yaz[:,]?\\s+(.+)",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(soz);
        boolean kay = kaydir.matches(), dokun = bas.matches(), yazi = yaz.find();
        boolean oku = s.matches("ekranı oku|ekranda ne (var|yazıyor)");
        boolean izin = s.matches("(izinleri|erişilebilirliği|erişilebilirlik ayarlarını) aç");
        if (genel == 0 && !kay && !dokun && !yazi && !oku && !izin) return null;

        ErisimServisi e = ErisimServisi.ornek;
        if (e == null || izin) {
            ac(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return "Açılan ekranda Sentinel için erişilebilirlik iznini açın.";
        }
        if (genel != 0) return e.performGlobalAction(genel) ? "-" : "Bunu yapamadım.";
        if (kay) {
            String yon = kaydir.group(1);
            if (yon.equals("aşağı")) e.kaydir(.5f, .75f, .5f, .25f);
            else if (yon.equals("yukarı")) e.kaydir(.5f, .25f, .5f, .75f);
            else if (yon.equals("sağa")) e.kaydir(.85f, .5f, .15f, .5f);
            else e.kaydir(.15f, .5f, .85f, .5f);
            return "-";
        }
        if (oku) return e.oku();
        if (yazi) return e.yaz(yaz.group(1)) ? "-" : "Önce bir yazı kutusuna dokunun.";
        return e.bas(bas.group(1)) ? "-" : "Ekranda bu düğmeyi bulamadım.";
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

    /** Rehberden arama ve mesaj. Gönderme ve arama tuşuna kullanıcı kendisi basar. */
    private String kisiler(String soz, String s) throws Exception {
        Matcher ara = Pattern.compile("(.+?) (ara|telefon et)").matcher(s);
        Matcher mesaj = Pattern.compile("(.+?) (whatsapp(tan|dan)? )?(mesaj|sms) (yaz|gönder|at)\\b.*").matcher(s);
        boolean yaz = mesaj.matches();
        if (!yaz && !ara.matches()) return null;
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            if (c instanceof Activity) {
                ((Activity) c).runOnUiThread(() -> ((Activity) c)
                        .requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 3));
            }
            return "Rehber izni verin, sonra tekrar söyleyin.";
        }
        String hedef = (yaz ? mesaj.group(1) : ara.group(1)).replace(" ", "");
        Map<String, String> bulunan = new LinkedHashMap<>(); // numara -> ad
        int puan = 1;
        try (Cursor k = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER}, null, null, null)) {
            while (k != null && k.moveToNext()) {
                String ad = k.getString(0), no = k.getString(1);
                if (ad == null || no == null) continue;
                String tam = ad.toLowerCase(TR).replace(" ", "");
                int p = uyar(hedef, tam) ? 3 : uyar(hedef, ad.toLowerCase(TR).split(" ")[0]) ? 2 : 0;
                if (p == 0 || p < puan) continue;
                if (p > puan) bulunan.clear();
                puan = p;
                bulunan.put(no.replaceAll("[^+0-9]", ""), ad);
            }
        }
        if (bulunan.isEmpty()) return "Rehberde bu adı bulamadım.";
        if (bulunan.size() > 1) {
            return "Birden fazla kayıt var: " + String.join(", ", bulunan.values()) + ". Tam adını söyleyin.";
        }
        String no = bulunan.keySet().iterator().next();
        String ad = bulunan.get(no);
        if (!yaz) {
            ac(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(no))));
            return ad + " numarasını açtım, arama tuşuna basın.";
        }
        Matcher m = Pattern.compile("(mesaj|sms)\\s+(yaz|gönder|at)[:,]?\\s*(.*)",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(soz);
        String metin = m.find() ? m.group(3) : "";
        if (mesaj.group(2) != null) {
            String uluslararasi = no.startsWith("+") ? no.substring(1) : no.startsWith("0") ? "9" + no : no;
            ac(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://wa.me/" + uluslararasi + "?text=" + Uri.encode(metin))));
        } else {
            ac(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(no))).putExtra("sms_body", metin));
        }
        return ad + " için mesajı hazırladım, gönder tuşuna basın.";
    }

    // "ahmeti", "anneme" gibi ekli söylenişleri de kabul eder
    private static boolean uyar(String soylenen, String kayit) {
        kayit = kayit.replace(" ", "");
        return kayit.length() >= 2 && soylenen.startsWith(kayit) && soylenen.length() - kayit.length() <= 3;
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

    // "Instagram" ve "instagram" aynı sayılsın diye ı harfi i yapılır
    private static String duz(String x) {
        return x.toLowerCase(TR).replace('ı', 'i').replaceAll("[\\s.'’-]", "");
    }

    private String uygulama(String istenen, boolean acilsin) {
        String hedef = duz(istenen)
                .replaceFirst("^(vatsap|watsap|votsap|vatsapp)", "whatsapp")
                .replaceFirst("^(yutup|yutub|yutüp)", "youtube")
                .replaceFirst("^(feysbuk|feys)", "facebook")
                .replaceFirst("^insta(?!gram)", "instagram");
        PackageManager pm = c.getPackageManager();
        Intent ana = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        String paket = null, ad = null;
        int puan = 0;
        for (ResolveInfo r : pm.queryIntentActivities(ana, 0)) {
            String etiket = r.loadLabel(pm).toString();
            String e = duz(etiket);
            int p = 0;
            if (e.equals(hedef)) p = 1000;
            else if (e.length() >= 2 && hedef.startsWith(e) && hedef.length() - e.length() <= 3) p = 500 + e.length();
            else if (hedef.length() >= 4 && e.startsWith(hedef)) p = 100 + hedef.length();
            else if (hedef.length() >= 4 && e.contains(hedef)) p = hedef.length();
            if (p > puan) {
                puan = p;
                ad = etiket;
                paket = r.activityInfo.packageName;
            }
        }
        if (paket == null) return null; // bulunamazsa Gemini doğru adı tahmin etmeyi dener
        if (!acilsin) return "Android başka uygulamaları kapatmama izin vermiyor. Son uygulamalar ekranından kapatabilirsiniz.";
        ac(pm.getLaunchIntentForPackage(paket));
        return "-";
    }
}
