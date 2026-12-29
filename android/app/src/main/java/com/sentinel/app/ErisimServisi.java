package com.sentinel.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Kullanıcının söylediği komutla ekranda işlem yapar. Kendiliğinden hiçbir şey yapmaz. */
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

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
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
