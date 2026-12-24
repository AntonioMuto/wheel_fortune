'use strict';
var S = null, stage = $('stage'), receivedAt = 0, focusId = 'start', menuOpen = false;

function resize() {
  var w = Math.min(innerWidth, innerHeight * 16 / 9);
  document.documentElement.style.fontSize = w / 16 + 'px';
}
addEventListener('resize', resize); resize();

// ------------------------------------------------------------------ suoni
var audio = null;
function tone(freq, at, len, type, vol, to) {
  try {
    if (!audio) audio = new (window.AudioContext || window.webkitAudioContext)();
    if (audio.state === 'suspended') audio.resume();
    var t = audio.currentTime + at, o = audio.createOscillator(), g = audio.createGain();
    o.type = type || 'sine'; o.frequency.setValueAtTime(freq, t);
    if (to) o.frequency.exponentialRampToValueAtTime(to, t + len);
    g.gain.setValueAtTime(vol || .2, t); g.gain.exponentialRampToValueAtTime(.001, t + len);
    o.connect(g); g.connect(audio.destination); o.start(t); o.stop(t + len);
  } catch (e) { /* senza audio si gioca lo stesso */ }
}
var play = {
  tick: function () { tone(1500, 0, .03, 'square', .07); },
  ding: function (at) { tone(1175, at, .5, 'sine', .25); tone(2350, at, .3, 'sine', .08); },
  bad: function () { tone(150, 0, .6, 'sawtooth', .18); tone(142, 0, .6, 'sawtooth', .18); },
  bankrupt: function () { tone(500, 0, 1.3, 'sawtooth', .18, 70); },
  pass: function () { tone(392, 0, .2, 'triangle', .3); tone(262, .2, .4, 'triangle', .3); },
  buzz: function () { tone(880, 0, .12, 'square', .15); tone(880, .16, .25, 'square', .15); },
  win: function () { [523, 659, 784, 1047, 784, 1047].forEach(function (f, i) { tone(f, i * .14, i === 5 ? .9 : .2, 'triangle', .28); }); },
  intro: function () { [392, 523, 659].forEach(function (f, i) { tone(f, i * .12, .3, 'triangle', .25); }); }
};

// Voci registrate (assets/audio): una a caso per categoria, mai la stessa due volte di fila.
var clips = {}, lastClip = {}, playing = null;
fetch('audio/index.json').then(function (r) { return r.json(); }).then(function (names) {
  names.forEach(function (n) {
    var a = new Audio('audio/' + encodeURIComponent(n)), k = n.split('_')[0].toLowerCase();
    a.preload = 'auto';
    (clips[k] = clips[k] || []).push(a);
  });
}).catch(function () { /* restano i suoni sintetici */ });
function voice(kind, fallback) {
  var list = (clips[kind] || []).filter(function (a, i, all) { return all.length < 2 || a !== lastClip[kind]; });
  if (playing) playing.pause();
  playing = null;
  if (!list.length || !S.settings.voice) return fallback();
  var a = lastClip[kind] = playing = list[Math.floor(Math.random() * list.length)];
  a.currentTime = 0;
  var p = a.play();
  if (p) p.catch(function (e) { if (e.name !== 'AbortError') fallback(); });
}

