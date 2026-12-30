/* The dashboard and AI analytics: figures, charts, and the cases behind each number. Uses $, esc, api, head, button, toast, setPage, caseTable and can from app.js,
   postJson from workflow.js, casePage from registration.js, csrf from session.js, and t and named from labels.js.
   Every number comes from the server, which counts only the cases this user can open. Nothing is calculated here except percentages of two shown numbers. */
const PERIODS = ['this_year', 'last_year', 'last_12_months', 'last_6_months', 'last_3_months', 'this_month', 'last_month'];
const MEASURES = ['pending', 'registered', 'disposed', 'overdue', 'stage_days', 'escalated', 'reassigned', 'judged', 'quiet'], GROUPS = ['none', 'month', 'year', 'case_type', 'unit', 'district', 'department', 'stage', 'officer'];
/** Measures of the state now. The others happened on a day, so a period belongs to them. */
const NOW = ['pending', 'overdue', 'quiet'];
const MONTH_NAMES = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/* ---------- Names ---------- */

const lower = x => x ? String(x).toLowerCase() : x;
/** 2026-10 becomes "Oct 26". The year is left out when a chart has room for one word only. */
const monthName = (key, year = true) => named(MONTH_NAMES[key.slice(5, 7) - 1]) + (year ? ' ' + key.slice(2, 4) : '');
const periodName = code => /^y\d/.test(code) ? code.slice(1) : /^m\d/.test(code) ? monthName(code.slice(1)) : t('period.' + code);
const rowName = (group, r) => r.key == null ? t('figures.notRecorded') : lower(group) === 'month' ? monthName(r.key) : lower(group) === 'year' ? r.key : lower(group) === 'stage' ? t('stage.' + r.key) : named(r.name);
const choiceName = (list, code) => named(cache.figureOptions[list].find(x => x.code === code)?.name) || t('figures.notRecorded');

/** The figure in words, such as "Pending, Trap, Demo Range A, as of today". */
function figureName(f) {
  const m = lower(f.measure);
  return [t('measure.' + m), f.caseType && choiceName('caseTypes', f.caseType), f.unitId && choiceName('units', f.unitId), f.district && choiceName('districts', f.district), f.stage && t('stage.' + f.stage), f.officerId && choiceName('officers', f.officerId),
    lower(f.group) !== 'none' && t('group.' + lower(f.group)).toLowerCase(), f.period === 'all' && NOW.includes(m) ? t('period.today') : periodName(f.period)].filter(Boolean).join(', ');
}

const loadFigureOptions = async () => { cache.figureOptions = await api('/figures/options'); };
const optionList = (items, value, all) => `<option value="">${all}</option>` + items.map(x => `<option value="${esc(x.code)}" ${x.code === value ? 'selected' : ''}>${esc(named(x.name))}</option>`).join('');

/* ---------- Charts ---------- */

/** Charts are drawn for the width they really have, so their letters keep their size on a phone. */
const charts = new Map();
let chartNumber = 0;

function lineChart(months, series) {
  const id = 'chart' + ++chartNumber;
  charts.set(id, {months, series});
  requestAnimationFrame(drawCharts);
  return `<div class="line-chart" id="${id}" role="img" aria-label="${esc(series.map(s => s.name + ': ' + s.values.map((v, i) => monthName(months[i]) + ' ' + v).join(', ')).join('. '))}"></div>`;
}

function drawCharts() {
  for (const [id, chart] of charts) {
    const box = document.getElementById(id);
    if (box) box.innerHTML = lineSvg(chart, box.clientWidth); else charts.delete(id);
  }
}
window.addEventListener('resize', () => { clearTimeout(drawCharts.timer); drawCharts.timer = setTimeout(drawCharts, 120); });

