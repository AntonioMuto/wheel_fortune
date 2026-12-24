'use strict';
var S = null, tab = 'play', receivedAt = 0, panelKey = '', draft = '', draftSeq = -1, joinError = '';
var store = {
  get: function (k) { try { return localStorage.getItem(k) || ''; } catch (e) { return ''; } },
  set: function (k, v) { try { localStorage.setItem(k, v); } catch (e) { /* navigazione privata */ } }
};
var token = store.get('token');

function button(text, cls, act, off, sub) {
  var b = h('button', 'btn ' + (cls || ''), text);
  b.type = 'button'; b.disabled = !!off; b.onclick = act;
  if (sub) b.appendChild(h('small', '', sub));
  return b;
}
function cmd(t, extra) { return function () { var m = { t: t }; for (var k in extra) m[k] = extra[k]; send(m); }; }
function me() { return S && findPlayer(S, S.me); }
function mine() { return S.me && S.current === S.me; }
function solving() { return mine() && (S.phase === 'SOLVE' || S.phase === 'FAST_ANSWER'); }
function isHost() { return S.me && S.host === S.me; }

// ------------------------------------------------------------------ tabellone
function renderBoard() {
  var show = me() && S.rows && S.phase !== 'LOBBY' && S.phase !== 'GAME_OVER' && !(tab === 'rank');
  $('boardbox').className = show ? '' : 'hide';
  if (!show) return;
  var b = clear($('board')), k = 0, fill = solving();
  S.rows.forEach(function (row) {
    var r = h('div', 'brow');
    row.split('').forEach(function (ch) {
      var c = h('div', 'cell' + (ch === ' ' ? ' none' : ch === '.' ? '' : ' on'));
      if (ch === '_' && fill) {
        if (k < draft.length) { c.textContent = draft[k]; c.className += ' draft'; }
        else if (k === draft.length) c.className += ' next';
        k++;
      } else if (ch !== '_' && ch !== '.' && ch !== ' ') c.textContent = ch;
      r.appendChild(c);
    });
    b.appendChild(r);
  });
  $('category').textContent = S.category;
}
function hidden() { return S.rows.join('').split('_').length - 1; }

// ------------------------------------------------------------------ pannelli
function keyboard(enabled, onKey, extra) {
  var box = h('div', 'keys');
  ['QWERTYUIOP', 'ASDFGHJKL', 'ZXCVBNM'].forEach(function (row) {
    var r = h('div', 'krow');
    row.split('').forEach(function (l) {
      var b = h('button', 'key', l); b.type = 'button'; b.disabled = !enabled(l);
      b.onclick = function () { onKey(l); };
      r.appendChild(b);
    });
    box.appendChild(r);
  });
  if (extra) extra(box);
  return box;
}
function isVowel(l) { return 'AEIOU'.indexOf(l) >= 0; }

function message(title, text, money) {
  var c = h('div', 'center', undefined, h('h2', '', title));
  if (money) c.appendChild(h('div', 'money', money));
  if (text) c.appendChild(h('p', '', text));
  return c;
}

function joinPanel(p) {
  p.appendChild(h('h1', '', 'La Ruota della Fortuna'));
  if (joinError) p.appendChild(h('p', 'err', joinError));
  var f = h('form'), l = h('label', '', 'Come ti chiami?'), i = h('input');
  i.id = 'name'; l.htmlFor = 'name'; i.maxLength = 12; i.autocomplete = 'off'; i.value = store.get('name');
  var b = button('Entra in gioco', 'main'); b.type = 'submit';
  f.appendChild(l); f.appendChild(i); f.appendChild(b);
  f.onsubmit = function (e) {
    e.preventDefault();
    var n = i.value.trim();
    if (!n) { i.focus(); return; }
    store.set('name', n); i.blur(); joinError = ''; send({ t: 'join', name: n });
  };
  p.appendChild(f);
}
function setting(name, value, key, cur, step) {
  function b(sign, d) { var m = {}; m[key] = cur + d; var x = h('button', '', sign); x.type = 'button'; x.setAttribute('aria-label', name + ' ' + sign); x.onclick = cmd('settings', m); return x; }
  return h('div', 'setting', undefined, h('span', '', name), b('−', -step), h('b', '', value), b('+', step));
}
function voiceButton() {
  var on = S.settings.voice;
  return button('Gerry Scotti: ' + (on ? 'sì' : 'no'), '', cmd('settings', { voice: !on }), false, on ? 'La voce commenta gli eventi' : 'Solo effetti sonori');
}
function lobbyPanel(p) {
  if (isHost()) {
    var s = S.settings;
    p.appendChild(setting('Manche con la ruota', String(s.normal), 'normal', s.normal, 1));
    p.appendChild(setting('Round veloci', String(s.fast), 'fast', s.fast, 1));
    p.appendChild(setting('Una lettera ogni', String(s.reveal / 1000).replace('.', ',') + ' s', 'reveal', s.reveal, 500));
    var v = voiceButton(); v.style.marginBottom = '8px'; p.appendChild(v);
    p.appendChild(button('Inizia la partita', 'main', cmd('start')));
  } else p.appendChild(h('h2', '', 'Sei dentro. Tra poco si comincia!'));
  var l = rankList(false); l.style.marginTop = '16px'; p.appendChild(l);
}

