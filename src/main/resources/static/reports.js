/* The Reports page (RFP Modules 3 and 7). Uses $, esc, api, head, button, dialog and toast from app.js, postJson from workflow.js, csrf from session.js,
   numberButton, figureName, periodName, rowName, optionList and loadFigureOptions from stats.js, and t and named from labels.js.
   Every number is counted by the server when the report is opened. A saved report holds only what to show. */
const REPORT_KINDS = ['summary', 'pending', 'overdue', 'officers', 'stages', 'convictions', 'municipalities', 'list'];
const REPORT_PERIODS = ['this_week', 'last_week', 'this_month', 'last_month', 'this_quarter', 'last_quarter', 'this_year', 'last_year', 'all'];
const REPORT_COLUMNS = {category: 'category', unit: 'unit', district: 'district', municipality: 'municipality', department: 'department', officer: 'officer', stage: 'stage', status: 'status', priority: 'priority', registered: 'registered', stage_since: 'stageSince', due: 'due', days_late: 'daysLate', closed: 'closed', court_result: 'courtResult'};
const USUAL_COLUMNS = ['category', 'unit', 'officer', 'stage', 'registered', 'due', 'days_late'];
/** Reports of the state today, for which a period says nothing. */
const TODAY_REPORTS = ['pending', 'overdue'];

/** What is on screen. saved: the saved report that is open, or null. */
let report = null;

async function reports() {
  report ||= {spec: {kind: 'summary', period: 'this_month'}, saved: null, title: ''};
  const [mine] = await Promise.all([api('/reports'), loadFigureOptions()]);
  if (view !== 'reports') return;
  cache.reports = mine;
  drawReports();
  await runReport();
}

function drawReports() {
  const {saved, ready} = cache.reports;
  $('#content').innerHTML = head(t('menu.reports'), t('reports.sub')) + `
    <div class="report-kinds" role="group" aria-label="${t('reports.kind')}">${REPORT_KINDS.map(k => `<button type="button" aria-pressed="${report.spec.kind === k}" onclick="reportKind('${k}')"><b>${t('reports.kind.' + k)}</b><small>${t('reports.kind.' + k + '.sub')}</small></button>`).join('')}</div>
    ${saved.length || ready.length ? `<div class="report-mine">
      <section class="panel"><h2>${t('reports.saved')}</h2>${saved.length ? `<ul>${saved.map(s => `<li${report.saved === s.id ? ' class="open"' : ''}><button type="button" class="text-link" onclick="openSavedReport('${esc(s.id)}')">${esc(s.name)}</button><small>${s.next ? t('reports.next', {every: t('reports.every.' + s.every), time: s.next}) : t('reports.every.manual')}</small><button type="button" class="btn small" onclick="deleteReport('${esc(s.id)}')" aria-label="${esc(t('reports.delete.name', {name: s.name}))}">${t('reports.delete')}</button></li>`).join('')}</ul>` : `<p class="field-hint">${t('reports.saved.none')}</p>`}</section>
      <section class="panel"><h2>${t('reports.ready')}</h2>${ready.length ? `<ul>${ready.map(r => `<li><button type="button" class="text-link" onclick="openReadyReport('${esc(r.id)}')">${esc(r.name)}</button><small>${esc(periodName(r.period))} · ${esc(r.time)}</small></li>`).join('')}</ul>` : `<p class="field-hint">${t('reports.ready.none')}</p>`}</section></div>` : ''}
    <section class="panel"><div id="reportForm">${reportForm()}</div><div id="reportResult" aria-live="polite"><p class="answer-wait"><i></i>${t('reports.counting')}</p></div></section>`;
}

function reportForm() {
  const s = report.spec, o = cache.figureOptions, pick = (key, label, options) => `<label for="rep-${key}">${label}<select class="input" id="rep-${key}" onchange="changeReport('${key}',this.value)">${options}</select></label>`;
  const periods = [...new Set([...REPORT_PERIODS, s.period])], lists = ['registered', 'pending', 'disposed', 'overdue'], today = TODAY_REPORTS.includes(s.kind) || s.kind === 'list' && TODAY_REPORTS.includes(s.cases), chosen = s.columns?.length ? s.columns : USUAL_COLUMNS;
  return `<div class="figure-form report-form">${s.kind === 'list' ? pick('cases', t('reports.cases'), lists.map(x => `<option value="${x}" ${x === (s.cases || 'registered') ? 'selected' : ''}>${t('measure.' + x)}</option>`).join('')) : ''}
      ${today ? '' : pick('period', t('dash.period'), periods.map(p => `<option value="${esc(p)}" ${p === s.period ? 'selected' : ''}>${esc(periodName(p))}</option>`).join(''))}
      ${pick('caseType', t('dash.type'), optionList(o.caseTypes, s.caseType, t('dash.type.all')))}${pick('unitId', t('dash.range'), optionList(o.units, s.unitId, t('dash.range.all')))}${pick('district', t('dash.district'), optionList(o.districts, s.district, t('dash.district.all')))}
      ${pick('stage', t('dash.stage'), `<option value="">${t('figures.stage.all')}</option>` + o.stages.map(x => `<option value="${x.code}" ${x.code === s.stage ? 'selected' : ''}>${t('stage.' + x.code)}</option>`).join(''))}${pick('officerId', t('figures.officer'), optionList(o.officers, s.officerId, t('figures.officer.all')))}</div>
    ${['pending', 'overdue', 'list'].includes(s.kind) ? `<details class="figure-change report-columns" ${report.columnsOpen ? 'open' : ''} ontoggle="report.columnsOpen=this.open"><summary>${t('reports.columns')}</summary><fieldset><legend class="field-hint">${t('reports.columns.sub')}</legend>${Object.keys(REPORT_COLUMNS).map(c => `<label><input type="checkbox" value="${c}" ${chosen.includes(c) ? 'checked' : ''} onchange="reportColumns()"> ${t('reports.column.' + c)}</label>`).join('')}</fieldset></details>` : ''}
    <div class="report-actions">${button(t('reports.excel'), "downloadReport('xlsx')")}${button(t('reports.pdf'), "downloadReport('pdf')")}${report.saved ? button(t('reports.saveChanges'), 'askReportName(true)') : ''}${button(t('reports.save'), 'askReportName(false)', 'btn primary')}</div>`;
}

