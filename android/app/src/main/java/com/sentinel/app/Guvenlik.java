package com.sentinel.app;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;

/** Uygulama izin denetimi, telefon ayar kontrolü ve dosya kontrolü. Tam bir antivirüs değildir. */
final class Guvenlik {
    static final String SAYFA = "com.sentinel.app.GUVENLIK";

    private Guvenlik() {
    }

    /** Yeni kurulan uygulamayı inceler. Arka plan iş parçacığında çağrılır. */
    static String yeniUygulama(Context c, String paket) {
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo a = pm.getApplicationInfo(paket, 0);
            String ad = a.loadLabel(pm).toString();
            JSONObject r = dosya(c, new File(a.sourceDir), ad, true);
            return "yuksek".equals(r.optString("seviye"))
                    ? "Dikkat, yeni kurulan " + ad + " riskli görünüyor. " + r.optString("aciklama")
                    : ad + " kuruldu ve tarandı. Belirgin bir risk bulmadım.";
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private static SharedPreferences ayar(Context c) {
        return c.getSharedPreferences(DinlemeServisi.AYAR, Context.MODE_PRIVATE);
    }

    static String komut(Context c, String s) {
        if (s.matches("tam tarama( yap| başlat)?")) return sayfaAc(c, "tam", "Tam taramayı başlatıyorum.");
        if (s.matches("özel tarama( yap| başlat)?")) return sayfaAc(c, "ozel", "-");
        if (s.matches("(güvenlik|virüs|hızlı) taraması?( yap| başlat)?|telefonu tara|virüs tara(ması)?")) return ozet(c);
        if (s.matches("otomatik (taramayı|tarama) (aç|kapat)")) {
            boolean ac = s.endsWith("aç");
            otoTarama(c, ac);
            return ac ? "Her gün bir kez tarayacağım. Arka plan dinleme açık olmalı." : "Otomatik tarama kapatıldı.";
        }
        if (s.matches("güvenlik (sayfasını|merkezini|bölümünü) (aç|göster)")) return sayfaAc(c, "", "-");
        if (s.matches("güvenlik duvarını (aç|başlat)")) {
            if (GuvenlikDuvari.engelliler(c).isEmpty() || VpnService.prepare(c) != null) {
                return "Güvenlik sayfasından engellenecek uygulamayı seçin.";
            }
            GuvenlikDuvari.yenile(c);
            return "Güvenlik duvarı açıldı.";
        }
        return null;
    }

    static String sayfaAc(Context c, String tur, String cevap) {
        c.startActivity(new Intent(c, MainActivity.class).setAction(SAYFA).putExtra("tur", tur)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        return cevap;
    }

    static boolean otoAcik(Context c) {
        return ayar(c).getBoolean("oto_tarama", false);
    }

    static void otoTarama(Context c, boolean ac) {
        ayar(c).edit().putBoolean("oto_tarama", ac).remove("oto_gun").apply();
    }

    /** Günde bir kez. Yalnızca yüksek riskli bulgu varsa uyarı metni döner. */
    static String otomatik(Context c) {
        String gun = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new java.util.Date());
        if (!otoAcik(c) || gun.equals(ayar(c).getString("oto_gun", ""))) return null;
        ayar(c).edit().putString("oto_gun", gun).apply();
        try {
            JSONArray b = tara(c, true, true, false).getJSONArray("bulgular");
            StringBuilder s = new StringBuilder();
            int sayi = 0;
            for (int i = 0; i < b.length(); i++) {
                JSONObject o = b.getJSONObject(i);
                if (o.getString("seviye").equals("yuksek") && sayi++ < 3) {
                    s.append(o.getString("ad")).append(": ").append(o.getString("aciklama")).append(". ");
                }
            }
            return sayi == 0 ? null : "Otomatik taramada " + sayi + " riskli konu buldum. " + s;
        } catch (JSONException e) {
            return null;
        }
    }

    private static String ozet(Context c) {
        try {
            JSONObject r = tara(c, true, true, false);
            JSONArray b = r.getJSONArray("bulgular");
            StringBuilder s = new StringBuilder("Güvenlik puanınız " + r.getInt("puan") + ". ");
            int sayi = 0;
            for (int i = 0; i < b.length(); i++) {
                JSONObject o = b.getJSONObject(i);
                if (o.getString("seviye").equals("iyi")) continue;
                if (sayi++ < 4) s.append(o.getString("ad")).append(": ").append(o.getString("aciklama")).append(". ");
            }
            return sayi == 0 ? s + "Dikkat edilecek bir şey bulmadım."
                    : s + "Toplam " + sayi + " konu var. Ayrıntılar güvenlik sayfasında.";
        } catch (JSONException e) {
            return "Tarama yapılamadı.";
        }
    }

    private static JSONObject bulgu(String seviye, String ad, String aciklama) throws JSONException {
        return new JSONObject().put("seviye", seviye).put("ad", ad).put("aciklama", aciklama);
    }

    private static List<String> izinRiskleri(String[] izinler) {
        List<String> istenen = izinler == null ? new ArrayList<>() : Arrays.asList(izinler);
        List<String> r = new ArrayList<>();
        if (istenen.contains(Manifest.permission.READ_SMS) && istenen.contains(Manifest.permission.INTERNET)) {
            r.add("SMS okuyabiliyor ve internete çıkıyor");
        }
        if (istenen.contains(Manifest.permission.RECORD_AUDIO)
                && istenen.contains("android.permission.ACCESS_BACKGROUND_LOCATION")) {
            r.add("ses kaydı ve arka planda konum istiyor");
        }
        return r;
    }

    static JSONObject tara(Context c, boolean uygulamalar, boolean ayarlar, boolean dosyalar) throws JSONException {
        List<JSONObject> yuksek = new ArrayList<>(), dikkat = new ArrayList<>(), iyi = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        String erisim = Settings.Secure.getString(c.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        List<PackageInfo> paketler = uygulamalar
                ? pm.getInstalledPackages(PackageManager.GET_PERMISSIONS | PackageManager.GET_SERVICES)
                : new ArrayList<>();
        for (PackageInfo p : paketler) {
            ApplicationInfo a = p.applicationInfo;
            if (a == null || (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    || p.packageName.equals(c.getPackageName())) continue;
            String ad = a.loadLabel(pm).toString();
            List<String> riskler = izinRiskleri(p.requestedPermissions);
            if (p.services != null) {
                for (ServiceInfo s : p.services) {
                    if (Manifest.permission.BIND_ACCESSIBILITY_SERVICE.equals(s.permission)
                            && erisim != null && erisim.contains(p.packageName + "/")) {
                        riskler.add("erişilebilirlik izni açık, ekranı okuyabilir");
                        break;
                    }
                }
            }
            if (!riskler.isEmpty()) yuksek.add(bulgu("yuksek", ad, String.join(", ", riskler)));
            String yukleyen = null;
            try {
                yukleyen = Build.VERSION.SDK_INT >= 30
                        ? pm.getInstallSourceInfo(p.packageName).getInstallingPackageName()
                        : pm.getInstallerPackageName(p.packageName);
            } catch (Exception ignored) {
            }
            if (yukleyen == null || !yukleyen.matches("com\\.android\\.vending|com\\.sec\\.android\\.app\\.samsungapps|com\\.huawei\\.appmarket|com\\.xiaomi\\.mipicks")) {
                dikkat.add(bulgu("dikkat", ad, "mağaza dışından yüklenmiş"));
            }
        }
        if (ayarlar) {
        boolean kilit = ((KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE)).isDeviceSecure();
        (kilit ? iyi : yuksek).add(bulgu(kilit ? "iyi" : "yuksek", "Ekran kilidi", kilit ? "açık" : "kapalı, açın"));
        boolean adb = Settings.Global.getInt(c.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1;
        (adb ? dikkat : iyi).add(bulgu(adb ? "dikkat" : "iyi", "USB hata ayıklama", adb ? "açık, kapatmanız önerilir" : "kapalı"));
        boolean eski = false;
        try {
            long yama = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(Build.VERSION.SECURITY_PATCH).getTime();
            eski = System.currentTimeMillis() - yama > 183L * 24 * 60 * 60 * 1000;
        } catch (Exception ignored) {
        }
        (eski ? dikkat : iyi).add(bulgu(eski ? "dikkat" : "iyi", "Güvenlik yaması",
                Build.VERSION.SECURITY_PATCH + (eski ? ", telefonu güncelleyin" : "")));
        }
        if (dosyalar) {
            if (Build.VERSION.SDK_INT < 30 || !Environment.isExternalStorageManager()) {
                dikkat.add(bulgu("dikkat", "İndirilenler taranmadı", "tüm dosyalara erişim izni gerekli"));
            } else {
                int dosyaSayisi = indirilenleriTara(c, yuksek);
                iyi.add(bulgu("iyi", "İndirilenler", dosyaSayisi + " dosya incelendi"));
            }
        }
        JSONArray hepsi = new JSONArray();
        for (JSONObject o : yuksek) hepsi.put(o);
        for (JSONObject o : dikkat) hepsi.put(o);
        for (JSONObject o : iyi) hepsi.put(o);
        int puan = Math.max(10, 100 - 12 * yuksek.size() - 4 * dikkat.size());
        return new JSONObject().put("puan", puan).put("bulgular", hepsi);
    }

    private static final String TURLER = ".*\\.(apk|apks|xapk|zip|pdf|exe|sh)";

    /** En yeni dosyalardan başlar. Ücretsiz VirusTotal sınırı yüzünden yalnızca ilk 4'ü orada sorgulanır. */
    private static int indirilenleriTara(Context c, List<JSONObject> riskli) throws JSONException {
        File[] d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).listFiles();
        if (d == null) return 0;
        Arrays.sort(d, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
        int sayi = 0;
        for (File f : d) {
            if (!f.isFile() || !f.getName().toLowerCase(Locale.ROOT).matches(TURLER) || sayi >= 100) continue;
            JSONObject r = dosya(c, f, f.getName(), sayi < 4);
            sayi++;
            if ("yuksek".equals(r.optString("seviye"))) {
                riskli.add(bulgu("yuksek", f.getName(), r.optString("aciklama")));
            }
        }
        return sayi;
    }

    /** İnternet erişimi isteyen, ana ekranda görünen uygulamalar. */
    static JSONArray uygulamalar(Context c) throws JSONException {
        PackageManager pm = c.getPackageManager();
        java.util.Set<String> engelli = GuvenlikDuvari.engelliler(c);
        java.util.TreeMap<String, JSONObject> sirali = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String paket = r.activityInfo.packageName;
            if (paket.equals(c.getPackageName())) continue;
            String ad = r.loadLabel(pm).toString();
            sirali.put(ad + " " + paket, new JSONObject().put("paket", paket).put("ad", ad)
                    .put("engelli", engelli.contains(paket)));
        }
        return new JSONArray(sirali.values());
    }

    /** Dosyanın parmak izini ve APK ise izinlerini inceler. Ağ kullanır. */
    static JSONObject dosya(Context c, File f, String ad, boolean sorgula) {
        JSONObject r = new JSONObject();
        try {
            MessageDigest m = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(f)) {
                byte[] tampon = new byte[65536];
                for (int n; (n = in.read(tampon)) > 0; ) m.update(tampon, 0, n);
            }
            StringBuilder ozet = new StringBuilder();
            for (byte b : m.digest()) ozet.append(String.format("%02x", b));
            String seviye = "bilinmiyor";
            StringBuilder b = new StringBuilder();
            PackageInfo p = c.getPackageManager().getPackageArchiveInfo(f.getPath(), PackageManager.GET_PERMISSIONS);
            if (p != null) {
                List<String> riskler = izinRiskleri(p.requestedPermissions);
                b.append("Paket: ").append(p.packageName).append(". ");
                b.append(p.requestedPermissions == null ? 0 : p.requestedPermissions.length).append(" izin istiyor. ");
                if (!riskler.isEmpty()) {
                    seviye = "yuksek";
                    b.append("Riskli: ").append(String.join(", ", riskler)).append(". ");
                }
            }
            String key = sorgula ? Kasa.al(c, "vt") : "";
            if (!sorgula) {
                b.append("Yalnızca telefonda incelendi.");
            } else if (key.isEmpty()) {
                b.append("Virüs veritabanı sorgusu için VirusTotal anahtarı girilmemiş.");
            } else {
                HttpURLConnection h = (HttpURLConnection) new URL(
                        "https://www.virustotal.com/api/v3/files/" + ozet).openConnection();
                h.setConnectTimeout(8000);
                h.setReadTimeout(10000);
                h.setRequestProperty("x-apikey", key);
                int kod = h.getResponseCode();
                if (kod == 200) {
                    try (InputStream in = h.getInputStream()) {
                        JSONObject s = new JSONObject(new Scanner(in, "UTF-8").useDelimiter("\\A").next())
                                .getJSONObject("data").getJSONObject("attributes").getJSONObject("last_analysis_stats");
                        int kotu = s.optInt("malicious");
                        if (kotu > 0) seviye = "yuksek";
                        else if (!seviye.equals("yuksek")) seviye = "iyi";
                        b.append(kotu > 0 ? "VirusTotal'da " + kotu + " motor zararlı dedi. Açmayın."
                                : "VirusTotal'da zararlı bulgu yok.");
                    }
                } else {
                    b.append(kod == 404 ? "VirusTotal bu dosyayı tanımıyor; güvenli olduğu anlamına gelmez."
                            : "VirusTotal sorgusu başarısız, kod " + kod + ".");
                }
                h.disconnect();
            }
            r.put("ad", ad).put("seviye", seviye).put("aciklama", b.toString()).put("sha256", ozet.toString());
        } catch (Exception e) {
            try {
                r.put("ad", ad).put("seviye", "bilinmiyor").put("aciklama", "Dosya incelenemedi.");
            } catch (JSONException ignored) {
            }
        }
        return r;
    }

    static boolean korumaAcik(Context c) {
        return Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
                && ayar(c).getBoolean("indirme_koruma", false);
    }

    /** Son kontrolden beri İndirilenler'e gelen dosyaları inceler. Arka plan iş parçacığında çağrılır. */
    static String indirilenler(Context c) {
        if (!korumaAcik(c)) return null;
        long once = ayar(c).getLong("indirme_zaman", System.currentTimeMillis());
        ayar(c).edit().putLong("indirme_zaman", System.currentTimeMillis()).apply();
        File[] dosyalar = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).listFiles();
        if (dosyalar == null) return null;
        StringBuilder b = new StringBuilder();
        for (File f : dosyalar) {
            if (!f.isFile() || f.lastModified() <= once
                    || !f.getName().toLowerCase(Locale.ROOT).matches(TURLER)) continue;
            JSONObject r = dosya(c, f, f.getName(), true);
            if ("yuksek".equals(r.optString("seviye"))) {
                b.append("Dikkat, indirilen ").append(f.getName()).append(" dosyası riskli. ")
                        .append(r.optString("aciklama")).append(' ');
            }
        }
        return b.length() == 0 ? null : b.toString();
    }

    /** Anahtarı herkesçe bilinen zararsız deneme dosyasının (EICAR) özetiyle sorgular. */
    static String vtSina(Context c) {
        String key = Kasa.al(c, "vt");
        if (key.isEmpty()) return "Anahtar kayıtlı değil.";
        java.net.HttpURLConnection h = null;
        try {
            h = (java.net.HttpURLConnection) new java.net.URL("https://www.virustotal.com/api/v3/files/"
                    + "275a021bbfb6489e54d471899f7db9d1663fc695ec2fe2a2c4538aabf651fd0f").openConnection();
            h.setConnectTimeout(10000);
            h.setReadTimeout(10000);
            h.setRequestProperty("x-apikey", key);
            int kod = h.getResponseCode();
            if (kod == 200) return "✅ Anahtar kayıtlı, VirusTotal bağlantısı çalışıyor.";
            if (kod == 401) return "❌ Anahtar yanlış (401). " + key.length() + " karakter kaydedildi; "
                    + "VirusTotal anahtarı 64 karakterdir.";
            if (kod == 403) return "❌ VirusTotal hesabı onaylanmamış ya da yetkisiz (403). E-postanızı doğrulayın.";
            if (kod == 429) return "⚠️ Anahtar kayıtlı ama sorgu sınırı doldu (429). Biraz sonra deneyin.";
            return "❌ VirusTotal cevabı: " + kod;
        } catch (Exception e) {
            return "❌ Anahtar kayıtlı ama VirusTotal'a ulaşılamadı: " + e.getClass().getSimpleName();
        } finally {
            if (h != null) h.disconnect();
        }
    }

    /** Engellenen alan adları 0.0.0.0 döner ya da hiç çözülmez. */
    private static boolean engelli(String ad) {
        try {
            return java.net.InetAddress.getByName(ad).isAnyLocalAddress();
        } catch (java.net.UnknownHostException e) {
            return true;
        }
    }

    /** Zararlı site engellemenin gerçekten çalışıp çalışmadığını Cloudflare'in deneme adresleriyle ölçer. */
    static String dnsSina(Context c) {
        String dns = "";
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.net.ConnectivityManager ag = (android.net.ConnectivityManager)
                    c.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.LinkProperties l = ag.getLinkProperties(ag.getActiveNetwork());
            if (l != null && l.getPrivateDnsServerName() != null) dns = l.getPrivateDnsServerName();
        }
        String ayar = "Telefondaki Özel DNS: " + (dns.isEmpty() ? "AYARLI DEĞİL" : dns) + ". ";
        if (engelli("one.one.one.one")) return "❌ " + ayar + "İnternete ya da DNS sunucusuna ulaşılamıyor.";
        boolean zararli = engelli("malware.testcategory.com");
        boolean yetiskin = engelli("nudity.testcategory.com");
        if (!zararli) return "❌ " + ayar + "Zararlı site deneme adresi ENGELLENMEDİ. Koruma çalışmıyor.";
        return "✅ " + ayar + "Zararlı yazılım adresleri engelleniyor. Yetişkin siteleri "
                + (yetiskin ? "de engelleniyor." : "engellenmiyor (bunun için family.cloudflare-dns.com).");
    }
}
