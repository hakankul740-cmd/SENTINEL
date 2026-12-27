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
  window.__sesSonucu = function (metin) {
    var r = window.__ses;
    if (!r) return;
    if (metin === null) { if (r.onerror) r.onerror(); return; }
    r.onresult({ results: [[{ transcript: metin }]] });
    if (window.__hedef === 'cmdInput') window.sendCmd();
  };

  // Kamera fotoğrafını Gemini'ye yorumlat
  window.__foto = async function (veri, soru) {
    var a = ayar();
    var key = (a.geminiKey || '').replace(/[^A-Za-z0-9._-]/g, '');
    if (!key) return alert('Önce Ayarlar sayfasında Gemini API anahtarını kaydedin.');
    soyle('Bakıyorum.');
    var modeller = [a.geminiModel || 'gemini-helium', 'gemini-3.8-flash', 'gemini-3.5-flash-lite'];
    var hata = '';
    for (var i = 0; i < modeller.length; i++) {
      try {
        var r = await fetch('https://generativelanguage.googleapis.com/v1beta/models/' + modeller[i] + ':generateContent', {
          method: 'POST',
          signal: AbortSignal.timeout(30000),
          headers: { 'Content-Type': 'application/json', 'x-goog-api-key': key },
          body: JSON.stringify({ contents: [{ parts: [
            { inlineData: { mimeType: 'image/jpeg', data: veri } },
            { text: 'Türkçe, kısa ve doğal konuş, markdown kullanma. Bu fotoğrafı tara: ne görüyorsun, yazı varsa oku. İstek: ' + soru }
          ] }] })
        });
        var j = await r.json();
        if (!r.ok) { hata = 'Hata ' + r.status + ': ' + (j.error && j.error.message); continue; }
        var metin = j.candidates[0].content.parts.map(function (p) { return p.thought ? '' : p.text || ''; }).join('').trim();
        soyle(metin);
        if (a.autoSpeak !== false) alert(metin);
        return;
      } catch (e) { hata = e.message; }
    }
    alert(hata || 'Fotoğraf yorumlanamadı.');
  };
})();
