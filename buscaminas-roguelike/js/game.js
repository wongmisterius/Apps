// Interfaz: render, entrada y guardado. La lógica vive en engine.js (window.E).
{
  const $ = (id) => document.getElementById(id);
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const fmt = (n) => Math.round(n).toLocaleString('es');
  const RAR = { 1: 'Común', 2: 'Poco común', 3: 'Raro' };
  const KEY = 'minas-comodines-v1';
  let S, flagMode = false, aimTool = null, fresh = new Map(), busy = false;

  // ---------- Guardado ----------
  function save() { try { localStorage.setItem(KEY, JSON.stringify(S)); } catch (e) {} }
  function load() { try { const d = JSON.parse(localStorage.getItem(KEY)); return d && d.v === 1 ? d : null; } catch (e) { return null; } }

  // ---------- Sonido ----------
  let ac;
  function beep(f, d = 0.08, type = 'square', vol = 0.05) {
    try {
      ac = ac || new (window.AudioContext || window.webkitAudioContext)();
      const o = ac.createOscillator(), g = ac.createGain();
      o.type = type; o.frequency.value = f; g.gain.value = vol;
      g.gain.exponentialRampToValueAtTime(0.0001, ac.currentTime + d);
      o.connect(g).connect(ac.destination); o.start(); o.stop(ac.currentTime + d);
    } catch (e) {}
  }

  function toast(msg) {
    const t = $('toast'); t.textContent = msg; t.hidden = false;
    clearTimeout(toast.h); toast.h = setTimeout(() => (t.hidden = true), 1800);
  }

  // ---------- Cartas ----------
  const mono = (name) => name.split(' ').filter((w) => w.length > 2).map((w) => w[0]).join('').slice(0, 2) || name[0];
  function jokerCard(id, opts = {}) {
    const j = E.JK[id];
    return `<button class="jk r${j.rar} ${opts.cls || ''}" data-jk="${opts.k ?? ''}" ${opts.attrs || ''} aria-label="${esc(j.name)}: ${esc(j.desc)}">
      ${opts.price != null ? `<span class="pr">$${opts.price}</span>` : ''}
      <span class="mono">${esc(mono(j.name))}</span><span class="nm">${esc(j.name)}</span></button>`;
  }
  function toolCard(id, opts = {}) {
    const t = E.TL[id];
    return `<button class="jk tl ${opts.cls || ''}" data-tl="${opts.k ?? ''}" aria-label="${esc(t.name)}: ${esc(t.desc)}">
      ${opts.price != null ? `<span class="pr">$${opts.price}</span>` : ''}
      <span class="mono">${esc(t.name[0])}</span><span class="nm">${esc(t.name)}</span></button>`;
  }

  // ---------- Render ----------
  function renderSide() {
    const boss = E.bossOf(S), B = S.board;
    const tgt = B ? B.target : E.target(S), sc = B ? B.score : 0;
    $('blindBox').innerHTML = `<div class="tgt" style="margin:0"><span>Ronda ${S.ante} de ${E.ANTES}</span><span>${S.blind + 1}/3</span></div>
      <h2 style="margin-top:6px">${boss ? esc(E.BS[boss].name) : E.BLINDS[S.blind].name}</h2>
      ${boss ? `<div class="boss">${esc(E.BS[boss].desc)}</div>` : ''}
      <div class="tgt"><span>Puntos</span><b>${fmt(sc)}</b></div>
      <div class="tgt" style="margin-top:2px"><span>Objetivo</span><span>${fmt(tgt)}</span></div>
      <div class="bar"><i style="width:${Math.min(100, (sc / tgt) * 100)}%"></i></div>`;
    const hearts = '♥'.repeat(Math.max(0, S.hearts));
    $('stats').innerHTML = `<div class="money"><b>$${S.money}</b><small>Dinero</small></div>
      <div class="hp"><b>${hearts || '0'}</b><small>Corazones</small></div>
      <div><b>${B ? B.clicks : E.totalClicks(S)}</b><small>Clics</small></div>
      <div><b>${B ? B.mines : '?'}</b><small>Minas</small></div>`;
  }

  function renderJokers() {
    $('jkLabel').textContent = `Comodines ${S.jokers.length}/${E.MAX_JOKERS}`;
    const off = S.board && S.board.boss === 'cerrojo';
    let h = S.jokers.map((j, k) => jokerCard(j.id, { k, cls: off && k === 0 ? 'off' : '' })).join('');
    for (let i = S.jokers.length; i < E.MAX_JOKERS; i++) h += '<div class="empty"></div>';
    $('jokers').innerHTML = h;
    let t = S.tools.map((id, k) => toolCard(id, { k, cls: aimTool === k ? 'pop' : '' })).join('');
    for (let i = S.tools.length; i < E.MAX_TOOLS; i++) t += '<div class="empty tl"></div>';
    $('tools').innerHTML = t;
  }

  function renderBoard() {
    const el = $('board'), B = S.board;
    if (!B) {
      const sp = E.boardSpec(S.ante);
      el.style.gridTemplateColumns = `repeat(${sp.w},minmax(0,1fr))`;
      el.innerHTML = Array.from({ length: sp.w * sp.h }, () => '<div class="cell"></div>').join('');
      return;
    }
    el.style.gridTemplateColumns = `repeat(${B.w},minmax(0,1fr))`;
    el.innerHTML = B.cells.map((c, i) => {
      let cls = 'cell', txt = '';
      if (c.r && c.m) cls += ' mine' + (fresh.has(i) ? ' boom' : '');
      else if (c.r) { cls += ' o' + (c.n === 0 ? ' z' : ''); if (c.n) { txt = c.q ? '?' : c.n; cls += c.q ? ' nq' : ' n' + c.n; } }
      else if (c.f) cls += ' f';
      if (fresh.has(i) && !c.m) cls += ' new';
      const d = fresh.has(i) ? ` style="animation-delay:${Math.min(400, fresh.get(i) * 12)}ms"` : '';
      return `<button class="${cls}${aimTool != null && !c.r ? ' aimable' : ''}" data-i="${i}"${d} aria-label="Casilla ${c.x + 1},${c.y + 1}">${txt}</button>`;
    }).join('');
    fresh = new Map();
  }

  function renderCalc(ctx, animate) {
    if (!ctx) { $('chips').textContent = 0; $('mult').textContent = 0; $('total').textContent = ''; $('log').innerHTML = ''; return; }
    const fin = () => {
      $('chips').textContent = fmt(ctx.chips);
      $('mult').textContent = (+(ctx.mult * ctx.xm).toFixed(1)).toLocaleString('es');
      $('total').textContent = '+' + fmt(ctx.total);
    };
    $('log').innerHTML = ctx.log.map((l, k) => `<em class="${l[1].includes('Mult') ? 'mc' : 'cc'}" ${animate ? `style="opacity:0;transition:opacity .2s ${k * 0.15}s"` : ''}>${esc(l[0])} ${esc(l[1])}</em>`).join('');
    if (!animate) return fin();
    $('chips').textContent = fmt(ctx.baseChips); $('mult').textContent = ctx.baseMult; $('total').textContent = '';
    requestAnimationFrame(() => $('log').querySelectorAll('em').forEach((e) => (e.style.opacity = 1)));
    ctx.log.forEach((l, k) => setTimeout(() => {
      const idx = S.jokers.findIndex((j) => E.JK[j.id].name === l[0]);
      const card = idx >= 0 && $('jokers').querySelector(`[data-jk="${idx}"]`);
      if (card) { card.classList.remove('pop'); void card.offsetWidth; card.classList.add('pop'); }
      beep(520 + k * 80, 0.06, 'triangle');
    }, k * 150));
    setTimeout(() => { fin(); beep(880, 0.12, 'triangle', 0.06); }, ctx.log.length * 150 + 120);
  }

  function render() {
    renderSide(); renderJokers(); renderBoard();
    $('flagBtn').textContent = `Modo bandera: ${flagMode ? 'sí' : 'no'}`;
    $('flagBtn').classList.toggle('on', flagMode);
    renderModal();
    save();
  }

  // ---------- Modales ----------
  function blindsHTML() {
    return E.BLINDS.map((b, k) => {
      const boss = k === 2 ? S.bosses[S.ante - 1] : null;
      const t = Math.round(E.target({ ante: S.ante, blind: k }));
      return `<div class="bl ${k === S.blind ? 'cur' : k < S.blind ? 'done' : ''}">
        <div class="disp">${boss ? esc(E.BS[boss].name) : b.name}</div><b>${fmt(t)}</b>
        <small>Premio $${b.reward}</small>${boss ? `<small class="bz">${esc(E.BS[boss].desc)}</small>` : ''}</div>`;
    }).join('');
  }

  function renderModal() {
    const ov = $('ov'), m = $('modal');
    const show = (h) => { m.innerHTML = h; ov.hidden = false; };
    if (S.phase === 'play') { ov.hidden = true; return; }
    if (S.phase === 'select') {
      const sp = E.boardSpec(S.ante);
      show(`<h2>Ronda ${S.ante}</h2><p>Tablero ${sp.w}×${sp.h} · ${E.totalClicks(S)} clics · ${S.hearts} ${S.hearts === 1 ? 'corazón' : 'corazones'}</p>
        <div class="blinds">${blindsHTML()}</div>
        <div class="row" style="justify-content:center"><button class="btn red" data-a="play">Jugar ${S.blind === 2 ? 'al jefe' : E.BLINDS[S.blind].name.toLowerCase()}</button>
        <button class="btn ghost" data-a="help">Reglas</button></div>`);
    } else if (S.phase === 'cashout') {
      show(`<h2>¡Superado!</h2><div class="lines">${S.reward.lines.map((l) => `<div><span>${esc(l[0])}</span><b>+$${l[1]}</b></div>`).join('')}</div>
        <button class="btn" data-a="cash">Cobrar $${S.reward.sum} e ir a la tienda</button>`);
    } else if (S.phase === 'shop') {
      const items = S.shop.items.map((it, k) => {
        const p = E.itemPrice(it), d = it.type === 'joker' ? E.JK[it.id] : E.TL[it.id];
        const card = it.type === 'joker' ? jokerCard(it.id, { price: p, attrs: 'tabindex="-1"' }) : toolCard(it.id, { price: p });
        return `<div class="item ${it.sold ? 'sold' : ''}">${card}<div class="ds">${it.type === 'joker' ? `<b>${RAR[d.rar]}.</b> ` : ''}${esc(d.desc)}</div>
          <button class="btn blue" data-a="buy" data-k="${k}" ${S.money < p ? 'disabled' : ''}>${it.sold ? 'Vendido' : 'Comprar'}</button></div>`;
      }).join('');
      const mine = S.jokers.map((j, k) => `<div class="item">${jokerCard(j.id, { attrs: 'tabindex="-1"' })}<div class="ds">${esc(E.JK[j.id].desc)}${E.JK[j.id].info ? `<br><b>${esc(E.JK[j.id].info(j))}</b>` : ''}</div>
          <button class="btn ghost" data-a="sell" data-k="${k}">Vender $${E.sellPrice(j)}</button></div>`).join('');
      show(`<h2>Tienda</h2><p>Tenés <span class="mymoney">$${S.money}</span> · Comodines ${S.jokers.length}/${E.MAX_JOKERS} · Herramientas ${S.tools.length}/${E.MAX_TOOLS}</p>
        <div class="shopgrid">${items}</div>
        <div class="row" style="justify-content:center"><button class="btn blue" data-a="reroll" ${S.money < S.shop.reroll ? 'disabled' : ''}>Renovar $${S.shop.reroll}</button>
        <button class="btn red" data-a="next">Siguiente tablero</button></div>
        ${mine ? `<p style="margin-top:18px">Tus comodines</p><div class="shopgrid">${mine}</div>` : ''}`);
    } else if (S.phase === 'over' || S.phase === 'victory') {
      const win = S.phase === 'victory';
      const why = S.hearts <= 0 ? 'Te quedaste sin corazones.' : 'No alcanzaste el objetivo.';
      show(`<h2>${win ? '¡Ganaste la partida!' : 'Fin de la partida'}</h2>
        <p>${win ? 'Despejaste las 8 rondas.' : why} Llegaste a la ronda ${S.ante}.</p>
        <div class="lines"><div><span>Tableros superados</span><b>${S.stats.boards}</b></div>
        <div><span>Mejor clic</span><b>${fmt(S.stats.best)}</b></div>
        <div><span>Comodines</span><b>${S.jokers.map((j) => esc(E.JK[j.id].name)).join(', ') || '—'}</b></div></div>
        <div class="row" style="justify-content:center"><button class="btn red" data-a="new">Nueva partida</button>
        </div>`);
    } else if (S.phase === 'help') {
      show(helpHTML());
    }
  }

  function helpHTML() {
    return `<h2>Cómo se juega</h2><ol class="help">
      <li>Cada ronda tiene 3 tableros: pequeño, grande y un jefe con una regla especial. Superá las 8 rondas.</li>
      <li>Cada clic suma puntos: <b style="color:#a9d0ff">Fichas</b> × <b style="color:#ffb3ab">Mult</b>. Cada 0 da 1 Ficha y cada número da su valor × 3. El Mult base es 1, +1 cada 10 casillas reveladas en ese clic.</li>
      <li>Tenés clics limitados por tablero. Llegá al objetivo antes de quedarte sin clics: las cascadas grandes valen mucho más.</li>
      <li>Pisar una mina te quita un corazón y gasta el clic. Sin corazones, se acaba la partida. El primer clic de cada tablero siempre es seguro.</li>
      <li>Las banderas son gratis. Clic en un número que ya tiene todas sus banderas revela sus vecinos en un solo clic.</li>
      <li>Al ganar cobrás premio, $1 por clic sobrante y $1 de interés cada $5 (máx. $5). Gastalo en la tienda en comodines (máx. 5) y herramientas (máx. 2).</li>
      <li>Los comodines actúan de izquierda a derecha: los ×Mult rinden más al final. Tocá un comodín para moverlo o venderlo.</li>
    </ol><button class="btn" data-a="closehelp">Entendido</button>`;
  }

  // ---------- Acciones ----------
  let prevPhase = null;
  function act(a, k) {
    if (a === 'play') { E.startBoard(S); aimTool = null; renderCalc(null); beep(330, 0.1); }
    else if (a === 'cash') { E.openShop(S); beep(990, 0.1, 'triangle'); }
    else if (a === 'buy') { const r = E.buy(S, k); if (r.err) toast(r.err); else beep(700, 0.08, 'triangle'); }
    else if (a === 'sell') { E.sell(S, k); beep(400, 0.08, 'triangle'); }
    else if (a === 'reroll') { const r = E.reroll(S); if (r.err) toast(r.err); }
    else if (a === 'next') { E.nextBlind(S); }
    else if (a === 'new') { S = E.newRun(); renderCalc(null); }
    else if (a === 'help') { prevPhase = S.phase; S.phase = 'help'; }
    else if (a === 'closehelp') { S.phase = prevPhase || (S.board ? 'play' : 'select'); prevPhase = null; }
    render();
  }

  function after(res) {
    if (!res) return;
    if (res.err) { toast(res.err); return; }
    if (res.need) return;
    if (res.ok) toast(res.ok);
    if (res.ctx) { res.ctx.cells.forEach((i, n) => fresh.set(i, n)); renderCalc(res.ctx, true); beep(440 + Math.min(600, res.ctx.count * 10), 0.07); }
    if (res.kind === 'mine') {
      S.board.cells.forEach((c, i) => { if (c.x2 && c.r && c.m && !c.seen) { fresh.set(i, 0); c.seen = true; } });
      toast(res.saved ? 'Mina! El casco te salvó' : 'Mina! −1 corazón');
      beep(90, 0.35, 'sawtooth', 0.08);
      renderCalc(null);
    }
    const ended = res.ended;
    if (ended) {
      const p = S.phase; S.phase = 'play'; busy = true;
      if (ended === 'over') S.board.cells.forEach((c) => { if (c.m) c.r = true; });
      renderSide(); renderJokers(); renderBoard();
      setTimeout(() => { S.phase = p; busy = false; render(); }, (res.ctx ? res.ctx.log.length * 150 : 0) + 1100);
      return;
    }
    render();
  }

  function onCell(i, flag) {
    if (busy || S.phase !== 'play') return;
    if (aimTool != null && !flag) { const k = aimTool; aimTool = null; return after(E.useTool(S, k, i)); }
    if (flag || flagMode) { if (E.toggleFlag(S, i)) { beep(240, 0.04); render(); } else if (S.board.boss === 'mudo') toast('El Mudo no permite banderas'); return; }
    after(E.reveal(S, i));
  }

  // ---------- Tooltip de cartas ----------
  function showTip(el, html) {
    const t = $('tip'); t.innerHTML = html; t.hidden = false;
    const r = el.getBoundingClientRect();
    const x = Math.min(innerWidth - t.offsetWidth - 8, Math.max(8, r.left));
    const y = r.bottom + 8 + t.offsetHeight > innerHeight ? r.top - t.offsetHeight - 8 : r.bottom + 8;
    t.style.left = x + 'px'; t.style.top = y + 'px';
  }
  const hideTip = () => ($('tip').hidden = true);

  // ---------- Eventos ----------
  const board = $('board');
  let lp = null, lpFired = false, lastFlag = 0;
  board.addEventListener('pointerdown', (e) => {
    const c = e.target.closest('[data-i]'); if (!c || e.button === 2) return;
    lpFired = false;
    lp = setTimeout(() => { lpFired = true; lastFlag = Date.now(); onCell(+c.dataset.i, true); }, 420);
  });
  ['pointerup', 'pointerleave', 'pointercancel'].forEach((ev) => board.addEventListener(ev, () => clearTimeout(lp)));
  board.addEventListener('click', (e) => {
    const c = e.target.closest('[data-i]'); if (!c) return;
    if (lpFired) { lpFired = false; return; }
    onCell(+c.dataset.i, false);
  });
  board.addEventListener('contextmenu', (e) => {
    e.preventDefault();
    const c = e.target.closest('[data-i]'); if (!c) return;
    clearTimeout(lp);
    if (Date.now() - lastFlag < 700) return;
    lastFlag = Date.now(); onCell(+c.dataset.i, true);
  });

  $('flagBtn').addEventListener('click', () => { flagMode = !flagMode; render(); });
  $('helpBtn').addEventListener('click', () => act('help'));
  $('modal').addEventListener('click', (e) => { const b = e.target.closest('[data-a]'); if (b) act(b.dataset.a, +b.dataset.k); });

  $('jokers').addEventListener('click', (e) => {
    const c = e.target.closest('[data-jk]'); if (!c || c.dataset.jk === '') return;
    const k = +c.dataset.jk, j = S.jokers[k], d = E.JK[j.id];
    showTip(c, `<b>${esc(d.name)}</b><small>${RAR[d.rar]}</small><div>${esc(d.desc)}</div>${d.info ? `<div><b>${esc(d.info(j))}</b></div>` : ''}
      <div class="act"><button class="btn ghost" data-t="l">◀</button><button class="btn ghost" data-t="r">▶</button><button class="btn red" data-t="s">Vender $${E.sellPrice(j)}</button></div>`);
    $('tip').dataset.k = k; $('tip').dataset.kind = 'jk';
    e.stopPropagation();
  });
  $('tools').addEventListener('click', (e) => {
    const c = e.target.closest('[data-tl]'); if (!c || c.dataset.tl === '') return;
    const k = +c.dataset.tl, t = E.TL[S.tools[k]];
    showTip(c, `<b>${esc(t.name)}</b><div>${esc(t.desc)}</div><div class="act"><button class="btn" data-t="u">Usar</button><button class="btn ghost" data-t="x">Cerrar</button></div>`);
    $('tip').dataset.k = k; $('tip').dataset.kind = 'tl';
    e.stopPropagation();
  });
  $('tip').addEventListener('click', (e) => {
    const b = e.target.closest('[data-t]'); if (!b) return;
    const k = +$('tip').dataset.k, t = b.dataset.t;
    hideTip(); e.stopPropagation();
    if (t === 'l') E.moveJoker(S, k, -1);
    else if (t === 'r') E.moveJoker(S, k, 1);
    else if (t === 's') E.sell(S, k);
    else if (t === 'u') {
      const r = E.useTool(S, k);
      if (r && r.need) { aimTool = k; toast('Elegí el centro del área a escanear'); render(); return; }
      return after(r);
    }
    render();
  });
  document.addEventListener('click', (e) => { if (!e.target.closest('#tip')) hideTip(); });
  addEventListener('keydown', (e) => { if (e.key === 'Escape') { hideTip(); if (aimTool != null) { aimTool = null; render(); } } if (e.key === 'f' || e.key === 'F') { flagMode = !flagMode; render(); } });

  // ---------- Arranque ----------
  function start(d) {
    S = (d && d.S && d.S.v === 1 ? d.S : null) || load() || E.newRun();
    if (S.phase === 'help') S.phase = S.board ? 'play' : 'select';
    renderCalc(S.last && S.last.ctx, false);
    render();
  }
  window.claude?.hot?.snapshot(() => ({ S }));
  window.claude?.hot?.ready ? window.claude.hot.ready(start) : start(window.claude?.hot?.data ?? {});
}