function lineSvg({months, series}, width) {
  const height = 250, left = 34, right = 40, top = 12, bottom = 28, most = Math.max(1, ...series.flatMap(s => s.values));
  const unit = [1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500, 1000, 2000, 5000].find(u => most / u <= 4) || most, high = Math.ceil(most / unit) * unit;
  const x = i => left + (months.length < 2 ? 0 : i * (width - left - right) / (months.length - 1)), y = v => top + (height - top - bottom) * (1 - v / high);
  const grid = Array.from({length: high / unit + 1}, (_, i) => i * unit).map(v => `<line x1="${left}" x2="${width - right}" y1="${y(v)}" y2="${y(v)}" class="${v ? '' : 'base'}"/><text x="${left - 8}" y="${y(v) + 4}" text-anchor="end">${v}</text>`).join('');
  const every = Math.ceil(months.length / Math.max(2, Math.floor((width - left - right) / 48)));
  const words = months.map((m, i) => (months.length - 1 - i) % every ? '' : `<text x="${x(i)}" y="${height - 6}" text-anchor="middle">${esc(monthName(m, false))}</text>`).join('');
  const ends = series.map(s => y(s.values.at(-1)));
  const lines = series.map((s, n) => {
    // The numbers at the right end must not lie on each other.
    const beside = ends.length > 1 && Math.abs(ends[0] - ends[1]) < 15 ? (ends[n] < ends[1 - n] || ends[0] === ends[1] && !n ? -7 : 9) : 0;
    return `<polyline class="line ${s.look}" points="${s.values.map((v, i) => x(i) + ',' + y(v)).join(' ')}"/>${s.values.map((v, i) => `<circle class="dot ${s.look}" cx="${x(i)}" cy="${y(v)}" r="${i === s.values.length - 1 ? 5 : 2.5}"/><circle class="touch" cx="${x(i)}" cy="${y(v)}" r="14"><title>${esc(s.name)}, ${esc(monthName(months[i]))}: ${v}</title></circle>`).join('')}<text class="end" x="${x(months.length - 1) + 10}" y="${ends[n] + 5 + beside}">${s.values.at(-1)}</text>`;
  }).join('');
  return `<svg width="${width}" height="${height}" viewBox="0 0 ${width} ${height}">${grid}${words}${lines}</svg>`;
}

const chartKey = items => `<div class="chart-key">${items.map(([look, name]) => `<span><i class="${look}"></i>${name}</span>`).join('')}</div>`;
const swapButton = () => `<button type="button" class="btn small" aria-pressed="false" onclick="swapTable(this)">${t('dash.table')}</button>`;

/** Shows the chart of a card or its table. */
function swapTable(at) {
  const card = at.closest('.panel'), table = card.querySelector('.as-table'), chart = card.querySelector('.as-chart'), on = table.hidden;
  table.hidden = !on;
  chart.hidden = on;
  at.setAttribute('aria-pressed', on);
  at.textContent = t(on ? 'dash.chart' : 'dash.table');
  if (!on) drawCharts();
}

/* ---------- The cases behind a number ---------- */

/** Figures for the buttons on the page. The number in onclick is a place in this list. */
let behind = [];
const remember = (figure, key) => behind.push({figure, key}) - 1;
const numberButton = (text, figure, key, cls = 'number') => `<button type="button" class="${cls}" onclick="seeCases(${remember(figure, key)})">${text}</button>`;

async function seeCases(index) {
  const {figure, key} = behind[index], from = titleMap[view] ? view : 'dashboard';
  let rows, name;
  try {
    rows = await postJson('/figures/cases', {figure, key});
    name = figureName({...figure, group: 'none'});
    if (key != null) {
      const group = lower(figure.group), list = {case_type: 'caseTypes', unit: 'units', district: 'districts', officer: 'officers'}[group];
      name += ', ' + (key === 'none' ? t('figures.notRecorded') : group === 'month' ? monthName(key) : group === 'stage' ? t('stage.' + key) : list ? choiceName(list, key) : behind[index].name || key);
    }
  } catch (e) { return toast(e.message); }
  casePage = {returnTo: {view: from}};
  setPage('figureCases', from);
  markMenu(from);
  $('#crumbName').textContent = titleMap[from];
  $('#content').innerHTML = head(esc(t('figures.list', {what: name, n: rows.length})), rows.length === 500 ? t('figures.list.first', {n: 500}) : '', button(t('figures.list.back'), `setView('${from}')`)) + `<div class="panel table-panel">${caseTable(rows)}</div>`;
}