// ------------------------------------------------------------------ ruota
var wheel = $('wheel'), hub = $('hub'), pointer = $('pointer'), angle = 0, moveId = 0, spinning = false, idle = 0;
function setAngle(a) { angle = a; wheel.style.transform = 'rotate(' + a + 'deg)'; }
function hubText(t) { if (hub.textContent !== t) { hub.textContent = t; hub.className = t.length > 5 ? 'word' : t.length > 4 ? 'mid' : ''; } }
function animate(m) {
  var segs = S.wheel.segments, t0 = performance.now(), prev = -1, kick = 0, id = m.id;
  spinning = true;
  // Prima la ruota si porta al centro, poi il lancio parte davvero.
  requestAnimationFrame(function frame(now) {
    if (id !== moveId) return;
    var k = Math.min(1, Math.max(0, (now - t0) / m.ms)), e = 1 - Math.pow(1 - k, 3);
    setAngle(m.from + (m.to - m.from) * e);
    var i = segmentAt(angle, segs.length);
    if (i !== prev) { if (prev >= 0 && m.kind === 'spin') { play.tick(); kick = -24; } prev = i; hubText(segs[i]); }
    kick *= .8;
    pointer.style.transform = 'rotate(' + kick + 'deg)';
    if (k < 1) requestAnimationFrame(frame);
    else { spinning = false; pointer.style.transform = ''; }
  });
}
setInterval(function () { // in sala d'attesa la ruota gira piano
  if (S && S.phase === 'LOBBY') { idle += .06; wheel.style.transform = 'rotate(' + idle + 'deg)'; }
}, 33);

// ------------------------------------------------------------------ tabellone
var shown = [], shownKey = '';
function renderBoard(s) {
  var b = $('board'), key = s.roundNo + '/' + s.rows.join('').replace(/[^ .]/g, '#'), fresh = 0;
  if (key !== shownKey) {
    clear(b); shown = []; shownKey = key;
    s.rows.forEach(function (row) {
      var r = h('div', 'brow');
      row.split('').forEach(function (ch) {
        var c = h('div', 'cell' + (ch === ' ' ? ' none' : ''));
        shown.push({ el: c, ch: null }); r.appendChild(c);
      });
      b.appendChild(r);
    });
  }
  var delay = s.phase === 'ROUND_END' ? .05 : .35, i = 0;
  s.rows.join('').split('').forEach(function (ch) {
    var c = shown[i++];
    if (ch === c.ch || ch === ' ' || ch === '.') return;
    var was = c.ch; c.ch = ch;
    c.el.className = 'cell on' + (was === '_' && ch !== '_' ? ' new' : '');
    if (ch !== '_') {
      c.el.textContent = ch;
      if (was === '_') { c.el.style.animationDelay = fresh * delay + 's'; c.el.style.animationFillMode = 'both'; if (s.phase !== 'ROUND_END') play.ding(fresh * delay); fresh++; }
    }
  });
}