/* ---------- Choosing ---------- */

function reportKind(kind) {
  const {period, caseType, unitId, district, stage, officerId} = report.spec;
  report = {spec: {kind, period, caseType, unitId, district, stage, officerId}, saved: null, title: ''};
  drawReports();
  runReport();
}

function changeReport(key, value) {
  report.spec = {...report.spec, [key]: value || null};
  $('#reportForm').innerHTML = reportForm();
  document.getElementById('rep-' + key)?.focus();
  runReport();
}

function reportColumns() {
  report.spec.columns = [...document.querySelectorAll('.report-columns input:checked')].map(x => x.value);
  runReport();
}

function openSavedReport(id) {
  const saved = cache.reports.saved.find(x => x.id === id);
  report = {spec: {...saved.spec}, saved: id, title: saved.name};
  drawReports();
  runReport();
}

/** From the page or from the bell. */
async function openReadyReport(id) {
  try {
    const ready = await api('/reports/ready/' + id);
    report = {spec: {...ready.spec}, saved: null, title: ready.name};
  } catch (e) { return toast(e.message); }
  setView('reports');
}

/* ---------- The report ---------- */

async function runReport() {
  const mine = report, spec = JSON.stringify(report.spec);
  try {
    const result = await postJson('/reports/run', report.spec);
    // The answer to an earlier choice is dropped.
    if (report !== mine || JSON.stringify(report.spec) !== spec || view !== 'reports') return;
    behind = [];
    $('#reportResult').innerHTML = reportResult(result);
  } catch (e) { if (report === mine && $('#reportResult')) $('#reportResult').innerHTML = `<p class="reg-note bad">${esc(e.message)}</p>`; }
}

const reportHead = h => h.result ? t('court.result.' + h.result) : h.days ? t('figures.averageDays') : lower(h.measure) === 'stage_days' ? t('dash.cases') : t('reports.measure.' + lower(h.measure));

function reportResult(r) {
  const now = TODAY_REPORTS.includes(r.spec.kind) || r.spec.kind === 'list' && TODAY_REPORTS.includes(r.spec.cases);
  const dates = now ? t('reports.today', {date: r.today}) : r.from ? t('period.quarter', {from: r.from, to: r.to}) + (['summary', 'officers', 'municipalities'].includes(r.spec.kind) ? '. ' + t('reports.dates', {date: r.today}) : '') : t('reports.allTime', {date: r.today});
  return `<h2 class="report-title">${esc(report.title || t('reports.kind.' + r.spec.kind))}</h2><p class="field-hint">${esc(dates)}${r.spec.kind === 'convictions' ? '<br>' + t('reports.convictions.note') : ''}</p>${r.sections.map(reportSection).join('')}${r.cases ? reportCases(r) : ''}`;
}

function reportSection(s) {
  const group = lower(s.group), cell = (h, row, value) => {
    if (h.days) return value == null ? '–' : value;
    if (h.result === 'rate') return value == null ? '–' : value + '%';
    if (!value) return '0';
    const text = numberButton(value, h.figure, group === 'none' ? null : row.key);
    if (group !== 'none') behind.at(-1).name = rowName(group, {key: row.key === 'none' ? null : row.key, name: row.name});
    return text;
  };
  if (group === 'none') return `<div class="report-totals">${s.heads.map((h, i) => `<div><span>${reportHead(h)}</span><strong>${cell(h, s.rows[0], s.rows[0].cells[i])}</strong></div>`).join('')}</div>`;
  return `<h3>${t('group.' + group)}</h3>${s.rows.length ? `<div class="table-wrap"><table class="report-table"><thead><tr><th>${t('group.name.' + group)}</th>${s.heads.map(h => `<th class="right">${reportHead(h)}</th>`).join('')}</tr></thead><tbody>
    ${s.rows.map(row => `<tr><td>${esc(rowName(group, {key: row.key === 'none' ? null : row.key, name: row.name}))}</td>${s.heads.map((h, i) => `<td class="right">${cell(h, row, row.cells[i])}</td>`).join('')}</tr>`).join('')}</tbody></table></div>` : `<p class="field-hint">${t('cases.none')}</p>`}`;
}