function choosePanel(p) {
  var m = me();
  p.appendChild(button('Gira la ruota', 'main', function () { spin(.5); }, !S.consonantsLeft, S.consonantsLeft ? '' : 'Consonanti finite'));
  var row = h('div', 'row');
  row.appendChild(button('Compra vocale', '', cmd('vowel'), !S.vowelsLeft || m.round < S.vowelCost,
    !S.vowelsLeft ? 'Vocali finite' : m.round < S.vowelCost ? 'Servono ' + euro(S.vowelCost) : 'Costa ' + euro(S.vowelCost)));
  row.appendChild(button('Dai la soluzione', '', cmd('solve'), false, 'Se sbagli, passi'));
  p.appendChild(row);
  var sh = h('div', 'row'); sh.appendChild(button('Mischia la partenza', '', cmd('shuffle'))); p.appendChild(sh);
  if (S.consonantsLeft) p.appendChild(flick());
}
function spin(power) { if (navigator.vibrate) navigator.vibrate(40); send({ t: 'spin', power: power }); }

/** Ruota da lanciare: la velocità del dito decide giri e durata. */
function flick() {
  var box = h('div'), c = h('canvas'), a = S.wheel.angle, last = null, v = 0, sent = false;
  box.id = 'flick'; box.appendChild(c); drawWheel(c, S.wheel.segments, 960);
  function turn() { c.style.transform = 'rotate(' + a + 'deg)'; }
  turn();
  box.onpointerdown = function (e) { last = { x: e.clientX, t: e.timeStamp }; v = 0; try { box.setPointerCapture(e.pointerId); } catch (x) { /* non serve */ } };
  box.onpointermove = function (e) {
    if (!last || sent) return;
    var dx = e.clientX - last.x, dt = Math.max(1, e.timeStamp - last.t);
    v = v * .6 + (dx / dt) * .4; a += dx * .24; last = { x: e.clientX, t: e.timeStamp }; turn();
  };
  box.onpointerup = box.onpointercancel = function (e) {
    if (last && !sent && e.type === 'pointerup' && Math.abs(v) > .25) { sent = true; spin(Math.min(1, Math.abs(v) / 2.5)); }
    last = null;
  };
  return box;
}

function solvePanel(p) {
  var n = hidden();
  p.appendChild(h('h2', '', draft.length < n ? 'Completa la frase' : 'Pronto? Conferma la soluzione'));
  p.appendChild(keyboard(function () { return true; }, function (l) {
    if (draft.length < hidden()) { draft += l; render(true); }
  }, function (box) {
    var del = h('button', 'key wide', 'Cancella'); del.type = 'button';
    del.onclick = function () { draft = draft.slice(0, -1); render(true); };
    box.lastChild.appendChild(del);
    var row = h('div', 'row');
    if (S.phase === 'SOLVE') row.appendChild(button('Indietro', '', cmd('back')));
    row.appendChild(button('Conferma', 'main', function () { send({ t: 'answer', text: draft }); }, draft.length !== n));
    box.appendChild(row);
  }));
}

