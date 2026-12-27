package com.sentinel.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** Ana ekran widget'ı: resim uygulamayı açar, mikrofon dinlemeye başlatır. */
public class SentinelWidget extends AppWidgetProvider {
    static final String DINLE = "com.sentinel.app.DINLE";

    @Override
    public void onUpdate(Context c, AppWidgetManager yonetici, int[] kimlikler) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setOnClickPendingIntent(R.id.widget_resim, ac(c, 10, Intent.ACTION_MAIN));
        v.setOnClickPendingIntent(R.id.widget_mikrofon, ac(c, 11, DINLE));
        yonetici.updateAppWidget(kimlikler, v);
    }

    private static PendingIntent ac(Context c, int no, String is) {
        Intent i = new Intent(c, MainActivity.class).setAction(is)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, no, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