function reportCases(r) {
  const columns = r.spec.columns, value = (c, row) => {
    const v = row[REPORT_COLUMNS[c]];
    return v == null ? '–' : ['registered', 'stage_since', 'due', 'days_late', 'closed'].includes(c) ? esc(v) : c === 'court_result' ? t('court.result.' + lower(v)) : c === 'priority' ? t('priority.' + lower(v)) : esc(named(v)) + (c === 'officer' && row.officerInactive ? ` <span class="pill red officer-gone">${t('officer.gone.short')}</span>` : '');
  };
  return `<h3>${t('reports.list', {n: r.count})}</h3>${r.count > r.cases.length ? `<p class="field-hint">${t('reports.list.first', {n: r.cases.length})}</p>` : ''}
    ${r.cases.length ? `<div class="table-wrap"><table class="report-table"><thead><tr><th>${t('cases.id')}</th>${columns.map(c => `<th class="${c === 'days_late' ? 'right' : ''}">${t('reports.column.' + c)}</th>`).join('')}</tr></thead><tbody>
    ${r.cases.map(row => `<tr><td><button type="button" class="text-link case-id" onclick="showCase('${esc(row.caseId)}')">${esc(row.id)}</button></td>${columns.map(c => `<td class="${c === 'days_late' ? 'right' : ''}">${value(c, row)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>` : `<p class="field-hint">${t('cases.none')}</p>`}`;
}

async function downloadReport(format) {
  toast(t('reports.making'));
  try {
    const r = await fetch(API + '/reports/file/' + format, {method: 'POST', headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf()}, body: JSON.stringify({spec: report.spec, name: report.title})});
    if (!r.ok) {
      const code = (await r.json().catch(() => ({}))).code;
      throw Error(code && LABELS.en['message.' + code] ? t('message.' + code) : t('app.requestFailed'));
    }
    const link = Object.assign(document.createElement('a'), {href: URL.createObjectURL(await r.blob()), download: (r.headers.get('Content-Disposition') || '').match(/filename="([^"]+)"/)?.[1] || 'acms-report.' + format});
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 1000);
    toast(t('reports.made'));
  } catch (e) { toast(e.message); }
}

/* ---------- Saving ---------- */

function askReportName(change) {
  const saved = change ? cache.reports.saved.find(x => x.id === report.saved) : null, every = saved?.every || 'manual';
  dialog(t(change ? 'reports.saveChanges' : 'reports.save'), `<form id="reportSave" onsubmit="event.preventDefault();saveReport(this,${!!change})"><div class="field"><label for="reportName">${t('reports.name')}</label><input class="input" id="reportName" name="title" maxlength="100" value="${esc(saved?.name || report.title || '')}"></div>
    <div class="field"><label for="reportEvery">${t('reports.schedule')}</label><select class="input" id="reportEvery" name="every">${['manual', 'weekly', 'monthly', 'quarterly'].map(x => `<option value="${x}" ${x === every ? 'selected' : ''}>${t('reports.every.' + x)}</option>`).join('')}</select><p class="field-hint">${t('reports.schedule.sub')}</p></div><p class="field-error" role="alert" hidden></p></form>`,
    button(t('action.cancel'), 'closeDialog()') + `<button class="btn primary" form="reportSave">${t('reports.keep')}</button>`);
  $('#reportName').focus();
}

async function saveReport(form, change) {
  const problem = form.querySelector('.field-error'), name = form.elements.title.value;
  problem.hidden = true;
  try {
    const {id} = await postJson('/reports/saved' + (change ? '/' + report.saved : ''), {name, every: form.elements.every.value, spec: report.spec}, change ? 'PUT' : 'POST');
    Object.assign(report, {saved: id, title: name.trim()});
    closeDialog();
    cache.reports = await api('/reports');
    drawReports();
    await runReport();
    toast(t('reports.isSaved'));
  } catch (e) {
    problem.textContent = Object.values(e.errors || {}).map(x => t('error.' + x))[0] || e.message;
    problem.hidden = false;
  }
}

function deleteReport(id) {
  dialog(t('reports.delete'), `<p>${esc(t('reports.delete.ask', {name: cache.reports.saved.find(x => x.id === id).name}))}</p>`, button(t('action.cancel'), 'closeDialog()') + button(t('reports.delete'), `deleteReportNow('${id}')`, 'btn primary'));
}

async function deleteReportNow(id) {
  try {
    await api('/reports/saved/' + id, {method: 'DELETE'});
    closeDialog();
    if (report.saved === id) report.saved = null;
    cache.reports = await api('/reports');
    drawReports();
    await runReport();
    toast(t('reports.deleted'));
  } catch (e) { toast(e.message); }
}
