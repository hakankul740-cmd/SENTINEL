package com.sentinel.app;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.ActivityManager;
import android.app.Activity;
import android.app.SearchManager;
import android.content.Context;
import android.os.Looper;
import android.os.Handler;
import android.content.ActivityNotFoundException;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.IntentFilter;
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
import android.os.Environment;
import android.os.StatFs;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Html;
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
    static final String ACILDI = "Açıyorum, Efendim.";
    private static final Locale TR = new Locale("tr", "TR");
    private final Context c;

    Komutlar(Context c) {
        this.c = c;
    }

    private static volatile boolean muzikAcik;
    private static volatile long muzikBasladi;

    static void muzikDurumu(boolean acik) {
        muzikAcik = acik;
        muzikBasladi = acik ? System.currentTimeMillis() : 0;
    }

    /** Başka bir uygulama müzik çalıyor mu? Bildirim erişimi varsa canlı bakılır, yoksa son bilinen durum. */
    static boolean muzikCaliyor(Context c) {
        try {
            android.media.session.MediaSessionManager m = (android.media.session.MediaSessionManager)
                    c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            for (android.media.session.MediaController k : m.getActiveSessions(
                    new android.content.ComponentName(c, BildirimServisi.class))) {
                android.media.session.PlaybackState d = k.getPlaybackState();
                if (d == null || c.getPackageName().equals(k.getPackageName())) continue;
                if (d.getState() == android.media.session.PlaybackState.STATE_PLAYING
                        || d.getState() == android.media.session.PlaybackState.STATE_BUFFERING) return true;
            }
            // Müzik uygulaması açılırken kısa süre bekle
            return System.currentTimeMillis() - muzikBasladi < 8000;
        } catch (SecurityException e) {
            return muzikAcik;
        }
    }

    static String sade(String s) {
        return s.toLowerCase(TR).replaceAll("[.,!?'’]", "").trim()
                .replaceFirst("^(hey )?sentinel\\s*", "")
                .replaceFirst(" kapa$", " kapat")
                .replaceFirst(" (arar mısın|arar mısınız|arasana|arayabilir misin|arayıver|ara lütfen)$", " ara");
    }

    // Onay bekleyen işlem (arama, mesaj, gönder, silme)
    private static String bekleyen;
    private static long bekleyenSuresi;

    static synchronized boolean onayBekliyor() {
        return bekleyen != null && System.currentTimeMillis() < bekleyenSuresi;
    }

    /** "<yüklü uygulamanın tam adı> aç" sözü internete sorulmadan hemen çalıştırılabilir. */
    boolean bilinenAcma(String soz) {
        Matcher m = Pattern.compile("(.+?)( uygulamasını| uygulamayı)? aç").matcher(sade(soz));
        if (!m.matches()) return false;
        String hedef = duz(m.group(1));
        PackageManager pm = c.getPackageManager();
        Intent ana = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(ana, 0)) {
            if (duz(r.loadLabel(pm).toString()).equals(hedef)) return true;
        }
        return false;
    }

    /** Yapay zekadan gelen komut onay yerine geçemez. */
    static boolean onaySozu(String soz) {
        return sade(soz).matches("(evet|onayla|onaylıyorum|tamam)( .*)?");
    }

    /** Yapay zeka kamerayı yalnızca kullanıcı bunu istediyse açabilir. */
    static boolean kameraIzni(String komut, String soz) {
        return !sade(komut).matches(".*(tara|kamera).*")
                || sade(soz).matches(".*(kamera|tara|foto|resim|bak|gör).*");
    }

    static String notlar(Context c) {
        return c.getSharedPreferences(DinlemeServisi.AYAR, Context.MODE_PRIVATE).getString("notlar", "");
    }

    static final String ARKA_PLAN = "arka ?plan(da)? dinlemeyi (aç|başlat|aktif et|etkinleştir|kapat|durdur|devre dışı bırak)";

    /** Yapay zekanın yazdığı etiketi komut sözüne çevirir. */
    static String etiket(String soz) {
        switch (soz.trim()) {
            case "WIFI_AYAR": return "wifi ayarları";
            case "BLUETOOTH_AYAR": return "bluetooth ayarları";
            case "ARKA_PLAN_AC": return "arka plan dinlemeyi aç";
            case "ARKA_PLAN_KAPAT": return "arka plan dinlemeyi kapat";
            case "EL_FENERI": return "feneri aç";
            case "EL_FENERI_KAPAT": return "feneri kapat";
            default: return soz;
        }
    }

    private String arkaPlan(boolean ac) {
        if (!ac) {
            ayar().edit().putBoolean("dinle", false).apply();
            // Onay cümlesi söylenebilsin diye servis biraz sonra durur
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> c.stopService(new Intent(c, DinlemeServisi.class)), 4000);
            return "Arka plan dinleme kapatıldı.";
        }
        ayar().edit().putBoolean("dinle", true).apply();
        if (!DinlemeServisi.calisiyor) {
            try {
                c.startForegroundService(new Intent(c, DinlemeServisi.class));
            } catch (RuntimeException e) {
                return "Arka plan dinlemeyi başlatmak için Sentinel'i açın.";
            }
        }
        return "Arka planda dinliyorum. Nöbetçi demeniz yeterli.";
    }

    String calistir(String soz) {
        soz = etiket(soz);
        synchronized (Komutlar.class) {
            String s = sade(soz);
            if (Ozellikler.hassas(s) && Ozellikler.kilitli(c)) return "Önce telefonun kilidini açın.";
            if (onayBekliyor()) {
                String is = bekleyen;
                bekleyen = null;
                if (s.matches("(evet|onayla|onaylıyorum|tamam)( (ara|gönder|sil|yap))?")) {
                    if (is.equals("notları sil")) {
                        ayar().edit().remove("notlar").apply();
                        return "Notların hepsini sildim.";
                    }
                    if (sade(is).equals("güvenlik duvarını kapat")) {
                        GuvenlikDuvari.kapat(c);
                        return "Güvenlik duvarını kapattım.";
                    }
                    return yap(is);
                }
                if (s.matches("(hayır|iptal|iptal et|vazgeç|vazgeçtim|yok)")) return "İptal ettim.";
            }
            bekleyen = null;
            if (s.matches(ARKA_PLAN)) return arkaPlan(s.matches(".*(aç|başlat|aktif et|etkinleştir)"));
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

    static boolean onayGerekir(String s) {
        return onaySorusu(s) != null;
    }

    private static String onaySorusu(String s) {
        if (s.equals("notları sil")) return "Bütün notlar silinsin mi?";
        if (s.equals("güvenlik duvarını kapat")) return "Güvenlik duvarı kapatılsın mı?";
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
        String ozel = Ozellikler.calis(this, c, soz, s);
        if (ozel != null) return ozel;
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
            SentinelWidget.yenile(c);
            return "Şehrinizi kaydettim: " + sehir.group(1);
        }
        if (s.matches("günaydın( sentinel| nöbetçi)?")) return gunaydin();
        // İkisi birlikte sorulunca
        if (s.matches(".*\\bhava\\b.*") && s.matches(".*(^| )saat(i|in)?( |$).*")
                && !s.matches(".*(\\d|alarm|zamanlayıcı|hatırlat|google|internette).*")) {
            return "Saat " + new SimpleDateFormat("HH:mm", TR).format(new Date()) + ". " + hava(s);
        }
        if (s.matches("(şu an )?saat (kaç|kaç oldu|kaçtır)|saati (söyle|oku)")) {
            return "Saat " + new SimpleDateFormat("HH:mm", TR).format(new Date()) + ".";
        }
        if (s.matches("(bugün )?(günlerden ne|tarih ne|ayın kaçı)|bugünün tarihi( ne)?|tarihi (söyle|oku)")) {
            return "Bugün " + new SimpleDateFormat("d MMMM yyyy, EEEE", TR).format(new Date()) + ".";
        }
        if (s.matches(".*\\bhava (durumu.*|nasıl.*|kaç derece.*)") && !s.matches(".*(google|internette).*")) {
            return hava(s);
        }
        if (s.matches("(telefon|sistem|cihaz) (bilgisi|bilgileri|durumu)( ver| söyle| oku)?"
                + "|(pil|şarj) (süresi|bilgisi|sıcaklığı).*|.*(depolama|ram|boş alan|ne kadar yer).*(durumu|kaldı|var|ne kadar|bilgisi)")) {
            return telefonBilgisi();
        }
        if (s.matches("(rehber|rehberi|kişiler|kişileri)( aç| göster)?")) {
            ac(new Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI));
            return "-";
        }
        String bilgi = internet(s);
        if (bilgi != null) return bilgi;
        String ton = sesTonu(s);
        if (ton != null) return ton;
        if (s.matches("(sistem )?durum raporu( ver)?|rapor ver")) return durumRaporu();
        return null;
    }

    private String durumRaporu() {
        BatteryManager b = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
        ConnectivityManager ag = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        // Güvenlik duvarı (VPN) açıkken etkin ağ "doğrulanmamış" görünebildiği için tüm ağlara bakılır
        boolean bagli = false;
        for (android.net.Network biri : ag.getAllNetworks()) {
            NetworkCapabilities n = ag.getNetworkCapabilities(biri);
            if (n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) bagli = true;
        }
        String sehir = ayar().getString("sehir", "");
        String hava = sehir.isEmpty() ? "" : " " + tahmin(sehir, 0);
        if (!sehir.isEmpty() && !hava.contains("alamadım")) bagli = true;
        return "Efendim, saat " + new SimpleDateFormat("HH:mm", TR).format(new Date())
                + ". Pil yüzde " + b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                + (b.isCharging() ? ", şarj oluyor" : "")
                + (bagli ? ". İnternet bağlantısı var." : ". İnternet bağlantısı yok.") + hava;
    }

    private String gunaydin() {
        String zaman = new SimpleDateFormat("HH:mm, d MMMM EEEE", TR).format(new Date());
        BatteryManager b = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
        String ozet = "Günaydın! Saat " + zaman + ". Pil yüzde "
                + b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + ".";
        String sehir = ayar().getString("sehir", "");
        if (sehir.isEmpty()) return ozet + " Hava durumu için şehrim ve şehrinizin adını söyleyin.";
        return ozet + " " + tahmin(sehir, 0);
    }

    private String hava(String s) {
        StringBuilder yer = new StringBuilder();
        for (String k : s.split(" ")) {
            if (!k.matches("hava.*|durum.*|nasıl.*|kaç|kaçtır|derece.*|bugün|yarın|bana|şu|an|anda|için|söyle|söyler|misin|oku|ver|ne|nedir|olacak"
                    + "|saat.*|ve|ile|hem|da|de|peki|lütfen|oldu")) {
                yer.append(k).append(' ');
            }
        }
        String sehir = yer.toString().trim();
        if (sehir.isEmpty()) sehir = ayar().getString("sehir", "");
        if (sehir.isEmpty()) return "Hangi şehir? Örneğin: şehrim İstanbul.";
        return tahmin(sehir, s.contains("yarın") ? 1 : 0);
    }

    private String tahmin(String sehir, int gunNo) {
        final String[] hava = {"Hava durumunu alamadım."};
        Thread t = new Thread(() -> {
            try {
                String adres = "https://geocoding-api.open-meteo.com/v1/search?count=1&language=tr&name=";
                JSONObject bulunan = new JSONObject(indir(adres + Uri.encode(sehir)));
                if (!bulunan.has("results")) { // "ankarada" gibi ekli söyleniş
                    bulunan = new JSONObject(indir(adres + Uri.encode(sehir.replaceFirst("(da|de|ta|te)$", ""))));
                }
                JSONObject yer = bulunan.getJSONArray("results").getJSONObject(0);
                JSONObject h = new JSONObject(indir("https://api.open-meteo.com/v1/forecast?latitude="
                        + yer.getDouble("latitude") + "&longitude=" + yer.getDouble("longitude")
                        + "&current=temperature_2m&daily=temperature_2m_max,precipitation_probability_max&timezone=auto"));
                JSONObject gun = h.getJSONObject("daily");
                String simdi = gunNo == 0 ? " şu an "
                        + Math.round(h.getJSONObject("current").getDouble("temperature_2m")) + " derece," : " yarın";
                hava[0] = yer.getString("name") + simdi + " en yüksek "
                        + Math.round(gun.getJSONArray("temperature_2m_max").getDouble(gunNo)) + ", yağış ihtimali yüzde "
                        + gun.getJSONArray("precipitation_probability_max").getInt(gunNo) + ".";
            } catch (Exception ignored) {
            }
        });
        t.start();
        try {
            t.join(7000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return hava[0];
    }

    private String telefonBilgisi() {
        BatteryManager b = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
        Intent pil = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        StringBuilder r = new StringBuilder(Build.MANUFACTURER + " " + Build.MODEL + ", Android "
                + Build.VERSION.RELEASE + ". Pil yüzde "
                + b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
        if (b.isCharging()) {
            r.append(", şarj oluyor");
            if (Build.VERSION.SDK_INT >= 28 && b.computeChargeTimeRemaining() > 0) {
                r.append(", dolmasına yaklaşık ").append(b.computeChargeTimeRemaining() / 60000).append(" dakika");
            }
        }
        if (pil != null) {
            r.append(", pil sıcaklığı ").append(pil.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10).append(" derece");
        }
        StatFs d = new StatFs(Environment.getDataDirectory().getPath());
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(m);
        long gb = 1024L * 1024 * 1024;
        r.append(". Depolamada ").append(d.getAvailableBytes() / gb).append(" gigabayt boş, toplam ")
                .append(d.getTotalBytes() / gb).append(". Boş bellek ")
                .append(String.format(TR, "%.1f", m.availMem / (double) gb)).append(" gigabayt.");
        return r.toString();
    }

    /** Ses tonu seçimi: Gemini sesi, telefon sesinin perdesi ve hızı. */
    private String sesTonu(String s) {
        String ad = null, gemini = "Kore";
        if (s.matches("(doğal|hızlı) ses(e geç|i kullan|le konuş)?")) {
            boolean dogal = s.startsWith("doğal");
            ayar().edit().putBoolean("dogal_ses", dogal).apply();
            return dogal ? "Doğal sese geçtim. Cevaplar biraz gecikebilir." : "Hızlı sese geçtim.";
        }
        float perde = 1f;
        if (s.matches("sesini değiştir|ses tonunu değiştir|farklı (bir )?sesle konuş")) {
            String[] sira = {"normal", "erkek", "ince", "neşeli", "kalın"};
            int i = (java.util.Arrays.asList(sira).indexOf(ayar().getString("ton", "normal")) + 1) % sira.length;
            s = sira[i] + " ses";
        }
        Matcher m = Pattern.compile("(normal|kadın|erkek|kalın|ince|neşeli) ses(i|le konuş| tonu| kullan)?").matcher(s);
        if (m.matches()) {
            ad = m.group(1);
            if (ad.equals("erkek")) { gemini = "Charon"; perde = 0.75f; }
            else if (ad.equals("kalın")) { gemini = "Fenrir"; perde = 0.6f; }
            else if (ad.equals("ince")) { gemini = "Aoede"; perde = 1.4f; }
            else if (ad.equals("neşeli")) { gemini = "Puck"; perde = 1.2f; }
            ayar().edit().putString("ton", ad).putString("ses", gemini).putFloat("perde", perde).apply();
            return "Tamam Efendim, " + ad + " sese geçtim.";
        }
        if (s.matches("(daha )?(hızlı|yavaş|normal hızda) konuş")) {
            float hiz = s.contains("hızlı") ? 1.3f : s.contains("yavaş") ? 0.8f : 1f;
            ayar().edit().putFloat("hiz", hiz).apply();
            return "Tamam, böyle konuşacağım.";
        }
        return null;
    }

    /** Haber, döviz ve borsa: Gemini anahtarından bağımsız, doğrudan internetten. */
    private String internet(String s) {
        if (s.matches(".*(google|internette|mesaj|sms).*") || s.matches(".+ (ara|telefon et)")) return null;
        if (s.matches(".*\\b(dolar|euro|avro|sterlin|döviz)\\b.*") && s.matches(".*\\b(kaç|ne kadar|kur|kuru|kurları)\\b.*")) {
            return arkadaGetir(this::doviz, "Döviz kurunu alamadım. İnternet bağlantısını kontrol edin.");
        }
        if (s.matches("(borsa|bist)\\b.*")) {
            return arkadaGetir(() -> {
                try {
                    return borsa();
                } catch (Exception e) {
                    return haberler("borsa");
                }
            }, "Borsa bilgisini alamadım.");
        }
        if (!s.matches(".*\\b(haber|haberi|haberler|haberleri|haberlerini|haberlerde|son dakika|maç sonuçları|puan durumu|altın fiyat\\p{L}*)\\b.*")) {
            return null;
        }
        StringBuilder konu = new StringBuilder();
        for (String k : s.split(" ")) {
            if (!k.matches("haber.*|son|dakika|bana|bugün.*|günün|güncel|neler|ne|oku|aç|ver|söyle|getir|anlat|var|mı|ile|ilgili|hakkında|en|uygulamasını")) {
                konu.append(k).append(' ');
            }
        }
        if (s.contains("uygulama")) return null;
        String aranan = konu.toString().trim();
        return arkadaGetir(() -> haberler(aranan), "Haberleri alamadım. İnternet bağlantısını kontrol edin.");
    }

    private interface Is {
        String yap() throws Exception;
    }

    private String arkadaGetir(Is is, String hata) {
        final String[] sonuc = {hata};
        Thread t = new Thread(() -> {
            try {
                sonuc[0] = is.yap();
            } catch (Exception ignored) {
            }
        });
        t.start();
        try {
            t.join(4500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return sonuc[0];
    }

    private String haberler(String konu) throws Exception {
        String dil = "hl=tr&gl=TR&ceid=TR:tr";
        String rss = indir(konu.isEmpty() ? "https://news.google.com/rss?" + dil
                : "https://news.google.com/rss/search?q=" + Uri.encode(konu) + "&" + dil);
        Matcher m = Pattern.compile("<item>.*?<title>(.*?)</title>", Pattern.DOTALL).matcher(rss);
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 5 && m.find(); i++) {
            b.append(i).append(": ")
                    .append(Html.fromHtml(m.group(1), Html.FROM_HTML_MODE_LEGACY).toString().trim()).append(". ");
        }
        return b.length() == 0 ? "Bu konuda haber bulamadım." : "Öne çıkan başlıklar. " + b;
    }

    private String doviz() throws Exception {
        JSONObject r = new JSONObject(indir("https://open.er-api.com/v6/latest/USD")).getJSONObject("rates");
        double tl = r.getDouble("TRY");
        return String.format(TR, "Günlük kurlar: dolar %.2f lira, euro %.2f lira, sterlin %.2f lira.",
                tl, tl / r.getDouble("EUR"), tl / r.getDouble("GBP"));
    }

    private String borsa() throws Exception {
        JSONObject m = new JSONObject(indir("https://query1.finance.yahoo.com/v8/finance/chart/XU100.IS"))
                .getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta");
        double son = m.getDouble("regularMarketPrice"), onceki = m.getDouble("chartPreviousClose");
        return String.format(TR, "BIST 100 %.0f puan, önceki kapanışa göre yüzde %.2f.",
                son, (son - onceki) * 100 / onceki);
    }

    private static String indir(String adres) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(adres).openConnection();
        h.setConnectTimeout(2000);
        h.setReadTimeout(2000);
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Sentinel");
        try (InputStream in = h.getInputStream()) {
            return new Scanner(in, "UTF-8").useDelimiter("\\A").next();
        } finally {
            h.disconnect();
        }
    }

    private String yap(String soz) {
        // "açar mısın", "açsana" gibi söylenişleri "aç" yap
        String s = sade(soz).replaceFirst(" (açar mısın|açar mısınız|açabilir misin|açsana|açıver|aç bakalım|aç lütfen)$", " aç")
                .replaceFirst(" (kapatır mısın|kapatır mısınız|kapatabilir misin|kapatsana|kapatıver|kapat lütfen)$", " kapat");
        try {
            if (s.matches(".*\\bfener(i|ini)?\\b.*\\b(aç|yak|kapat|söndür)")) {
                return fener(!s.matches(".*(kapat|söndür)"));
            }
            if (s.matches("(tara|bunu tara|canlı (kamera )?tara(ma)?( yap| başlat| aç)?|ne görüyorsun|canlı kamera( aç)?)") || s.matches(".*\\bkamera(yla|dan| ile)\\b.*(tara|bak|oku|ne).*")) {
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
            if (s.matches("((tüm|bütün|açık|açılan|açtığın|açtığım)( olan)? )?(uygulamaları|uygulamaların (hepsini|tümünü)|hepsini) kapat")) {
                if (ErisimServisi.ornek == null) return erisimIste();
                ErisimServisi.ornek.tumunuKapat();
                return "Uygulamaları kapatıyorum.";
            }
            if (s.matches("((bu|açık|açılan|son|açtığın|son açtığın|son açılan)( olan)? )?(uygulamayı|uygulamasını) kapat")) return onPlandakiniKapat();
            if (s.matches("ana ekrana (dön|git)")) {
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
            muzikDurumu(true);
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

        // Android uygulamaların bunları doğrudan açıp kapatmasına izin vermez, panel ya da ayar ekranı açılır
        Matcher ayar = Pattern.compile("(wifi|wi-fi|wi fi|vayfay|internet|bluetooth|blutut|mobil veri|uçak modu|konum)"
                + "(yi|u|nu|i|ü|ı)? (aç|kapat|ayarları|ayarlarını aç)").matcher(s);
        if (ayar.matches()) return ayarAc(ayar.group(1), ayar.group(3));
        return null;
    }

    private String ayarAc(String ad, String is) {
        if (Ozellikler.kilitli(c)) return "Önce telefonun kilidini açın.";
        boolean ac = is.equals("aç");
        if (ad.startsWith("wi") || ad.equals("vayfay") || ad.equals("internet")) {
            ac(new Intent(Build.VERSION.SDK_INT >= 29
                    ? Settings.Panel.ACTION_INTERNET_CONNECTIVITY : Settings.ACTION_WIFI_SETTINGS));
            return "İnternet paneli açılıyor, Efendim. Wi-Fi'ye dokunmanız yeterli.";
        }
        if (ad.startsWith("blu")) {
            if (ac) {
                try { // sistem "Bluetooth açılsın mı?" diye sorar
                    ac(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
                    return "Bluetooth için onay penceresi açılıyor, Efendim.";
                } catch (SecurityException | ActivityNotFoundException ignored) {
                }
            }
            ac(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            return "Bluetooth ayarları açılıyor, Efendim.";
        }
        ac(new Intent(ad.equals("mobil veri") ? Settings.ACTION_DATA_ROAMING_SETTINGS
                : ad.equals("uçak modu") ? Settings.ACTION_AIRPLANE_MODE_SETTINGS
                : Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        return "Ayar ekranını açtım, oradan değiştirebilirsiniz.";
    }

    private void kaydir(AudioManager am, int akis, int adim) {
        int yeni = am.getStreamVolume(akis) + adim;
        am.setStreamVolume(akis, Math.max(0, Math.min(am.getStreamMaxVolume(akis), yeni)), AudioManager.FLAG_SHOW_UI);
    }

    private String medya(AudioManager am, int tus) {
        muzikDurumu(tus != KeyEvent.KEYCODE_MEDIA_PAUSE);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, tus));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, tus));
        return "-";
    }

    /** Rehberden arama ve mesaj. Gönderme ve arama tuşuna kullanıcı kendisi basar. */
    private String kisiler(String soz, String s) throws Exception {
        s = s.replaceFirst("^rehber(de|den|deki)? ", "");
        Matcher numara = Pattern.compile("(.+?) (telefon )?numarası(nı)?( ne| kaç| nedir| söyle| oku)?").matcher(s);
        boolean sor = numara.matches();
        Matcher ara = Pattern.compile("(.+?) (ara|telefon et)").matcher(s);
        Matcher mesaj = Pattern.compile("(.+?) (whatsapp(tan|dan)? )?(mesaj|sms) (yaz|gönder|at)\\b.*").matcher(s);
        boolean yaz = mesaj.matches();
        if (!sor && !yaz && !ara.matches()) return null;
        if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            ac(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.getPackageName())));
            return "Rehber izni kapalı. Açılan ekranda İzinler, Kişiler, İzin ver deyin, sonra tekrar söyleyin.";
        }
        String hedef = kat(sor ? numara.group(1) : yaz ? mesaj.group(1) : ara.group(1)).replace(" ", "");
        Map<String, String> bulunan = new LinkedHashMap<>(); // numara -> ad
        int puan = 1;
        try (Cursor k = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER}, null, null, null)) {
            while (k != null && k.moveToNext()) {
                String ad = k.getString(0), no = k.getString(1);
                if (ad == null || no == null) continue;
                String sadeAd = kat(ad), tam = sadeAd.replace(" ", "");
                int p = uyar(hedef, tam) ? 3 : uyar(hedef, sadeAd.split(" ")[0]) ? 2
                        : hedef.length() >= 4 && tam.contains(hedef) ? 1 : 0;
                if (p == 0 || p < puan) continue;
                if (p > puan) bulunan.clear();
                puan = p;
                bulunan.put(no.replaceAll("[^+0-9]", ""), ad);
            }
        }
        if (bulunan.isEmpty()) return "Rehberde " + hedef + " adını bulamadım.";
        if (bulunan.size() > 1) {
            return "Birden fazla kayıt var: " + String.join(", ", bulunan.values()) + ". Tam adını söyleyin.";
        }
        String no = bulunan.keySet().iterator().next();
        String ad = bulunan.get(no);
        if (sor) return ad + " numarası: " + no.replaceAll("(.{3})", "$1 ").trim();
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

    // Türkçe harf farkları ve emojiler eşleşmeyi bozmasın
    private static String kat(String x) {
        return x.toLowerCase(TR).replace('ç', 'c').replace('ğ', 'g').replace('ı', 'i').replace('ö', 'o')
                .replace('ş', 's').replace('ü', 'u').replace('â', 'a')
                .replaceAll("[^\\p{L}\\p{N} ]", "").replaceAll("\\s+", " ").trim();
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

    private static boolean kelimeBasi(String etiket, String hedef) {
        for (String k : etiket.split("\\s+")) {
            if (duz(k).startsWith(hedef)) return true;
        }
        return false;
    }

    private String erisimIste() {
        ac(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        return "Uygulama kapatabilmem için Sentinel'in erişilebilirlik iznini açın.";
    }

    private String kapat(String paket, String ad) {
        if (paket.equals(c.getPackageName()) || paket.contains("settings")) return "Bu uygulamayı kapatmıyorum.";
        if (Ozellikler.kilitli(c)) return "Önce telefonun kilidini açın.";
        ErisimServisi e = ErisimServisi.ornek;
        if (e == null) return erisimIste();
        e.kapat(paket, ad);
        return ad + " kapatılıyor.";
    }

    private String onPlandakiniKapat() throws Exception {
        ErisimServisi e = ErisimServisi.ornek;
        if (e == null) return erisimIste();
        CharSequence on = e.paket();
        String paket = on == null ? "" : on.toString();
        PackageManager pm = c.getPackageManager();
        if (paket.equals(c.getPackageName()) || pm.getLaunchIntentForPackage(paket) == null) {
            paket = ayar().getString("son_uygulama", "");
        }
        if (paket.isEmpty()) return "Kapatılacak uygulamayı söyleyin. Örneğin: YouTube kapat.";
        return kapat(paket, pm.getApplicationInfo(paket, 0).loadLabel(pm).toString());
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
            else if (e.length() >= 3 && hedef.startsWith(e)
                    && hedef.substring(e.length()).matches("([yns]?[iuü]n?[iuü]?)")) p = 500 + e.length();
            else if (hedef.length() >= 4 && e.startsWith(hedef)) p = 100 + hedef.length();
            else if (hedef.length() >= 4 && kelimeBasi(etiket, hedef)) p = hedef.length();
            if (p > puan) {
                puan = p;
                ad = etiket;
                paket = r.activityInfo.packageName;
            }
        }
        if (paket == null) return null; // bulunamazsa Gemini doğru adı tahmin etmeyi dener
        if (!acilsin) return kapat(paket, ad);
        ayar().edit().putString("son_uygulama", paket).apply();
        Intent acilacak = pm.getLaunchIntentForPackage(paket);
        if (c instanceof MainActivity) ((MainActivity) c).animasyonlaAc(ad, () -> ac(acilacak));
        else ac(acilacak);
        return ACILDI;
    }
}
