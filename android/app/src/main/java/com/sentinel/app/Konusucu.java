package com.sentinel.app;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Uygulama içindeki ses. Telefonun konuşma motoru çalışmazsa Google motorunu, o da olmazsa
 * Gemini sesini kullanır; asistan hiçbir durumda yalnızca yazıyla kalmasın.
 * Yöntemler ana iş parçacığından çağrılır (konusuyorMu hariç).
 */
final class Konusucu {
    private final Context c;
    private final Handler ana = new Handler(Looper.getMainLooper());
    private final ExecutorService yedekSira = Executors.newSingleThreadExecutor();
    private final AtomicInteger yedekte = new AtomicInteger();
    private final LinkedHashMap<String, String> bekleyen = new LinkedHashMap<>(); // motora verilen, bitmeyen
    private final List<String> hazirlikta = new ArrayList<>(); // motor açılırken gelen
    private volatile TextToSpeech tts;
    private volatile int nesil;
    private volatile boolean hazir;
    private boolean aciliyor, bozuk;
    private float hiz = 1f, perde = 1f, ses = 1f;
    private int sayac;

    Konusucu(Context c) {
        this.c = c;
        kur(null);
    }

    private void kur(String motor) {
        aciliyor = true;
        hazir = false;
        TextToSpeech.OnInitListener bitince = d -> ana.post(() -> {
            boolean oldu = d == TextToSpeech.SUCCESS
                    && tts.setLanguage(new Locale("tr", "TR")) >= TextToSpeech.LANG_AVAILABLE;
            if (!oldu && motor == null) {
                tts.shutdown();
                kur("com.google.android.tts");
                return;
            }
            aciliyor = false;
            hazir = oldu;
            if (oldu) dinle();
            List<String> l = new ArrayList<>(hazirlikta);
            hazirlikta.clear();
            for (String m : l) ver(m);
        });
        tts = motor == null ? new TextToSpeech(c, bitince) : new TextToSpeech(c, bitince, motor);
    }

    private void dinle() {
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
                ana.post(() -> baslayan = id);
            }

            @Override
            public void onDone(String id) {
                ana.post(() -> bekleyen.remove(id));
            }

            @Override
            public void onError(String id) {
                ana.post(() -> {
                    String m = bekleyen.remove(id);
                    if (m != null) yedek(m);
                });
            }
        });
    }

    private String baslayan = "";

    void konus(String metin, float hiz, float perde, float ses, boolean ekle) {
        if (!ekle) sus();
        this.hiz = hiz;
        this.perde = perde;
        this.ses = ses;
        sesAc();
        if (aciliyor) hazirlikta.add(metin);
        else ver(metin);
    }

    private void ver(String metin) {
        if (!hazir || bozuk) {
            yedek(metin);
            return;
        }
        String id = "k" + ++sayac;
        tts.setSpeechRate(hiz);
        tts.setPitch(perde);
        Bundle b = new Bundle();
        b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, ses);
        if (tts.speak(metin, TextToSpeech.QUEUE_ADD, b, id) != TextToSpeech.SUCCESS) {
            motorBozuldu(metin);
            return;
        }
        bekleyen.put(id, metin);
        int bu = nesil;
        ana.postDelayed(() -> {
            if (bu == nesil && bekleyen.containsKey(id) && !tts.isSpeaking() && !baslayan.equals(id)) {
                motorBozuldu(null);
            }
        }, 3500);
    }

    // Motor ses vermiyor: sıradakileri Gemini sesiyle oku, motoru yeniden kur
    private void motorBozuldu(String metin) {
        hazir = false;
        List<String> l = new ArrayList<>(bekleyen.values());
        if (metin != null) l.add(metin);
        bekleyen.clear();
        tts.shutdown();
        bozuk = true;
        for (String m : l) yedek(m);
        ana.postDelayed(() -> {
            bozuk = false;
            kur(null);
        }, 30000);
        hazir = false;
    }

    private void yedek(String metin) {
        int bu = nesil;
        yedekte.incrementAndGet();
        yedekSira.execute(() -> {
            try {
                if (bu != nesil) return;
                byte[] pcm = DinlemeServisi.geminiSesi(c, metin);
                if (bu != nesil) return;
                if (pcm == null) {
                    ana.post(() -> Toast.makeText(c, "Ses çıkarılamadı (telefonun ses motoru yanıt vermiyor, "
                            + "Gemini sesi de alınamadı).\n" + metin, Toast.LENGTH_LONG).show());
                    return;
                }
                AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, 24000, AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, pcm.length, AudioTrack.MODE_STATIC);
                t.write(pcm, 0, pcm.length);
                t.setVolume(ses);
                t.play();
                try {
                    long son = System.currentTimeMillis() + pcm.length / 48L + 100; // saniyede 48000 bayt
                    while (bu == nesil && System.currentTimeMillis() < son) Thread.sleep(50);
                } catch (InterruptedException ignored) {
                } finally {
                    t.release();
                }
            } finally {
                yedekte.decrementAndGet();
            }
        });
    }

    // Medya sesi tamamen kapalıysa cevap duyulmaz
    private void sesAc() {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC,
                    am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2, AudioManager.FLAG_SHOW_UI);
        }
    }

    boolean konusuyorMu() {
        return yedekte.get() > 0 || (hazir && tts.isSpeaking());
    }

    void sus() {
        nesil++;
        bekleyen.clear();
        hazirlikta.clear();
        if (hazir) tts.stop();
    }

    void kapat() {
        sus();
        ana.removeCallbacksAndMessages(null);
        yedekSira.shutdownNow();
        tts.shutdown();
    }
}
