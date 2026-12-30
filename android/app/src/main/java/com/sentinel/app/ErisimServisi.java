package com.sentinel.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Kullanıcının söylediği komutla ekranda işlem yapar. Kendiliğinden yalnızca kurulum uyarısı verir. */
public class ErisimServisi extends AccessibilityService {
    static volatile ErisimServisi ornek;

    @Override
    protected void onServiceConnected() {
        ornek = this;
    }

    @Override
    public boolean onUnbind(Intent i) {
        ornek = null;
        return super.onUnbind(i);
    }

    private long kurulumUyarisi;

    // Kurulum ekranı açılınca yalnızca uyarır; hiçbir düğmeye kendisi basmaz
    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        CharSequence p = e.getPackageName();
        if (p == null || !p.toString().contains("packageinstaller")) return;
        ana.postDelayed(() -> {
            if (System.currentTimeMillis() - kurulumUyarisi < 60000) return;
            boolean kurulum = false;
            for (AccessibilityNodeInfo d : dugumler()) {
                String y = duz(d.getText());
                if (y.contains("kaldir") || y.contains("uninstall")) return;
                if (y.contains("yükle") || y.contains("install") || y.equals("kur") || y.contains("kurmak")) kurulum = true;
            }
            if (!kurulum) return;
            kurulumUyarisi = System.currentTimeMillis();
            DinlemeServisi.duyur(this, "Efendim, bir uygulama kurulmak üzere. Kaynağını tanımıyorsanız iptal edin.");
        }, 700);
    }

    private final Handler ana = new Handler(Looper.getMainLooper());

    private AccessibilityNodeInfo dugmeBul(String... adlar) {
        for (AccessibilityNodeInfo d : dugumler()) {
            String y = duz(d.getText());
            for (String a : adlar) if (y.equals(a) || y.isEmpty() && duz(d.getContentDescription()).equals(a)) return d;
        }
        return null;
    }

    private static boolean tikla(AccessibilityNodeInfo d) {
        while (d != null && !d.isClickable()) d = d.getParent();
        return d != null && d.isEnabled() && d.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    /** Uygulama bilgisi ekranını açıp "Durmaya zorla" ve onay düğmesine basar. */
    void kapat(String paket, String ad) {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + paket))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        ana.postDelayed(() -> kapatAdimi(ad, false, 0), 600);
    }

    private void kapatAdimi(String ad, boolean onayda, int deneme) {
        CharSequence p = paket();
        if (p != null && p.toString().contains("settings") || onayda) {
            if (!onayda) {
                AccessibilityNodeInfo d = dugmeBul("durmayazorla", "durmayazorlayin", "durdurmayazorla", "zorladurdur", "zorlakapat", "forcestop");
                if (d != null) {
                    if (!tikla(d)) {
                        bitir(ad + " zaten kapalı.");
                        return;
                    }
                    ana.postDelayed(() -> kapatAdimi(ad, true, 0), 600);
                    return;
                }
            } else if (dugmeBul("iptal", "vazgeç", "cancel") != null) {
                AccessibilityNodeInfo d = dugmeBul("tamam", "durmayazorla", "zorladurdur", "forcestop", "ok");
                if (d != null && tikla(d)) {
                    ana.postDelayed(() -> bitir(ad + " kapatıldı."), 500);
                    return;
                }
            }
        }
        if (deneme >= 8) {
            bitir(ad + " durdurulamadı: " + (onayda ? "onay düğmesini" : "Durmaya zorla düğmesini")
                    + " ekranda bulamadım.");
            return;
        }
        ana.postDelayed(() -> kapatAdimi(ad, onayda, deneme + 1), 500);
    }

    private void bitir(String mesaj) {
        performGlobalAction(GLOBAL_ACTION_HOME);
        DinlemeServisi.duyur(this, mesaj);
    }

    /** Son uygulamalar ekranındaki "Tümünü kapat" düğmesine basar. */
    void tumunuKapat() {
        performGlobalAction(GLOBAL_ACTION_RECENTS);
        ana.postDelayed(() -> {
            AccessibilityNodeInfo d = dugmeBul("tümünükapat", "hepsinikapat", "tümünütemizle", "tümünüsil", "closeall", "clearall");
            if (d == null || !tikla(d)) DinlemeServisi.duyur(this, "Kapatılacak uygulama bulamadım.");
        }, 1500);
    }

    @Override
    public void onInterrupt() {
    }

    private static String duz(CharSequence x) {
        return x == null ? "" : x.toString().toLowerCase(new Locale("tr", "TR"))
                .replace('ı', 'i').replaceAll("[\\s.'’-]", "");
    }

    private List<AccessibilityNodeInfo> dugumler() {
        List<AccessibilityNodeInfo> liste = new ArrayList<>();
        AccessibilityNodeInfo kok = getRootInActiveWindow();
        if (kok != null) liste.add(kok);
        for (int i = 0; i < liste.size() && i < 1500; i++) {
            AccessibilityNodeInfo d = liste.get(i);
            for (int j = 0; j < d.getChildCount(); j++) {
                AccessibilityNodeInfo c = d.getChild(j);
                if (c != null) liste.add(c);
            }
        }
        return liste;
    }

    CharSequence paket() {
        AccessibilityNodeInfo kok = getRootInActiveWindow();
        return kok == null ? null : kok.getPackageName();
    }

    /** Adı söylenen düğmeye basar. */
    boolean bas(String istenen) {
        if (Ozellikler.bankaMi(paket())) return false;
        String hedef = duz(istenen);
        AccessibilityNodeInfo secilen = null;
        int puan = 0;
        for (AccessibilityNodeInfo d : dugumler()) {
            if (!d.isVisibleToUser()) continue;
            for (CharSequence yazi : new CharSequence[]{d.getText(), d.getContentDescription()}) {
                String e = duz(yazi);
                int p = 0;
                if (e.equals(hedef)) p = 3;
                else if (e.length() >= 2 && hedef.startsWith(e) && hedef.length() - e.length() <= 3) p = 2;
                else if (hedef.length() >= 4 && e.contains(hedef)) p = 1;
                if (p > puan) {
                    puan = p;
                    secilen = d;
                }
            }
        }
        while (secilen != null && !secilen.isClickable()) secilen = secilen.getParent();
        return secilen != null && secilen.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    /** Seçili yazı kutusuna yazar. */
    boolean yaz(String metin) {
        if (Ozellikler.bankaMi(paket())) return false;
        AccessibilityNodeInfo kutu = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (kutu == null) {
            for (AccessibilityNodeInfo d : dugumler()) {
                if (d.isEditable() && d.isVisibleToUser()) {
                    kutu = d;
                    break;
                }
            }
        }
        if (kutu == null || !kutu.isEditable() || kutu.isPassword()) return false;
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, metin);
        return kutu.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }

    String oku() {
        if (Ozellikler.bankaMi(paket())) return "Banka ve ödeme uygulamalarında ekranı okumuyorum.";
        StringBuilder b = new StringBuilder();
        for (AccessibilityNodeInfo d : dugumler()) {
            if (!d.isVisibleToUser() || d.isPassword() || d.getText() == null) continue;
            b.append(d.getText()).append(". ");
            if (b.length() > 600) break;
        }
        return b.length() == 0 ? "Ekranda okunacak yazı bulamadım." : Ozellikler.maskele(b.toString());
    }

    /** Parmağı verilen yöne sürükler (ekran oranı olarak). */
    void kaydir(float x1, float y1, float x2, float y2) {
        DisplayMetrics m = getResources().getDisplayMetrics();
        Path yol = new Path();
        yol.moveTo(m.widthPixels * x1, m.heightPixels * y1);
        yol.lineTo(m.widthPixels * x2, m.heightPixels * y2);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(yol, 0, 300))
                .build(), null, null);
    }
}
