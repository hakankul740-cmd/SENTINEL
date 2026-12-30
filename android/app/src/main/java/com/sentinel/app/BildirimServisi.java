package com.sentinel.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Gelen bildirimleri sesli okur. İçerik telefondan dışarı gönderilmez (yalnızca yedek ses devreye girerse Gemini'ye gider). */
public class BildirimServisi extends NotificationListenerService {
    private String sonOkunan = "";

    static boolean izinVar(Context c) {
        String liste = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return liste != null && liste.contains(new ComponentName(c, BildirimServisi.class).flattenToString());
    }

    static boolean acik(Context c) {
        return c.getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE).getBoolean("bildirim_oku", true);
    }

    /** Açılırken izin yoksa izin ekranını gösterir. */
    static String ayarla(Context c, boolean ac) {
        c.getSharedPreferences(DinlemeServisi.AYAR, MODE_PRIVATE).edit().putBoolean("bildirim_oku", ac).apply();
        if (!ac) return "Bildirim okumayı kapattım.";
        if (!izinVar(c)) {
            c.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return "Açılan ekranda Sentinel için bildirim erişimini açın.";
        }
        return "Bildirimleri sesli okuyacağım.";
    }

    @Override
    public void onNotificationPosted(StatusBarNotification s) {
        if (!acik(this) || !DinlemeServisi.calisiyor) return;
        String paket = s.getPackageName();
        Notification n = s.getNotification();
        if (paket.equals(getPackageName()) || Ozellikler.bankaMi(paket) || s.isOngoing()
                || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0
                || Notification.CATEGORY_TRANSPORT.equals(n.category)
                || Notification.CATEGORY_PROGRESS.equals(n.category)
                || Notification.CATEGORY_SERVICE.equals(n.category)) return;
        Ranking r = new Ranking();
        if (getCurrentRanking().getRanking(s.getKey(), r)
                && r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) return;
        // Telefon sessizdeyse yalnızca sürüş modunda oku
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL && !Otomasyon.surusModu(this)) return;

        CharSequence baslik = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence metin = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (baslik == null && metin == null) return;
        String ad = paket;
        try {
            ad = getPackageManager().getApplicationInfo(paket, 0).loadLabel(getPackageManager()).toString();
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        String soz = ad + " bildirimi. " + (baslik == null ? "" : baslik + ". ");
        // Kilit ekranında mesaj içeriği okunmaz
        if (metin != null && !Ozellikler.kilitli(this)) {
            soz += metin.length() > 200 ? metin.subSequence(0, 200) : metin;
        }
        soz = Ozellikler.maskele(soz);
        if (soz.equals(sonOkunan)) return;
        sonOkunan = soz;
        DinlemeServisi.duyur(this, soz);
    }
}