/* ---------- The dashboard ---------- */

const dashFigure = (measure, more = {}) => ({measure, group: 'none', caseType: cache.dash.caseType, unitId: cache.dash.unitId, district: cache.dash.district, period: NOW.includes(measure) ? 'all' : cache.dash.period, ...more});

async function dashboard() {
  if (!can('analytics:read')) return adminOverview();
  cache.dash ||= {period: 'this_year'};
  const [d] = await Promise.all([postJson('/figures/overview', cache.dash), loadFigureOptions()]);
  if (view !== 'dashboard') return;
  behind = [];
  $('#caseCount').textContent = d.total;
  drawDashboard(d);
}

function setDash(key, value) {
  cache.dash[key] = value || undefined;
  const at = document.activeElement?.id;
  render().then(() => at && document.getElementById(at)?.focus());
}

function resetDash() {
  cache.dash = null;
  render();
}

function drawDashboard(d) {
  const f = cache.dash, o = cache.figureOptions, period = periodName(f.period), year = Number(d.today.slice(0, 4));
  const before = {this_year: year - 1, last_year: year - 2}[f.period];
  const compared = (now, was) => before == null ? '' : !was ? t('dash.noBefore', {before}) : now === was ? t('dash.same', {before}) : t(now > was ? 'dash.up' : 'dash.down', {n: Math.abs(Math.round((now - was) / was * 100)), before});
  const select = (id, label, key, options) => `<label for="${id}">${label}<select class="input" id="${id}" onchange="setDash('${key}',this.value)">${options}</select></label>`;
  const kpi = (label, value, foot, figure, look = '') => `<div class="kpi ${look}"><small>${label}</small>${figure ? numberButton(value, figure, null, 'kpi-number') : `<b class="kpi-number">${value}</b>`}<span>${foot}</span></div>`;
  const months = d.registeredByMonth.length >= d.disposedByMonth.length ? d.registeredByMonth.map(r => r.key) : d.disposedByMonth.map(r => r.key);
  const byMonth = rows => months.map(m => rows.find(r => r.key === m)?.cases || 0);
  const trend = [{name: t('measure.registered'), look: 'c1', values: byMonth(d.registeredByMonth)}, {name: t('measure.disposed'), look: 'c2', values: byMonth(d.disposedByMonth)}];
  const card = (title, sub, body, more = '', cls = '') => `<section class="panel ${cls}"><div class="panel-head"><div><h2>${title}</h2><p>${sub}</p></div>${more}</div>${body}</section>`;
  const monthButton = (measure, m, n) => n ? numberButton(n, dashFigure(measure, {group: 'month'}), m) : 0;

  $('#content').innerHTML = head(hello(), t('dash.sub', {date: d.today}), me.canRegister ? button(t('dash.register'), 'openCreate()', 'btn primary') : '') + `
    <div class="filter-row">${select('dashUnit', t('dash.range'), 'unitId', optionList(o.units, f.unitId, t('dash.range.all')))}${select('dashDistrict', t('dash.district'), 'district', optionList(o.districts, f.district, t('dash.district.all')))}
      ${select('dashType', t('dash.type'), 'caseType', optionList(o.caseTypes, f.caseType, t('dash.type.all')))}${select('dashPeriod', t('dash.period'), 'period', PERIODS.slice(0, 5).map(p => `<option value="${p}" ${p === f.period ? 'selected' : ''}>${periodName(p)}</option>`).join(''))}<button class="btn" onclick="resetDash()">${t('dash.reset')}</button></div>
    <div class="panel kpis"><div class="kpi big">${numberButton(d.pending, dashFigure('pending'), null, 'kpi-number')}<span>${t('dash.pending')}</span></div>
      ${kpi(t('dash.registered', {period}), d.registered, compared(d.registered, d.registeredBefore), dashFigure('registered'))}${kpi(t('dash.disposed', {period}), d.disposed, compared(d.disposed, d.disposedBefore), dashFigure('disposed'))}
      ${kpi(t('dash.rate'), d.registered ? Math.round(d.disposed / d.registered * 100) + '%' : '–', t('dash.rate.sub'))}${kpi(t('dash.overdue'), d.overdue, t('dash.overdue.sub', {n: d.pending ? Math.round(d.overdue / d.pending * 100) : 0}), dashFigure('overdue'), d.overdue ? 'bad' : '')}
      ${kpi(t('dash.government'), d.atGovernment, t('dash.government.sub'), dashFigure('pending', {stage: 'GOVERNMENT_ACTION'}), d.atGovernment ? 'warn' : '')}${kpi(t('dash.judged', {period}), d.judged, t('dash.judged.sub'), dashFigure('judged'))}</div>
    <div class="dash-grid">
      ${card(t('dash.trend'), t('dash.trend.sub', {period}), `<div class="as-chart">${chartKey([['c1', t('measure.registered')], ['c2', t('measure.disposed')]])}${months.length ? lineChart(months, trend) : `<p class="field-hint">${t('dash.none')}</p>`}</div>
        <div class="as-table table-wrap" hidden><table><thead><tr><th>${t('group.month')}</th><th>${t('measure.registered')}</th><th>${t('measure.disposed')}</th></tr></thead><tbody>${months.map((m, i) => `<tr><td>${esc(monthName(m))}</td><td>${monthButton('registered', m, trend[0].values[i])}</td><td>${monthButton('disposed', m, trend[1].values[i])}</td></tr>`).join('')}</tbody></table></div>`, swapButton())}
      ${card(t('dash.attention'), t('dash.attention.sub'), patternList(d.patterns))}
      ${card(t('dash.waiting'), t('dash.waiting.sub'), waitingChart(d.stages), swapButton())}
      ${card(t('dash.hotspots'), t('dash.hotspots.sub', {period}), hotspots(d.districts), swapButton())}
    </div>
    ${card(t('dash.today'), t('dash.today.sub'), lateTable(d.late))}
    <div class="dash-grid half">${card(t('dash.top'), t('dash.registered', {period}), barList(d.districts.filter(r => r.key).slice(0, 6), dashFigure('registered', {group: 'district'})))}${card(t('dash.types'), t('period.today'), barList(d.caseTypes, dashFigure('pending', {group: 'case_type'})))}</div>`;
}

