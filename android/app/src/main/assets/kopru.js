// Sayfa ile Android arasındaki köprü (uygulama her sayfa açılışında çalıştırır)
(function () {
  if (window.__kopru) return;
  window.__kopru = true;
  var koy = function (ad, deger) { Object.defineProperty(window, ad, { value: deger, configurable: true, writable: true }); };

  // Telefonun konuşma motoru
  koy('SpeechSynthesisUtterance', function (metin) { this.text = metin; });
  koy('speechSynthesis', {
    speak: function (u) { AndroidSes.konus(String(u.text), Number(u.rate) || 1, Number(u.pitch) || 1); },
    cancel: function () { AndroidSes.sus(); }
  });

  // Mikrofon
  koy('SpeechRecognition', function () {
    this.start = function () { window.__ses = this; AndroidSes.dinle(); };
  });

  function ayar() {
    try { return JSON.parse(localStorage.getItem('gardiyan_settings_v1') || '{}'); } catch (e) { return {}; }
  }
  function soyle(metin) {
    var a = ayar();
    if (a.autoSpeak === false) return alert(metin);
    var d = document.getElementById('voiceStatus');
    if (d) d.textContent = metin;
    speechSynthesis.cancel();
    var u = new SpeechSynthesisUtterance(metin);
    u.rate = a.speechRate; u.pitch = a.voicePitch;
    speechSynthesis.speak(u);
  }

  // Arka plan dinlemenin Gemini'ye sorabilmesi için anahtarı uygulamaya aktar
  function aktar() {
    var a = ayar();
    AndroidSes.ayarla((a.geminiKey || '').replace(/[^A-Za-z0-9._-]/g, ''), a.geminiModel || 'gemini-helium');
  }
  aktar();
  document.addEventListener('click', function () { setTimeout(aktar, 100); }, true);
  setInterval(aktar, 3000);

  // Telefon komutları önce denenir, komut değilse Gemini'ye gider
  var gemini = window.sendCmd;
  if (gemini) window.sendCmd = function () {
    var giris = document.getElementById('cmdInput');
    var cevap = AndroidSes.komut(giris.value.trim());
    if (!cevap) return gemini();
    giris.value = '';
    if (cevap !== '-') soyle(cevap);
  };

  // Ana ekranda mikrofonla söylenen söz otomatik gönderilir
  var dinle = window.startVoice;
  if (dinle) window.startVoice = function (hedef) { window.__hedef = hedef; dinle(hedef); };
  // Konuşma bitince kısa onay tonu
  var sesOrtami;
  function onayTonu() {
    try {
      sesOrtami = sesOrtami || new (window.AudioContext || window.webkitAudioContext)();
      sesOrtami.resume();
      var o = sesOrtami.createOscillator(), g = sesOrtami.createGain(), t = sesOrtami.currentTime;
      o.frequency.value = 880;
      g.gain.setValueAtTime(0.15, t);
      g.gain.exponentialRampToValueAtTime(0.001, t + 0.09);
      o.connect(g);
      g.connect(sesOrtami.destination);
      o.start(t);
      o.stop(t + 0.1);
    } catch (e) {}
  }
  window.__sesSonucu = function (metin) {
    var r = window.__ses;
    if (!r) return;
    if (metin === null) { if (r.onerror) r.onerror(); return; }
    onayTonu();
    r.onresult({ results: [[{ transcript: metin }]] });
    if (window.__hedef === 'cmdInput') window.sendCmd();
  };
})();
