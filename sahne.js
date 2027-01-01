// Arka plan videosu, açılış videosu, konuşma halkası ve alt levhalar (tüm ana sayfalarda ortak)
(function () {
  var govde = document.body;
  var ayar = {};
  try { ayar = JSON.parse(localStorage.getItem('gardiyan_settings_v1') || '{}'); } catch (e) {}
  var kok = document.documentElement.style;
  var renk = ayar.colorTone || '#35e6ff';
  kok.setProperty('--accent', renk);
  if (ayar.glassBlur !== undefined) kok.setProperty('--blur', ayar.glassBlur + 'px');
  if (ayar.glassAlpha !== undefined) kok.setProperty('--glass-alpha', ayar.glassAlpha);

  // Karakter videosu sesli döner; dinlerken ve konuşurken susar. Oynamaya başlamadan görünmez
  var v = document.createElement('video');
  v.id = 'sahne';
  v.loop = v.autoplay = v.playsInline = true;
  v.addEventListener('playing', function () { v.classList.add('hazir'); });
  v.src = govde.dataset.video;
  // Video gecikse ya da takılsa da arka plan siyah kalmasın
  govde.style.background = '#02060f url(' + govde.dataset.video.replace('.mp4', '.jpg') + ') center/cover no-repeat fixed';
  // Müzik çalıyorsa video susar. Başka uygulama sesi alıp videoyu durdurursa da sesli devam etmez
  var muzik = false, kesildi = false, kendim = false;
  function yerelMuzik() {
    var s = window.AndroidSes;
    return !!(s && s.muzikCaliyor && s.muzikCaliyor());
  }
  // durdurup sessiz başlatmak ses odağını kesin olarak bırakır
  function sessizeAl() {
    kendim = true;
    v.pause();
    v.muted = true;
    v.play().catch(function () {});
    var gv = document.querySelector('#giris video');
    if (gv) gv.muted = true;
    setTimeout(function () { kendim = false; }, 300);
  }
  window.__muzikBasladi = function () { kesildi = true; sessizeAl(); };
  window.__muzikDurdu = function () { muzik = kesildi = false; };
  window.__sahneDevam = function () { kesildi = false; muzik = yerelMuzik(); };
  v.addEventListener('pause', function () {
    if (!kendim && !v.muted && !document.hidden && !v.ended) { kesildi = true; v.muted = true; }
  });
  muzik = yerelMuzik();
  setInterval(function () {
    var m = yerelMuzik();
    if (muzik && !m) kesildi = false;
    if (m && !muzik && !v.muted) sessizeAl();
    muzik = m;
  }, 700);
  var sonZaman = -1, takildi = 0;
  setInterval(function () {
    if (document.hidden) return;
    takildi = v.currentTime === sonZaman ? takildi + 1 : 0;
    sonZaman = v.currentTime;
    if (takildi >= 3) {
      takildi = 0; kendim = true; v.classList.remove('hazir'); v.load();
      setTimeout(function () { kendim = false; }, 300);
    }
    if (v.paused) v.play().catch(function () {});
  }, 1000);
  v.muted = muzik || !!(govde.dataset.giris && window.__ilkAcilis);
  govde.prepend(v);
  var engelli = false; // tarayıcı sesli oynatmaya dokunmadan izin vermediyse
  v.play().catch(function () {
    engelli = true;
    v.muted = true;
    v.play().catch(function () {});
    document.addEventListener('click', function () { engelli = false; }, { once: true, capture: true });
  });
  // Mikrofon dinlerken, asistan konuşurken ve açılış videosu oynarken karakter sesi susar
  setInterval(function () {
    var s = window.AndroidSes;
    v.muted = engelli || muzik || kesildi || !!window.__dinliyor || !!window.__konusuyor || !!(s && s.konusuyorMu && s.konusuyorMu()) ||
      !!document.getElementById('giris');
  }, 150);
  document.addEventListener('visibilitychange', function () { if (!document.hidden) v.play().catch(function () {}); });

  // Açılış videosu yalnızca uygulama ilk açıldığında
  if (govde.dataset.giris && window.__ilkAcilis) {
    var g = document.createElement('div');
    g.id = 'giris';
    g.innerHTML = '<video playsinline autoplay></video><button type="button">Atla ⏭</button>';
    var gv = g.firstChild;
    var kapat = function () {
      g.style.opacity = '0';
      gv.pause();
      setTimeout(function () { g.remove(); }, 650);
    };
    gv.onended = gv.onerror = kapat;
    g.lastChild.onclick = kapat;
    govde.appendChild(g);
    gv.muted = muzik;
    gv.src = govde.dataset.giris;
    gv.play().catch(function () { gv.muted = true; gv.play().catch(kapat); });
  }

  // Menüler 400x860 birime göre çizildi; her telefonda oranı korunarak ölçeklenir
  var katman = document.querySelector('.katman');
  function olcekle() {
    var o = Math.min(innerWidth / 400, innerHeight / 860);
    katman.style.zoom = o;
    katman.style.width = innerWidth / o + 'px';
    katman.style.height = innerHeight / o + 'px';
    var alt = katman.querySelector('.alt');
    alt.style.left = alt.style.right = alt.style.bottom = '0';
  }
  olcekle();
  addEventListener('resize', olcekle);

  // Uygulama açılırken kısa animasyon
  window.__uygulamaAc = function (ad) {
    var eski = document.getElementById('uygAc');
    if (eski) eski.remove();
    var u = document.createElement('div');
    u.id = 'uygAc';
    u.innerHTML = '<i></i><i></i><i></i><b></b><small>AÇILIYOR</small>';
    u.querySelector('b').textContent = ad;
    govde.appendChild(u);
    setTimeout(function () { u.remove(); }, 2200);
  };

  if (govde.dataset.halka === undefined) return;
  // Konuşma halkası: yerdeki neonların üstünde, videoya göre konumlanır (video 448x768)
  var c = document.createElement('canvas');
  c.id = 'halka';
  govde.appendChild(c);
  var x = c.getContext('2d'), W = 300, ek = Math.min(window.devicePixelRatio || 1, 2);
  function yerlestir() {
    var o = Math.max(innerWidth / 448, innerHeight / 768), gen = 448 * o, yuk = 768 * o;
    var g = gen * 0.37 * 300 / 216; // halka çapı video genişliğinin %37'si
    var y = g * 0.67;
    c.style.width = g + 'px';
    c.style.height = y + 'px';
    c.style.left = (innerWidth - g) / 2 + 'px';
    c.style.top = (innerHeight - yuk) / 2 + yuk * 0.728 - y / 2 + 'px';
    var yazi = document.getElementById('halkaYazi');
    if (yazi) yazi.style.top = (innerHeight - yuk) / 2 + yuk * 0.728 + y * 0.36 + 'px';
    c.width = g * ek;
    c.height = y * ek;
  }
  var yaziKutu = document.createElement('div');
  yaziKutu.id = 'halkaYazi';
  govde.appendChild(yaziKutu);
  yerlestir();
  addEventListener('resize', yerlestir);

  var parcaciklar = [];
  for (var i = 0; i < 70; i++) parcaciklar.push([Math.random() * 6.28, 64 * (1.02 + Math.random() * 0.48), Math.random() < 0.5 ? -1 : 1, (Math.random() - 0.5) * 2.4]);
  var konusuyor = false, guc = 0, t = 0, son = 0;
  setInterval(function () {
    var s = window.AndroidSes;
    konusuyor = !!window.__konusuyor || !!(s && s.konusuyorMu && s.konusuyorMu());
    yaziKutu.textContent = window.__dinliyor ? 'DİNLİYORUM' : konusuyor ? 'KONUŞUYOR' : govde.dataset.halka || 'HAZIR';
    var d = document.getElementById('voiceStatus');
    if (d) d.style.visibility = /^(SES ALGILAMA: AKTİF|DİNLİYORUM\.\.\.)$/.test(d.textContent) ? 'hidden' : '';
    var sd = document.getElementById('sesDurum');
    if (sd) sd.textContent = window.__dinliyor ? 'DİNLİYOR' : 'AKTİF';
  }, 200);

  function don(p, ax, ay, az) {
    var px = p[0], py = p[1], pz = 0, a, b;
    a = py * Math.cos(ax) - pz * Math.sin(ax); b = py * Math.sin(ax) + pz * Math.cos(ax); py = a; pz = b;
    a = px * Math.cos(ay) + pz * Math.sin(ay); b = -px * Math.sin(ay) + pz * Math.cos(ay); px = a; pz = b;
    return [px * Math.cos(az) - py * Math.sin(az), px * Math.sin(az) + py * Math.cos(az), pz];
  }
  function daire(px, py, r, dolgu) { x.fillStyle = dolgu; x.beginPath(); x.arc(px, py, r, 0, 7); x.fill(); }

  function ciz(an) {
    requestAnimationFrame(ciz);
    var fark = an - son;
    if (fark < 33 || document.hidden) return; // saniyede 30 kare yeter
    son = an;
    var dt = Math.min(fark, 100) / 1000;
    t += dt * (konusuyor ? 2.5 : 1.2);
    var s = an / 1000;
    var hedef = konusuyor ? Math.abs(Math.sin(s * 13) * 0.6 + Math.sin(s * 5.6) * 0.4) : 0.04;
    guc += (hedef - guc) * 0.5;
    var o = c.width / W;
    x.setTransform(o, 0, 0, c.height / W, 0, 0);
    x.clearRect(0, 0, W, W);
    x.translate(W / 2, W / 2);
    x.globalCompositeOperation = 'source-over';
    var golge = x.createRadialGradient(0, 0, 20, 0, 0, 145);
    golge.addColorStop(0, 'rgba(0,4,12,.55)'); golge.addColorStop(1, 'rgba(0,4,12,0)');
    daire(0, 0, 145, golge);
    x.globalCompositeOperation = 'lighter';
    // plazma çekirdek
    var R = 36 * (1 + 0.3 * guc);
    var isik = x.createRadialGradient(0, 0, 0, 0, 0, R * 2);
    isik.addColorStop(0, '#fff'); isik.addColorStop(0.22, '#aef7ff'); isik.addColorStop(0.45, 'rgba(20,170,255,.55)'); isik.addColorStop(1, 'rgba(0,80,255,0)');
    daire(0, 0, R * 2, isik);
    x.strokeStyle = renk; x.lineWidth = 3; x.shadowColor = renk; x.shadowBlur = 12;
    x.beginPath();
    for (var i = 0; i <= 90; i++) {
      var u = i / 90 * 6.2832, w = R * (1 + (0.05 + 0.18 * guc) * (Math.sin(5 * u + t * 4) * 0.6 + Math.sin(3 * u - t * 3) * 0.4));
      x[i ? 'lineTo' : 'moveTo'](w * Math.cos(u), w * Math.sin(u));
    }
    x.stroke();
    x.shadowBlur = 0;
    // dönen jiroskop halkaları
    [[68, 1.25, t, 0.3, '#46ebff'], [82, t * 0.8, 1.0, -0.6, '#288cff'], [96, 1.35, -0.35, t * 0.6, '#aafaff']].forEach(function (h) {
      var n = [];
      for (var i = 0; i <= 60; i++) { var u = i / 60 * 6.2832; n.push(don([h[0] * Math.cos(u), h[0] * Math.sin(u)], h[1], h[2], h[3])); }
      x.strokeStyle = h[4];
      for (var j = 0; j < 60; j++) {
        if (j % 20 > 16) continue;
        var z = (n[j][2] / h[0] + 1) / 2;
        x.globalAlpha = 0.3 + 0.7 * z; x.lineWidth = 1 + 2.2 * z;
        x.beginPath(); x.moveTo(n[j][0], n[j][1]); x.lineTo(n[j + 1][0], n[j + 1][1]); x.stroke();
      }
      x.globalAlpha = 1;
      var q = n[Math.floor(t * 20 + h[0]) % 60];
      daire(q[0], q[1], 4, '#fff');
    });
    // ses çubukları
    x.strokeStyle = renk; x.lineWidth = 2;
    for (var k = 0; k < 72; k++) {
      var a = k / 72 * 6.2832;
      var boy = 2 + (konusuyor ? guc * 24 * Math.abs(Math.sin(k * 0.7 + s * 11) * Math.sin(k * 0.23 - s * 6)) : 1.5 * Math.abs(Math.sin(k * 0.5 + s * 2)));
      x.beginPath(); x.moveTo(106 * Math.cos(a), 106 * Math.sin(a)); x.lineTo((106 + boy) * Math.cos(a), (106 + boy) * Math.sin(a)); x.stroke();
    }
    parcaciklar.forEach(function (p) {
      var u = p[0] + p[2] * t * 0.5, r = p[1] * (1 + 0.15 * guc);
      daire(r * Math.cos(u), r * Math.sin(u) * Math.cos(p[3] * 0.4), 1.2, '#96f0ff');
    });
  }
  requestAnimationFrame(ciz);
})();