// ------------------------------------------------------------------ resto dello schermo
function statusText(s) {
  var p = findPlayer(s, s.current), n = p ? p.name : '';
  switch (s.phase) {
    case 'CHOOSE': return 'Tocca a ' + n;
    case 'SHUFFLE': return n + ' mischia la ruota';
    case 'SPIN': return n + ' gira la ruota';
    case 'CONSONANT': return s.mystery ? n + ' è sul mistero: serve una consonante' : n + ' sceglie una consonante per ' + euro(s.value);
    case 'MYSTERY': return n + ' decide se rischiare';
    case 'VOWEL': return n + ' compra una vocale';
    case 'SOLVE': return n + ' prova a dare la soluzione';
    case 'FAST_REVEAL': return s.timerTotal ? 'Ultima occasione, prenotatevi' : 'Prenotatevi se sapete la frase';
    case 'FAST_ANSWER': return n + ' si prenota e risponde';
    case 'NOTICE': return n;
    case 'ROUND_END': return 'La soluzione';
  }
  return '';
}
function renderPlayers(s) {
  var box = clear($('players'));
  s.players.forEach(function (p) {
    var d = h('div', 'desk' + (p.id === s.current ? ' cur' : '') + (p.on ? '' : ' away') + (p.locked ? ' locked' : ''), undefined,
      h('b', '', p.name), h('div', 'tot', euro(p.total)), h('div', 'rnd', s.fast || s.phase === 'ROUND_END' ? '' : (s.players.length > 7 ? '+ ' : 'manche ') + euro(p.round)));
    d.style.background = PLAYER_COLORS[p.color];
    box.appendChild(d);
  });
}
// Aggiorna subito il valore locale: due pressioni rapide valgono due passi.
function change(name, d, min, max) {
  var m = { t: 'settings' };
  m[name] = S.settings[name] = Math.max(min, Math.min(max, S.settings[name] + d));
  send(m); render();
}
function toggleVoice() {
  S.settings.voice = !S.settings.voice;
  if (!S.settings.voice && playing) playing.pause();
  send({ t: 'settings', voice: S.settings.voice }); render();
}
function options(s) {
  return [
    { id: 'start', go: true, off: !s.players.length, label: s.players.length ? 'Inizia la partita' : 'In attesa di giocatori', act: function () { send({ t: 'start' }); } },
    { id: 'normal', name: 'Manche', label: '‹ ' + s.settings.normal + ' ›', step: function (d) { change('normal', d, 1, 10); } },
    { id: 'fast', name: 'Round veloci', label: '‹ ' + s.settings.fast + ' ›', step: function (d) { change('fast', d, 0, 10); } },
    { id: 'reveal', name: 'Una lettera ogni', label: '‹ ' + String(s.settings.reveal / 1000).replace('.', ',') + ' s ›', step: function (d) { change('reveal', d * 500, 1000, 6000); } },
    { id: 'voice', name: 'Gerry Scotti', label: s.settings.voice ? '‹ Sì ›' : '‹ No ›', step: toggleVoice }
  ];
}
function menuItems() {
  var over = !S || S.phase === 'LOBBY' || S.phase === 'GAME_OVER', a = [];
  a.push({ id: 'resume', label: over ? 'Torna al gioco' : 'Riprendi la partita', act: closeMenu });
  if (S && S.phase !== 'LOBBY') a.push({ id: 'voice', label: 'Gerry Scotti: ' + (S.settings.voice ? 'sì' : 'no'), act: toggleVoice });
  if (!over && S.phase !== 'ROUND_END') a.push({ id: 'skip', label: 'Salta questo round', act: function () { send({ t: 'skip' }); menuOpen = false; } });
  if (!over) a.push({ id: 'end', label: 'Termina e vai alla classifica finale', act: function () { send({ t: 'end' }); menuOpen = false; } });
  if (window.RuotaTv) a.push({ id: 'exit', label: 'Esci dall’app', act: function () { RuotaTv.exit(); } });
  return a;
}
function openMenu() { menuOpen = true; focusId = 'resume'; if (S && !S.paused) send({ t: 'pause' }); render(); }
function closeMenu() { menuOpen = false; if (S && S.paused) send({ t: 'pause' }); render(); }
window.onTvBack = function () { if (menuVisible()) closeMenu(); else openMenu(); };
function menuVisible() { return menuOpen || (S && S.paused); }

function items() { return menuVisible() ? menuItems() : S && S.phase === 'LOBBY' ? options(S) : []; }
function renderItems(box, list) {
  if (!list.some(function (o) { return o.id === focusId; })) focusId = list[0].id;
  list.forEach(function (o) {
    var e = h('div', 'opt' + (o.go ? ' go' : '') + (o.off ? ' off' : '') + (o.id === focusId ? ' focus' : ''));
    if (o.name) e.appendChild(h('small', '', o.name));
    e.appendChild(h('b', '', o.label));
    e.onclick = function (ev) {
      focusId = o.id;
      if (o.step) o.step(ev.clientX < e.getBoundingClientRect().left + e.offsetWidth / 2 ? -1 : 1); else o.act();
      render();
    };
    box.appendChild(e);
  });
}
addEventListener('keydown', function (e) {
  if (!S) return;
  var k = e.key, list = items(), i = list.map(function (o) { return o.id; }).indexOf(focusId), menu = menuVisible();
  if (k === 'Escape' || k === 'ContextMenu') { e.preventDefault(); return onTvBack(); }
  if (k === 'Enter' || k === ' ') {
    e.preventDefault();
    if (e.repeat) return;
    if (list.length) { var o = list[i]; if (o && o.act && !o.off) o.act(); else if (o && o.step) o.step(1); }
    else if (S.phase === 'ROUND_END') send({ t: 'next' });
    else if (S.phase === 'GAME_OVER') send({ t: 'lobby' });
    else openMenu();
    return;
  }
  if (!/^Arrow/.test(k) || !list.length) return;
  e.preventDefault();
  var dir = k === 'ArrowRight' || k === 'ArrowDown' ? 1 : -1, horizontal = k === 'ArrowRight' || k === 'ArrowLeft';
  // Nella sala d'attesa: destra/sinistra spostano, su/giù cambiano il valore.
  if (!menu && !horizontal) { if (list[i] && list[i].step) list[i].step(-dir); return; }
  focusId = list[Math.max(0, Math.min(list.length - 1, i + dir))].id;
  render();
});

