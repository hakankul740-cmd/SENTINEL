package com.sentinel.app;

import android.Manifest;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;

import androidx.core.content.ContextCompat;

/** Konum, araç Bluetooth'u ve şifresiz Wi-Fi'a göre kendiliğinden bilgi verir. Arka plan dinleme açıkken çalışır. */
final class Otomasyon implements LocationListener {
    private static final String[] YERLER = {"ev", "ofis"};
    private final Context c;
    private boolean konumAcik, kuruldu;
    private long wifiUyarisi;

    Otomasyon(Context c) {
        this.c = c;
    }

    private static SharedPreferences ayar(Context c) {
        return c.getSharedPreferences(DinlemeServisi.AYAR, Context.MODE_PRIVATE);
    }

    static boolean konumIzni(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean surusModu(Context c) {
        return ayar(c).getBoolean("surus", false);
    }

    static String durum(Context c) {
        SharedPreferences p = ayar(c);
        return "Konum izni: " + (konumIzni(c) ? "var" : "yok")
                + ". Ev: " + (p.contains("ev_enlem") ? "kayıtlı" : "kayıtsız")
                + ". Ofis: " + (p.contains("ofis_enlem") ? "kayıtlı" : "kayıtsız")
                + ". Araç: " + p.getString("arac", "kayıtsız") + ".";
    }

    static String komut(Context c, String s) {
        if (s.matches("bildirim(leri)? (sesli )?oku(ma(yı)?)?( aç| başlat)?")) return BildirimServisi.ayarla(c, true);
        if (s.matches("bildirim(leri)? (sesli )?(okuma(yı)?|okumayı) (kapat|durdur)|bildirimleri okuma")) {
            return BildirimServisi.ayarla(c, false);
        }
        if (s.matches("sürüş modu(nu)? (aç|kapat)")) {
            boolean ac = s.endsWith("aç");
            ayar(c).edit().putBoolean("surus", ac).apply();
            return ac ? "Sürüş modu açık. Bildirimleri sesli okuyacağım." : "Sürüş modu kapandı.";
        }
        if (s.matches("bu (araç|araba|cihaz)( benim)? (arabam|aracım)|arabamı kaydet")) {
            String son = ayar(c).getString("son_bt", "");
            if (son.isEmpty()) {
                return "Önce güvenlik sayfasından Bluetooth izni verin, sonra araca bağlanıp tekrar söyleyin.";
            }
            ayar(c).edit().putString("arac", son).apply();
            return son + " aracınız olarak kaydedildi.";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(burayı|burası) (ev|evim|ofis|ofisim|iş|iş yerim)( olarak)?( kaydet)?").matcher(s);
        if (!m.matches()) return null;
        String yer = m.group(2).startsWith("ev") ? "ev" : "ofis";
        if (!konumIzni(c)) {
            Guvenlik.sayfaAc(c, "", "-");
            return "Önce açılan sayfadan konum izni verin.";
        }
        Location k = sonKonum(c);
        if (k == null) return "Konumu henüz alamadım. Konumu açıp bir dakika sonra tekrar söyleyin.";
        ayar(c).edit().putFloat(yer + "_enlem", (float) k.getLatitude())
                .putFloat(yer + "_boylam", (float) k.getLongitude())
                .putBoolean(yer + "_icinde", true).apply();
        return "Burayı " + yer + " olarak kaydettim.";
    }

    private static Location sonKonum(Context c) {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        Location en = null;
        try {
            for (String p : lm.getProviders(true)) {
                Location k = lm.getLastKnownLocation(p);
                if (k != null && System.currentTimeMillis() - k.getTime() < 10 * 60000
                        && (en == null || k.getAccuracy() < en.getAccuracy())) en = k;
            }
        } catch (SecurityException ignored) {
        }
        return en;
    }

    /** Tekrar çağrılabilir; konum izni sonradan verilirse o zaman başlar. */
    void baslat() {
        if (!konumAcik && konumIzni(c)) {
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            for (String p : new String[]{LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER}) {
                try {
                    lm.requestLocationUpdates(p, 120000, 50, this, Looper.getMainLooper());
                    konumAcik = true;
                } catch (SecurityException | IllegalArgumentException ignored) {
                }
            }
        }
        if (kuruldu) return;
        kuruldu = true;
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        ContextCompat.registerReceiver(c, bluetooth, f, ContextCompat.RECEIVER_EXPORTED);
        ((ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE)).registerNetworkCallback(
                new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifi);
    }

    void durdur() {
        ((LocationManager) c.getSystemService(Context.LOCATION_SERVICE)).removeUpdates(this);
        if (!kuruldu) return;
        c.unregisterReceiver(bluetooth);
        ((ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE)).unregisterNetworkCallback(wifi);
    }

    @Override
    public void onLocationChanged(Location k) {
        if (k.getAccuracy() > 150) return;
        SharedPreferences p = ayar(c);
        for (String yer : YERLER) {
            if (!p.contains(yer + "_enlem")) continue;
            float[] uzak = new float[1];
            Location.distanceBetween(k.getLatitude(), k.getLongitude(),
                    p.getFloat(yer + "_enlem", 0), p.getFloat(yer + "_boylam", 0), uzak);
            boolean icinde = p.getBoolean(yer + "_icinde", false);
            if (!icinde && uzak[0] < 150) {
                p.edit().putBoolean(yer + "_icinde", true).apply();
                vardi(yer);
            } else if (icinde && uzak[0] > 350) {
                p.edit().putBoolean(yer + "_icinde", false).apply();
            }
        }
    }

    // "ev" ya da "ofis" adlı rutin varsa o çalışır, yoksa kısa özet okunur
    private void vardi(String yer) {
        new Thread(() -> {
            Komutlar k = new Komutlar(c);
            String bas = yer.equals("ev") ? "Eve hoş geldiniz Efendim. " : "Ofise hoş geldiniz Efendim. ";
            String sonuc = ayar(c).getString("rutinler", "").contains("\"" + yer + "\"")
                    ? Ozellikler.rutinCalistir(k, c, yer) : k.calistir("durum raporu") + " " + k.calistir("yarın hava durumu")
                    + (Komutlar.notlar(c).isEmpty() || Ozellikler.kilitli(c) ? ""
                    : " Notlarınız: " + Ozellikler.maskele(Komutlar.notlar(c).replace("- ", "").replace("\n", ". ")));
            DinlemeServisi.duyur(c, bas + (sonuc.equals("-") ? "" : sonuc));
        }).start();
    }

    private final BroadcastReceiver bluetooth = new BroadcastReceiver() {
        @Override
        public void onReceive(Context x, Intent i) {
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (d == null) return;
            String ad;
            try {
                ad = d.getName();
            } catch (SecurityException e) {
                return;
            }
            if (ad == null) return;
            boolean bagli = BluetoothDevice.ACTION_ACL_CONNECTED.equals(i.getAction());
            if (bagli) ayar(c).edit().putString("son_bt", ad).apply();
            if (!ad.equals(ayar(c).getString("arac", null))) return;
            ayar(c).edit().putBoolean("surus", bagli).apply();
            DinlemeServisi.duyur(c, bagli
                    ? "Sürüş modu açıldı. Bildirimleri okuyacağım. Yol tarifi için haritalar aç deyin."
                    : "Araçtan ayrıldınız, sürüş modu kapandı.");
        }
    };

    private final ConnectivityManager.NetworkCallback wifi = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network n) {
            if (Build.VERSION.SDK_INT < 31) return;
            WifiInfo w = ((WifiManager) c.getSystemService(Context.WIFI_SERVICE)).getConnectionInfo();
            int tur = w == null ? -1 : w.getCurrentSecurityType();
            if (tur != WifiInfo.SECURITY_TYPE_OPEN && tur != WifiInfo.SECURITY_TYPE_OWE) return;
            if (System.currentTimeMillis() - wifiUyarisi < 10 * 60000) return;
            wifiUyarisi = System.currentTimeMillis();
            DinlemeServisi.duyur(c, "Şifresiz bir Wi-Fi ağına bağlandınız. Bankacılık uygulamalarına girmemenizi öneririm.");
        }
    };

    @Override
    public void onStatusChanged(String p, int s, Bundle b) {
    }

    @Override
    public void onProviderEnabled(String p) {
    }

    @Override
    public void onProviderDisabled(String p) {
    }
}
