/* The dashboard and AI analytics: figures, charts, and the cases behind each number. Uses $, esc, api, head, button, toast, setPage, caseTable and can from app.js,
   postJson from workflow.js, casePage from registration.js, csrf from session.js, and t and named from labels.js.
   Every number comes from the server, which counts only the cases this user can open. Nothing is calculated here except percentages of two shown numbers. */
const PERIODS = ['this_year', 'last_year', 'last_12_months', 'last_6_months', 'last_3_months', 'this_month', 'last_month'];
const MEASURES = ['pending', 'registered', 'disposed', 'overdue', 'stage_days', 'escalated', 'reassigned', 'judged', 'quiet'], GROUPS = ['none', 'month', 'year', 'case_type', 'unit', 'district', 'department', 'stage', 'officer', 'priority', 'status', 'outcome', 'court_result', 'municipality', 'source', 'section', 'evidence_type', 'evidence_status', 'document_type', 'task_status', 'accused_department', 'designation', 'enquiry_officer', 'confidentiality', 'supervisor', 'evidence_holder'];
const CALCS = ['count', 'total', 'average', 'highest', 'lowest'];
/** Measures of the state now. The others happened on a day, so a period belongs to them. */
const NOW = ['pending', 'overdue', 'quiet'];
const MONTH_NAMES = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/* ---------- Names ---------- */

const lower = x => x ? String(x).toLowerCase() : x;
/** 2026-10 becomes "Oct 26". The year is left out when a chart has room for one word only. */
const monthName = (key, year = true) => named(MONTH_NAMES[key.slice(5, 7) - 1]) + (year ? ' ' + key.slice(2, 4) : '');
/** The first and the last month of quarter q of year y. */
const quarterName = (y, q) => t('period.quarter', {from: monthName(`${y}-${String(q * 3 - 2).padStart(2, '0')}`), to: monthName(`${y}-${String(q * 3).padStart(2, '0')}`)});
const periodName = code => /^w\d/.test(code) ? t('period.week', {date: code.slice(1)}) : /^q\d/.test(code) ? quarterName(...code.slice(1).split('-')) : /^y\d/.test(code) ? code.slice(1) : /^m\d/.test(code) ? monthName(code.slice(1)) : t('period.' + code);
/** Groups whose values are codes of a list. */
const GROUP_FIELDS = {priority: 'priority', status: 'status', outcome: 'outcome', evidence_status: 'evidenceStatus', document_type: 'documentType', task_status: 'taskStatus', court_result: 'courtResult'};
const rowName = (group, r) => r.key == null ? t('figures.notRecorded') : lower(group) === 'month' ? monthName(r.key) : lower(group) === 'year' ? r.key : lower(group) === 'stage' ? t('stage.' + r.key) : GROUP_FIELDS[lower(group)] ? valueName(GROUP_FIELDS[lower(group)], r.key) : named(r.name);
const choiceName = (list, code) => named(cache.figureOptions[list].find(x => x.code === code)?.name) || t('figures.notRecorded');