function renderCover(s) {
  var c = clear($('cover'));
  c.className = '';
  if (s.phase === 'INTRO') {
    var p = findPlayer(s, s.current);
    c.className = 'show' + (s.fast ? ' veloce' : '');
    c.appendChild(h('h2', '', s.fast ? 'Round veloce ' + s.fastNo : 'Manche ' + s.normalNo));
    c.appendChild(h('p', 'cat', 'La definizione'));
    c.appendChild(h('p', 'def', s.category));
    c.appendChild(h('p', 'who', s.fast ? 'Chi indovina vince ' + euro(s.fastPrize) + '. Prenotatevi dal telefono.' : p ? 'Comincia ' + p.name : ''));
  } else if (s.phase === 'GAME_OVER') {
    var r = ranking(s), top = r[0], tie = r[1] && r[1].total === top.total;
    c.className = 'show' + (r.length > 7 ? ' small' : '');
    c.appendChild(h('h2', '', tie ? 'Parità' : 'Vince ' + top.name));
    var t = h('table');
    r.forEach(function (p, i) {
      var name = h('td', '', undefined), dot = h('i', 'dot');
      dot.style.background = PLAYER_COLORS[p.color];
      name.appendChild(dot); name.appendChild(document.createTextNode(p.name));
      t.appendChild(h('tr', '', undefined, h('td', '', String(i + 1)), name, h('td', '', euro(p.total))));
    });
    c.appendChild(t);
    c.appendChild(h('p', 'hint', 'Premi OK sul telecomando per una nuova partita'));
  }
}
function renderCards(s) {
  var c = clear($('cards')), p = findPlayer(s, s.current);
  c.className = s.phase === 'CARDS' || s.phase === 'CARD_SHOWN' ? 'show' : '';
  if (!c.className) return;
  c.appendChild(h('h2', '', 'Il mistero'));
  c.appendChild(h('p', '', s.phase === 'CARDS' ? (p ? p.name : '') + ' sceglie una carta: 3.000 € o bancarotta' : (p ? p.name : '') + ' ha scelto la carta ' + (s.picked + 1)));
  c.appendChild(mysteryCards(s));
  var t = h('div', s.away ? '' : 'awaysec'); t.id = 'cardtime';
  if (s.away) { t.appendChild(document.createTextNode((p ? p.name : '') + ' non è in linea. ')); t.appendChild(awayText(s)); }
  c.appendChild(t);
}
function renderSide(s) {
  var e = clear($('side')), r = s.result;
  if (s.phase !== 'ROUND_END' || !r) return;
  var w = findPlayer(s, r.winner);
  if (w) { e.appendChild(h('h2', '', w.name)); e.appendChild(h('p', '', 'vince')); e.appendChild(h('div', 'money', euro(r.prize))); }
  else { e.appendChild(h('h2', '', 'Nessun vincitore')); }
  e.appendChild(h('p', 'hint', 'OK per continuare'));
}

