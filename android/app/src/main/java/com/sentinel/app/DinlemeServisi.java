package com.sentinel.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.Base64;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.BatteryManager;
import android.os.Bundle;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.StorageService;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.Scanner;

/** Arka planda uyandırma kelimesini bekler. Ses tanıma telefonda, internetsiz yapılır. */
public class DinlemeServisi extends Service implements Mikrofon.Dinleyen {
    static final String DURDUR = "durdur";
    static final String BEKLET = "beklet";
    static final String DEVAM = "devam";
    static final String SIMDI = "simdi"; // widget mikrofonu
    static final String AYAR = "sentinel";
    private static final int BILDIRIM = 1;

    static volatile boolean calisiyor;

    private final Handler ana = new Handler(Looper.getMainLooper());
    private Model model;
    private Mikrofon dinleyici;
    private boolean cozuluyor; // söylenen ses yazıya çevriliyor
    private TextToSpeech tts;
    private Komutlar komutlar;
    private long komutSuresi; // bu ana kadar söylenen söz komut sayılır
    private boolean bekletildi;
    private boolean konusuyor;
    private boolean bitti;
    private boolean bipCalindi;
    private final Runnable konusmaZamanAsimi = this::konusmaBitti;

    @Override
    public void onCreate() {
        super.onCreate();
        calisiyor = true;
        ornek = this;
        komutlar = new Komutlar(this);
        otomasyon = new Otomasyon(this);
        IntentFilter paket = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        paket.addDataScheme("package");
        ContextCompat.registerReceiver(this, kurulum, paket, ContextCompat.RECEIVER_EXPORTED);
        ttsKur();
    }

    static volatile DinlemeServisi ornek;
    private Otomasyon otomasyon;
    private boolean ttsHazir;
    private String sonMetin = "";
    private final ArrayDeque<String> sira = new ArrayDeque<>();
    private final Runnable sesGelmedi = this::yedekSes;

