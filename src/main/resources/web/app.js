const $ = s => document.querySelector(s);
const esc = s => String(s ?? '').replace(/[&<>"]/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));
const money = n => '$' + Number(n).toLocaleString('en-CA');
const ICON = {AUTOS: '🚗', RENTALS: '🏠', BUY_SELL: '📦'};
let user = localStorage.user || 'demo', unread = 0, es;
$('#user').value = user;
const api = (p, o) => fetch(p + (p.includes('?') ? '&' : '?') + 'user=' + user, o).then(r => r.json());

const card = (h, fresh) => `<div class="card ${fresh ? 'new' : ''}"><div class="img">${ICON[h.listing.category]}</div><div class="body">
  <span class="score">${h.score != null ? 'score ' + h.score.toFixed(2) : ''}</span>
  <div class="price">${money(h.listing.price)}</div><div class="t">${esc(h.listing.title)}</div>
  <div class="meta">${esc(h.listing.city)}${h.listing.km ? ' · ' + h.listing.km.toLocaleString() + ' km' : ''}</div>
  <div class="desc">${esc(h.listing.description)}</div>
  <div class="why">${(h.reasons || []).map(esc).join(' · ')}</div></div></div>`;

// tabs
document.querySelectorAll('nav a[data-tab]').forEach(a => a.onclick = () => {
  document.querySelectorAll('nav a').forEach(x => x.classList.toggle('on', x === a));
  document.querySelectorAll('main section').forEach(s => s.hidden = s.id !== a.dataset.tab);
  if (a.dataset.tab === 'saved') { unread = 0; $('#alertBadge').hidden = true; loadSaved(); }
});

// rankers
api('/api/rankers').then(rs => {
  for (const sel of ['#ranker', '#cmpA', '#cmpB'])
    $(sel).innerHTML = rs.map(r => `<option value="${r.id}" title="${esc(r.description)}">${r.id} · ${esc(r.description.split(':')[0])}</option>`).join('');
  $('#ranker').value = 'V3'; $('#cmpA').value = 'V1'; $('#cmpB').value = 'V3';
});
api('/api/eval').then(e => $('#golden').innerHTML = e.golden.map(g => `<option value="${esc(g)}">`).join(''));

// search
async function doSearch() {
  const q = $('#q').value;
  const r = await api('/api/search?k=30&q=' + encodeURIComponent(q) + '&ranker=' + $('#ranker').value);
  const c = r.criteria;
  $('#chips').innerHTML = [c.category && 'category: ' + c.category, c.maxPrice && 'max ' + money(c.maxPrice),
    c.maxKm && '≤ ' + c.maxKm.toLocaleString() + ' km', c.minBedrooms && c.minBedrooms + '+ bedrooms',
    c.city && c.radiusKm + ' km around ' + c.city].filter(Boolean).map(t => `<span class="chip">${esc(t)}</span>`).join('')
    + c.keywords.map(k => `<span class="chip kw">${esc(k)}</span>`).join('');
  $('#summary').textContent = `${r.total} matches · ${r.ranker} · ${r.tookMs.toFixed(1)} ms`;
  $('#saveBtn').hidden = !q.trim();
  $('#results').innerHTML = r.hits.map(h => card(h)).join('') || '<p>No matches.</p>';
}
$('#searchForm').onsubmit = e => { e.preventDefault(); doSearch(); };
$('#saveBtn').onclick = async () => {
  await api('/api/saved', {method: 'POST', body: JSON.stringify({q: $('#q').value, ranker: $('#ranker').value})});
  toast('Saved. New matching ads will alert you.', $('#q').value);
};

// saved + alerts
async function loadSaved() {
  const [s, a] = await Promise.all([api('/api/saved'), api('/api/alerts')]);
  $('#savedList').innerHTML = s.map(q => `<div class="panel"><div class="row"><b>${esc(q.name)}</b><span></span>
    <small>${q.rankerId}</small><button class="del" data-id="${q.id}">Delete</button></div>
    <div class="chips">${q.criteria.keywords.map(k => `<span class="chip kw">${esc(k)}</span>`).join('')}
    ${q.criteria.maxPrice ? `<span class="chip">max ${money(q.criteria.maxPrice)}</span>` : ''}
    ${q.criteria.city ? `<span class="chip">${q.criteria.city}</span>` : ''}</div></div>`).join('') || '<p>No saved searches yet. Run a search and press ★ Save.</p>';
  document.querySelectorAll('.del').forEach(b => b.onclick = async () => { await api('/api/saved/' + b.dataset.id, {method: 'DELETE'}); loadSaved(); });
  $('#alertList').innerHTML = a.length ? '<div class="grid">' + a.map(alertCard).join('') + '</div>' : '<p>No alerts yet.</p>';
}
const alertCard = a => card({listing: a.listing, score: a.score, reasons: [`“${a.queryName}”`, ...a.reasons, `alert in ${a.latencyMs} ms`]});

function connect() {
  es?.close();
  es = new EventSource('/api/stream?user=' + user);
  es.addEventListener('alert', ev => {
    const a = JSON.parse(ev.data);
    toast(`${money(a.listing.price)} · ${a.listing.title}`, `${a.queryName} — ${a.reasons.slice(0, 2).join(', ')} (${a.latencyMs} ms)`);
    unread++; $('#alertBadge').textContent = unread; $('#alertBadge').hidden = false;
    if (!$('#saved').hidden) loadSaved();
  });
}
$('#user').onchange = e => { user = e.target.value; localStorage.user = user; unread = 0; $('#alertBadge').hidden = true; connect(); loadSaved(); };
function toast(t, s) {
  const d = document.createElement('div'); d.className = 'toast'; d.innerHTML = `<b>${esc(t)}</b><small>${esc(s)}</small>`;
  $('#toasts').append(d); setTimeout(() => d.remove(), 7000);
}

// post ad
$('#postBtn').onclick = () => $('#postDlg').showModal();
$('#postForm').onsubmit = async e => {
  const f = new FormData(e.target);
  if (e.submitter?.value !== 'ok') return;
  const body = Object.fromEntries(f);
  body.price = +body.price; body.km = body.category === 'AUTOS' ? +body.km : null;
  if (body.category === 'RENTALS') body.attrs = {bedrooms: (body.title.match(/(\d)\s*bed/i) || [0, 1])[1], pets: 'unknown'};
  await api('/api/listings', {method: 'POST', body: JSON.stringify(body)});
  toast('Ad published', 'Matching saved searches alert within milliseconds');
};

// compare
$('#cmpForm').onsubmit = async e => {
  e.preventDefault();
  const q = $('#cmpQ').value, a = $('#cmpA').value, b = $('#cmpB').value;
  const d = await api(`/api/compare?q=${encodeURIComponent(q)}&a=${a}&b=${b}&k=8`);
  const m = (x, id) => x ? `<tr><td>${id}</td><td>${x.hits}</td><td>${x.relevantTotal}</td><td>${x.precision.toFixed(2)}</td><td>${x.recall.toFixed(2)}</td><td>${x.ndcgAt10.toFixed(2)}</td></tr>` : '';
  const list = (hits, gained) => hits.map(h => `<div class="mini ${gained.includes(h.listing.id) ? 'gain' : ''}"><b>${money(h.listing.price)}</b> ${esc(h.listing.title)} <small>${esc(h.listing.city)} · ${h.score.toFixed(2)}</small></div>`).join('');
  $('#cmpOut').innerHTML = `<div class="panel"><b>${a}</b>: ${d.beforeTotal} hits → <b>${b}</b>: ${d.afterTotal} hits &nbsp;
    <span class="up">+${d.gained.length} gained</span> <span class="down">−${d.lost.length} lost</span></div>
    ${d.beforeMetrics ? `<table><tr><th>ranker</th><th>hits</th><th>relevant</th><th>precision</th><th>recall</th><th>nDCG@10</th></tr>${m(d.beforeMetrics, a)}${m(d.afterMetrics, b)}</table>` : '<p><small>Pick a golden query (dropdown) to see precision/recall against ground truth.</small></p>'}
    <div class="two"><div><h3>${a} top 8</h3>${list(d.before, [])}</div><div><h3>${b} top 8 <small>(green = new vs ${a})</small></h3>${list(d.after, d.gained)}</div></div>`;
};

// eval
$('#evalBtn').onclick = async () => {
  const {metrics} = await api('/api/eval');
  const by = {}; metrics.forEach(m => (by[m.query] ??= {})[m.ranker] = m);
  const avg = id => k => (metrics.filter(m => m.ranker === id).reduce((s, m) => s + m[k], 0) / Object.keys(by).length);
  const f1 = id => metrics.filter(m => m.ranker === id).reduce((s, m) => s + (m.precision + m.recall ? 2 * m.precision * m.recall / (m.precision + m.recall) : 0), 0) / Object.keys(by).length;
  $('#evalOut').innerHTML = `<table><tr><th>query</th><th>ranker</th><th>hits</th><th>relevant</th><th>precision</th><th>recall</th><th>nDCG@10</th><th>MRR</th></tr>` +
    Object.entries(by).map(([q, r]) => Object.values(r).map((m, i) => `<tr><td>${i ? '' : esc(q)}</td><td>${m.ranker}</td><td>${m.hits}</td><td>${m.relevantTotal}</td><td>${m.precision.toFixed(2)}</td><td>${m.recall.toFixed(2)}</td><td>${m.ndcgAt10.toFixed(2)}</td><td>${m.mrr.toFixed(2)}</td></tr>`).join('')).join('') +
    `<tr><th colspan="8">Average F1 — ${['V1', 'V2', 'V3'].map(id => `${id}: ${f1(id).toFixed(3)}`).join(' · ')}</th></tr></table>`;
};

connect(); doSearch();
