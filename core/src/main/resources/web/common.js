'use strict';
// Compatibile con le WebView datate delle TV: niente ?. ?? o replaceAll.
var PLAYER_COLORS = ['#d92b2b', '#c95a00', '#c42a78', '#6b3fa0', '#12805f', '#0f7fb8', '#8a4b1f', '#e0567f', '#4d6b12', '#3f4a5e', '#a0148c', '#b8860b'];
var WEDGES = ['#e5322d', '#ff8a1f', '#6b3fa0', '#1fa35b', '#d9307f', '#1592cf'];

function $(id) { return document.getElementById(id); }
function h(tag, cls, text) {
  var e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text !== undefined) e.textContent = text;
  for (var i = 3; i < arguments.length; i++) if (arguments[i]) e.appendChild(arguments[i]);
  return e;
}
function clear(e) { while (e.firstChild) e.removeChild(e.firstChild); return e; }
function euro(n) { return String(n).replace(/\B(?=(\d{3})+(?!\d))/g, '.') + ' €'; }
function findPlayer(s, id) { return s.players.filter(function (p) { return p.id === id; })[0]; }
function ranking(s) {
  return s.players.slice().sort(function (a, b) { return (b.total + b.round) - (a.total + a.round) || a.id - b.id; });
}
function roundTitle(s) {
  return s.fast ? 'Round veloce ' + s.fastNo + ' di ' + s.fastTotal : 'Manche ' + s.normalNo + ' di ' + s.normalTotal;
}
/** Tempo da mostrare: quello della mossa oppure, se chi è di turno è scollegato, quello per rientrare. */
function clock(s, receivedAt) {
  if (!s || !s.away && (!s.timerTotal || !/CHOOSE|CONSONANT|VOWEL|SOLVE|FAST|MYSTERY|CARDS/.test(s.phase))) return null;
  var left = Math.max(0, (s.away || s.timer) - (s.paused ? 0 : Date.now() - receivedAt));
  return { sec: Math.ceil(left / 1000), part: Math.min(1, left / (s.away ? s.awayTotal : s.timerTotal)) };
}
function showClock(s, receivedAt) {
  var c = clock(s, receivedAt), bar = $('timebar');
  bar.style.visibility = c ? '' : 'hidden';
  if (!c) return;
  bar.className = c.part < .25 ? 'low' : '';
  bar.querySelector('i').style.transform = 'scaleX(' + c.part + ')';
  bar.querySelector('b').textContent = c.sec;
  var a = document.querySelector('.awaysec');
  if (a) a.textContent = c.sec;
}
function awayText(s) {
  return h('span', '', 'Se non rientra entro ', h('span', 'awaysec', String(Math.ceil(s.away / 1000))), document.createTextNode(' secondi salta il turno'));
}
/** Le due carte del mistero; scoperte solo quando il server dice cosa c'era. */
function mysteryCards(s, onPick) {
  var box = h('div', 'cards'), open = s.phase === 'CARD_SHOWN';
  [0, 1].forEach(function (n) {
    var bad = s.bankruptCard === n, c = h(onPick ? 'button' : 'div', 'card' + (open ? ' open' + (bad ? ' bad' : ' win') + (s.picked === n ? '' : ' other') : ''),
      open ? (bad ? 'Bancarotta' : '3.000 €') : '?');
    if (onPick) { c.type = 'button'; c.setAttribute('aria-label', 'Carta ' + (n + 1)); c.onclick = function () { onPick(n); }; }
    box.appendChild(c);
  });
  return box;
}

