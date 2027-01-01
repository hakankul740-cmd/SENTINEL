package com.sentinel.app;

import android.Manifest;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.AlarmClock;
import android.widget.RemoteViews;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Scanner;

/**
 * Ana ekran widget'ı (şeffaf): kadına dokunmak uygulamayı açar, saat alarmları, hava durumu kendini
 * yeniler, mikrofon uygulamaya girmeden dinler.
 */
public class SentinelWidget extends AppWidgetProvider {
    static final String DINLE = "com.sentinel.app.DINLE";
    private static final String HAVA = "com.sentinel.app.HAVA";

    /** Şehir değişince widget'ı hemen günceller. */
    static void yenile(Context c) {
        c.sendBroadcast(new Intent(c, SentinelWidget.class).setAction(HAVA));
    }

    @Override
    public void onReceive(Context c, Intent i) {
        if (HAVA.equals(i.getAction())) {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            onUpdate(c, m, m.getAppWidgetIds(new ComponentName(c, SentinelWidget.class)));
            return;
        }
        super.onReceive(c, i);
    }

    @Override
    public void onUpdate(Context c, AppWidgetManager yonetici, int[] kimlikler) {
        if (kimlikler.length == 0) return;
        SharedPreferences p = c.getSharedPreferences(DinlemeServisi.AYAR, Context.MODE_PRIVATE);
        ciz(c, yonetici, kimlikler, p.getString("widget_hava", ""));
        String sehir = p.getString("sehir", "");
        if (sehir.isEmpty()) {
            ciz(c, yonetici, kimlikler, "Şehir yok\nuygulamayı açın");
            return;
        }
        PendingResult bekle = goAsync();
        new Thread(() -> {
            String yazi = hava(sehir);
            if (yazi != null) {
                p.edit().putString("widget_hava", yazi).apply();
                ciz(c, yonetici, kimlikler, yazi);
            } else if (p.getString("widget_hava", "").isEmpty()) {
                ciz(c, yonetici, kimlikler, "Hava alınamadı\n" + sehir);
            }
            bekle.finish();
        }).start();
    }

    private static void ciz(Context c, AppWidgetManager yonetici, int[] kimlikler, String hava) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setTextViewText(R.id.widget_hava, hava.isEmpty() ? "Hava durumu\nyükleniyor" : hava);
        v.setOnClickPendingIntent(R.id.widget_resim, uygulama(c, 10, Intent.ACTION_MAIN));
        v.setOnClickPendingIntent(R.id.widget_saat_kutu, PendingIntent.getActivity(c, 12,
                new Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE));
        v.setOnClickPendingIntent(R.id.widget_hava, PendingIntent.getActivity(c, 13, havaUygulamasi(c),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        // Mikrofon izni henüz yoksa bir kez uygulama açılıp izin istenir
        boolean izin = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        v.setOnClickPendingIntent(R.id.widget_mikrofon, izin
                ? PendingIntent.getForegroundService(c, 14,
                        new Intent(c, DinlemeServisi.class).setAction(DinlemeServisi.SIMDI),
                        PendingIntent.FLAG_IMMUTABLE)
                : uygulama(c, 11, DINLE));
        yonetici.updateAppWidget(kimlikler, v);
    }

    private static PendingIntent uygulama(Context c, int no, String is) {
        Intent i = new Intent(c, MainActivity.class).setAction(is)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, no, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Telefonun hava durumu uygulaması; bulunamazsa tarayıcıda arama. */
    private static Intent havaUygulamasi(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent i = null;
        for (String paket : new String[]{"com.sec.android.daemonapp", "com.google.android.apps.weather"}) {
            if (i == null) i = pm.getLaunchIntentForPackage(paket);
        }
        if (i == null) {
            Intent hepsi = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(hepsi, 0)) {
                String ad = r.loadLabel(pm).toString().toLowerCase(new java.util.Locale("tr", "TR"));
                if (ad.startsWith("hava") || ad.contains("weather")) {
                    i = pm.getLaunchIntentForPackage(r.activityInfo.packageName);
                    break;
                }
            }
        }
        if (i == null) {
            String sehir = c.getSharedPreferences(DinlemeServisi.AYAR, Context.MODE_PRIVATE).getString("sehir", "");
            i = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/search?q=" + Uri.encode("hava durumu " + sehir)));
        }
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private static String hava(String sehir) {
        try {
            JSONObject yer = new JSONObject(indir("https://geocoding-api.open-meteo.com/v1/search?count=1&language=tr&name="
                    + Uri.encode(sehir))).getJSONArray("results").getJSONObject(0);
            JSONObject simdi = new JSONObject(indir("https://api.open-meteo.com/v1/forecast?latitude="
                    + yer.getDouble("latitude") + "&longitude=" + yer.getDouble("longitude")
                    + "&current=temperature_2m,weather_code&timezone=auto")).getJSONObject("current");
            int k = simdi.getInt("weather_code");
            String tur = k == 0 ? "☀️ Açık" : k <= 2 ? "⛅ Az bulutlu" : k == 3 ? "☁️ Bulutlu"
                    : k <= 48 ? "🌫️ Sisli" : k >= 95 ? "⛈️ Fırtınalı" : k >= 80 ? "🌦️ Sağanak"
                    : k >= 71 ? "❄️ Karlı" : "🌧️ Yağmurlu";
            return Math.round(simdi.getDouble("temperature_2m")) + "°C\n" + tur + "\n" + yer.getString("name");
        } catch (Exception e) {
            return null;
        }
    }

    private static String indir(String adres) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(adres).openConnection();
        h.setConnectTimeout(4000);
        h.setReadTimeout(4000);
        try (InputStream in = h.getInputStream()) {
            return new Scanner(in, "UTF-8").useDelimiter("\\A").next();
        } finally {
            h.disconnect();
        }
    }
}
