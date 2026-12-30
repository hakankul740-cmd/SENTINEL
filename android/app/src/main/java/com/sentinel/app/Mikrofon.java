package com.sentinel.app;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;
import org.vosk.Recognizer;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;

/** Mikrofonu okur, Vosk'a verir ve söylenen sözün sesini de saklar. */
final class Mikrofon {
    interface Dinleyen {
        void duyuldu(String soz, byte[] ses);

        void kismi(String soz);

        void hata();
    }

    private static final int HIZ = 16000, PARCA = 3200; // 0,1 saniye
    private final Handler ana = new Handler(Looper.getMainLooper());
    private final AudioRecord kayit;
    private final Thread is;
    private volatile boolean dur;

    Mikrofon(Recognizer tanima, Dinleyen d) {
        kayit = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, HIZ, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(PARCA * 4,
                AudioRecord.getMinBufferSize(HIZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)));
        if (kayit.getState() != AudioRecord.STATE_INITIALIZED) {
            kayit.release();
            throw new IllegalStateException("Mikrofon açılamadı");
        }
        kayit.startRecording();
        is = new Thread(() -> {
            ArrayDeque<byte[]> ses = new ArrayDeque<>();
            byte[] tampon = new byte[PARCA];
            while (!dur) {
                int n = kayit.read(tampon, 0, tampon.length);
                if (n <= 0) {
                    if (!dur) ana.post(() -> {
                        if (!dur) d.hata();
                    });
                    return;
                }
                byte[] parca = java.util.Arrays.copyOf(tampon, n);
                ses.add(parca);
                if (ses.size() > 120) ses.poll(); // en çok 12 saniye
                if (tanima.acceptWaveForm(parca, n)) {
                    String soz = metin(tanima.getResult(), "text");
                    if (!soz.isEmpty()) {
                        byte[] wav = wav(ses);
                        ana.post(() -> {
                            if (!dur) d.duyuldu(soz, wav);
                        });
                    }
                    ses.clear();
                } else {
                    String soz = metin(tanima.getPartialResult(), "partial");
                    if (soz.isEmpty()) while (ses.size() > 15) ses.poll(); // sessizlikte son 1,5 saniye kalsın
                    else ana.post(() -> {
                        if (!dur) d.kismi(soz);
                    });
                }
            }
        });
        is.start();
    }

    void kapat() {
        dur = true;
        try {
            kayit.stop();
            is.join(1000);
        } catch (IllegalStateException ignored) {
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        kayit.release();
    }

    private static String metin(String json, String alan) {
        try {
            return new JSONObject(json).optString(alan).trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static byte[] wav(ArrayDeque<byte[]> parcalar) {
        ByteArrayOutputStream veri = new ByteArrayOutputStream();
        for (byte[] p : parcalar) veri.write(p, 0, p.length);
        int n = veri.size();
        ByteBuffer b = ByteBuffer.allocate(44 + n).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + n).put("WAVEfmt ".getBytes()).putInt(16)
                .putShort((short) 1).putShort((short) 1).putInt(HIZ).putInt(HIZ * 2)
                .putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(n)
                .put(veri.toByteArray());
        return b.array();
    }
}