/** What fixed rules found. The figure behind each opens its cases. */
function patternList(patterns) {
  if (!patterns.length) return `<p class="field-hint">${t('dash.attention.none')}</p>`;
  return `<ul class="patterns">${patterns.map(p => {
    const v = {...p.values, name: p.code === 'slow' ? t('stage.' + p.figure.stage) : named(p.values.name)};
    return `<li><div><b>${esc(t('pattern.' + p.code, v))}</b><span>${esc(t(`pattern.${p.code}.sub`, v))}</span></div>${p.figure ? `<button type="button" class="btn small" onclick="seeCases(${remember(p.figure)})" aria-label="${esc(t('dash.see') + ': ' + t('pattern.' + p.code, v))}">${t('dash.see')}</button>` : ''}</li>`;
  }).join('')}</ul>`;
}

function waitingChart(stages) {
  const most = Math.max(1, ...stages.map(s => s.cases)), slow = s => s.days != null && s.limit != null && s.days > s.limit, figure = (s, measure) => dashFigure(measure, {stage: s.code});
  const days = s => s.days == null ? '–' : `${s.days} / ${s.limit ?? '–'}`;
  return `<div class="as-chart">${chartKey([['c1', t('dash.within')], ['c3', t('dash.late')]])}<div class="waiting"><span class="waiting-head">${t('dash.average')}</span>${stages.map(s => `<div class="waiting-row"><span>${t('stage.' + s.code)}</span>
      <div class="waiting-bar"><i class="c1" style="width:${(s.cases - s.overdue) / most * 82}%"></i><i class="c3" style="width:${s.overdue / most * 82}%"></i>${s.cases ? numberButton(s.cases, figure(s, 'pending')) : '<b class="number">0</b>'}</div><small class="${slow(s) ? 'slow' : ''}">${slow(s) ? t('dash.slow', {n: days(s)}) : days(s)}</small></div>`).join('')}</div></div>
    <div class="as-table table-wrap" hidden><table><thead><tr><th>${t('dash.stage')}</th><th>${t('dash.within')}</th><th>${t('dash.late')}</th><th>${t('dash.average')}</th></tr></thead><tbody>${stages.map(s => `<tr><td>${t('stage.' + s.code)}</td><td>${s.cases - s.overdue}</td><td>${s.overdue ? numberButton(s.overdue, figure(s, 'overdue')) : 0}</td><td>${days(s)}</td></tr>`).join('')}</tbody></table></div>`;
}

