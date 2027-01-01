package com.sentinel.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.VpnService;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.os.Build;
import android.provider.Settings;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.widget.Toast;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewAssetLoader;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;

public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final int SES_ISTEGI = 1;
    private static final int KAMERA_ISTEGI = 8;
    private static final int OTOMASYON_ISTEGI = 7;
    private static final int DUVAR_ISTEGI = 5;
    private static final int DOSYA_ISTEGI = 6;
    private Konusucu konusucu;
    private float sonHiz = 1f, sonPerde = 1f;
    private Uri paylasilan;
    private PermissionRequest kameraTalebi;
    private String kopru = "";
    private Komutlar komutlar;
    private boolean izinSorulduMu;
    private boolean rehberIstendi;
    private boolean widgetSesi;
    private long duraklamaZamani;
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        komutlar = new Komutlar(this);
        konusucu = new Konusucu(this);
        try (InputStream in = getAssets().open("kopru.js")) {
            kopru = new Scanner(in, "UTF-8").useDelimiter("\\A").next();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false); // videolar dokunmadan sesli oynar

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        web.addJavascriptInterface(new Object() {
            /** Canlı kamera mikrofonu kullanırken arka plan dinleyicisi bekler. */
            @JavascriptInterface
            public void dinlemeBeklet(boolean beklet) {
                runOnUiThread(() -> servise(beklet ? DinlemeServisi.BEKLET : DinlemeServisi.DEVAM));
            }

            @JavascriptInterface
            public void ekranAcik(boolean acik) {
                runOnUiThread(() -> web.setKeepScreenOn(acik));
            }

            @JavascriptInterface
            public boolean muzikCaliyor() {
                return Komutlar.muzikCaliyor(MainActivity.this);
            }

            @JavascriptInterface
            public boolean konusuyorMu() {
                return konusucu.konusuyorMu();
            }

            @JavascriptInterface
            public void paylasilaniTara() {
                runOnUiThread(() -> {
                    if (paylasilan != null) dosyaIncele(paylasilan);
                    paylasilan = null;
                });
            }

            @JavascriptInterface
            public boolean bildirimIzniVar() {
                return BildirimServisi.izinVar(MainActivity.this);
            }

            @JavascriptInterface
            public boolean bildirimOkuma() {
                return BildirimServisi.acik(MainActivity.this);
            }

            @JavascriptInterface
            public void bildirimOkumaAyarla(boolean ac) {
                runOnUiThread(() -> BildirimServisi.ayarla(MainActivity.this, ac));
            }

            @JavascriptInterface
            public void otomasyonIzni() {
                runOnUiThread(() -> {
                    List<String> izinler = new ArrayList<>();
                    izinler.add(Manifest.permission.ACCESS_FINE_LOCATION);
                    izinler.add(Manifest.permission.ACCESS_COARSE_LOCATION);
                    if (Build.VERSION.SDK_INT >= 31) izinler.add(Manifest.permission.BLUETOOTH_CONNECT);
                    requestPermissions(izinler.toArray(new String[0]), OTOMASYON_ISTEGI);
                });
            }

            @JavascriptInterface
            public String otomasyonDurumu() {
                return Otomasyon.durum(MainActivity.this);
            }

            @JavascriptInterface
            public void dinle() {
                runOnUiThread(() -> sesDinle());
            }

            @JavascriptInterface
            public void konus(String metin, float hiz, float perde) {
                runOnUiThread(() -> seslendir(metin, hiz, perde, false));
            }

            /** Akan cevabın sonraki cümlesi: kesmeden sıraya ekler. */
            @JavascriptInterface
            public void konusEkle(String metin) {
                runOnUiThread(() -> seslendir(metin, sonHiz, sonPerde, true));
            }

            @JavascriptInterface
            public void ayarYaz(String json) {
                Kasa.sakla(MainActivity.this, "ayar_yedek", json);
            }

            @JavascriptInterface
            public String ayarOku() {
                return Kasa.al(MainActivity.this, "ayar_yedek");
            }

            @JavascriptInterface
            public boolean dogalSes() {
                return getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE).getBoolean("dogal_ses", false);
            }

            @JavascriptInterface
            public void sus() {
                runOnUiThread(() -> konusucu.sus());
            }

            @JavascriptInterface
            public void ayarla(String key, String model) {
                getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE).edit().putString("model", model).apply();
                Kasa.sakla(MainActivity.this, "key", key);
            }

            @JavascriptInterface
            public void tarama(boolean uygulamalar, boolean ayarlar, boolean dosyalar) {
                new Thread(() -> {
                    String sonuc;
                    try {
                        sonuc = Guvenlik.tara(MainActivity.this, uygulamalar, ayarlar, dosyalar).toString();
                    } catch (Exception e) {
                        sonuc = "null";
                    }
                    String js = "window.__tarama && window.__tarama(" + sonuc + ");";
                    runOnUiThread(() -> web.evaluateJavascript(js, null));
                }).start();
            }

            @JavascriptInterface
            public void uygulamaTara(String paket) {
                new Thread(() -> {
                    try {
                        ApplicationInfo a = getPackageManager().getApplicationInfo(paket, 0);
                        JSONObject r = Guvenlik.dosya(MainActivity.this, new File(a.sourceDir),
                                a.loadLabel(getPackageManager()).toString(), true);
                        String js = "window.__dosya && window.__dosya(" + r + ");";
                        runOnUiThread(() -> web.evaluateJavascript(js, null));
                    } catch (PackageManager.NameNotFoundException ignored) {
                    }
                }).start();
            }

            @JavascriptInterface
            public boolean otoAcik() {
                return Guvenlik.otoAcik(MainActivity.this);
            }

            @JavascriptInterface
            public void otoTarama(boolean ac) {
                Guvenlik.otoTarama(MainActivity.this, ac);
            }

            @JavascriptInterface
            public void dnsAyari() {
                runOnUiThread(() -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
                    } catch (ActivityNotFoundException ignored) {
                    }
                });
            }

            @JavascriptInterface
            public String uygulamalar() {
                try {
                    return Guvenlik.uygulamalar(MainActivity.this).toString();
                } catch (JSONException e) {
                    return "[]";
                }
            }

            @JavascriptInterface
            public void duvarEngelle(String paket, boolean engel) {
                runOnUiThread(() -> {
                    GuvenlikDuvari.engelle(MainActivity.this, paket, engel);
                    Intent izin = VpnService.prepare(MainActivity.this);
                    if (izin != null) startActivityForResult(izin, DUVAR_ISTEGI);
                    else GuvenlikDuvari.yenile(MainActivity.this);
                });
            }

            @JavascriptInterface
            public void dosyaSec() {
                runOnUiThread(() -> {
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), DOSYA_ISTEGI);
                    } catch (ActivityNotFoundException ignored) {
                    }
                });
            }

            @JavascriptInterface
            public boolean korumaAcik() {
                return Guvenlik.korumaAcik(MainActivity.this);
            }

            @JavascriptInterface
            public void korumaAc() {
                runOnUiThread(() -> {
                    if (Build.VERSION.SDK_INT < 30) {
                        Toast.makeText(MainActivity.this, "Bu özellik Android 11 ve üstünde çalışır.",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE).edit()
                            .putBoolean("indirme_koruma", true)
                            .putLong("indirme_zaman", System.currentTimeMillis()).apply();
                    if (!Environment.isExternalStorageManager()) {
                        startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    }
                });
            }

            @JavascriptInterface
            public void vtAnahtar(String key) {
                String temiz = key.replaceAll("[^A-Za-z0-9]", ""); // kopyalarken gelen boşluk ve tırnaklar
                Kasa.sakla(MainActivity.this, "vt", temiz);
                vtSina();
            }

            @JavascriptInterface
            public boolean vtKayitli() {
                return !Kasa.al(MainActivity.this, "vt").isEmpty();
            }

            /** Kayıtlı anahtarla VirusTotal'a bağlanmayı dener. */
            @JavascriptInterface
            public void vtSina() {
                new Thread(() -> {
                    String sonuc = Guvenlik.vtSina(MainActivity.this);
                    sayfayaYaz("__vt", sonuc);
                }).start();
            }

            @JavascriptInterface
            public void dnsSina() {
                new Thread(() -> {
                    String sonuc = Guvenlik.dnsSina(MainActivity.this);
                    sayfayaYaz("__dns", sonuc);
                }).start();
            }

            @JavascriptInterface
            public void pilMuafiyeti() {
                runOnUiThread(() -> {
                    PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                    if (pm.isIgnoringBatteryOptimizations(getPackageName())) {
                        Toast.makeText(MainActivity.this, "Pil kısıtlaması zaten kapalı.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName())));
                });
            }

            @JavascriptInterface
            public boolean gece() {
                return Ozellikler.gece(MainActivity.this);
            }

            @JavascriptInterface
            public boolean kameraIzni(String komut, String soz) {
                return Komutlar.kameraIzni(komut, soz);
            }

            @JavascriptInterface
            public String ses() {
                return getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE).getString("ses", "Kore");
            }

            // Ana ekran ve Gardiyan kartlarındaki gerçek telefon bilgileri
            @JavascriptInterface
            public String durum() {
                JSONObject d = new JSONObject();
                try {
                    android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo();
                    ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);
                    double gb = 1024.0 * 1024 * 1024;
                    d.put("ramToplam", m.totalMem / gb).put("ramBos", m.availMem / gb);
                    android.os.StatFs s = new android.os.StatFs(Environment.getDataDirectory().getPath());
                    d.put("diskToplam", s.getTotalBytes() / gb).put("diskBos", s.getAvailableBytes() / gb);
                    Intent pil = registerReceiver(null,
                            new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (pil != null) {
                        d.put("sicaklik", pil.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) / 10);
                        d.put("pil", pil.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 0) * 100
                                / Math.max(1, pil.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)));
                    }
                    d.put("ekranKilidi", ((android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE)).isDeviceSecure());
                    int sifre = ((android.app.admin.DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE))
                            .getStorageEncryptionStatus();
                    d.put("sifreli", sifre >= android.app.admin.DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE);
                    d.put("yama", Build.VERSION.SECURITY_PATCH);
                    d.put("kamera", checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED);
                    d.put("mikrofon", checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED);
                    d.put("konum", checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED);
                    d.put("engelli", GuvenlikDuvari.engelliler(MainActivity.this).size());
                    d.put("koruma", Guvenlik.korumaAcik(MainActivity.this));
                    d.put("otoTarama", Guvenlik.otoAcik(MainActivity.this));
                    d.put("dinliyor", DinlemeServisi.calisiyor);
                    d.put("sehir", getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE).getString("sehir", ""));
                    android.net.ConnectivityManager ag =
                            (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                    android.net.NetworkCapabilities n = ag.getNetworkCapabilities(ag.getActiveNetwork());
                    d.put("vpn", n != null && n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN));
                } catch (JSONException | RuntimeException ignored) {
                    // alınamayan bilgi kartta "—" görünür
                }
                return d.toString();
            }

            @JavascriptInterface
            public void kalkanKapat() {
                runOnUiThread(() -> GuvenlikDuvari.kapat(MainActivity.this));
            }

            @JavascriptInterface
            public String hafiza() {
                return Ozellikler.kilitli(MainActivity.this) ? ""
                        : Ozellikler.maskele(Komutlar.notlar(MainActivity.this));
            }

            @JavascriptInterface
            public String komut(String istek) {
                String soz = istek;
                soz = Komutlar.etiket(soz);
                final String soylenen = soz;
                String s = Komutlar.sade(soz);
                if (s.matches(Komutlar.ARKA_PLAN)) {
                    boolean ac = s.matches(".*(aç|başlat|aktif et|etkinleştir)");
                    runOnUiThread(() -> arkaPlan(ac));
                    return ac ? "Arka planda dinliyorum. Nöbetçi demeniz yeterli." : "Arka plan dinleme kapatıldı.";
                }
                String sonuc = komutlar.calistir(soz);
                if (sonuc != null && sonuc.startsWith(Ozellikler.OZET)) {
                    return Ozellikler.ozetle(MainActivity.this, sonuc.substring(Ozellikler.OZET.length()));
                }
                if (!Komutlar.KAMERA.equals(sonuc)) return sonuc;
                runOnUiThread(() -> kameraAc());
                return "-";
            }
        }, "AndroidSes");

        web.setWebChromeClient(new WebChromeClient() { // alert, prompt ve canlı kamera
            // Video yüklenirken WebView'ın gri "oynat" simgesi görünmesin
            @Override
            public android.graphics.Bitmap getDefaultVideoPoster() {
                return android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888);
            }

            @Override
            public void onPermissionRequest(PermissionRequest r) {
                runOnUiThread(() -> {
                    List<String> istenen = Arrays.asList(r.getResources());
                    boolean goruntu = istenen.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE);
                    boolean ses = istenen.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE);
                    String izin = goruntu ? Manifest.permission.CAMERA : Manifest.permission.RECORD_AUDIO;
                    if (!HOST.equals(r.getOrigin().getHost()) || goruntu == ses) {
                        r.deny();
                    } else if (checkSelfPermission(izin) == PackageManager.PERMISSION_GRANTED) {
                        r.grant(r.getResources());
                    } else {
                        kameraTalebi = r;
                        requestPermissions(new String[]{izin}, KAMERA_ISTEGI);
                    }
                });
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript(kopru, null);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (HOST.equals(r.getUrl().getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl()));
                } catch (ActivityNotFoundException ignored) {
                }
                return true;
            }
        });
        web.loadUrl("https://" + HOST + "/assets/index.html");
    }

    private void arkaPlan(boolean ac) {
        getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE).edit().putBoolean("dinle", ac).apply();
        if (ac) dinlemeyiBaslat();
        else stopService(new Intent(this, DinlemeServisi.class));
    }

    private boolean mikrofonIzni() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** İzinler tamamsa arka plan dinleme servisini başlatır, eksikse bir kez ister. */
    private void dinlemeyiBaslat() {
        SharedPreferences p = getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE);
        if (!p.getBoolean("dinle", true)) return;
        if (!mikrofonIzni()) {
            if (izinSorulduMu) return;
            izinSorulduMu = true;
            String[] izinler = Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.RECORD_AUDIO};
            requestPermissions(izinler, 4);
            return;
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
                && !rehberIstendi) {
            rehberIstendi = true;
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 3);
            return;
        }
        if (!DinlemeServisi.calisiyor) startForegroundService(new Intent(this, DinlemeServisi.class));
        if (!Settings.canDrawOverlays(this) && !p.getBoolean("ustte_soruldu", false)) {
            p.edit().putBoolean("ustte_soruldu", true).apply();
            Toast.makeText(this, "Arka plandan uygulama açabilmek için Sentinel'e izin verin.", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } else {
            erisimIste();
        }
    }

    /** Erişilebilirlik iznini bir kez, ne işe yaradığını anlatarak ister. */
    private void erisimIste() {
        SharedPreferences p = getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE);
        if (ErisimServisi.ornek != null || p.getBoolean("erisim_soruldu", false)) return;
        p.edit().putBoolean("erisim_soruldu", true).apply();
        new AlertDialog.Builder(this)
                .setTitle("Telefon kontrolü")
                .setMessage(getString(R.string.erisim_aciklama))
                .setPositiveButton("Ayarları aç",
                        (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .setNegativeButton("Şimdi değil", null)
                .show();
    }

    private void seslendir(String metin, float hiz, float perde, boolean ekle) {
        sonHiz = hiz;
        sonPerde = perde;
        SharedPreferences a = getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE);
        boolean gece = Ozellikler.gece(this);
        konusucu.konus(metin, hiz * a.getFloat("hiz", 1f) * (gece ? 0.9f : 1f), perde * a.getFloat("perde", 1f),
                gece ? 0.4f : 1f, ekle);
    }

    // Widget'taki hava durumu için şehir bir kez sorulur
    private void sehirSor() {
        SharedPreferences a = getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE);
        if (!a.getString("sehir", "").isEmpty() || a.getBoolean("sehir_soruldu", false)) return;
        a.edit().putBoolean("sehir_soruldu", true).apply();
        android.widget.EditText kutu = new android.widget.EditText(this);
        kutu.setSingleLine();
        kutu.setHint("Örnek: İzmir");
        new android.app.AlertDialog.Builder(this)
                .setTitle("Hava durumu için şehriniz")
                .setView(kutu)
                .setPositiveButton("Kaydet", (d, w) -> {
                    String s = kutu.getText().toString().trim();
                    if (s.isEmpty()) return;
                    a.edit().putString("sehir", s).apply();
                    SentinelWidget.yenile(this);
                })
                .setNegativeButton("Şimdi değil", null)
                .show();
    }

    private void sayfayaYaz(String islev, String metin) {
        String js = "window." + islev + " && window." + islev + "(" + JSONObject.quote(metin) + ");";
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    private void servise(String is) {
        if (DinlemeServisi.calisiyor) startService(new Intent(this, DinlemeServisi.class).setAction(is));
    }

    // Widget, güvenlik sayfası, paylaşım ve kamera istekleri
    private void gelenKomut() {
        if (SentinelWidget.DINLE.equals(getIntent().getAction())) { // widget mikrofonu
            getIntent().setAction(Intent.ACTION_MAIN);
            widgetSesi = true;
            sesDinle();
            return;
        }
        if (Guvenlik.SAYFA.equals(getIntent().getAction())) {
            getIntent().setAction(Intent.ACTION_MAIN);
            String tur = getIntent().getStringExtra("tur");
            web.loadUrl("https://" + HOST + "/assets/guvenlik.html" + (tur == null || tur.isEmpty() ? "" : "#" + tur));
            return;
        }
        if (Intent.ACTION_SEND.equals(getIntent().getAction())) { // "Paylaş" menüsünden gelen dosya
            Uri u = getIntent().getParcelableExtra(Intent.EXTRA_STREAM);
            getIntent().setAction(Intent.ACTION_MAIN);
            // Yalnızca başka uygulamanın içerik adresi kabul edilir
            if (u == null || !"content".equals(u.getScheme())
                    || String.valueOf(u.getAuthority()).startsWith(getPackageName())) {
                Toast.makeText(this, "Taranacak bir dosya paylaşılmadı.", Toast.LENGTH_LONG).show();
                return;
            }
            paylasilan = u;
            web.loadUrl("https://" + HOST + "/assets/guvenlik.html#paylas");
            return;
        }
        if (getIntent().getStringExtra("komut") == null) return;
        getIntent().removeExtra("komut");
        kameraAc();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
    }

    @Override
    public void onRequestPermissionsResult(int istek, String[] izinler, int[] sonuc) {
        super.onRequestPermissionsResult(istek, izinler, sonuc);
        if ((istek == 3 || istek == 4) && mikrofonIzni()) dinlemeyiBaslat();
        if (istek == KAMERA_ISTEGI && kameraTalebi != null) {
            if (sonuc.length > 0 && sonuc[0] == PackageManager.PERMISSION_GRANTED) {
                kameraTalebi.grant(kameraTalebi.getResources());
            } else {
                kameraTalebi.deny();
            }
            kameraTalebi = null;
        }
        // Servis yeni izinle konum dinlemeye başlasın
        if (istek == OTOMASYON_ISTEGI && DinlemeServisi.calisiyor) {
            startForegroundService(new Intent(this, DinlemeServisi.class));
        }
    }

    /** Uygulama açılmadan önce ekranda kısa bir animasyon gösterir. */
    void animasyonlaAc(String ad, Runnable ac) {
        runOnUiThread(() -> {
            web.evaluateJavascript("window.__uygulamaAc && window.__uygulamaAc(" + JSONObject.quote(ad) + ");", null);
            web.postDelayed(() -> {
                try {
                    ac.run();
                } catch (RuntimeException e) {
                    Toast.makeText(this, ad + " açılamadı.", Toast.LENGTH_SHORT).show();
                }
            }, 900);
        });
    }

    private android.speech.SpeechRecognizer tanima;

    /** Google penceresi açmadan dinler: yalnızca bip sesi duyulur. */
    private void sessizDinle(Intent i, int deneme) {
        if (tanima != null) tanima.destroy();
        // İkinci denemede doğrudan Google'ın tanıma servisi kullanılır
        android.content.ComponentName google = new android.content.ComponentName(
                "com.google.android.googlequicksearchbox",
                "com.google.android.voicesearch.serviceapi.GoogleRecognitionService");
        boolean googleVar = !getPackageManager().queryIntentServices(
                new Intent("android.speech.RecognitionService").setPackage(google.getPackageName()), 0).isEmpty();
        tanima = deneme > 0 && googleVar
                ? android.speech.SpeechRecognizer.createSpeechRecognizer(this, google)
                : android.speech.SpeechRecognizer.createSpeechRecognizer(this);
        final long basladi = System.currentTimeMillis();
        tanima.setRecognitionListener(new android.speech.RecognitionListener() {
            private boolean bitti;

            private void bitir(Bundle b) {
                if (bitti) return;
                bitti = true;
                ArrayList<String> l = b == null ? null
                        : b.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                servise(DinlemeServisi.DEVAM);
                sesSonucu(l == null || l.isEmpty() ? null : l.get(0));
            }

            @Override
            public void onReadyForSpeech(Bundle b) {
                try {
                    android.media.ToneGenerator t =
                            new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 80);
                    t.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 100);
                    web.postDelayed(t::release, 300);
                } catch (RuntimeException ignored) {
                }
            }

            @Override
            public void onResults(Bundle b) {
                bitir(b);
            }

            @Override
            public void onError(int hata) {
                if (bitti) return;
                // Yeterince dinleyip söz duymadıysa olağan; hemen kapandıysa başka yol dene
                boolean sessizlik = (hata == android.speech.SpeechRecognizer.ERROR_NO_MATCH
                        || hata == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                        && System.currentTimeMillis() - basladi > 4000;
                if (sessizlik) {
                    bitir(null);
                    return;
                }
                bitti = true;
                web.postDelayed(() -> {
                    if (deneme == 0) {
                        sessizDinle(i, 1);
                    } else {
                        Toast.makeText(MainActivity.this, "Sessiz dinleme çalışmadı (hata " + hata
                                + "), Google penceresi açılıyor.", Toast.LENGTH_LONG).show();
                        pencereyleDinle(i);
                    }
                }, 500);
            }

            @Override
            public void onBeginningOfSpeech() {
            }

            @Override
            public void onRmsChanged(float r) {
            }

            @Override
            public void onBufferReceived(byte[] b) {
            }

            @Override
            public void onEndOfSpeech() {
            }

            @Override
            public void onPartialResults(Bundle b) {
            }

            @Override
            public void onEvent(int tur, Bundle b) {
            }
        });
        // Arka plan dinleme mikrofonu bıraksın
        android.speech.SpeechRecognizer bu = tanima;
        web.postDelayed(() -> {
            if (bu == tanima) bu.startListening(i);
        }, 450);
    }

    private void sesDinle() {
        konusucu.sus();
        servise(DinlemeServisi.BEKLET); // mikrofonu Google penceresine bırak
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
        if (mikrofonIzni() && android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            sessizDinle(i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName()), 0);
            return;
        }
        pencereyleDinle(i);
    }

    private void pencereyleDinle(Intent i) {
        try {
            startActivityForResult(i, SES_ISTEGI);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Telefonda ses tanıma bulunamadı (Google uygulaması gerekli).", Toast.LENGTH_LONG).show();
            servise(DinlemeServisi.DEVAM);
            sesSonucu(null);
        }
    }

    private void kameraAc() {
        web.loadUrl("https://" + HOST + "/assets/kamera.html");
    }

    @Override
    protected void onActivityResult(int istek, int sonuc, Intent veri) {
        super.onActivityResult(istek, sonuc, veri);
        if (istek == DUVAR_ISTEGI) {
            if (sonuc == RESULT_OK) GuvenlikDuvari.yenile(this);
            else Toast.makeText(this, "VPN izni verilmeden güvenlik duvarı çalışmaz.", Toast.LENGTH_LONG).show();
            return;
        }
        if (istek == DOSYA_ISTEGI) {
            if (sonuc == RESULT_OK && veri != null && veri.getData() != null) dosyaIncele(veri.getData());
            return;
        }
        if (istek != SES_ISTEGI) return;
        servise(DinlemeServisi.DEVAM);
        ArrayList<String> liste = veri == null ? null
                : veri.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        sesSonucu(sonuc == RESULT_OK && liste != null && !liste.isEmpty() ? liste.get(0) : null);
    }

    private void dosyaIncele(Uri uri) {
        new Thread(() -> {
            String ad = "Seçilen dosya";
            try (Cursor k = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                    null, null, null)) {
                if (k != null && k.moveToFirst() && k.getString(0) != null) ad = k.getString(0);
            }
            File kopya = new File(getCacheDir(), "kontrol.apk");
            JSONObject r;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(kopya)) {
                byte[] tampon = new byte[65536];
                for (int n; (n = in.read(tampon)) > 0; ) out.write(tampon, 0, n);
                out.close();
                r = Guvenlik.dosya(this, kopya, ad, true);
            } catch (IOException | RuntimeException e) {
                return;
            } finally {
                kopya.delete();
            }
            String js = "window.__dosya && window.__dosya(" + r + ");";
            runOnUiThread(() -> web.evaluateJavascript(js, null));
        }).start();
    }

    private void sesSonucu(String metin) {
        String deger = metin == null ? "null" : JSONObject.quote(metin);
        if (widgetSesi) { // sayfadaki mikrofona basılmadı, sözü doğrudan komut kutusuna gönder
            widgetSesi = false;
            if (metin != null) {
                web.evaluateJavascript("(function(){var g=document.getElementById('cmdInput');"
                        + "if(g&&window.sendCmd){g.value=" + deger + ";window.sendCmd();}})();", null);
            }
            return;
        }
        web.evaluateJavascript("window.__sesSonucu && window.__sesSonucu(" + deger + ");", null);
    }

    @Override
    protected void onDestroy() {
        konusucu.kapat();
        if (tanima != null) tanima.destroy();
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        super.onPause();
        web.evaluateJavascript("window.__durdur && window.__durdur()", null); // kamerayı bırak
        web.onPause(); // arka planda video sesi devam etmesin
        duraklamaZamani = System.currentTimeMillis();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Videomuz dururken ses varsa başka bir uygulama çalıyordur
        if (System.currentTimeMillis() - duraklamaZamani > 2000) {
            Komutlar.muzikDurumu(((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).isMusicActive());
        }
        web.onResume();
        web.evaluateJavascript("window.__sahneDevam && window.__sahneDevam()", null);
        web.evaluateJavascript("window.__devam && window.__devam()", null);
        dinlemeyiBaslat();
        sehirSor();
        SentinelWidget.yenile(this);
        gelenKomut();
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
