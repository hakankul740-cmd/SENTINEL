package com.sentinel.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.webkit.JavascriptInterface;
import android.widget.Toast;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.content.FileProvider;
import androidx.webkit.WebViewAssetLoader;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Scanner;

public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final int SES_ISTEGI = 1;
    private static final int FOTO_ISTEGI = 2;
    private TextToSpeech tts;
    private boolean ttsHazir;
    private String fotoSorusu = "";
    private String kopru = "";
    private Komutlar komutlar;
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        komutlar = new Komutlar(this);
        tts = new TextToSpeech(this, durum -> {
            if (durum == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("tr", "TR"));
                ttsHazir = true;
            }
        });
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
            @JavascriptInterface
            public void dinle() {
                runOnUiThread(() -> sesDinle());
            }

            @JavascriptInterface
            public void konus(String metin, float hiz, float perde) {
                runOnUiThread(() -> {
                    if (!ttsHazir) {
                        Toast.makeText(MainActivity.this, metin, Toast.LENGTH_LONG).show();
                        return;
                    }
                    tts.setSpeechRate(hiz);
                    tts.setPitch(perde);
                    tts.speak(metin, TextToSpeech.QUEUE_FLUSH, null, "cevap");
                });
            }

            @JavascriptInterface
            public void sus() {
                runOnUiThread(() -> tts.stop());
            }

            @JavascriptInterface
            public String komut(String soz) {
                String sonuc = komutlar.calistir(soz);
                if (!Komutlar.KAMERA.equals(sonuc)) return sonuc;
                runOnUiThread(() -> fotoCek(soz));
                return "-";
            }
        }, "AndroidSes");

        web.setWebChromeClient(new WebChromeClient()); // alert ve prompt pencereleri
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

    private void sesDinle() {
        tts.stop();
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
        try {
            startActivityForResult(i, SES_ISTEGI);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Telefonda ses tanıma bulunamadı (Google uygulaması gerekli).", Toast.LENGTH_LONG).show();
            sesSonucu(null);
        }
    }

    private File fotoDosyasi() {
        return new File(getCacheDir(), "tarama.jpg");
    }

    private void fotoCek(String soru) {
        fotoSorusu = soru;
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".dosya", fotoDosyasi());
        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri("", uri));
        try {
            startActivityForResult(i, FOTO_ISTEGI);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Kamera uygulaması bulunamadı.", Toast.LENGTH_LONG).show();
        }
    }

    private void fotoGonder() {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(fotoDosyasi().getPath(), o);
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 1600) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap foto = BitmapFactory.decodeFile(fotoDosyasi().getPath(), o);
        if (foto == null) return;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        foto.compress(Bitmap.CompressFormat.JPEG, 80, out);
        fotoDosyasi().delete();
        String veri = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        web.evaluateJavascript("window.__foto('" + veri + "'," + JSONObject.quote(fotoSorusu) + ");", null);
    }

    @Override
    protected void onActivityResult(int istek, int sonuc, Intent veri) {
        super.onActivityResult(istek, sonuc, veri);
        if (istek == FOTO_ISTEGI) {
            if (sonuc == RESULT_OK) fotoGonder();
            return;
        }
        if (istek != SES_ISTEGI) return;
        ArrayList<String> liste = veri == null ? null
                : veri.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        sesSonucu(sonuc == RESULT_OK && liste != null && !liste.isEmpty() ? liste.get(0) : null);
    }

    private void sesSonucu(String metin) {
        String deger = metin == null ? "null" : JSONObject.quote(metin);
        web.evaluateJavascript("window.__sesSonucu && window.__sesSonucu(" + deger + ");", null);
    }

    @Override
    protected void onDestroy() {
        tts.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        super.onPause();
        web.onPause(); // arka planda video sesi devam etmesin
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