/** Where each district lies, roughly: column and row. */
const PLACES = {SRIKAKULAM: [5, 1], VISAKHAPATNAM: [4, 2], RAJAMAHENDRAVARAM: [3, 3], ELURU: [3, 4], VIJAYAWADA: [2, 4], MACHILIPATNAM: [3, 5], GUNTUR: [2, 5], KURNOOL: [1, 5], ONGOLE: [2, 6], ANANTAPUR: [1, 6], KADAPA: [1, 7], NELLORE: [2, 7], TIRUPATI: [2, 8]};

function hotspots(rows) {
  const figure = dashFigure('registered', {group: 'district'}), found = Object.fromEntries(rows.map(r => [r.key, r])), most = Math.max(1, ...rows.filter(r => r.key).map(r => r.cases)), missing = rows.find(r => r.key == null);
  const tile = ([code, [column, row]]) => {
    const n = found[code]?.cases || 0, name = found[code]?.name || code.charAt(0) + code.slice(1).toLowerCase();
    return `<button type="button" class="tile h${n ? Math.ceil(n / most * 4) : 0}" style="grid-column:${column};grid-row:${row}" ${n ? `onclick="seeCases(${remember(figure, code)})"` : 'disabled'}><span>${esc(named(name))}</span><b>${n}</b></button>`;
  };
  const none = missing ? `<p class="field-hint">${t('figures.notRecorded')}: ${numberButton(missing.cases, figure, 'none')}</p>` : '';
  return `<div class="as-chart"><div class="tiles">${Object.entries(PLACES).map(tile).join('')}</div>${none}</div>
    <div class="as-table table-wrap" hidden><table><thead><tr><th>${t('dash.district')}</th><th>${t('dash.cases')}</th></tr></thead><tbody>${rows.map(r => `<tr><td>${esc(rowName('district', r))}</td><td>${numberButton(r.cases, figure, r.key ?? 'none')}</td></tr>`).join('')}</tbody></table></div><p class="field-hint">${t('dash.hotspots.note')}</p>`;
}

function lateTable(rows) {
  if (!rows.length) return `<p class="field-hint">${t('dash.today.none')}</p>`;
  return `<div class="table-wrap"><table><thead><tr><th>${t('case.title')}</th><th>${t('dash.stage')}</th><th>${t('dash.problem')}</th><th>${t('figures.officer')}</th></tr></thead><tbody>${rows.map(c => `<tr><td><button class="text-link case-id" onclick="showCase('${esc(c.caseId)}')">${esc(c.id)}</button></td><td>${esc(named(c.stage))}</td><td class="late">${t(c.daysLate === 1 ? 'dash.dayLate' : 'dash.daysLate', {n: c.daysLate})}</td><td>${esc(named(c.officer))}</td></tr>`).join('')}</tbody></table></div>`;
}

