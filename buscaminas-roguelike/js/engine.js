// Motor del juego: lógica pura, sin DOM. Funciona en navegador (window.E) y en Node (require).
(function (root) {
  const rnd = (n) => Math.floor(Math.random() * n);
  const pick = (a) => a[rnd(a.length)];
  const shuffle = (a) => { for (let i = a.length - 1; i > 0; i--) { const j = rnd(i + 1); [a[i], a[j]] = [a[j], a[i]]; } return a; };

  // ---------- Balance ----------
  const ANTES = 8;
  const TARGET_BASE = [150, 400, 900, 2000, 4000, 8000, 15000, 28000];
  const BLINDS = [
    { name: 'Tablero pequeño', mult: 1, reward: 3 },
    { name: 'Tablero grande', mult: 1.5, reward: 4 },
    { name: 'Jefe', mult: 2, reward: 5 },
  ];
  const BASE_CLICKS = 10;
  const MAX_JOKERS = 5, MAX_TOOLS = 2, MAX_HEARTS = 5;

  function boardSpec(ante) {
    const size = Math.min(16, 8 + ante);
    return { w: size, h: size, density: 0.12 + 0.008 * (ante - 1) };
  }

  // ---------- Comodines ----------
  // score(ctx, data): modifica ctx.chips / ctx.mult / ctx.xm y añade a ctx.log
  const isEdge = (B, c) => c.x === 0 || c.y === 0 || c.x === B.w - 1 || c.y === B.h - 1;
  const JOKERS = [
    { id: 'zapador', name: 'Zapador', rar: 1, price: 4, icon: 'pick', desc: '+3 Mult',
      score: (c) => { c.mult += 3; c.log.push(['Zapador', '+3 Mult']); } },
    { id: 'pala', name: 'Pico y pala', rar: 1, price: 4, icon: 'shovel', desc: '+20 Fichas',
      score: (c) => { c.chips += 20; c.log.push(['Pico y pala', '+20 Fichas']); } },
    { id: 'avalancha', name: 'Avalancha', rar: 1, price: 5, icon: 'wave', desc: '+1 Mult por cada 4 casillas reveladas en el clic',
      score: (c) => { const m = Math.floor(c.count / 4); if (m) { c.mult += m; c.log.push(['Avalancha', `+${m} Mult`]); } } },
    { id: 'francotirador', name: 'Francotirador', rar: 2, price: 6, icon: 'scope', desc: '×3 Mult si el clic revela exactamente 1 casilla',
      score: (c) => { if (c.count === 1) { c.xm *= 3; c.log.push(['Francotirador', '×3 Mult']); } } },
    { id: 'trebol', name: 'Trébol del 3', rar: 1, price: 5, icon: 'clover', desc: 'Cada 3 revelado da +4 Mult',
      score: (c) => { const k = c.cells.filter((x) => x.n === 3).length; if (k) { c.mult += 4 * k; c.log.push(['Trébol del 3', `+${4 * k} Mult`]); } } },
    { id: 'voltaje', name: 'Alto voltaje', rar: 2, price: 7, icon: 'bolt', desc: '×2 Mult si revelás algún número de 4 o más',
      score: (c) => { if (c.cells.some((x) => x.n >= 4)) { c.xm *= 2; c.log.push(['Alto voltaje', '×2 Mult']); } } },
    { id: 'esquinero', name: 'Esquinero', rar: 1, price: 4, icon: 'corner', desc: 'Las casillas del borde dan +6 Fichas',
      score: (c) => { const k = c.cells.filter((x) => isEdge(c.B, x)).length; if (k) { c.chips += 6 * k; c.log.push(['Esquinero', `+${6 * k} Fichas`]); } } },
    { id: 'racha', name: 'Racha', rar: 2, price: 6, icon: 'fire', desc: '+2 Mult por cada clic seguro seguido en este tablero',
      score: (c) => { const s = c.B.streak; if (s) { c.mult += 2 * s; c.log.push(['Racha', `+${2 * s} Mult`]); } } },
    { id: 'banquero', name: 'Banquero', rar: 1, price: 5, icon: 'coin', desc: '+$3 al superar un tablero',
      win: (S, d, out) => { out.push(['Banquero', 3]); } },
    { id: 'clarividente', name: 'Clarividente', rar: 2, price: 6, icon: 'eye', desc: 'Tras el primer clic, marca 2 minas al azar',
      gen: (S) => { flagRandomMines(S, 2); } },
    { id: 'reloj', name: 'Reloj de arena', rar: 1, price: 5, icon: 'hourglass', desc: '+3 clics por tablero',
      clicks: 3 },
    { id: 'casco', name: 'Casco de acero', rar: 3, price: 8, icon: 'helmet', desc: 'La primera mina que pisás en cada tablero no quita corazón',
      mine: (S) => { if (!S.board.cascoUsed) { S.board.cascoUsed = true; return true; } return false; } },
    { id: 'terremoto', name: 'Terremoto', rar: 3, price: 9, icon: 'quake', desc: '×2.5 Mult en clics que revelan 20 o más casillas',
      score: (c) => { if (c.count >= 20) { c.xm *= 2.5; c.log.push(['Terremoto', '×2.5 Mult']); } } },
    { id: 'coleccionista', name: 'Coleccionista', rar: 2, price: 6, icon: 'stack', desc: '+2 Mult por cada comodín que tengas',
      score: (c) => { const k = c.S.jokers.length * 2; c.mult += k; c.log.push(['Coleccionista', `+${k} Mult`]); } },
    { id: 'desactivador', name: 'Desactivador', rar: 3, price: 8, icon: 'wire', desc: '+2 Mult por cada bandera bien puesta en el tablero',
      score: (c) => { const k = c.B.cells.filter((x) => x.f && x.m && !x.x).length * 2; if (k) { c.mult += k; c.log.push(['Desactivador', `+${k} Mult`]); } } },
    { id: 'ceros', name: 'Ceros a la izquierda', rar: 1, price: 4, icon: 'zero', desc: 'Los 0 revelados dan +4 Fichas',
      score: (c) => { const k = c.cells.filter((x) => x.n === 0).length * 4; if (k) { c.chips += k; c.log.push(['Ceros a la izquierda', `+${k} Fichas`]); } } },
    { id: 'escalador', name: 'Escalador', rar: 3, price: 10, icon: 'ladder', desc: '×Mult que crece +0.25 con cada tablero superado', init: { x: 1 },
      score: (c, d) => { if (d.x > 1) { c.xm *= d.x; c.log.push(['Escalador', `×${d.x} Mult`]); } },
      win: (S, d) => { d.x = +(d.x + 0.25).toFixed(2); },
      info: (d) => `Ahora: ×${d.x}` },
    { id: 'ahorrador', name: 'Ahorrador', rar: 2, price: 6, icon: 'piggy', desc: '+1 Mult por cada $4 que tengas',
      score: (c) => { const k = Math.floor(c.S.money / 4); if (k) { c.mult += k; c.log.push(['Ahorrador', `+${k} Mult`]); } } },
    { id: 'doble', name: 'Doble o nada', rar: 3, price: 9, icon: 'dice', desc: '×3 Mult en tu último clic disponible',
      score: (c) => { if (c.B.clicks === 1) { c.xm *= 3; c.log.push(['Doble o nada', '×3 Mult']); } } },
    { id: 'geologo', name: 'Geólogo', rar: 2, price: 7, icon: 'rock', desc: 'Gana +1 Mult permanente cada vez que un clic revela 10 o más casillas', init: { m: 0 },
      score: (c, d) => { if (c.count >= 10) d.m++; if (d.m) { c.mult += d.m; c.log.push(['Geólogo', `+${d.m} Mult`]); } },
      info: (d) => `Ahora: +${d.m} Mult` },
    { id: 'cartografo', name: 'Cartógrafo', rar: 1, price: 5, icon: 'map', desc: 'Gana +15 Fichas permanentes con cada tablero superado', init: { c: 0 },
      score: (c, d) => { if (d.c) { c.chips += d.c; c.log.push(['Cartógrafo', `+${d.c} Fichas`]); } },
      win: (S, d) => { d.c += 15; },
      info: (d) => `Ahora: +${d.c} Fichas` },
    { id: 'parejas', name: 'Parejas', rar: 1, price: 5, icon: 'pair', desc: '+8 Fichas por cada número par revelado',
      score: (c) => { const k = c.cells.filter((x) => x.n > 0 && x.n % 2 === 0).length * 8; if (k) { c.chips += k; c.log.push(['Parejas', `+${k} Fichas`]); } } },
  ];
  const JK = Object.fromEntries(JOKERS.map((j) => [j.id, j]));

  // ---------- Herramientas (consumibles) ----------
  const TOOLS = [
    { id: 'radar', name: 'Radar', price: 3, icon: 'radar', desc: 'Revela sin riesgo un área 3×3 (las minas quedan marcadas). No gasta clic.', target: true },
    { id: 'sonda', name: 'Sonda', price: 3, icon: 'probe', desc: 'Marca 1 mina al azar.' },
    { id: 'botiquin', name: 'Botiquín', price: 4, icon: 'heart', desc: '+1 corazón (máx. 5).', anytime: true },
    { id: 'cronometro', name: 'Cronómetro', price: 3, icon: 'clock', desc: '+2 clics en este tablero.' },
    { id: 'lupa', name: 'Lupa', price: 4, icon: 'lens', desc: 'Tu próximo clic tiene ×2 Mult.' },
  ];
  const TL = Object.fromEntries(TOOLS.map((t) => [t.id, t]));

  // ---------- Jefes ----------
  const BOSSES = [
    { id: 'niebla', name: 'La Niebla', desc: '1 de cada 4 números se ve como ?' },
    { id: 'avaro', name: 'El Avaro', desc: 'Los 0 no dan Fichas' },
    { id: 'enjambre', name: 'El Enjambre', desc: '+40% de minas' },
    { id: 'reloj', name: 'El Reloj', desc: '40% menos clics' },
    { id: 'mudo', name: 'El Mudo', desc: 'No se pueden poner banderas' },
    { id: 'cerrojo', name: 'El Cerrojo', desc: 'Tu primer comodín no funciona' },
    { id: 'grieta', name: 'La Grieta', desc: 'Cada clic revela 12 casillas como máximo' },
    { id: 'impar', name: 'El Impar', desc: 'Los números impares no dan Fichas' },
  ];
  const BS = Object.fromEntries(BOSSES.map((b) => [b.id, b]));

  // ---------- Partida ----------
  function newRun() {
    const bosses = shuffle(BOSSES.map((b) => b.id)).slice(0, ANTES);
    return {
      v: 1, phase: 'select', ante: 1, blind: 0, money: 4, hearts: 3,
      jokers: [], tools: [], bosses, board: null, shop: null, last: null, stats: { best: 0, boards: 0 },
    };
  }

  const bossOf = (S) => (S.blind === 2 ? S.bosses[S.ante - 1] : null);
  const target = (S) => Math.round(TARGET_BASE[S.ante - 1] * BLINDS[S.blind].mult / 10) * 10;
  const activeJokers = (S) => S.jokers.filter((j, i) => !(i === 0 && S.board && S.board.boss === 'cerrojo'));

  function totalClicks(S) {
    let c = BASE_CLICKS + S.jokers.reduce((a, j) => a + (JK[j.id].clicks || 0), 0);
    if (bossOf(S) === 'reloj') c = Math.max(3, Math.round(c * 0.6));
    return c;
  }

  function startBoard(S) {
    const sp = boardSpec(S.ante), boss = bossOf(S);
    let mines = Math.round(sp.w * sp.h * sp.density);
    if (boss === 'enjambre') mines = Math.round(mines * 1.4);
    const cells = [];
    for (let y = 0; y < sp.h; y++) for (let x = 0; x < sp.w; x++) cells.push({ x, y, m: false, n: 0, r: false, f: false, x2: false, q: false });
    S.board = { w: sp.w, h: sp.h, mines, cells, gen: false, clicks: totalClicks(S), score: 0, target: target(S), boss, streak: 0, lupa: false, cascoUsed: false };
    S.phase = 'play';
    S.last = null;
  }

  const idx = (B, x, y) => y * B.w + x;
  function neigh(B, c) {
    const out = [];
    for (let dy = -1; dy <= 1; dy++) for (let dx = -1; dx <= 1; dx++) {
      if (!dx && !dy) continue;
      const x = c.x + dx, y = c.y + dy;
      if (x >= 0 && y >= 0 && x < B.w && y < B.h) out.push(B.cells[idx(B, x, y)]);
    }
    return out;
  }

  function generate(S, first) {
    const B = S.board;
    const safe = new Set([first, ...neigh(B, first)]);
    const pool = shuffle(B.cells.filter((c) => !safe.has(c)));
    pool.slice(0, B.mines).forEach((c) => (c.m = true));
    B.cells.forEach((c) => { c.n = neigh(B, c).filter((k) => k.m).length; });
    if (B.boss === 'niebla') B.cells.forEach((c) => { if (!c.m && c.n > 0 && Math.random() < 0.25) c.q = true; });
    B.gen = true;
    S.jokers.forEach((j) => JK[j.id].gen && JK[j.id].gen(S, j));
  }

  function flagRandomMines(S, k) {
    const B = S.board;
    const c = shuffle(B.cells.filter((x) => x.m && !x.f && !x.r));
    c.slice(0, k).forEach((x) => (x.f = true));
    return Math.min(k, c.length);
  }

  function flood(B, start, cap) {
    const out = [], q = [start];
    while (q.length && out.length < cap) {
      const c = q.shift();
      if (c.r || c.f || c.m) continue;
      c.r = true; out.push(c);
      if (c.n === 0) neigh(B, c).forEach((k) => { if (!k.r && !k.f) q.push(k); });
    }
    return out;
  }

  function cellChips(B, c) {
    if (c.n === 0) return B.boss === 'avaro' ? 0 : 1;
    if (B.boss === 'impar' && c.n % 2 === 1) return 0;
    return c.n * 3;
  }

  function score(S, cells) {
    const B = S.board;
    const ctx = { S, B, cells, count: cells.length, chips: 0, mult: 1 + Math.floor(cells.length / 10), xm: 1, log: [] };
    cells.forEach((c) => (ctx.chips += cellChips(B, c)));
    ctx.baseChips = ctx.chips; ctx.baseMult = ctx.mult;
    activeJokers(S).forEach((j) => JK[j.id].score && JK[j.id].score(ctx, j));
    if (B.lupa) { ctx.xm *= 2; ctx.log.push(['Lupa', '×2 Mult']); B.lupa = false; }
    ctx.total = Math.floor(ctx.chips * ctx.mult * ctx.xm);
    // dejar ctx serializable (se guarda en S.last)
    ctx.cells = cells.map((c) => idx(B, c.x, c.y));
    ctx.xm = +ctx.xm.toFixed(2);
    delete ctx.S; delete ctx.B;
    return ctx;
  }

  function hitMine(S, c) {
    const B = S.board;
    c.r = true; c.x2 = true;
    B.streak = 0;
    const saved = activeJokers(S).some((j) => JK[j.id].mine && JK[j.id].mine(S, j));
    if (!saved) S.hearts--;
    return saved;
  }

  // Resultado de una acción: { kind, ctx?, saved?, ended? }
  function finishClick(S, res, costClick) {
    const B = S.board;
    if (costClick) B.clicks--;
    if (res.ctx) { B.score += res.ctx.total; S.stats.best = Math.max(S.stats.best, res.ctx.total); }
    S.last = res;
    if (S.hearts <= 0) { S.phase = 'over'; res.ended = 'over'; return res; }
    if (B.score >= B.target) { winBoard(S); res.ended = 'win'; return res; }
    const left = B.cells.some((c) => !c.m && !c.r);
    if (B.clicks <= 0 || !left) { S.phase = 'over'; res.ended = 'over'; }
    return res;
  }

  function reveal(S, i) {
    const B = S.board, c = B.cells[i];
    if (S.phase !== 'play' || c.f) return null;
    if (c.r) return chord(S, c);
    if (!B.gen) generate(S, c);
    if (c.m) { const saved = hitMine(S, c); return finishClick(S, { kind: 'mine', saved }, true); }
    const cells = flood(B, c, B.boss === 'grieta' ? 12 : 1e9);
    const ctx = score(S, cells);
    B.streak++;
    return finishClick(S, { kind: 'reveal', ctx }, true);
  }

  function chord(S, c) {
    const B = S.board;
    if (B.boss === 'mudo' || c.n === 0 || c.m) return null;
    const ns = neigh(B, c);
    if (ns.filter((k) => k.f || (k.m && k.r)).length !== c.n) return null;
    const hidden = ns.filter((k) => !k.r && !k.f);
    if (!hidden.length) return null;
    const bad = hidden.find((k) => k.m);
    if (bad) { const saved = hitMine(S, bad); return finishClick(S, { kind: 'mine', saved }, true); }
    const cap = B.boss === 'grieta' ? 12 : 1e9;
    let cells = [];
    hidden.forEach((k) => { if (cells.length < cap) cells = cells.concat(flood(B, k, cap - cells.length)); });
    const ctx = score(S, cells);
    B.streak++;
    return finishClick(S, { kind: 'reveal', ctx, chord: true }, true);
  }

  function toggleFlag(S, i) {
    const B = S.board, c = B.cells[i];
    if (S.phase !== 'play' || c.r || B.boss === 'mudo') return false;
    c.f = !c.f;
    return true;
  }

  function useTool(S, ti, cellIndex) {
    const id = S.tools[ti];
    if (!id) return null;
    const t = TL[id];
    if (id === 'botiquin') {
      if (S.hearts >= MAX_HEARTS) return { err: 'Ya tenés el máximo de corazones' };
      S.hearts++; S.tools.splice(ti, 1); return { ok: 'Botiquín: +1 corazón' };
    }
    if (S.phase !== 'play') return { err: 'Solo se usa durante un tablero' };
    const B = S.board;
    if (!B.gen && id !== 'cronometro' && id !== 'lupa') return { err: 'Hacé tu primer clic antes' };
    if (id === 'sonda') { const k = flagRandomMines(S, 1); if (!k) return { err: 'No quedan minas sin marcar' }; S.tools.splice(ti, 1); return { ok: 'Sonda: 1 mina marcada' }; }
    if (id === 'cronometro') { B.clicks += 2; S.tools.splice(ti, 1); return { ok: 'Cronómetro: +2 clics' }; }
    if (id === 'lupa') { B.lupa = true; S.tools.splice(ti, 1); return { ok: 'Lupa: próximo clic ×2 Mult' }; }
    if (id === 'radar') {
      if (cellIndex == null) return { need: 'target' };
      const c = B.cells[cellIndex];
      const area = [c, ...neigh(B, c)];
      let cells = [];
      area.forEach((k) => { if (k.m) { if (!k.r) k.f = true; } else if (!k.r) { k.f = false; cells = cells.concat(flood(B, k, B.boss === 'grieta' ? 12 : 1e9)); } });
      S.tools.splice(ti, 1);
      if (!cells.length) return { ok: 'Radar: minas marcadas' };
      const ctx = score(S, cells);
      return finishClick(S, { kind: 'reveal', ctx, tool: 'radar' }, false);
    }
    return null;
  }

  function winBoard(S) {
    const B = S.board;
    const lines = [[BLINDS[S.blind].name, BLINDS[S.blind].reward]];
    if (B.clicks > 0) lines.push([`Clics sobrantes (${B.clicks})`, B.clicks]);
    const interest = Math.min(5, Math.floor(S.money / 5));
    if (interest) lines.push(['Interés', interest]);
    S.jokers.forEach((j) => JK[j.id].win && JK[j.id].win(S, j, lines));
    const sum = lines.reduce((a, l) => a + l[1], 0);
    S.money += sum;
    S.stats.boards++;
    S.reward = { lines, sum };
    if (S.ante === ANTES && S.blind === 2) { S.phase = 'victory'; return; }
    S.phase = 'cashout';
  }

  // ---------- Tienda ----------
  function rollJoker(S, exclude) {
    const owned = new Set([...S.jokers.map((j) => j.id), ...exclude]);
    const r = Math.random();
    const rar = r < 0.6 ? 1 : r < 0.9 ? 2 : 3;
    let pool = JOKERS.filter((j) => !owned.has(j.id) && j.rar === rar);
    if (!pool.length) pool = JOKERS.filter((j) => !owned.has(j.id));
    return pool.length ? pick(pool).id : null;
  }
  function rollShop(S) {
    const items = [];
    const a = rollJoker(S, []); if (a) items.push({ type: 'joker', id: a });
    const b = rollJoker(S, [a]); if (b) items.push({ type: 'joker', id: b });
    items.push({ type: 'tool', id: pick(TOOLS).id }, { type: 'tool', id: pick(TOOLS).id });
    return items;
  }
  function openShop(S) { S.shop = { items: rollShop(S), reroll: 3 }; S.phase = 'shop'; }
  function itemPrice(it) { return it.type === 'joker' ? JK[it.id].price : TL[it.id].price; }
  function buy(S, k) {
    const it = S.shop.items[k];
    if (!it || it.sold) return { err: 'Agotado' };
    const p = itemPrice(it);
    if (S.money < p) return { err: 'No te alcanza' };
    if (it.type === 'joker') {
      if (S.jokers.length >= MAX_JOKERS) return { err: 'No hay espacio para más comodines' };
      S.jokers.push({ id: it.id, ...(JK[it.id].init ? JSON.parse(JSON.stringify(JK[it.id].init)) : {}) });
    } else {
      if (S.tools.length >= MAX_TOOLS) return { err: 'No hay espacio para más herramientas' };
      S.tools.push(it.id);
    }
    S.money -= p; it.sold = true;
    return { ok: true };
  }
  function reroll(S) {
    if (S.money < S.shop.reroll) return { err: 'No te alcanza' };
    S.money -= S.shop.reroll; S.shop.reroll++;
    S.shop.items = rollShop(S);
    return { ok: true };
  }
  const sellPrice = (j) => Math.max(1, Math.floor(JK[j.id].price / 2));
  function sell(S, k) { const j = S.jokers[k]; if (!j) return; S.money += sellPrice(j); S.jokers.splice(k, 1); }
  function moveJoker(S, k, d) { const t = k + d; if (t < 0 || t >= S.jokers.length) return; [S.jokers[k], S.jokers[t]] = [S.jokers[t], S.jokers[k]]; }

  function nextBlind(S) {
    S.blind++;
    if (S.blind > 2) { S.blind = 0; S.ante++; }
    S.shop = null; S.board = null; S.phase = 'select';
  }

  root.E = {
    ANTES, BLINDS, JOKERS, JK, TOOLS, TL, BOSSES, BS, MAX_JOKERS, MAX_TOOLS, MAX_HEARTS,
    newRun, startBoard, reveal, toggleFlag, useTool, openShop, buy, reroll, sell, sellPrice, moveJoker, nextBlind,
    target, bossOf, totalClicks, boardSpec, itemPrice, neigh, cellChips,
  };
  if (typeof module !== 'undefined') module.exports = root.E;
})(typeof window !== 'undefined' ? window : globalThis);
