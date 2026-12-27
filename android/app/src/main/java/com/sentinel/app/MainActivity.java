package com.sentinel.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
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

import androidx.webkit.WebViewAssetLoader;

import org.json.JSONObject;

import java.util.ArrayList;

public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final int SES_ISTEGI = 1;
    // Sayfadaki startVoice() işlevi için Android ses tanımasına köprü
    private static final String SES_KOPRUSU =
            "window.SpeechRecognition = function () {"
            + " this.start = function () { window.__ses = this; AndroidSes.baslat(); }; };";
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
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
            public void baslat() {
                runOnUiThread(() -> sesDinle());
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
                v.evaluateJavascript(SES_KOPRUSU, null);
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

    @Override
    protected void onActivityResult(int istek, int sonuc, Intent veri) {
        super.onActivityResult(istek, sonuc, veri);
        if (istek != SES_ISTEGI) return;
        ArrayList<String> liste = veri == null ? null
                : veri.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        sesSonucu(sonuc == RESULT_OK && liste != null && !liste.isEmpty() ? liste.get(0) : null);
    }

    private void sesSonucu(String metin) {
        String js = metin == null
                ? "window.__ses && window.__ses.onerror && window.__ses.onerror();"
                : "window.__ses && window.__ses.onresult && window.__ses.onresult({results:[[{transcript:"
                        + JSONObject.quote(metin) + "}]]});";
        web.evaluateJavascript(js, null);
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