/** value: what a bar shows. By default the number of cases. */
function barList(rows, figure, value = r => r.cases) {
  if (!rows.length) return `<p class="field-hint">${t('dash.none')}</p>`;
  const most = Math.max(1, ...rows.map(value));
  return `<div class="bar-list">${rows.map(r => { const place = remember(figure, r.key ?? 'none'); behind[place].name = named(r.name); return `<div class="bar-row"><span>${esc(rowName(figure.group, r))}</span><div><i class="c1" style="width:${value(r) / most * 100}%"></i></div><button type="button" class="number" onclick="seeCases(${place})">${value(r)}</button></div>`; }).join('')}</div>`;
}

/* ---------- AI analytics ---------- */

/** Six questions for each kind of work: directors, heads of units, and officers. */
function sampleQuestions() {
  const of = {director: ['rising', 'stuck', 'district', 'officer', 'escalated', 'years'], head: ['stuck', 'officer', 'overdueStage', 'pendingType', 'reassigned', 'monthly'], officer: ['myPending', 'myOverdue', 'myStage', 'stuck', 'quiet', 'myDisposed']};
  return of[/General/.test(me.role) ? 'director' : /Superintendent/.test(me.role) ? 'head' : 'officer'].map(x => t('question.' + x));
}

/** asked: the question, turn: the server's reading of it, result: the figure on screen, table: shown as a table. Kept while the user looks at the cases behind a number. */
let asking = null;

async function analytics() {
  await loadFigureOptions();
  asking ||= {asked: '', turn: null, result: null, figure: {measure: 'pending', group: 'case_type', period: 'all'}};
  if (view !== 'analytics') return;
  $('#content').innerHTML = head(titleMap.analytics, t('figures.sub')) + `<div class="ask-grid"><section class="panel ask-box"><h2>${t('figures.ask')}</h2><p>${t('figures.ask.sub')}</p>
      <form onsubmit="event.preventDefault();askFigure($('#figureQuestion').value)"><input class="input" id="figureQuestion" maxlength="300" autocomplete="off" aria-label="${t('figures.ask')}" placeholder="${t('figures.example')}" value="${esc(asking.asked)}"><button class="btn primary" id="figureAsk">${t('figures.askButton')}</button></form>
      <div class="ask-samples">${sampleQuestions().map(q => `<button type="button" onclick="askFigure(this.textContent)" aria-pressed="${q === asking.asked}">${esc(q)}</button>`).join('')}</div></section>
    <section class="panel ask-answer" id="figureAnswer" aria-live="polite"></section></div>`;
  if (asking.result || asking.turn) drawFigure(); else await showFigure();
}

async function askFigure(question) {
  question = question.trim();
  if (!question) { toast(t('message.figure_question')); return $('#figureQuestion').focus(); }
  const mine = asking;
  $('#figureQuestion').value = mine.asked = question;
  for (const b of document.querySelectorAll('.ask-samples button')) b.setAttribute('aria-pressed', b.textContent === question);
  $('#figureAsk').disabled = true;
  $('#figureAnswer').innerHTML = `<p class="answer-wait"><i></i>${t('figures.reading')}</p>`;
  try {
    const turn = await postJson('/ai/analytics', {question, before: mine.result?.figure});
    if (asking !== mine) return;
    mine.turn = turn;
    if (turn.result) mine.figure = (mine.result = turn.result).figure;
    if ($('#figureAnswer')) drawFigure();
  } catch (e) {
    if ($('#figureAnswer')) $('#figureAnswer').innerHTML = `<p class="reg-note bad">${esc(e.message)}</p>`;
  } finally { if ($('#figureAsk')) $('#figureAsk').disabled = false; }
}

