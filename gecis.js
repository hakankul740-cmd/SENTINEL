// Mod geçiş animasyonu. Video hazır olana kadar ekranı örter; açılış videosu yalnızca ilk girişte oynar.
(function () {
  var ilk = true;
  try { ilk = !sessionStorage.getItem('sentinel_acildi'); sessionStorage.setItem('sentinel_acildi', '1'); } catch (e) {}
  window.__ilkAcilis = ilk;

  // Tarayıcı kaydı silinmişse ayarları telefondaki kopyadan geri yükle
  try {
    if (!localStorage.getItem('gardiyan_settings_v1') && window.AndroidSes && AndroidSes.ayarOku) {
      var yedek = AndroidSes.ayarOku();
      if (yedek) localStorage.setItem('gardiyan_settings_v1', yedek);
    }
  } catch (e) {}

  var adlar = { gardiyan: 'GARDİYAN', ayarlar: 'AYARLAR', guvenlik: 'GÜVENLİK', kamera: 'CANLI TARAMA' };
  function ad(url) { var m = /(gardiyan|ayarlar|guvenlik|kamera)\.html/.exec(url); return m ? adlar[m[1]] : 'ANA EKRAN'; }

  var stil = document.createElement('style');
  stil.textContent =
    '#gecis{position:fixed;inset:0;z-index:2147483647;background:radial-gradient(circle,#0a2a52,#02060f 70%);display:flex;align-items:center;justify-content:center;transition:opacity .28s,clip-path .38s ease;clip-path:circle(150% at 50% 50%)}' +
    '#gecis.acil{opacity:0;clip-path:circle(0% at 50% 50%);pointer-events:none}' +
    '#gecis i{position:absolute;width:210px;height:210px;border-radius:50%;border:2px solid transparent;border-top-color:#35e6ff;border-bottom-color:#1666e8;animation:gdon .9s linear infinite;box-shadow:0 0 22px rgba(53,230,255,.35)}' +
    '#gecis i+i{width:160px;height:160px;border-color:transparent #7ff4ff;animation-direction:reverse;animation-duration:.7s}' +
    '#gecis i+i+i{width:250px;height:250px;border:1px dashed rgba(53,230,255,.55);animation-duration:3s}' +
    '#gecis b{color:#dff8ff;font:700 14px sans-serif;letter-spacing:5px;text-shadow:0 0 12px #13b6ff;text-align:center;max-width:140px}' +
    '#gecis u{position:absolute;left:0;right:0;height:2px;background:linear-gradient(90deg,transparent,#35e6ff,transparent);animation:gtara .8s linear infinite}' +
    '@keyframes gdon{to{transform:rotate(360deg)}}@keyframes gtara{from{top:0}to{top:100%}}';
  document.documentElement.appendChild(stil);

  var o;
  function ortu(yazi) {
    if (o) o.remove();
    o = document.createElement('div');
    o.id = 'gecis';
    o.innerHTML = '<i></i><i></i><i></i><b></b><u></u>';
    o.querySelector('b').textContent = yazi;
    document.documentElement.appendChild(o);
    return o;
  }
  function ac() {
    var bu = o;
    if (!bu) return;
    bu.classList.add('acil');
    setTimeout(function () { bu.remove(); }, 450);
  }

  // İlk açılışta açılış videosu oynadığı için örtü yalnızca mod geçişlerinde
  if (!ilk) {
    ortu(ad(location.pathname));
    var basla = Date.now(), bitti = false;
    var hazir = function () {
      if (bitti) return;
      bitti = true;
      setTimeout(ac, Math.max(0, 450 - (Date.now() - basla)));
    };
    document.addEventListener('playing', hazir, true);
    // Sayfa düğmeleri örtünün üstünde kalmasın
    document.addEventListener('DOMContentLoaded', function () { if (o) document.documentElement.appendChild(o); });
    setTimeout(hazir, 1200);
  }

  window.git = function (url) {
    var yeni = ortu(ad(url));
    yeni.classList.add('acil');
    yeni.offsetWidth; // başlangıç durumunu uygula
    yeni.classList.remove('acil');
    setTimeout(function () { location.href = url; }, 300);
  };
  document.addEventListener('click', function (e) {
    var a = e.target.closest && e.target.closest('a[href*=".html"]');
    if (!a) return;
    e.preventDefault();
    window.git(a.getAttribute('href'));
  }, true);
  window.addEventListener('pageshow', function (e) { if (e.persisted) ac(); });
})();