function playPanel(p) {
  var cur = findPlayer(S, S.current), n = cur ? cur.name : '', m = me();
  switch (S.phase) {
    case 'LOBBY': return lobbyPanel(p);
    case 'INTRO':
      p.appendChild(message(roundTitle(S), S.fast ? 'Le lettere compaiono da sole: prenotati appena sai la frase.' : mine() ? 'Cominci tu!' : 'Comincia ' + n)); return;
    case 'NOTICE': p.appendChild(message(S.notice.text, S.notice.sub)); return;
    case 'ROUND_END':
      var w = findPlayer(S, S.result.winner);
      p.appendChild(message(!w ? 'Nessun vincitore' : w.id === S.me ? 'Hai vinto!' : 'Vince ' + w.name, '', w ? euro(S.result.prize) : ''));
      if (isHost()) p.appendChild(button('Continua', 'main', cmd('next')));
      return;
    case 'GAME_OVER':
      var pos = 1 + S.players.filter(function (x) { return x.total > m.total; }).length, tie = S.players.filter(function (x) { return x.total === m.total; }).length > 1;
      var t = h('h2', '', pos > 1 ? 'Sei in posizione ' + pos : tie ? 'Parità in testa!' : 'Hai vinto la partita!'); t.style.margin = '6px 0 14px';
      p.appendChild(t); p.appendChild(rankList(false));
      if (isHost()) p.appendChild(button('Nuova partita', 'main', cmd('lobby')));
      return;
    case 'FAST_REVEAL':
      if (m.locked) { p.appendChild(message('Hai già risposto', 'Aspetta il prossimo round.')); return; }
      var b = h('button', '', 'Prenota'); b.id = 'buzz'; b.type = 'button';
      b.onpointerdown = b.onclick = function () { if (navigator.vibrate) navigator.vibrate(60); send({ t: 'buzz' }); };
      p.appendChild(b); return;
  }
  if (S.phase === 'CARD_SHOWN') {
    p.appendChild(h('h2', '', mine() ? 'La tua carta' : 'La carta di ' + n)); p.appendChild(mysteryCards(S)); return;
  }
  if (S.away && !mine()) {
    var a = message(n + ' non è in linea', ''); a.appendChild(h('p', '', undefined, awayText(S))); p.appendChild(a); return;
  }
  if (mine()) switch (S.phase) {
    case 'CHOOSE': return choosePanel(p);
    case 'SHUFFLE': p.appendChild(message('Mischio la partenza', 'Guarda la TV')); return;
    case 'SPIN': p.appendChild(message('La ruota gira', 'Guarda la TV')); return;
    case 'CONSONANT':
      p.appendChild(h('h2', '', S.mystery ? 'Spicchio mistero! Scegli una consonante' : 'Scegli una consonante: ogni lettera vale ' + euro(S.value)));
      p.appendChild(keyboard(function (l) { return !isVowel(l); }, function (l) { send({ t: 'letter', l: l }); })); return;
    case 'VOWEL':
      p.appendChild(h('h2', '', 'Quale vocale compri?'));
      var box = h('div', 'keys vowels'), row = h('div', 'krow');
      'AEIOU'.split('').forEach(function (l) { var k = h('button', 'key', l); k.type = 'button'; k.onclick = cmd('letter', { l: l }); row.appendChild(k); });
      box.appendChild(row); box.appendChild(button('Indietro', '', cmd('back'))); p.appendChild(box); return;
    case 'MYSTERY':
      p.appendChild(h('h2', '', 'La lettera c’è! Cosa fai?'));
      var opts = h('div', 'keys');
      opts.appendChild(button('Prendi ' + euro(S.safe), 'main', cmd('safe'), false, 'Soldi sicuri'));
      var risk = button('Rischia il mistero', '', cmd('risk'), false, 'Una carta vale 3.000 €, l’altra è bancarotta'); risk.style.marginTop = '10px';
      opts.appendChild(risk); p.appendChild(opts); return;
    case 'CARDS':
      p.appendChild(h('h2', '', 'Scegli una carta'));
      p.appendChild(mysteryCards(S, function (n) { send({ t: 'card', n: n }); })); return;
    case 'SOLVE': case 'FAST_ANSWER': return solvePanel(p);
  }
  var what = { CHOOSE: 'Sta decidendo la mossa', SHUFFLE: 'Sta mischiando la partenza', SPIN: 'La ruota sta girando', CONSONANT: S.mystery ? 'È sullo spicchio mistero e sceglie una consonante' : 'Sceglie una consonante per ' + euro(S.value), MYSTERY: 'Decide se prendere ' + euro(S.safe || 0) + ' o rischiare il mistero', CARDS: 'Sceglie una carta: 3.000 € o bancarotta', VOWEL: 'Compra una vocale', SOLVE: 'Prova a dare la soluzione', FAST_ANSWER: 'Si prenota e risponde' }[S.phase];
  p.appendChild(message('Tocca a ' + n, what));
}