/** The figure chosen by hand. It works without the AI. */
async function showFigure() {
  try {
    asking.result = await postJson('/figures', asking.figure);
    asking.figure = asking.result.figure;
    asking.turn = null;
    if ($('#figureAnswer')) drawFigure();
  } catch (e) { toast(e.message); }
}

function changeFigure(key, value) {
  asking.figure = {...asking.figure, [key]: value || null};
  if (key === 'measure' && value === 'stage_days' && lower(asking.figure.group) === 'none') asking.figure.group = 'stage';
  if (key !== 'period' || value) asking.figure.period ||= 'all';
  asking.asked = $('#figureQuestion').value = '';
  for (const b of document.querySelectorAll('.ask-samples button')) b.setAttribute('aria-pressed', false);
  showFigure().then(() => document.getElementById('fig-' + key)?.focus());
}

function figureForm() {
  const f = asking.figure, o = cache.figureOptions, pick = (key, label, options) => `<label for="fig-${key}">${label}<select class="input" id="fig-${key}" onchange="changeFigure('${key}',this.value)">${options}</select></label>`;
  const codes = (list, prefix, value) => list.map(x => `<option value="${x}" ${x === lower(value) ? 'selected' : ''}>${t(prefix + x)}</option>`).join('');
  const periods = [...new Set(['all', ...PERIODS, f.period])];
  return `<div class="figure-form">${pick('measure', t('figures.measure'), codes(MEASURES, 'measure.', f.measure))}${pick('group', t('figures.group'), codes(GROUPS, 'group.', f.group))}${pick('caseType', t('dash.type'), optionList(o.caseTypes, f.caseType, t('dash.type.all')))}
    ${pick('unitId', t('dash.range'), optionList(o.units, f.unitId, t('dash.range.all')))}${pick('district', t('dash.district'), optionList(o.districts, f.district, t('dash.district.all')))}${pick('stage', t('dash.stage'), `<option value="">${t('figures.stage.all')}</option>` + o.stages.map(s => `<option value="${s.code}" ${s.code === f.stage ? 'selected' : ''}>${t('stage.' + s.code)}</option>`).join(''))}
    ${pick('officerId', t('figures.officer'), optionList(o.officers, f.officerId, t('figures.officer.all')))}${pick('period', t('dash.period'), periods.map(p => `<option value="${p}" ${p === f.period ? 'selected' : ''}>${periodName(p)}</option>`).join(''))}</div>`;
}

/** One or two standard sentences with the numbers of the server. */
function figureSentence(r, turn) {
  const f = r.figure, days = lower(f.measure) === 'stage_days', rows = r.rows.filter(x => x.key != null);
  if (turn?.rise) return t('figures.rise.' + turn.rise, {...turn.riseValues, name: named(turn.riseValues?.name)});
  if (!r.cases) return t('figures.nothing');
  const total = days ? t('figures.days', {n: r.days}) : t(r.cases === 1 ? 'figures.total.one' : 'figures.total', {n: r.cases});
  if (lower(f.group) === 'year' && rows.length < 2) return total + '. ' + t('figures.oneYear');
  const first = rows.length > 1 && rows.reduce((a, b) => (days ? Number(b.days) > Number(a.days) : b.cases > a.cases) ? b : a);
  return total + '.' + (first ? ' ' + t(days ? 'figures.longest' : 'figures.most', {name: rowName(f.group, first), n: days ? first.days : first.cases}) + '.' : '');
}