/** The figure in words, such as "Pending, Trap, Demo Range A, as of today". */
function figureName(f) {
  const m = lower(f.measure);
  return [t('measure.' + m), f.field && calculates(f) && calcName(f), ...(f.where || []).map(conditionName), f.caseType && choiceName('caseTypes', f.caseType), f.unitId && choiceName('units', f.unitId), f.district && choiceName('districts', f.district), f.stage && t('stage.' + f.stage), f.officerId && choiceName('officers', f.officerId),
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
  const most = Math.max(1, ...series.flatMap(s => s.values)), wide = most >= 10000 ? 34 : 0, height = 250, left = 34 + wide, right = 40 + wide, top = 12, bottom = 28;
  const ten = 10 ** Math.floor(Math.log10(most)), unit = [ten / 5, ten / 4, ten / 2, ten, ten * 2, ten * 5].find(u => Number.isInteger(u) && u >= 1 && most / u <= 4) || Math.ceil(most / 4), high = Math.ceil(most / unit) * unit;
  const x = i => left + (months.length < 2 ? 0 : i * (width - left - right) / (months.length - 1)), y = v => top + (height - top - bottom) * (1 - v / high);
  const grid = Array.from({length: high / unit + 1}, (_, i) => i * unit).map(v => `<line x1="${left}" x2="${width - right}" y1="${y(v)}" y2="${y(v)}" class="${v ? '' : 'base'}"/><text x="${left - 8}" y="${y(v) + 4}" text-anchor="end">${v.toLocaleString('en-IN')}</text>`).join('');
  const every = Math.ceil(months.length / Math.max(2, Math.floor((width - left - right) / 48)));
  const words = months.map((m, i) => (months.length - 1 - i) % every ? '' : `<text x="${x(i)}" y="${height - 6}" text-anchor="middle">${esc(monthName(m, false))}</text>`).join('');
  const ends = series.map(s => y(s.values.at(-1)));
  const lines = series.map((s, n) => {
    // The numbers at the right end must not lie on each other.
    const beside = ends.length > 1 && Math.abs(ends[0] - ends[1]) < 15 ? (ends[n] < ends[1 - n] || ends[0] === ends[1] && !n ? -7 : 9) : 0;
    return `<polyline class="line ${s.look}" points="${s.values.map((v, i) => x(i) + ',' + y(v)).join(' ')}"/>${s.values.map((v, i) => `<circle class="dot ${s.look}" cx="${x(i)}" cy="${y(v)}" r="${i === s.values.length - 1 ? 5 : 2.5}"/><circle class="touch" cx="${x(i)}" cy="${y(v)}" r="14"><title>${esc(s.name)}, ${esc(monthName(months[i]))}: ${v}</title></circle>`).join('')}<text class="end" x="${x(months.length - 1) + 10}" y="${ends[n] + 5 + beside}">${s.values.at(-1).toLocaleString('en-IN')}</text>`;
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
      name += ', ' + (key === 'none' ? t('figures.notRecorded') : group === 'month' ? monthName(key) : group === 'stage' ? t('stage.' + key) : list ? choiceName(list, key) : GROUP_FIELDS[group] ? valueName(GROUP_FIELDS[group], key) : behind[index].name || key);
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

/** value: the length of a bar, by default the number of cases. text: what is written beside it. */
function barList(rows, figure, value = r => r.cases, text = value) {
  if (!rows.length) return `<p class="field-hint">${t('dash.none')}</p>`;
  const most = Math.max(1, ...rows.map(value));
  return `<div class="bar-list">${rows.map(r => { const place = remember(figure, r.key ?? 'none'); behind[place].name = rowName(figure.group, r); return `<div class="bar-row"><span>${esc(rowName(figure.group, r))}</span><div><i class="c1" style="width:${value(r) / most * 100}%"></i></div><button type="button" class="number" onclick="seeCases(${place})">${text(r)}</button></div>`; }).join('')}</div>`;
}

/* ---------- AI analytics ---------- */

/** Six questions for each kind of work: directors, heads of units, and officers. */
function sampleQuestions() {
  const of = {director: ['rising', 'stuck', 'district', 'monthly', 'demanded', 'noStatement'], head: ['stuck', 'officer', 'overdueStage', 'monthly', 'demanded', 'noStatement'], officer: ['myPending', 'myOverdue', 'myStage', 'stuck', 'quiet', 'noStatement']};
  return of[/General/.test(me.role) ? 'director' : /Superintendent/.test(me.role) ? 'head' : 'officer'].map(x => t('question.' + x));
}

/** asked: the question, turn: the server's reading of it, result: the figure on screen, insight: what stands out in it, cases: the list of single cases. Kept while the user looks at the cases behind a number. */
let asking = null;

const fieldOf = code => cache.figureOptions.fields.find(x => x.code === code) || {code, kind: 'TEXT', types: []};
const fieldName = code => t('ask.field.' + code);
const isMoney = code => code && fieldOf(code).kind === 'MONEY';
const calculates = f => !!f.calc && lower(f.calc) !== 'count';
/** 40000 as "₹40,000", "12 days", "40%" or a plain number. */
function amountText(code, value) {
  const kind = fieldOf(code).kind, n = Number(value);
  return kind === 'MONEY' ? '₹' + n.toLocaleString('en-IN', {minimumFractionDigits: Number.isInteger(n) ? 0 : 2, maximumFractionDigits: 2}) : kind === 'PERCENT' ? n + '%' : /Days$/.test(code) ? t('figures.nDays', {n}) : n.toLocaleString('en-IN');
}
/** The name of a value of a list. Most are names already; some are codes. */
function valueName(field, value) {
  const labels = {priority: 'priority.', outcome: 'closure.outcome.', documentType: 'search.type.', evidenceStatus: 'evidence.status.', taskStatus: 'task.status.', courtResult: 'court.result.'}[field];
  return field === 'status' ? t(value === 'active' ? 'measure.pending' : 'measure.disposed') : labels ? t(labels + value) : field === 'accusedName' ? value : named(value);
}
const conditionName = c => t('op.' + lower(c.op), {field: fieldName(c.field), value: c.value == null ? '' : fieldOf(c.field).kind === 'CHOICE' || c.field === 'accusedName' ? valueName(c.field, c.value) : amountText(c.field, c.value)});
/** "Average amount demanded". English writes the name small after the first word. */
const calcName = f => { const field = fieldName(f.field); return t('calc.' + lower(f.calc), {field: language === 'en' ? field.charAt(0).toLowerCase() + field.slice(1) : field}); };

async function analytics() {
  await loadFigureOptions();
  asking ||= {asked: '', turn: null, result: null, figure: {measure: 'pending', group: 'case_type', period: 'all'}};
  if (view !== 'analytics') return;
  $('#content').innerHTML = head(titleMap.analytics, t('figures.sub')) + `<section class="panel ask-wide"><form onsubmit="event.preventDefault();askFigure($('#figureQuestion').value)"><input class="input" id="figureQuestion" maxlength="300" autocomplete="off" aria-label="${t('figures.ask')}" placeholder="${t('figures.placeholder')}" value="${esc(asking.asked)}"><button class="btn primary" id="figureAsk">${t('figures.askButton')}</button></form>
      <div class="ask-samples">${sampleQuestions().map(q => `<button type="button" onclick="askFigure(this.textContent)" aria-pressed="${q === asking.asked}">${esc(q)}</button>`).join('')}</div></section>
    <section class="panel ask-answer" id="figureAnswer" aria-live="polite"></section>`;
  if (asking.result || asking.turn) drawFigure(); else await showFigure();
}

/** amount: the kind of amount chosen after the app asked which one. */
async function askFigure(question, amount) {
  question = question.trim();
  if (!question) { toast(t('message.figure_question')); return $('#figureQuestion').focus(); }
  const mine = asking;
  $('#figureQuestion').value = mine.asked = question;
  for (const b of document.querySelectorAll('.ask-samples button')) b.setAttribute('aria-pressed', b.textContent === question);
  $('#figureAsk').disabled = true;
  $('#figureAnswer').innerHTML = `<p class="answer-wait"><i></i>${t('figures.reading')}</p>`;
  try {
    const turn = await postJson('/ai/analytics', {question, amount, before: mine.result?.figure});
    if (asking !== mine) return;
    mine.turn = turn;
    if (turn.result) await keepFigure(mine, turn, turn.list);
    if ($('#figureAnswer')) drawFigure();
  } catch (e) {
    if ($('#figureAnswer')) $('#figureAnswer').innerHTML = `<p class="reg-note bad">${esc(e.message)}</p>`;
  } finally { if ($('#figureAsk')) $('#figureAsk').disabled = false; }
}

/** Highest and lowest are about single cases, so their cases are always listed: all of them if several have the same amount. */
const extreme = f => ['highest', 'lowest'].includes(lower(f.calc));

/** A figure without groups, and "show as a list", show the cases themselves. */
async function keepFigure(mine, answer, list) {
  const f = answer.result.figure;
  const cases = answer.result.cases && (list || extreme(f) || lower(f.group) === 'none') ? await postJson('/figures/cases', {figure: extreme(f) ? f : {...f, group: 'none'}, key: null}) : null;
  Object.assign(mine, {result: answer.result, insight: answer.insight || [], figure: f, cases});
}

/** The figure chosen by hand, by a button, or by taking a filter away. It works without the AI. */
async function showFigure(figure = asking.figure, asked) {
  const mine = asking;
  try {
    await keepFigure(mine, await postJson('/figures/shown', figure));
    mine.turn = null;
    if (asked != null) mine.asked = asked;
    if ($('#figureQuestion')) $('#figureQuestion').value = mine.asked;
    for (const b of document.querySelectorAll('.ask-samples button')) b.setAttribute('aria-pressed', b.textContent === mine.asked);
    if ($('#figureAnswer')) drawFigure();
  } catch (e) { toast(e.message); }
}

function changeFigure(key, value) {
  const f = {...asking.figure, [key]: value || null};
  if (key === 'measure' && value === 'stage_days') Object.assign(f, {calc: null, field: null}, lower(f.group) === 'none' ? {group: 'stage'} : {});
  if (key === 'calc') Object.assign(f, value === 'count' ? {calc: null, field: null} : {field: f.field || 'amountDemanded', caseType: null}, lower(f.measure) === 'stage_days' ? {measure: 'registered'} : {});
  if (key === 'field') f.caseType = null;
  if (key === 'caseType') Object.assign(f, {where: otherConditions(f, value)}, f.field && !fits(f.field, value) ? {calc: null, field: null} : {}, f.on && !fits(f.on, value) ? {on: null} : {});
  if (key !== 'period' || value) f.period ||= 'all';
  asking.open = true;
  showFigure(f, '').then(() => document.getElementById('fig-' + key)?.focus());
}

const fits = (field, type) => { const types = fieldOf(field).types; return !types.length || types.includes(type); };
const otherConditions = (f, type) => (f.where || []).filter(c => fits(c.field, type));

/** Takes one label away. A detail that only one case type has keeps its case type. */
function dropFilter(key) {
  const f = {...asking.result.figure};
  if (key.startsWith('where')) f.where = f.where.filter((c, i) => i !== Number(key.slice(5)));
  else if (key === 'group') f.group = 'none';
  else if (key === 'calc') Object.assign(f, {calc: null, field: null});
  else if (key === 'period') f.period = 'all';
  else f[key] = null;
  if (key === 'group' && lower(f.measure) === 'stage_days' && !f.stage) f.measure = 'pending';
  showFigure(f, '').then(() => $('#figureAnswer h2')?.focus());
}

function filterLabels(f) {
  const own = code => code && fieldOf(code).types.length === 1, needed = own(f.field) || own(f.on) || f.where.some(c => own(c.field));
  const label = (text, key) => `<span class="filter-label">${esc(text)}${key ? `<button type="button" onclick="dropFilter('${key}')" aria-label="${esc(t('figures.remove', {name: text}))}">×</button>` : ''}</span>`;
  return `<div class="filter-labels">${[label(t('measure.' + lower(f.measure))), calculates(f) && label(calcName(f), 'calc'), f.caseType && label(choiceName('caseTypes', f.caseType), needed ? '' : 'caseType'), f.unitId && label(choiceName('units', f.unitId), 'unitId'), f.district && label(choiceName('districts', f.district), 'district'), f.stage && label(t('stage.' + f.stage), 'stage'),
    f.officerId && label(choiceName('officers', f.officerId), 'officerId'), ...f.where.map((c, i) => label(conditionName(c), 'where' + i)), f.on && label(t('figures.on', {field: fieldName(f.on)}), 'on'), lower(f.group) !== 'none' && label(t('group.' + lower(f.group)), 'group'), f.period !== 'all' && label(periodName(f.period), 'period')].filter(Boolean).join('')}</div>`;
}

function figureForm() {
  const f = asking.figure, o = cache.figureOptions, pick = (key, label, options) => `<label for="fig-${key}">${label}<select class="input" id="fig-${key}" onchange="changeFigure('${key}',this.value)">${options}</select></label>`;
  const codes = (list, prefix, value) => list.map(x => `<option value="${x}" ${x === lower(value) ? 'selected' : ''}>${t(prefix + x)}</option>`).join('');
  const periods = [...new Set(['all', ...PERIODS, f.period])], numbers = o.fields.filter(x => ['MONEY', 'NUMBER', 'PERCENT'].includes(x.kind));
  const names = (list, value) => list.map(x => [x.code, fieldName(x.code)]).sort((a, b) => a[1].localeCompare(b[1], language)).map(([code, name]) => `<option value="${code}" ${code === value ? 'selected' : ''}>${esc(name)}</option>`).join('');
  const more = o.fields.filter(x => !['district', 'department', 'officer', 'registeredOn'].includes(x.code));
  return `<div class="figure-form">${pick('measure', t('figures.measure'), codes(MEASURES, 'measure.', f.measure))}${pick('group', t('figures.group'), codes(GROUPS, 'group.', f.group))}${pick('calc', t('figures.calc'), CALCS.map(x => `<option value="${x}" ${x === (lower(f.calc) || 'count') ? 'selected' : ''}>${t('calc.name.' + x)}</option>`).join(''))}${calculates(f) ? pick('field', t('figures.field'), names(numbers, f.field)) : ''}${pick('caseType', t('dash.type'), optionList(o.caseTypes, f.caseType, t('dash.type.all')))}
    ${pick('unitId', t('dash.range'), optionList(o.units, f.unitId, t('dash.range.all')))}${pick('district', t('dash.district'), optionList(o.districts, f.district, t('dash.district.all')))}${pick('stage', t('dash.stage'), `<option value="">${t('figures.stage.all')}</option>` + o.stages.map(s => `<option value="${s.code}" ${s.code === f.stage ? 'selected' : ''}>${t('stage.' + s.code)}</option>`).join(''))}
    ${pick('officerId', t('figures.officer'), optionList(o.officers, f.officerId, t('figures.officer.all')))}${pick('period', t('dash.period'), periods.map(p => `<option value="${p}" ${p === f.period ? 'selected' : ''}>${periodName(p)}</option>`).join(''))}</div>
    <form class="condition-form" onsubmit="event.preventDefault();addCondition(this)"><label>${t('figures.detail')}<select class="input" name="field" onchange="conditionInputs(this.form)"><option value="">${t('figures.detail.choose')}</option>${names(more)}</select></label><span class="condition-rest"></span></form>`;
}

/** The second half of "another detail": how to compare, and with what. */
function conditionInputs(form) {
  const field = fieldOf(form.elements.field.value), number = ['MONEY', 'NUMBER', 'PERCENT'].includes(field.kind), values = cache.figureOptions.choices[field.code] || [];
  const ops = [...(number ? ['more', 'at_least', 'less', 'at_most'] : field.kind === 'CHOICE' && values.length ? ['is', 'not'] : field.code === 'accusedName' ? ['is'] : []), 'has', 'missing'];
  form.querySelector('.condition-rest').innerHTML = !form.elements.field.value ? '' : `<label>${t('figures.detail.how')}<select class="input" name="op" onchange="this.form.elements.value.closest('label').hidden=['has','missing'].includes(this.value)">${ops.map(x => `<option value="${x}">${t('op.name.' + x)}</option>`).join('')}</select></label>
    <label ${ops.length === 2 ? 'hidden' : ''}>${t('figures.detail.value')}${values.length ? `<select class="input" name="value">${values.map(v => `<option value="${esc(v)}">${esc(valueName(field.code, v))}</option>`).join('')}</select>` : `<input class="input" name="value" maxlength="100" ${number ? 'inputmode="decimal"' : ''}>`}</label><button class="btn">${t('figures.detail.add')}</button>`;
}

function addCondition(form) {
  const {field, op, value} = form.elements, f = {...asking.figure}, bare = ['has', 'missing'].includes(op.value), number = ['MONEY', 'NUMBER', 'PERCENT'].includes(fieldOf(field.value).kind);
  const text = bare ? null : number ? value.value.replace(/[,₹\s]/g, '') : value.value.trim();
  if (!bare && !text) { toast(t('figures.detail.empty')); return value.focus(); }
  if (f.caseType && !fits(field.value, f.caseType)) f.caseType = null;
  f.where = [...(f.where || []).filter(c => c.field !== field.value || lower(c.op) !== op.value), {field: field.value, op: op.value.toUpperCase(), value: text}];
  asking.open = true;
  showFigure(f, '');
}

/** What the figure is, in one line. Every number comes from the server. */
function figureSentence(r, turn) {
  const f = r.figure, days = lower(f.measure) === 'stage_days';
  if (turn?.rise) return t('figures.rise.' + turn.rise, {...turn.riseValues, name: named(turn.riseValues?.name)});
  if (!r.cases) return t(r.missing ? 'figures.nothing.missing' : 'figures.nothing');
  const cases = t(r.cases === 1 ? 'figures.total.one' : 'figures.total', {n: r.cases});
  if (extreme(f)) return t(r.cases === 1 ? 'figures.extreme' : 'figures.extreme.tie', {what: calcName(f), value: amountText(f.field, r.value), n: r.cases, name: r.cases === 1 && asking.cases?.[0] ? `${asking.cases[0].id}, ${named(asking.cases[0].category)}` : ''});
  if (calculates(f)) return t('figures.value', {what: calcName(f), value: amountText(f.field, r.value), cases});
  if (lower(f.group) === 'year' && !days && r.rows.filter(x => x.key != null).length < 2) return cases + '. ' + t('figures.oneYear');
  const results = Object.fromEntries(r.rows.map(x => [x.key, x.cases])), convicted = results.convicted || 0, both = convicted + (results.acquitted || 0);
  if (lower(f.group) === 'court_result' && both) return cases + '. ' + t('court.rate', {n: Math.round(convicted / both * 100), convicted, both});
  return days ? t('figures.days', {n: r.days}) : cases;
}

/** One or two fixed sentences. The server says which, and gives the numbers. */
function insightText(r, facts) {
  const f = r.figure, name = (key, text) => rowName(f.group, {key, name: text});
  return facts.map(({code, values: v}) => t('insight.' + (code === 'few' && v.n === 1 ? 'few.one' : code === 'tie' && v.more ? 'tie.more' : code), {...v,
    name: v.from ? t('insight.now') : v.key != null ? name(v.key, v.name) : '', name2: v.key2 != null ? name(v.key2, v.name2) : '', beforeName: v.from ? t('insight.before', {from: v.from, to: v.to}) : v.beforeKey ? name(v.beforeKey) : '',
    value: v.value == null ? '' : amountText(f.field, v.value), what: t('measure.' + lower(f.measure))})).join(' ');
}

const closeButtons = figures => figures?.length ? `<div class="ask-close"><b>${t('figures.close')}</b><div class="ask-samples">${figures.map(f => { const place = remember(f, null); return `<button type="button" onclick="showFigure(behind[${place}].figure,'')">${esc(figureName(f))}</button>`; }).join('')}</div></div>` : '';

/** There is no number here, and no filters that could look like an answer. */
function noAnswer(turn) {
  const choice = turn.outcome === 'which_amount' ? `<div class="ask-samples choice">${turn.choices.map(c => `<button type="button" onclick="askFigure(asking.asked,'${c}')">${esc(fieldName(c))}</button>`).join('')}</div>`
    : turn.outcome === 'confirm' ? `<div class="ask-samples choice"><button type="button" onclick="showFigure(behind[${remember(turn.figure, null)}].figure,'')">${esc(figureName(turn.figure))}</button></div>`
      : turn.outcome === 'one_case' ? `<div class="ask-samples choice"><button type="button" onclick="setView('search')">${titleMap.search}</button></div>` : '';
  const name = ['free_text', 'private_name'].includes(turn.outcome) ? fieldName(turn.name) : turn.name;
  const close = turn.outcome === 'which_amount' ? [] : (turn.close || []).filter(f => turn.outcome !== 'confirm' || figureName(f) !== figureName(turn.figure));
  return `<p class="figure-line">${esc(t('figures.' + turn.outcome, {name}))}</p>${choice}${closeButtons(close)}`;
}

const byHand = () => `<details class="figure-change" ${asking.open ? 'open' : ''} ontoggle="asking.open=this.open"><summary>${t('figures.change')}</summary>${figureForm()}</details>`;

/** Single cases, the ones that matter most first. */
function caseList(f, cases, total) {
  const code = calculates(f) ? f.field : f.where.find(c => ['more', 'at_least', 'less', 'at_most'].includes(lower(c.op)) || lower(c.op) === 'has' && ['MONEY', 'NUMBER', 'PERCENT'].includes(fieldOf(c.field).kind))?.field, shown = extreme(f) ? cases : cases.slice(0, 10);
  return `<div class="table-wrap figure-table"><table class="figure-cases"><thead><tr><th>${t('case.title')}</th><th>${t('dash.type')}</th>${code ? `<th class="right">${esc(fieldName(code))}</th>` : ''}<th>${t('dash.stage')}</th><th>${t('figures.officer')}</th></tr></thead><tbody>${shown.map(c => `<tr><td><button class="text-link case-id" onclick="showCase('${esc(c.caseId)}')">${esc(c.id)}</button></td><td>${esc(named(c.category))}</td>${code ? `<td class="right">${c.amount == null ? t('figures.notRecorded') : amountText(code, c.amount)}</td>` : ''}<td>${esc(named(c.status === 'Disposed' ? c.status : c.stage))}</td><td>${esc(named(c.officer))}</td></tr>`).join('')}</tbody></table></div>${total > shown.length ? `<p>${numberButton(t('figures.allCases', {n: total}), extreme(f) ? f : {...f, group: 'none'}, null, 'text-link')}</p>` : ''}`;
}

function drawFigure() {
  const {turn, asked} = asking, box = $('#figureAnswer');
  behind = [];
  const readAs = turn?.corrected ? `<p class="figure-read">${esc(t('figures.corrected', {question: turn.corrected}))}</p>` : '';
  if (turn && turn.outcome !== 'ok') {
    box.innerHTML = `<h2 tabindex="-1">${esc(asked)}</h2>${readAs}${noAnswer(turn)}${byHand()}`;
    return;
  }
  const r = asking.result, f = r.figure, group = lower(f.group), days = lower(f.measure) === 'stage_days', calc = calculates(f), look = {...f, group};
  const value = x => days ? Number(x.days) : calc ? Number(x.value) : x.cases, text = x => calc && x.value != null ? amountText(f.field, x.value) : value(x);
  const months = r.rows.filter(x => x.key != null), shown = r.rows.slice(0, 12), listed = turn?.list || group === 'none';
  const chart = listed || !r.rows.length || !r.cases ? '' : group === 'month' && months.length > 1 ? lineChart(months.map(x => x.key), [{name: calc ? calcName(f) : t('measure.' + lower(f.measure)), look: 'c1', values: months.map(value)}])
    : barList(shown, look, value, text) + (r.rows.length > shown.length ? `<p class="field-hint">${t('figures.more', {n: r.rows.length - shown.length})}</p>` : '');
  const insight = !turn?.rise && asking.insight?.length ? `<p class="figure-insight"><b>${t('insight.title')}</b> ${esc(insightText(r, asking.insight))}</p>` : '';
  const missing = r.missing && r.missing.n ? `<p class="figure-missing">${t('figures.missing', {field: esc(fieldName(r.missing.field)), of: r.missing.of, n: numberButton(r.missing.n, {...f, group: 'none', calc: null, field: null, where: [...f.where.filter(c => c.field !== r.missing.field), {field: r.missing.field, op: 'MISSING'}]}, null)})}</p>` : '';
  const table = listed ? (asking.cases?.length ? caseList(f, asking.cases, r.cases) : '') : r.rows.length ? `<div class="table-wrap figure-table"><table><thead><tr><th>${t('group.name.' + group)}</th><th class="right">${t('dash.cases')}</th>${days ? `<th class="right">${t('figures.averageDays')}</th>` : ''}${calc ? `<th class="right">${esc(calcName(f))}</th>` : ''}</tr></thead><tbody>${r.rows.map(x => { const place = remember(look, x.key ?? 'none'); behind[place].name = rowName(group, x); return `<tr><td>${esc(rowName(group, x))}</td><td class="right">${x.cases ? `<button type="button" class="number" onclick="seeCases(${place})">${x.cases}</button>` : 0}</td>${days ? `<td class="right">${x.days}</td>` : ''}${calc ? `<td class="right">${x.value == null ? '–' : text(x)}</td>` : ''}</tr>`; }).join('')}</tbody></table></div>` : '';
  const single = !listed && extreme(f) && asking.cases?.length ? `<h3>${t('figures.extreme.cases')}</h3>${caseList(f, asking.cases, r.cases)}` : '';
  box.innerHTML = `<h2 tabindex="-1">${esc(asked || figureName(f))}</h2>${readAs}${filterLabels(f)}
    <p class="figure-line">${esc(figureSentence(r, turn))} ${r.cases && !extreme(f) && !(listed && r.cases <= 10) ? numberButton(t('dash.see'), {...f, group: 'none'}, null, 'text-link') : ''}</p>${missing}
    ${chart ? `<div class="as-chart">${chart}</div>` : ''}${insight}${table}${single}${byHand()}
    <div class="figure-foot"><p>${t('figures.source', {date: r.today})}</p>${r.cases ? button(t('figures.download'), 'downloadFigure()', 'btn small') : ''}</div>`;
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