/** Collegamento al server con riconnessione automatica. */
function connect(hello, onMessage, onStatus) {
  var ws, last = 0, retry;
  function open() {
    clearTimeout(retry);
    ws = new WebSocket('ws://' + location.host + '/ws');
    last = Date.now();
    ws.onopen = function () { ws.send(JSON.stringify(hello())); onStatus(true); };
    ws.onmessage = function (e) {
      last = Date.now();
      var m = JSON.parse(e.data);
      if (m.t !== 'pong') onMessage(m);
    };
    ws.onclose = function () { onStatus(false); clearTimeout(retry); retry = setTimeout(open, 1000); };
  }
  function drop() { var old = ws; old.onclose = old.onmessage = old.onopen = null; old.close(); onStatus(false); open(); }
  setInterval(function () {
    if (ws.readyState === 1) ws.send('{"t":"ping"}');
    if (ws.readyState < 2 && Date.now() - last > 13000) drop();
  }, 4000);
  document.addEventListener('visibilitychange', function () {
    if (!document.hidden && (ws.readyState > 1 || Date.now() - last > 9000)) drop();
  });
  open();
  return function (m) { if (ws.readyState === 1) ws.send(JSON.stringify(m)); };
}

/** Disegna la ruota: spicchi uguali, il primo comincia in alto. */
function drawWheel(canvas, segments, size) {
  canvas.width = canvas.height = size;
  var c = canvas.getContext('2d'), r = size / 2, step = Math.PI * 2 / segments.length, n = 0;
  c.translate(r, r);
  segments.forEach(function (s, i) {
    var a = i * step - Math.PI / 2, gold = s === '2000', mystery = s === '500 ?', fill, ink = '#fff';
    if (gold) {
      fill = c.createRadialGradient(0, 0, r * .25, 0, 0, r);
      fill.addColorStop(0, '#b87a00'); fill.addColorStop(.45, '#ffd84a'); fill.addColorStop(.7, '#fff3b0'); fill.addColorStop(1, '#e0a100');
      ink = '#3d2600';
    } else if (mystery) {
      fill = c.createRadialGradient(0, 0, r * .3, 0, 0, r);
      fill.addColorStop(0, '#00d1c1'); fill.addColorStop(.6, '#0c1a57'); fill.addColorStop(1, '#0c1a57');
      ink = '#5ff5e8';
    } else if (s === 'BANCAROTTA') fill = '#000';
    else if (s === 'PASSA') { fill = '#fff'; ink = '#0c1a57'; }
    else fill = WEDGES[n++ % WEDGES.length];
    c.beginPath(); c.moveTo(0, 0); c.arc(0, 0, r * .955, a, a + step); c.closePath();
    c.fillStyle = fill; c.fill();
    c.lineWidth = size * .003; c.strokeStyle = '#0c1a57'; c.stroke();
    // Il testo corre dal bordo verso il centro.
    c.save(); c.rotate(a + step / 2); c.fillStyle = ink; c.textAlign = 'right'; c.textBaseline = 'middle';
    var word = s.length > 4 && !mystery;
    c.font = '800 ' + size * (word ? .052 : .088) + 'px Tessere, sans-serif';
    c.fillText(s, r * .885, size * .004);
    c.restore();
  });
  c.beginPath(); c.arc(0, 0, r * .97, 0, Math.PI * 2); c.lineWidth = r * .05; c.strokeStyle = '#0c1a57'; c.stroke();
  for (var i = 0; i < segments.length; i++) {
    var p = i * step - Math.PI / 2;
    c.beginPath(); c.arc(Math.cos(p) * r * .97, Math.sin(p) * r * .97, r * .014, 0, Math.PI * 2); c.fillStyle = '#fff'; c.fill();
  }
  c.beginPath(); c.arc(0, 0, r * .3, 0, Math.PI * 2); c.fillStyle = '#1b3bb5'; c.fill(); c.lineWidth = r * .03; c.strokeStyle = '#0c1a57'; c.stroke();
}
function segmentAt(angle, n) { return Math.floor((((-angle % 360) + 360) % 360) / (360 / n)) % n; }
function fontsReady(cb) {
  var done = false, go = function () { if (!done) { done = true; cb(); } };
  if (document.fonts && document.fonts.load) {
    Promise.all([document.fonts.load('800 40px Tessere'), document.fonts.load('40px Insegna')]).then(go, go);
    setTimeout(go, 3000);
  } else go();
}