function drawFigure() {
  const {turn, asked} = asking, box = $('#figureAnswer');
  behind = [];
  if (turn && turn.outcome !== 'ok') {
    const choices = turn.outcome === 'unclear' ? `<div class="chips">${['pending', 'registered', 'disposed', 'overdue', 'stage_days'].map(m => button(t('measure.' + m), `changeFigure('measure','${m}')`)).join('')}</div>` : '';
    box.innerHTML = `<h2>${esc(asked)}</h2><p class="figure-line">${esc(t('figures.' + turn.outcome, {name: turn.name}))}</p>${choices}${figureForm()}`;
    return;
  }
  const r = asking.result, f = r.figure, group = lower(f.group), days = lower(f.measure) === 'stage_days', value = x => days ? Number(x.days) : x.cases, look = {...f, group};
  const months = r.rows.filter(x => x.key != null), shown = r.rows.slice(0, 12);
  const chart = !r.rows.length || !r.cases ? '' : group === 'month' && months.length > 1 ? lineChart(months.map(x => x.key), [{name: t('measure.' + lower(f.measure)), look: 'c1', values: months.map(value)}])
    : barList(shown, look, value) + (r.rows.length > shown.length ? `<p class="field-hint">${t('figures.more', {n: r.rows.length - shown.length})}</p>` : '');
  const table = r.rows.length ? `<div class="as-table table-wrap" ${chart ? 'hidden' : ''}><table><thead><tr><th>${t('group.' + group)}</th><th>${t('dash.cases')}</th>${days ? `<th>${t('figures.averageDays')}</th>` : ''}</tr></thead><tbody>${r.rows.map(x => { const place = remember(look, x.key ?? 'none'); behind[place].name = named(x.name); return `<tr><td>${esc(rowName(group, x))}</td><td>${x.cases ? `<button type="button" class="number" onclick="seeCases(${place})">${x.cases}</button>` : 0}</td>${days ? `<td>${x.days}</td>` : ''}</tr>`; }).join('')}</tbody></table></div>` : '';
  box.innerHTML = `<div class="panel-head"><div><h2>${esc(asked || figureName(f))}</h2><p><b>${t('figures.understood')}:</b> ${esc(figureName(f))}</p></div>${chart ? swapButton() : ''}</div>
    <p class="figure-line">${esc(figureSentence(r, turn))} ${r.cases ? numberButton(t('dash.see'), {...f, group: 'none'}, null, 'text-link') : ''}</p>
    ${chart ? `<div class="as-chart">${chart}</div>` : ''}${table}
    <details class="figure-change"><summary>${t('figures.change')}</summary>${figureForm()}</details>
    <div class="figure-foot"><p>${t('figures.source', {date: r.today})}</p>${r.rows.length ? button(t('figures.download'), 'downloadFigure()', 'btn small') : ''}</div>`;
}

async function downloadFigure() {
  try {
    const r = await fetch(API + '/figures/download', {method: 'POST', headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf()}, body: JSON.stringify(asking.result.figure)});
    if (!r.ok) throw Error(t('app.requestFailed'));
    const link = Object.assign(document.createElement('a'), {href: URL.createObjectURL(await r.blob()), download: (r.headers.get('Content-Disposition') || '').match(/filename="([^"]+)"/)?.[1] || 'acms.csv'});
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 1000);
  } catch (e) { toast(e.message); }
}

/* ---------- Administrator: when something is worth checking ---------- */

async function patternLimitsPanel() {
  const limits = await api('/pattern-limits');
  return `<div class="panel users-panel pattern-limits"><div class="panel-head"><div><h2>${t('patternLimit.title')}</h2><p>${t('patternLimit.sub')}</p></div></div>${Object.entries(limits).map(([code, value]) => `<form class="limit-row" onsubmit="event.preventDefault();savePatternLimit(this,'${esc(code)}')"><label>${t('patternLimit.' + code)} <input class="input" name="value" inputmode="numeric" maxlength="4" value="${esc(value)}"></label><button class="btn">${t('limits.save')}</button><p class="field-error" role="alert" hidden></p></form>`).join('')}</div>`;
}

async function savePatternLimit(form, code) {
  const problem = form.querySelector('.field-error');
  problem.hidden = true;
  try {
    await postJson('/pattern-limits/' + code, {value: form.elements.value.value}, 'PUT');
    toast(t('patternLimit.saved'));
  } catch (e) {
    problem.textContent = e.errors?.value ? t('error.' + e.errors.value) : e.message;
    problem.hidden = false;
  }
}