function rankList(kick) {
  var ul = h('ol', 'rank');
  ranking(S).forEach(function (x, i) {
    var money = h('div', 'm', euro(x.total));
    if (x.round) money.appendChild(h('small', '', '+ ' + euro(x.round) + ' in gioco'));
    var li = h('li', (x.id === S.me ? 'me' : '') + (x.on ? '' : ' away'), undefined, h('span', 'n', String(i + 1)), h('span', 'name', x.name + (x.on ? '' : ' (scollegato)')), money);
    li.style.borderLeftColor = PLAYER_COLORS[x.color];
    if (kick && x.id !== S.me) { var k = h('button', 'kick', 'Togli'); k.onclick = function () { if (confirm('Togliere ' + x.name + ' dalla partita?')) send({ t: 'kick', id: x.id }); }; li.appendChild(k); }
    ul.appendChild(li);
  });
  return ul;
}
function rankPanel(p) {
  p.appendChild(rankList(isHost()));
  var t = h('div', 'tools'), running = S.phase !== 'LOBBY' && S.phase !== 'GAME_OVER';
  if (isHost() && running) {
    t.appendChild(button(S.paused ? 'Riprendi la partita' : 'Metti in pausa', '', cmd('pause')));
    t.appendChild(voiceButton());
    if (S.phase !== 'ROUND_END') t.appendChild(button('Salta questo round', '', function () { if (confirm('Saltare questo round? Nessuno vince.')) send({ t: 'skip' }); }));
    t.appendChild(button('Termina la partita', '', function () { if (confirm('Terminare la partita e andare alla classifica finale?')) send({ t: 'end' }); }));
  }
  t.appendChild(button('Esci dal gioco', '', function () { if (confirm('Uscire dal gioco? Perdi i tuoi soldi.')) { tab = 'play'; send({ t: 'leave' }); } }));
  p.appendChild(t);
}

function render(force) {
  if (!S) return;
  var m = me(), joined = !!m;
  $('top').className = joined ? '' : 'hide';
  $('tabs').className = joined ? '' : 'hide';
  if (joined) {
    var dot = h('i', 'dot'), t = clear($('top')); dot.style.background = PLAYER_COLORS[m.color];
    t.appendChild(dot); t.appendChild(h('b', '', m.name));
    if (S.phase !== 'LOBBY') {
      if (!S.fast && S.phase !== 'GAME_OVER') t.appendChild(h('span', '', undefined, h('small', '', 'Manche '), document.createTextNode(euro(m.round))));
      t.appendChild(h('span', '', undefined, h('small', '', 'Totale '), document.createTextNode(euro(m.total))));
    }
  }
  [].forEach.call($('tabs').children, function (b) {
    b.className = b.dataset.tab === tab ? 'sel' : '';
    if (b.dataset.tab === 'play') b.textContent = S.phase === 'LOBBY' || mine() || S.fast ? 'Gioca' : 'Tabellone';
  });
  renderBoard();
  // Il pannello si ricostruisce solo se serve: chi sta toccando lo schermo non perde il gesto.
  var busy = mine() && S.phase === 'CHOOSE' && tab === 'play';
  var key = JSON.stringify(joined ? [tab, S.seq, S.phase, S.me, S.current, S.paused, isHost(), !!S.away, solving() ? draft : '', busy ? '' : S.players, S.settings] : ['join', joinError]);
  if (!force && key === panelKey) return;
  panelKey = key;
  var p = clear($('panel')); p.scrollTop = 0;
  if (!joined) joinPanel(p);
  else if (tab === 'rank') rankPanel(p);
  else if (S.paused) { p.appendChild(message('Partita in pausa', '')); if (isHost()) { p.appendChild(voiceButton()); var go = button('Riprendi la partita', 'main', cmd('pause')); go.style.marginTop = '8px'; p.appendChild(go); } }
  else playPanel(p);
}

function update(s) {
  var was = S && mine(), old = S; S = s; receivedAt = Date.now();
  if (s.seq !== draftSeq) { draftSeq = s.seq; draft = ''; }
  if (mine() && !was) { tab = 'play'; if (navigator.vibrate) navigator.vibrate([80, 60, 80]); }
  if (old && old.phase !== s.phase && (s.phase === 'INTRO' && s.fast || s.phase === 'GAME_OVER')) tab = 'play';
  render();
}
[].forEach.call($('tabs').children, function (b) { b.onclick = function () { tab = b.dataset.tab; render(); }; });
setInterval(function () { showClock(me() ? S : null, receivedAt); }, 100);

var send = function () {};
fontsReady(function () {
  send = connect(function () { return { t: 'hello', role: 'player', token: token }; }, function (m) {
    if (m.t === 'joined') { token = m.token; store.set('token', token); }
    else if (m.t === 'full') { joinError = 'La partita è al completo: massimo ' + m.max + ' giocatori.'; render(true); }
    else if (m.t === 'state') update(m);
  }, function (on) { $('offline').className = on ? 'hide' : ''; });
});