function render() {
  var s = S; if (!s) return;
  var ph = s.phase, fast = s.fast && ph !== 'ROUND_END' && ph !== 'GAME_OVER' && ph !== 'LOBBY';
  stage.className = (ph === 'LOBBY' ? 'lobby' : '') + (fast ? ' fast' : '') + (ph === 'SPIN' || (ph === 'SHUFFLE') ? ' spin' : '') +
    (ph !== 'LOBBY' && (s.fast || ph === 'ROUND_END' || ph === 'GAME_OVER') ? ' nowheel' : '');
  if (s.players.length > 7) stage.className += ' crowd';
  renderPlayers(s); renderCover(s); renderSide(s); renderCards(s);
  if (ph === 'LOBBY') {
    $('url').textContent = s.url ? s.url.replace('http://', '') : 'TV non collegata alla rete';
    var src = s.url ? 'qr.svg?u=' + encodeURIComponent(s.url) : '';
    if ($('qr').getAttribute('src') !== src) $('qr').setAttribute('src', src);
    $('qr').style.visibility = src ? '' : 'hidden';
    renderItems(clear($('setup')), options(s));
    hubText('');
  } else if (s.rows) {
    renderBoard(s);
    $('category').textContent = s.category;
    $('status').textContent = statusText(s);
    $('round').textContent = roundTitle(s) + (s.fast ? ', in palio ' + euro(s.fastPrize) : '');
    var n = $('notice'), who = findPlayer(s, s.current);
    n.className = s.notice ? 'show ' + s.notice.kind + (s.notice.sub.length > 26 ? ' long' : '') : '';
    if (s.notice) { n.children[0].textContent = s.notice.text; n.children[1].textContent = s.notice.sub; }
    else if (s.away && who && s.phase !== 'CARDS') {
      n.className = 'show info long';
      n.children[0].textContent = who.name + ' non è in linea';
      clear(n.children[1]).appendChild(awayText(s));
    } else if (s.phase === 'MYSTERY') {
      n.className = 'show info long';
      n.children[0].textContent = euro(s.safe) + ' sicuri';
      n.children[1].textContent = 'oppure due carte: 3.000 € o bancarotta';
    }
  }
  var m = $('menu'), vis = menuVisible();
  m.className = vis ? '' : 'hide';
  if (vis) { clear(m).appendChild(h('h2', '', s.paused ? 'Partita in pausa' : 'Menu')); renderItems(m, menuItems()); }
}

function update(s) {
  var old = S; S = s; receivedAt = Date.now();
  if (!s.settings.voice && playing) { playing.pause(); playing = null; }
  if (s.paused === false && old && old.paused) menuOpen = false;
  var m = s.wheel.move;
  if (s.phase !== 'LOBBY') {
    if (m && m.id !== moveId) {
      moveId = m.id;
      if (s.phase === 'SPIN' || s.phase === 'SHUFFLE') animate(m); else setAngle(s.wheel.angle);
    } else if (!spinning && (!old || old.phase === 'LOBBY')) setAngle(s.wheel.angle);
    if (!spinning && s.phase !== 'SPIN') hubText(s.mystery ? '500 ?' : s.value ? String(s.value) : '');
  }
  if (old && old.seq !== s.seq) {
    var n = s.notice;
    if (n && n.sound) voice(n.sound, play[n.kind]);
    else if (n && n.kind !== 'good' && n.kind !== 'info') play[n.kind]();
    if (s.phase === 'INTRO') play.intro();
    if (s.phase === 'FAST_ANSWER') play.buzz();
    if (s.phase === 'MYSTERY' || s.phase === 'CARDS') play.intro();
    if (s.phase === 'GAME_OVER') play.win();
    if (s.phase === 'ROUND_END') { if (s.result.sound) voice(s.result.sound, s.result.winner ? play.win : play.pass); else play.pass(); }
  }
  render();
}
setInterval(function () { showClock(S, receivedAt); }, 100);

var send = function () {};
fontsReady(function () {
  var drawn = false;
  send = connect(function () { return { t: 'hello', role: 'tv' }; }, function (m) {
    if (m.t !== 'state') return;
    if (!drawn) { drawn = true; drawWheel(wheel, m.wheel.segments, 1080); }
    update(m);
  }, function (on) { $('offline').className = on ? 'hide' : ''; });
});