    private final BroadcastReceiver kurulum = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (i.getBooleanExtra(Intent.EXTRA_REPLACING, false) || i.getData() == null) return;
            String paket = i.getData().getSchemeSpecificPart();
            new Thread(() -> {
                String sonuc = Guvenlik.yeniUygulama(getApplicationContext(), paket);
                if (sonuc != null) duyur(getApplicationContext(), sonuc);
            }).start();
        }
    };

    /** Herhangi bir yerden sesli duyuru. Konuşma sürüyorsa sıraya alır. */
    static void duyur(Context c, String metin) {
        new Handler(Looper.getMainLooper()).post(() -> {
            DinlemeServisi s = ornek;
            if (s == null || s.bitti) Toast.makeText(c.getApplicationContext(), metin, Toast.LENGTH_LONG).show();
            else if (s.konusuyor || s.bekletildi) {
                if (s.sira.size() < 5) s.sira.add(metin);
            } else s.soyle(metin);
        });
    }

    private void ttsKur() {
        ttsHazir = false;
        tts = new TextToSpeech(this, d -> {
            if (d != TextToSpeech.SUCCESS) return;
            // Türkçe ses yüklü değilse Gemini sesi kullanılır
            int dil = tts.setLanguage(new Locale("tr", "TR"));
            tts.setAudioAttributes(konusmaSesi());
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String id) {
                    ana.post(() -> ana.removeCallbacks(sesGelmedi));
                }

                @Override
                public void onDone(String id) {
                    ana.post(() -> sozBitti());
                }

                @Override
                public void onError(String id) {
                    ana.post(() -> yedekSes());
                }
            });
            ttsHazir = dil != TextToSpeech.LANG_MISSING_DATA && dil != TextToSpeech.LANG_NOT_SUPPORTED;
        });
    }

    private int dakikaSayaci;
    private boolean pilUyarildi;

    // Saatli rutin, düşük pil ve fiyat alarmı. Arka plan dinleme açıkken çalışır.
    private final Runnable nobet = new Runnable() {
        @Override
        public void run() {
            if (bitti) return;
            ana.postDelayed(this, 30000);
            if (bekletildi || konusuyor) return;
            for (String ad : Ozellikler.saatiGelenler(DinlemeServisi.this)) {
                String sonuc = Ozellikler.rutinCalistir(komutlar, DinlemeServisi.this, ad);
                if (!sonuc.equals("-")) soyle(sonuc);
            }
            BatteryManager b = (BatteryManager) getSystemService(Context.BATTERY_SERVICE);
            int pil = b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            if (pil > 25 || b.isCharging()) pilUyarildi = false;
            else if (pil <= 15 && !pilUyarildi) {
                pilUyarildi = true;
                soyle("Efendim, pil yüzde " + pil + ". Şarja takmanızı öneririm.");
            }
            new Thread(() -> {
                String oto = Guvenlik.otomatik(DinlemeServisi.this);
                if (oto != null) ana.post(() -> {
                    if (!bitti) soyle(oto);
                });
                String tehlike = Guvenlik.indirilenler(DinlemeServisi.this);
                if (tehlike != null) ana.post(() -> {
                    if (!bitti) soyle(tehlike);
                });
            }).start();
            if (dakikaSayaci++ % 10 == 0) { // beş dakikada bir
                new Thread(() -> {
                    String uyari = Ozellikler.fiyatKontrol(DinlemeServisi.this);
                    if (uyari != null) ana.post(() -> {
                        if (!bitti) soyle(uyari);
                    });
                }).start();
            }
        }
    };

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String is = i == null ? null : i.getAction();
        if (DURDUR.equals(is)) {
            getSharedPreferences(AYAR, MODE_PRIVATE).edit().putBoolean("dinle", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (BEKLET.equals(is) || DEVAM.equals(is)) {
            bekletildi = BEKLET.equals(is);
            duraklat();
            if (!bekletildi && !konusuyor && !sira.isEmpty()) soyle(sira.poll());
            return START_NOT_STICKY;
        }
        if (SIMDI.equals(is)) {
            bildirimGoster("Dinliyorum...");
            // Arka plan dinleme kapalıysa bu tek seferlik: cevaptan sonra servis kapanır
            tekSefer = !getSharedPreferences(AYAR, MODE_PRIVATE).getBoolean("dinle", true);
            simdiDinle();
            if (tekSefer || model != null) return START_NOT_STICKY;
        } else {
            tekSefer = false;
            ana.removeCallbacks(bosKapat);
        }
        bildirimGoster("Hazırlanıyor...");
        otomasyon.baslat();
        ana.removeCallbacks(nobet);
        ana.postDelayed(nobet, 15000);
        if (model == null) {
            StorageService.unpack(this, "model-tr", "model",
                    m -> {
                        if (bitti) return;
                        model = m;
                        dinlemeyeBasla();
                    },
                    e -> bildirimGoster("Ses modeli açılamadı: " + e.getMessage()));
        }
        return START_NOT_STICKY;
    }

    private android.speech.SpeechRecognizer simdi;
    private boolean tekSefer, simdiDinliyor;
    private long sonIs;

    /** Widget'tan: uyandırma kelimesi beklemeden bir komut dinler. */
    private void simdiDinle() {
        if (simdiDinliyor) return;
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            soyle("Telefonda ses tanıma bulunamadı.");
            bosBekle();
            return;
        }
        simdiDinliyor = true;
        bekletildi = false;
        sira.clear();
        if (tts != null) tts.stop();
        konusuyor = false;
        ana.removeCallbacks(konusmaZamanAsimi);
        ana.removeCallbacks(bosKapat);
        odakIste(); // çalan müzik dinlerken kısılsın
        ana.removeCallbacks(mikrofonAc);
        mikrofonKapat();
        if (simdi != null) simdi.destroy();
        simdi = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
        simdi.setRecognitionListener(new android.speech.RecognitionListener() {
            private boolean oldu;

            private void sonuc(Bundle b) {
                if (oldu || bitti) return;
                oldu = true;
                simdiDinliyor = false;
                odakBirak();
                java.util.ArrayList<String> l = b == null ? null
                        : b.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                duraklat();
                if (l == null || l.isEmpty()) {
                    soyle("Sizi duyamadım.");
                } else {
                    bildirimGoster("Duydum: " + l.get(0));
                    isle(l.get(0));
                }
                bosBekle();
            }

            @Override public void onReadyForSpeech(Bundle b) { bip(); }
            @Override public void onResults(Bundle b) { sonuc(b); }
            @Override public void onError(int hata) { sonuc(null); }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float r) { }
            @Override public void onBufferReceived(byte[] b) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle b) { }
            @Override public void onEvent(int tur, Bundle b) { }
        });
        android.speech.SpeechRecognizer bu = simdi;
        // Arka plan mikrofonu bıraksın
        ana.postDelayed(() -> {
            if (bu == simdi) bu.startListening(new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                            android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                    .putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName()));
        }, 250);
    }

    private void bosBekle() {
        sonIs = System.currentTimeMillis();
        ana.removeCallbacks(bosKapat);
        if (tekSefer) ana.postDelayed(bosKapat, 2000);
    }

    // Tek seferlik dinlemede iş bitince servis kapanır
    private final Runnable bosKapat = new Runnable() {
        @Override
        public void run() {
            if (bitti || !tekSefer) return;
            if (konusuyor || simdiDinliyor) sonIs = System.currentTimeMillis();
            else if (Komutlar.onayBekliyor() && System.currentTimeMillis() - sonIs > 1000) {
                simdiDinle(); // "evet / hayır" için yeniden dinle
                return;
            } else if (System.currentTimeMillis() - sonIs > 15000) { // internetten cevap bekleme payı
                stopSelf();
                return;
            }
            ana.postDelayed(this, 1000);
        }
    };

    private void dinlemeyeBasla() {
        duraklat();
        if (!konusuyor && !bekletildi && dinleyici != null) bildirimGoster("\"Nöbetçi\" deyin, dinliyorum.");
    }

    /** Konuşurken ya da bekletilirken mikrofon tamamen kapatılır, sonra yeniden açılır. */
    private void duraklat() {
        ana.removeCallbacks(mikrofonAc);
        if (bekletildi || konusuyor || simdiDinliyor) mikrofonKapat();
        else if (dinleyici == null) ana.postDelayed(mikrofonAc, 250);
    }

    private final Runnable mikrofonAc = this::mikrofonAc;

    private void mikrofonAc() {
        if (bitti || bekletildi || konusuyor || simdiDinliyor || model == null || dinleyici != null) return;
        try {
            if (tanima == null) tanima = new Recognizer(model, 16000f);
            tanima.reset();
            dinleyici = new Mikrofon(tanima, this);
        } catch (Exception e) {
            mikrofonKapat();
            bildirimGoster("Mikrofon açılamadı, yeniden denenecek.");
            ana.postDelayed(mikrofonAc, 3000);
        }
    }

    private void mikrofonKapat() {
        if (dinleyici == null) return;
        dinleyici.kapat();
        dinleyici = null;
    }

    private Recognizer tanima;
    private AudioFocusRequest odak;

    private static AudioAttributes konusmaSesi() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
    }

    // Çalan müzik ya da video konuşma süresince kısılır
    private void odakIste() {
        if (odak != null) return;
        odak = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(konusmaSesi()).build();
        ((AudioManager) getSystemService(AUDIO_SERVICE)).requestAudioFocus(odak);
    }

    private void odakBirak() {
        if (odak == null) return;
        ((AudioManager) getSystemService(AUDIO_SERVICE)).abandonAudioFocusRequest(odak);
        odak = null;
    }

    private void bildirimGoster(String metin) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("dinleme", "Arka plan dinleme",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent ac = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent dur = PendingIntent.getService(this, 1,
                new Intent(this, DinlemeServisi.class).setAction(DURDUR), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "dinleme")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Sentinel")
                .setContentText(metin)
                .setContentIntent(ac)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Durdur", dur).build())
                .build();
        if (Build.VERSION.SDK_INT >= 30) {
            int tur = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            try {
                startForeground(BILDIRIM, n, Otomasyon.konumIzni(this)
                        ? tur | ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : tur);
            } catch (SecurityException e) {
                startForeground(BILDIRIM, n, tur);
            }
        } else {
            startForeground(BILDIRIM, n);
        }
    }

    // Hemen yapılabilecek kısa komutlar için internete sorulmaz
    private static final String KESIN = "(saat kaç|feneri (aç|kapat)|pil kaç|sesi (aç|kıs)|geri|ana ekrana dön|evet|hayır|iptal|(wifi|vayfay|bluetooth|blutut)( ayarları| ayarlarını)? (aç|kapat))";

    @Override
    public void duyuldu(String soz, byte[] ses) {
        if (bitti || bekletildi || konusuyor || cozuluyor) return;
        bildirimGoster("Duydum: " + soz);
        bipCalindi = false;
        String komut = uyandirmadanSonra(soz);
        if (komut != null && komut.isEmpty()) {
            komutSuresi = System.currentTimeMillis() + 10000;
            soyle("Efendim?");
            return;
        }
        if (komut == null) {
            if (System.currentTimeMillis() >= komutSuresi) return;
            komut = soz;
        }
        bip(); // söz bitti, işlem başlıyor
        if (komut.matches(KESIN) || komutlar.bilinenAcma(komut)) {
            isle(komut);
            return;
        }
        // Küçük model yabancı adları duyamıyor: sesin kendisini yazıya çevirt
        String tahmin = komut;
        cozuluyor = true;
        komutSuresi = 0;
        bildirimGoster("Anlıyorum...");
        new Thread(() -> {
            String yazi = yaziyaCevir(ses);
            ana.post(() -> {
                cozuluyor = false;
                if (bitti) return;
                String son = tahmin;
                if (yazi != null) {
                    String sonrasi = uyandirmadanSonra(yazi);
                    son = sonrasi != null ? sonrasi : yazi;
                }
                if (son.isEmpty()) {
                    komutSuresi = System.currentTimeMillis() + 10000;
                    soyle("Efendim?");
                } else {
                    bildirimGoster("Duydum: " + son);
                    isle(son);
                }
            });
        }).start();
    }

    /** Başarısız olursa null; o zaman telefondaki tanımanın sonucu kullanılır. */
    private String yaziyaCevir(byte[] wav) {
        String key = Kasa.al(this, "key");
        if (key.isEmpty()) return null;
        HttpURLConnection h = null;
        try {
            JSONArray parcalar = new JSONArray()
                    .put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "audio/wav")
                            .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))))
                    .put(new JSONObject().put("text", "Bu Türkçe bir sesli telefon komutu. Duyduğunu aynen yaz. "
                            + "Uygulama adlarını doğru yazımıyla yaz (Facebook, YouTube, WhatsApp, Instagram). "
                            + "Cevap verme, yalnızca söylenen sözü yaz. Söz yoksa boş bırak."));
            JSONObject govde = new JSONObject()
                    .put("contents", new JSONArray().put(new JSONObject().put("parts", parcalar)))
                    .put("generationConfig", new JSONObject().put("maxOutputTokens", 100));
            h = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                    + "gemini-3.5-flash-lite:generateContent").openConnection();
            h.setConnectTimeout(4000);
            h.setReadTimeout(6000);
            h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type", "application/json");
            h.setRequestProperty("x-goog-api-key", key);
            h.setDoOutput(true);
            try (OutputStream o = h.getOutputStream()) {
                o.write(govde.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (h.getResponseCode() != 200) return null;
            String yanit;
            try (InputStream in = h.getInputStream()) {
                yanit = new Scanner(in, "UTF-8").useDelimiter("\\A").next();
            }
            String yazi = new JSONObject(yanit).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).optString("text").trim()
                    .replaceAll("^[\"“]+|[\"”.!]+$", "");
            return yazi.isEmpty() ? null : yazi;
        } catch (Exception e) {
            return null;
        } finally {
            if (h != null) h.disconnect();
        }
    }

    /** Uyandırma kelimesi yoksa null, varsa ondan sonraki söz. Küçük duyma hatalarını kabul eder. */
    private static String uyandirmadanSonra(String soz) {
        String[] k = soz.split("\\s+");
        int enIyi = 9, son = 0;
        for (int i = 0; i < k.length; i++) {
            String birlesik = "";
            for (int j = i; j < k.length && j < i + 3; j++) {
                birlesik += k[j].replace('ı', 'i');
                int a = fark(birlesik, "sentinel");
                int b = fark(birlesik, "nöbetçi");
                int puan = a <= 2 ? a : b <= 1 ? b : 9;
                if (puan < enIyi) {
                    enIyi = puan;
                    son = j + 1;
                }
            }
        }
        if (enIyi == 9) return null;
        StringBuilder kalan = new StringBuilder();
        for (int i = son; i < k.length; i++) kalan.append(k[i]).append(' ');
        return kalan.toString().trim();
    }

    private static int fark(String a, String b) {
        int[] d = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int capraz = d[0];
            d[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int eski = d[j];
                d[j] = Math.min(Math.min(d[j] + 1, d[j - 1] + 1),
                        capraz + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                capraz = eski;
            }
        }
        return d[b.length()];
    }

    private void bip() {
        try {
            ToneGenerator t = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
            t.startTone(ToneGenerator.TONE_PROP_BEEP, 100);
            ana.postDelayed(t::release, 400);
        } catch (RuntimeException ignored) {
        }
    }

    private void isle(String soz) {
        komutSuresi = 0;
        String sonuc = komutlar.calistir(soz);
        if (sonuc == null) {
            geminiyeSor(soz);
        } else {
            sonucuUygula(sonuc, soz);
        }
    }

    private void sonucuUygula(String sonuc, String soz) {
        if (Komutlar.KAMERA.equals(sonuc)) {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("komut", soz));
        } else if (sonuc.startsWith(Ozellikler.OZET)) {
            String tur = sonuc.substring(Ozellikler.OZET.length());
            new Thread(() -> {
                String ozet = Ozellikler.ozetle(this, tur);
                ana.post(() -> {
                    if (!bitti) soyle(ozet);
                });
            }).start();
        } else if (!sonuc.equals("-") && !(sonuc.equals(Komutlar.ACILDI) && !Settings.canDrawOverlays(this))) {
            // Onay sorulduysa uyandırma kelimesi olmadan cevap beklenir
            if (Komutlar.onayBekliyor()) komutSuresi = System.currentTimeMillis() + 15000;
            soyle(sonuc);
        } else if (!Settings.canDrawOverlays(this)) {
            soyle("Arka plandan uygulama açmak için diğer uygulamaların üzerinde gösterme iznini verin.");
        }
    }

    private void soyle(String metin) {
        konusuyor = true;
        sonMetin = metin;
        bekleyenSoz = 1;
        duraklat();
        // Konuşma motoru bitti haberini vermezse dinleme takılı kalmasın
        ana.removeCallbacks(konusmaZamanAsimi);
        ana.postDelayed(konusmaZamanAsimi, 8000 + metin.length() * 120L);
        bildirimGoster("Cevap (ses %" + sesAc() + (ttsHazir ? "" : ", Gemini sesi") + "): " + metin);
        odakIste();
        SharedPreferences a = getSharedPreferences(AYAR, MODE_PRIVATE);
        Bundle ses = new Bundle();
        if (Ozellikler.gece(this)) ses.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0.4f);
        if (ttsHazir) {
            tts.setSpeechRate(a.getFloat("hiz", 1f));
            tts.setPitch(a.getFloat("perde", 1f));
        }
        ana.removeCallbacks(sesGelmedi);
        if (ttsHazir && tts.speak(metin, TextToSpeech.QUEUE_FLUSH, ses, "cevap") == TextToSpeech.SUCCESS) {
            ana.postDelayed(sesGelmedi, 3500);
        } else {
            yedekSes();
        }
    }

    // Medya sesi çok kısıksa cevap duyulmaz
    private int sesAc() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        int enCok = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < enCok / 3) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, enCok / 2, 0);
        }
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / enCok;
    }

    /** Telefonun konuşma motoru ses vermezse Gemini sesiyle okur, motoru da yeniden kurar. */
    private void yedekSes() {
        ana.removeCallbacks(sesGelmedi);
        if (!konusuyor || bitti) return;
        akisKesildi = true;
        tts.shutdown();
        ttsKur();
        String metin = sonMetin;
        ana.removeCallbacks(konusmaZamanAsimi);
        ana.postDelayed(konusmaZamanAsimi, 40000 + metin.length() * 120L);
        new Thread(() -> {
            byte[] pcm = geminiSesi(this, metin);
            if (pcm == null) {
                ana.post(() -> {
                    bildirimGoster("Ses çıkarılamadı. Cevap: " + metin);
                    konusmaBitti();
                });
                return;
            }
            AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, 24000, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, pcm.length, AudioTrack.MODE_STATIC);
            t.write(pcm, 0, pcm.length);
            t.play();
            ana.postDelayed(() -> {
                t.release();
                konusmaBitti();
            }, pcm.length / 48L + 300); // saniyede 48000 bayt
        }).start();
    }

    static byte[] geminiSesi(Context c, String metin) {
        String key = Kasa.al(c, "key");
        if (key.isEmpty()) return null;
        HttpURLConnection h = null;
        try {
            String ses = c.getSharedPreferences(AYAR, Context.MODE_PRIVATE).getString("ses", "Kore");
            JSONObject govde = new JSONObject()
                    .put("contents", new JSONArray().put(parca(metin).put("role", "user")))
                    .put("generationConfig", new JSONObject()
                            .put("responseModalities", new JSONArray().put("AUDIO"))
                            .put("speechConfig", new JSONObject().put("voiceConfig", new JSONObject()
                                    .put("prebuiltVoiceConfig", new JSONObject().put("voiceName", ses)))));
            h = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                    + "gemini-3.8-flash-tts:generateContent").openConnection();
            h.setConnectTimeout(10000);
            h.setReadTimeout(30000);
            h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type", "application/json");
            h.setRequestProperty("x-goog-api-key", key);
            h.setDoOutput(true);
            try (OutputStream o = h.getOutputStream()) {
                o.write(govde.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (h.getResponseCode() != 200) return null;
            String yanit;
            try (InputStream in = h.getInputStream()) {
                yanit = new Scanner(in, "UTF-8").useDelimiter("\\A").next();
            }
            String veri = new JSONObject(yanit).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                    .getJSONObject("inlineData").getString("data");
            return Base64.decode(veri, Base64.DEFAULT);
        } catch (Exception e) {
            return null;
        } finally {
            if (h != null) h.disconnect();
        }
    }

    private void konusmaBitti() {
        ana.removeCallbacks(konusmaZamanAsimi);
        ana.removeCallbacks(sesGelmedi);
        if (!konusuyor) return;
        konusuyor = false;
        odakBirak();
        if (komutSuresi > 0) komutSuresi = System.currentTimeMillis() + 10000;
        duraklat();
        if (!bitti && !bekletildi && !sira.isEmpty()) soyle(sira.poll());
    }

    private volatile int akisSayisi;
    private boolean akisSuruyor, akisKesildi;
    private int bekleyenSoz;
    private final StringBuilder akisOkunan = new StringBuilder();

    // "[KOMUT:X]" yazımını "KOMUT: X" biçimine getirir
    private static String etiketsiz(String cevap) {
        return cevap.replaceFirst("^\\s*\\[KOMUT:\\s*([^\\]\n]+)\\]", "KOMUT: $1");
    }

    static boolean guncelMi(String soz) {
        return soz.toLowerCase(new Locale("tr", "TR")).matches(
                ".*(haber|maç|skor|puan durumu|borsa|dolar|euro|altın|bitcoin|fiyat|kaç lira|hava|bugün|dün|yarın|güncel|son dakika|şu an|en son|yeni çıkan|kim kazandı|başkan|seçim|deprem|internet).*");
    }

    /** Son tamamlanmış cümlenin bittiği yer. */
    private static int cumleSonu(String t) {
        for (int i = t.length() - 2; i > 0; i--) {
            if (".!?…".indexOf(t.charAt(i)) >= 0 && Character.isWhitespace(t.charAt(i + 1))) return i + 1;
        }
        return 0;
    }

    private void akisBaslat() {
        akisSayisi = 0;
        akisSuruyor = false;
        akisKesildi = false;
        akisOkunan.setLength(0);
    }

    private void akisCumlesi(String cumle) {
        if (bitti || akisKesildi) return;
        akisOkunan.append(cumle).append(' ');
        if (!akisSuruyor) {
            if (!ttsHazir || bekletildi) { // sonunda tek parça okunur
                akisKesildi = true;
                akisOkunan.setLength(0);
                return;
            }
            akisSuruyor = true;
            soyle(cumle);
            return;
        }
        if (!konusuyor || !ttsHazir) return;
        sonMetin = akisOkunan.toString();
        bildirimGoster("Cevap: " + sonMetin);
        ana.removeCallbacks(konusmaZamanAsimi);
        ana.postDelayed(konusmaZamanAsimi, 8000 + sonMetin.length() * 120L);
        Bundle ses = new Bundle();
        if (Ozellikler.gece(this)) ses.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0.4f);
        if (tts.speak(cumle, TextToSpeech.QUEUE_ADD, ses, "cevap") == TextToSpeech.SUCCESS) bekleyenSoz++;
    }

    private void akisBitir(String tam) {
        boolean okundu = akisSuruyor && !akisKesildi;
        akisSuruyor = false;
        if (!okundu) {
            if (tam != null) duyur(this, tam);
        } else if (konusuyor && bekleyenSoz <= 0) {
            konusmaBitti();
        }
    }

    // Bir cümle bitti; sırada cümle yoksa ve cevap tamamlandıysa dinlemeye dön
    private void sozBitti() {
        if (--bekleyenSoz <= 0 && !akisSuruyor) konusmaBitti();
    }

    private void geminiyeSor(String soz) {
        SharedPreferences p = getSharedPreferences(AYAR, MODE_PRIVATE);
        String key = Kasa.al(this, "key");
        if (key.isEmpty()) {
            soyle("Önce ayarlardan Gemini anahtarını kaydedin.");
            return;
        }
        String secili = p.getString("model", "gemini-helium");
        // Hız için önce Flash-Lite; kullanıcı Pro seçtiyse ona uyulur
        String[] modeller = secili.contains("pro") ? new String[]{secili, "gemini-3.5-flash-lite"}
                : new String[]{"gemini-3.5-flash-lite", secili, "gemini-3.8-flash"};
        boolean guncel = guncelMi(soz);
        akisBaslat();
        new Thread(() -> {
            String cevap = null;
            boolean webden = false;
            for (String ad : modeller) {
                String[] y = istek(ad, key, soz, guncel);
                if (y == null && guncel && akisSayisi == 0) y = istek(ad, key, soz, false);
                if (y != null) {
                    cevap = y[0];
                    webden = y[1] != null;
                    break;
                }
                if (akisSayisi > 0) break; // yarıda kaldıysa baştan okuma
            }
            final boolean web = webden;
            final String c = cevap;
            ana.post(() -> {
                if (bitti) return;
                if (akisSayisi > 0) {
                    akisBitir(c);
                } else if (c == null) {
                    soyle("Gemini'ye bağlanamadım.");
                } else if (!web && etiketsiz(c).regionMatches(true, 0, "KOMUT:", 0, 6)) {
                    String komut = etiketsiz(c).substring(6).split("\n")[0].trim();
                    String sonuc = Komutlar.onaySozu(komut) || !Komutlar.kameraIzni(komut, soz) ? null
                            : komutlar.calistir(komut);
                    if (sonuc == null) soyle("Bunu henüz yapamıyorum.");
                    else sonucuUygula(sonuc, komut);
                } else {
                    soyle(c);
                }
            });
        }).start();
    }

    private String[] istek(String ad, String key, String soz, boolean arama) {
        HttpURLConnection h = null;
        try {
            String talimat = "Sen Sentinel adlı sesli asistansın. Türkçe, kısa ve doğal konuş, markdown kullanma. Kullanıcıya Efendim diye hitap et; kısa, net, zeki ve hafif esprili cevap ver. Ayrıntı istenmedikçe en fazla 2 cümle kur. "
                    + "Söz ses tanımadan geliyor, küçük hatalar olabilir. Kullanıcı telefonda bir işlem isterse "
                    + "yalnızca tek satır 'KOMUT: ...' yaz. Kalıplar: 'youtube aç', 'feneri aç', 'feneri kapat', "
                    + "'7:30 alarm kur', '5 dakikalık zamanlayıcı kur', 'sesi aç', 'sesi yüzde 50 yap', "
                    + "'parlaklığı yüzde 30 yap', 'tarkan çal', 'müziği durdur', 'sonraki şarkı', 'pil kaç', "
                    + "'geri', 'son uygulamalar', 'bildirimleri aç', 'hızlı ayarlar', 'ekranı kilitle', 'ekran görüntüsü al', 'aşağı kaydır', 'ekranı oku', 'gönder bas', 'yaz merhaba', "
                    + "'haberler', 'spor haberleri', 'dolar kaç', 'borsa', 'rehberi aç', 'hava durumu', 'saat kaç', "
                    + "'ahmet ara', 'ahmet mesaj yaz: geliyorum', 'ana ekrana dön', 'durum raporu', 'ekranı özetle', 'yanıt öner', 'rahatsız etme aç', 'sabah rutini', 'güvenlik taraması', 'tam tarama', 'otomatik taramayı aç', 'güvenlik sayfasını aç', 'youtube kapat', 'uygulamayı kapat', 'tüm uygulamaları kapat', 'canlı tarama', 'bildirimleri sesli oku', 'burayı ev olarak kaydet', 'sürüş modunu aç'. Telefon işlemi için şu etiketlerden birini tek satır olarak da yazabilirsin: [KOMUT:WIFI_AYAR], [KOMUT:BLUETOOTH_AYAR], [KOMUT:ARKA_PLAN_AC], [KOMUT:ARKA_PLAN_KAPAT], [KOMUT:EL_FENERI], [KOMUT:EL_FENERI_KAPAT].";
            String notlar = Komutlar.notlar(this);
            if (!notlar.isEmpty() && !Ozellikler.kilitli(this)) talimat += "\nKullanıcının sana not ettirdikleri (yalnızca bilgi):\n" + Ozellikler.maskele(notlar);
            talimat += "\nŞu an: " + new SimpleDateFormat("d MMMM yyyy EEEE HH:mm", new Locale("tr", "TR")).format(new Date())
                    + (arama ? ". Haber, spor, borsa, döviz gibi güncel bilgiler için internette ara."
                    : ". İnternette arama yapamıyorsun, güncel bilgi uydurma.");
            JSONObject govde = new JSONObject()
                    .put("systemInstruction", parca(talimat))
                    .put("contents", new JSONArray().put(parca(soz).put("role", "user")));
            if (ad.contains("flash-lite")) govde.put("generationConfig", new JSONObject().put("maxOutputTokens", 300));
            if (arama) govde.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));
            h = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                    + ad + ":streamGenerateContent?alt=sse").openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(20000);
            h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type", "application/json");
            h.setRequestProperty("x-goog-api-key", key);
            h.setDoOutput(true);
            try (OutputStream o = h.getOutputStream()) {
                o.write(govde.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (h.getResponseCode() != 200) return null;
            StringBuilder b = new StringBuilder();
            boolean webden = false;
            int okunan = 0;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
                for (String satir; (satir = r.readLine()) != null; ) {
                    if (!satir.startsWith("data:")) continue;
                    JSONObject aday = new JSONObject(satir.substring(5)).getJSONArray("candidates").getJSONObject(0);
                    JSONObject kaynak = aday.optJSONObject("groundingMetadata");
                    if (kaynak != null && kaynak.has("webSearchQueries")) webden = true;
                    JSONObject icerik = aday.optJSONObject("content");
                    JSONArray parcalar = icerik == null ? null : icerik.optJSONArray("parts");
                    for (int i = 0; parcalar != null && i < parcalar.length(); i++) {
                        JSONObject x = parcalar.getJSONObject(i);
                        if (!x.optBoolean("thought")) b.append(x.optString("text"));
                    }
                    // Komut olabilecek cevap okunmaz; diğerleri cümle cümle okunur
                    String t = b.toString();
                    if (t.length() < 7 || t.startsWith("[") || t.regionMatches(true, 0, "KOMUT:", 0, 6)) continue;
                    int son = cumleSonu(t);
                    if (son > okunan) {
                        String cumle = t.substring(okunan, son).trim();
                        okunan = son;
                        akisSayisi++;
                        ana.post(() -> akisCumlesi(cumle));
                    }
                }
            }
            if (b.length() == 0) return null;
            if (okunan > 0) {
                String kalan = b.substring(okunan).trim();
                if (!kalan.isEmpty()) ana.post(() -> akisCumlesi(kalan));
            }
            return new String[]{b.toString().trim(), webden ? "web" : null};
        } catch (Exception e) {
            return null;
        } finally {
            if (h != null) h.disconnect();
        }
    }

    private static JSONObject parca(String metin) throws Exception {
        return new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", metin)));
    }

    @Override
    public void kismi(String soz) {
        if (bitti || bekletildi || konusuyor || cozuluyor || bipCalindi) return;
        if (uyandirmadanSonra(soz) != null) {
            bipCalindi = true;
            bip();
            bildirimGoster("Sizi duydum...");
        }
    }

    @Override
    public void hata() {
        mikrofonKapat();
        bildirimGoster("Mikrofon kesildi, yeniden açılıyor.");
        ana.postDelayed(mikrofonAc, 3000);
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onDestroy() {
        bitti = true;
        calisiyor = false;
        ornek = null;
        ana.removeCallbacksAndMessages(null);
        unregisterReceiver(kurulum);
        otomasyon.durdur();
        mikrofonKapat();
        if (simdi != null) simdi.destroy();
        odakBirak();
        tts.shutdown();
        super.onDestroy();
    }
}
