// Ana ekran ve Gardiyan kartları: gerçek bilgiler ve komutlar
(function () {
  var $ = function (id) { return document.getElementById(id); };
  function yaz(id, t) { if ($(id)) $(id).textContent = t; }
  function oku(ad, yoksa) { try { return JSON.parse(localStorage.getItem(ad)) || yoksa; } catch (e) { return yoksa; } }
  function sakla(ad, v) { try { localStorage.setItem(ad, JSON.stringify(v)); } catch (e) {} }
  var saat = function () { return new Date().toLocaleTimeString('tr-TR', { hour: '2-digit', minute: '2-digit' }); };

  function gunlukCiz() {
    var l = $('logList');
    if (!l) return;
    var k = oku('sentinel_gunluk', []);
    l.textContent = k.length ? '' : 'Henüz kayıt yok.';
    k.forEach(function (s) { var d = document.createElement('div'); d.textContent = s; l.appendChild(d); });
  }

  // Telefon komutu çalıştırır, sonucu yazar ve seslendirir
  window.calistir = function (k) {
    if (!window.AndroidSes) { yaz('voiceStatus', 'Yalnızca uygulamada çalışır.'); return ''; }
    var c = AndroidSes.komut(k);
    sakla('sentinel_gunluk', [saat() + ' • ' + k].concat(oku('sentinel_gunluk', [])).slice(0, 4));
    gunlukCiz();
    if (c && c !== '-') { yaz('voiceStatus', c); AndroidSes.konus(c, 1, 1); }
    setTimeout(guncelle, 1200);
    return c;
  };

  var fenerAcik = false, caliyor = false;
  window.fener = function () {
    fenerAcik = !fenerAcik;
    calistir(fenerAcik ? 'feneri aç' : 'feneri kapat');
    if ($('isik')) $('isik').classList.toggle('acik', fenerAcik);
  };
  window.muzik = function () {
    caliyor = !caliyor;
    if (caliyor) {
      if (window.__muzikBasladi) window.__muzikBasladi(); // önce video sussun, sonra müzik başlasın
      setTimeout(function () { calistir('müziği devam ettir'); }, 350);
    } else {
      calistir('müziği durdur');
      if (window.__muzikDurdu) setTimeout(window.__muzikDurdu, 800);
    }
    yaz('cal', caliyor ? '⏸' : '▶');
  };
  var dinliyor = false;
  window.arkaPlanDegistir = function () {
    calistir(dinliyor ? 'arka planda dinlemeyi kapat' : 'arka planda dinlemeyi aç');
    setTimeout(guncelle, 2500);
  };
  window.evKaydet = function () {
    if (confirm('Bulunduğunuz konum ev olarak kaydedilsin mi?')) calistir('burayı ev olarak kaydet');
  };

  // Hava durumu (Open-Meteo): şehir telefonda kayıtlı olan, sonuç yarım saat saklanır
  var HAVA = { 0: 'Açık', 1: 'Az bulutlu', 2: 'Parçalı bulutlu', 3: 'Bulutlu', 45: 'Sisli', 48: 'Sisli' };
  function havaTuru(k) {
    return HAVA[k] || (k >= 95 ? 'Fırtınalı' : k >= 80 ? 'Sağanak' : k >= 71 ? 'Karlı' : k >= 51 ? 'Yağmurlu' : '');
  }
  function havaYaz(h) {
    yaz('derece', h.derece + '°C');
    yaz('havaYer', h.yer + ' • ' + h.tur);
    yaz('havaEk', '💧 %' + h.nem + '  🌬️ ' + h.ruzgar + ' km/s');
  }
  async function havaAl(sehir) {
    if (!sehir || !$('derece')) return;
    try {
      var y = (await (await fetch('https://geocoding-api.open-meteo.com/v1/search?count=1&language=tr&name=' + encodeURIComponent(sehir))).json()).results[0];
      var c = (await (await fetch('https://api.open-meteo.com/v1/forecast?latitude=' + y.latitude + '&longitude=' + y.longitude +
        '&current=temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code&timezone=auto')).json()).current;
      var h = { sehir: sehir, yer: y.name, derece: Math.round(c.temperature_2m), nem: c.relative_humidity_2m,
        ruzgar: Math.round(c.wind_speed_10m), tur: havaTuru(c.weather_code), t: Date.now() };
      sakla('sentinel_hava2', h);
      havaYaz(h);
    } catch (e) { yaz('havaYer', 'Alınamadı, dokunun'); }
  }
  function kayitliSehir() {
    try { return JSON.parse(window.AndroidSes.durum()).sehir || ''; } catch (e) { return ''; }
  }
  window.havaDokun = function () {
    if (!window.AndroidSes) return;
    var s = kayitliSehir();
    if (!s) {
      s = prompt('Şehriniz:');
      if (!s) return;
      AndroidSes.komut('şehrim ' + s);
    }
    havaAl(s);
    calistir('hava durumu');
  };

  window.kalkanKapat = function () {
    if (!window.AndroidSes || !confirm('Güvenlik duvarı kapatılsın mı?')) return;
    AndroidSes.kalkanKapat();
    yaz('voiceStatus', 'Güvenlik duvarı kapatıldı.');
  };

  function guncelle() {
    var d = {};
    try { d = JSON.parse(window.AndroidSes.durum()); } catch (e) { return; }
    var var_ = function (v) { return v === undefined ? '—' : v ? 'İzin var' : 'Kapalı'; };
    var sayi = function (v) { return v === undefined || isNaN(v) ? '—' : v.toFixed(1); };
    var cubuk = function (id, yuzde) { if ($(id)) $(id).style.width = Math.max(0, Math.min(100, yuzde || 0)) + '%'; };
    var ramDolu = d.ramToplam - d.ramBos, diskDolu = d.diskToplam - d.diskBos;
    dinliyor = !!d.dinliyor;
    yaz('pil', d.pil === undefined ? '—' : '%' + d.pil);
    cubuk('pilCubuk', d.pil);
    yaz('bos', 'Boş alan: ' + sayi(d.diskBos) + ' GB');
    yaz('ram', 'RAM: ' + sayi(ramDolu) + ' / ' + sayi(d.ramToplam) + ' GB');
    yaz('isi', 'Sıcaklık: ' + (d.sicaklik === undefined ? '—' : d.sicaklik + '°C'));
    if ($('asistan')) $('asistan').classList.toggle('acik', dinliyor);

    yaz('sifre', 'Depolama şifreleme: ' + (d.sifreli ? 'Açık' : 'Kapalı'));
    yaz('koruma', 'İndirme koruması: ' + (d.koruma ? 'Açık' : 'Kapalı'));
    yaz('yama', 'Güvenlik yaması: ' + (d.yama || '—'));
    yaz('kilit', d.ekranKilidi ? 'Açık: telefon korunuyor' : 'Kapalı: kilit koyun');
    yaz('iKamera', var_(d.kamera));
    yaz('iMikrofon', var_(d.mikrofon));
    yaz('iKonum', var_(d.konum));
    yaz('dinleme', dinliyor ? '"Nöbetçi" dinleniyor' : 'Kapalı, açmak için dokunun');
    yaz('vpn', d.vpn ? 'Açık' : 'Kapalı');
    yaz('engel', 'Engellenen uygulama: ' + (d.engelli || 0));
    yaz('sRam', 'RAM: ' + sayi(ramDolu) + ' GB');
    cubuk('cRam', ramDolu / d.ramToplam * 100);
    yaz('sDisk', 'Boş alan: ' + sayi(d.diskBos) + ' GB');
    cubuk('cDisk', diskDolu / d.diskToplam * 100);
    yaz('sIsi', 'Isı: ' + (d.sicaklik === undefined ? '—' : d.sicaklik + '°C'));
    cubuk('cIsi', d.sicaklik * 2);
    yaz('sPil', 'Pil: %' + (d.pil === undefined ? '—' : d.pil));
    cubuk('cPil', d.pil);
    // Seviye: ekran kilidi, şifreleme, indirme koruması, otomatik tarama
    var puan = [d.ekranKilidi, d.sifreli, d.koruma, d.otoTarama].filter(Boolean).length;
    yaz('seviye', 'AKTİF • GÜVENLİK SEVİYESİ: ' + ['DÜŞÜK', 'DÜŞÜK', 'ORTA', 'İYİ', 'YÜKSEK'][puan]);
  }

  function saatYaz() {
    var n = new Date(), h = n.getHours();
    yaz('saat', saat());
    yaz('gun', n.toLocaleDateString('tr-TR', { day: 'numeric', month: 'long', weekday: 'long' }));
    yaz('selam', h < 5 ? 'İyi geceler' : h < 12 ? 'Günaydın' : h < 18 ? 'İyi günler' : h < 22 ? 'İyi akşamlar' : 'İyi geceler');
  }

  // Görevler telefonda saklanır; dokununca tamamlanır, basılı tutunca silinir
  var gorevler = oku('sentinel_gorevler', null) || ['AI arayüzünü optimize et', 'Görsel komutları test et',
    'Günlük planlama ve rapor', 'Kodlama seansını başlat', 'Toplantı notlarını gözden geçir'].map(function (a) { return { ad: a }; });
  function gorevCiz() {
    var l = $('todoList');
    if (!l) return;
    l.textContent = gorevler.length ? '' : 'Görev yok.';
    gorevler.forEach(function (g, i) {
      var satir = document.createElement('div'), y = document.createElement('span');
      satir.className = 'gorev' + (g.bitti ? ' bitti' : '');
      y.textContent = g.ad;
      satir.append(g.bitti ? '☑' : '☐', y);
      satir.onclick = function () { g.bitti = !g.bitti; sakla('sentinel_gorevler', gorevler); gorevCiz(); };
      satir.oncontextmenu = function (e) { e.preventDefault(); gorevler.splice(i, 1); sakla('sentinel_gorevler', gorevler); gorevCiz(); };
      l.appendChild(satir);
    });
  }
  window.addTodo = function () {
    var ad = prompt('Yeni görev yaz:');
    if (ad) { gorevler.push({ ad: ad }); sakla('sentinel_gorevler', gorevler); gorevCiz(); }
  };
  window.fillCmd = function (t) { $('cmdInput').value = t; };
  window.googleSearch = function (e) {
    e.preventDefault();
    var q = $('gQuery').value.trim();
    if (q) window.open('https://www.google.com/search?q=' + encodeURIComponent(q), '_blank');
  };

  saatYaz(); gorevCiz(); gunlukCiz(); guncelle();
  setInterval(saatYaz, 15000);
  setInterval(guncelle, 10000);
  var eski = oku('sentinel_hava2', null);
  if (eski) havaYaz(eski);
  if (!eski || Date.now() - eski.t > 1800000 || eski.sehir !== kayitliSehir()) havaAl(kayitliSehir());
})();
