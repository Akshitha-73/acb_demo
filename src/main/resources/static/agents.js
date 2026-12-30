/* AI agents: jobs that look for cases. An administrator sets them up and never sees a result; everybody else runs them and sees their own results.
   Uses $, esc, api, head, button, toast, setPage, pill, caseTable, can and icon from app.js, postJson from workflow.js, optionList and periodName from stats.js,
   casePage from registration.js, and t and named from labels.js. */
const AGENT_CHECKS = ['overdue', 'no_evidence', 'quiet', 'open_tasks', 'missing_document'], AGENT_MEASURES = ['pending', 'registered', 'disposed', 'stage_days', 'escalated', 'reassigned', 'judged'];
const AGENT_PERIODS = ['all', 'this_month', 'last_month', 'last_3_months', 'last_6_months', 'last_12_months', 'this_year', 'last_year'];
const agentHasDays = check => AGENT_CHECKS.includes(check) || check === 'pending';

/** A button inside a form that does not send it. */
const plainButton = (label, fn) => button(label, fn).replace('<button', '<button type="button"');

/* ---------- Names ---------- */

const agentHour = hour => String(hour).padStart(2, '0') + ':00';
const agentTiming = x => x.every === 'manual' ? t('agent.every.manual') : t('agent.at.' + x.every, {day: x.every === 'weekly' ? t('weekday.' + x.day) : x.day || '', time: agentHour(x.hour)});
const agentDocument = code => code === 'any' ? t('agent.document.any') : t('search.type.' + code);

/** What an agent looks for, such as "No evidence, Investigation, at least 30 days". */
function agentJob(job, names) {
  const parts = [t('agent.check.' + job.check)];
  if (job.documentType) parts.push(agentDocument(job.documentType));
  if (job.caseType) parts.push(named(names.caseType));
  if (job.stage) parts.push(t('stage.' + job.stage));
  for (const key of ['unitId', 'district', 'officerId']) if (job[key]) parts.push(named(names[key]));
  if (job.days) parts.push(t('agent.atLeast', {n: job.days}));
  if (job.period && job.period !== 'all') parts.push(periodName(job.period));
  return parts.join(', ');
}

/** The sentence with the numbers of the server. It is shown if there is no checked text of the AI, and always in Telugu. */
function agentNote(r) {
  const parts = [t('agent.note', {what: t('agent.check.' + r.job.check), n: r.count})];
  if (r.most) parts.push(t('agent.note.most', {n: r.most}));
  if (r.place) parts.push(t('agent.note.place', {place: named(r.place), n: r.placeCount}));
  if (r.average != null) parts.push(t('agent.note.average', {n: r.average}));
  return parts.join(' ');
}

/* ---------- The page ---------- */

const agents = () => can('configuration:read') ? agentSetup() : agentList();

function agentCard(a, own) {
  const id = esc(a.id);
  return `<section class="panel agent-one"><h3>${esc(named(a.name))}</h3>${agentJob(a.job, a.names) === named(a.name) ? '' : `<p>${esc(agentJob(a.job, a.names))}</p>`}<p class="agent-when">${icon('calendar')} ${esc(agentTiming(a.timing))}</p>
      ${a.timing.every === 'manual' ? '' : `<label class="agent-switch"><input type="checkbox" role="switch" ${a.on ? 'checked' : ''} onchange="switchAgent(this,'${id}')"><span>${t(a.on ? 'agent.on' : 'agent.off')}</span></label>${a.next ? `<small>${t('agent.next', {time: esc(a.next)})}</small>` : ''}`}
      <div class="agent-go"><button class="btn primary" onclick="runAgent(this,'${id}')">${t('agent.run')}</button>${own ? plainButton(t('action.edit'), `editAgent('${id}')`) + plainButton(t('agent.delete'), `deleteAgent('${id}')`) : ''}</div></section>`;
}

async function agentList() {
  const own = can('own-agent');
  const [list, runs, mine] = await Promise.all([api('/agents'), api('/agents/runs'), own ? api('/agents/mine') : null]);
  if (view !== 'agents') return;
  if (own) cache.agentSetup = mine;
  $('#content').innerHTML = head(titleMap.agents, t('agent.sub')) + (own ? myAgents(mine) : '') +
    `<section class="agent-group"><div class="agent-group-head"><div><h2>${t('agent.shared')}</h2><p>${t('agent.shared.sub')}</p></div></div>${list.length ? `<div class="agent-cards">${list.map(a => agentCard(a, false)).join('')}</div>` : `<div class="panel"><p class="agent-empty">${t('agent.none')}</p></div>`}</section>
    <div class="panel table-panel agent-table"><div class="panel-head"><div><h2>${t('agent.history')}</h2><p>${t('agent.history.sub')}</p></div></div>${runs.length ? `<div class="table-wrap"><table><thead><tr><th>${t('agent.time')}</th><th>${t('agent.agent')}</th><th>${t('agent.how')}</th><th>${t('agent.result')}</th><th></th></tr></thead><tbody>
      ${runs.map(r => `<tr><td>${esc(r.time)}</td><td>${esc(named(r.name))}</td><td>${t(r.scheduled ? 'agent.how.schedule' : 'agent.how.hand')}</td><td>${r.status !== 'done' ? t('agent.status.' + r.status) : r.count ? t(r.count === 1 ? 'figures.total.one' : 'figures.total', {n: r.count}) : t('agent.nothing')}</td><td><button class="text-link" onclick="openAgentRun('${esc(r.id)}')">${t('action.open')}</button></td></tr>`).join('')}</tbody></table></div>` : `<p class="agent-empty">${t('agent.history.none')}</p>`}</div>`;
  if (own) drawAgentDraft();
}

/* ---------- An officer's own agents ---------- */

/** Whether the box for the description is open. */
let agentCreating = false;

function myAgents(mine) {
  const full = mine.agents.length >= mine.limit, empty = !mine.agents.length;
  return `<section class="agent-group"><div class="agent-group-head"><div><h2>${t('agent.mine')}</h2><p>${t('agent.mine.sub')} ${t('agent.mine.count', {n: mine.agents.length, most: mine.limit})}</p></div>
      ${agentCreating ? '' : `<button class="btn primary" id="agentCreate" onclick="createAgent()" ${full ? 'disabled' : ''}>${t('agent.create')}</button>`}</div>
      ${full ? `<p class="field-hint">${t('agent.mine.full')}</p>` : ''}
      ${agentCreating ? agentDescribe() : ''}<div id="agentDraft"></div>
      ${empty && !agentCreating ? `<div class="panel agent-start"><h3>${t('agent.start')}</h3><p>${t('agent.start.sub')}</p><p>${t('agent.start.try')}</p>${agentExamples('startAgent(this.textContent)')}</div>` : ''}
      ${empty ? '' : `<div class="agent-cards">${mine.agents.map(a => agentCard(a, true)).join('')}</div>`}</section>`;
}

async function createAgent() {
  agentCreating = true;
  agentDraft = null;
  await agentList();
  $('#agentText')?.focus();
}

async function startAgent(text) {
  await createAgent();
  if (!$('#agentText')) return;
  $('#agentText').value = text;
  describeAgent();
}

async function deleteAgent(id) {
  const a = cache.agentSetup.agents.find(x => x.id === id);
  if (!confirm(t('agent.delete.ask', {name: named(a.name)}))) return;
  try {
    await api('/agents/mine/' + id, {method: 'DELETE'});
    if (agentDraft?.id === id) agentDraft = null;
    toast(t('agent.deleted'));
    if (view === 'agents') agentList();
  } catch (e) { toast(e.message); }
}

async function switchAgent(box, id) {
  try {
    await postJson(`/agents/${id}/on`, {on: box.checked}, 'PUT');
    toast(t(box.checked ? 'agent.switchedOn' : 'agent.switchedOff'));
    if (view === 'agents') agentList();
  } catch (e) { box.checked = !box.checked; toast(e.message); }
}

async function runAgent(at, id) {
  at.disabled = true;
  at.textContent = t('agent.running');
  try {
    const run = await postJson(`/agents/${id}/run`, {});
    if (view !== 'agents') return;
    showAgentRun(run);
    if (run.count && !run.note && language === 'en') {
      const noted = await postJson(`/agents/runs/${run.id}/note`, {});
      if (view === 'agentRun' && shownRun === run.id) showAgentRun(noted);
    }
  } catch (e) {
    toast(e.message);
    at.disabled = false;
    at.textContent = t('agent.run');
  }
}

async function openAgentRun(id) {
  try { showAgentRun(await postJson(`/agents/runs/${id}`, undefined, 'GET')); } catch (e) { toast(e.message); }
}

let shownRun = null;

function showAgentRun(r) {
  shownRun = r.id;
  casePage = {returnTo: {view: 'agents'}};
  if (view !== 'agentRun') setPage('agentRun', 'agents');
  $('#crumbName').textContent = titleMap.agents;
  const days = agentHasDays(r.job.check);
  $('#content').innerHTML = head(esc(named(r.name)), `${esc(agentJob(r.job, r.names))} · ${esc(r.time)}`, button(t('agent.back'), "setView('agents')")) +
    (r.status !== 'done' ? `<div class="panel"><p class="agent-empty">${t('agent.status.' + r.status)}</p></div>`
      : !r.count ? `<div class="panel agent-nothing" role="status">${icon('search')}<h2>${t('agent.nothing')}</h2><p>${t('agent.nothing.sub')}</p></div>`
        : `<div class="panel agent-note" role="status"><p>${esc(r.note && language === 'en' ? r.note : agentNote(r))}</p><small>${t(r.note && language === 'en' ? 'agent.note.ai' : 'agent.note.fixed')}</small></div>
          <div class="panel table-panel">${agentCases(r, days)}</div>${r.count > r.rows.length ? `<p class="field-hint">${t('figures.list.first', {n: r.rows.length})}</p>` : ''}`);
}

function agentCases(r, days) {
  return `<div class="table-wrap"><table><thead><tr><th>${t('cases.id')}</th>${days ? `<th>${t('agent.days.' + r.job.check)}</th>` : ''}<th>${t('cases.category')}</th><th>${t('field.unit')}</th><th>${t('field.officerId')}</th><th>${t('case.stage')}</th><th></th></tr></thead><tbody>${r.rows.map(c => `<tr>
    <td><span class="case-id">${esc(c.id)}</span></td>${days ? `<td>${c.days ?? '–'}</td>` : ''}<td>${esc(named(c.category))}</td><td>${esc(named(c.unit))}</td><td>${esc(named(c.officer))}${c.officerInactive ? `<span class="pill red officer-gone">${t('officer.gone.short')}</span>` : ''}</td><td>${pill(c.stage)}</td>
    <td><button class="text-link" onclick="showCase('${esc(c.caseId)}')">${t('action.open')}</button></td></tr>`).join('')}</tbody></table></div>`;
}

/* ---------- Making an agent: for the administrator, and for an officer's own ---------- */

/** The form on the page: typed, outcome, words, unsure, ai, id, name, job and timing. Null if there is none. */
let agentDraft = null;
const agentsPath = () => can('configuration:read') ? '/agents' : '/agents/mine';
const agentSamples = () => ['agent.sample.1', 'agent.sample.2', 'agent.sample.3'].map(k => t(k));

const agentExamples = click => `<div class="ask-samples agent-samples">${agentSamples().map(x => `<button type="button" onclick="${click}">${esc(x)}</button>`).join('')}</div>`;

const agentDescribe = () => `<section class="panel agent-describe"><h2>${t('agent.describe')}</h2><p>${t('agent.describe.sub')}</p>
      <form onsubmit="event.preventDefault();describeAgent()"><textarea class="input" id="agentText" maxlength="500" rows="2" aria-label="${t('agent.describe')}" placeholder="${t('agent.sample.1')}">${esc(agentDraft?.typed)}</textarea>
      <div class="agent-go"><button class="btn primary" id="agentRead">${icon('spark')} ${t('agent.read')}</button>${plainButton(t('agent.byHand'), 'agentByHand()')}${agentCreating ? plainButton(t('action.cancel'), 'closeAgentDraft()') : ''}</div></form>
      ${agentExamples("$('#agentText').value=this.textContent;describeAgent()")}</section>`;

async function agentSetup() {
  const s = cache.agentSetup = await api('/agents/setup');
  if (view !== 'agents') return;
  $('#content').innerHTML = head(titleMap.agents, t('agent.setup.sub')) + agentDescribe() + `
    <div id="agentDraft"></div>
    <div class="panel table-panel agent-table"><div class="panel-head"><div><h2>${t('agent.shared')}</h2><p>${t('agent.all.sub')}</p></div></div><div class="table-wrap"><table><thead><tr><th>${t('agent.agent')}</th><th>${t('agent.state')}</th><th>${t('agent.timing')}</th><th>${t('agent.people')}</th><th>${t('agent.lastRuns')}</th><th></th></tr></thead><tbody>
      ${s.agents.map(a => `<tr><td><b>${esc(named(a.name))}</b>${agentJob(a.job, a.names) === named(a.name) ? '' : `<small class="login-name">${esc(agentJob(a.job, a.names))}</small>`}</td>
        <td><label class="agent-switch"><input type="checkbox" role="switch" ${a.active ? 'checked' : ''} onchange="activateAgent(this,'${esc(a.id)}')"><span>${t(a.active ? 'agent.active' : 'agent.inactive')}</span></label></td>
        <td>${esc(agentTiming(a.timing))}</td><td>${a.people}</td>
        <td>${a.runs.length ? `<ul class="agent-runs">${a.runs.map(r => `<li>${esc(r.time)}, ${esc(r.person)}: <b class="${r.status}">${t('agent.worked.' + r.status)}</b></li>`).join('')}</ul>` : t('agent.runs.none')}</td>
        <td><button class="text-link" onclick="editAgent('${esc(a.id)}')">${t('action.edit')}</button></td></tr>`).join('')}</tbody></table></div></div>
    <div class="panel table-panel agent-table"><div class="panel-head"><div><h2>${t('agent.own')}</h2><p>${t('agent.own.sub')}</p></div></div>
      <form class="limit-row agent-limit" onsubmit="event.preventDefault();saveAgentLimit(this)"><label>${t('agent.own.limit')} <input class="input" name="limit" inputmode="numeric" maxlength="3" value="${esc(s.limit)}"></label><button class="btn">${t('limits.save')}</button><p class="field-error" role="alert" hidden></p></form>
      ${s.own.length ? `<div class="table-wrap"><table><thead><tr><th>${t('agent.own.person')}</th><th>${t('agent.own.count')}</th></tr></thead><tbody>${s.own.map(o => `<tr><td>${esc(o.person)}</td><td>${o.count}</td></tr>`).join('')}</tbody></table></div>` : `<p class="agent-empty">${t('agent.own.none')}</p>`}</div>`;
  drawAgentDraft();
}

async function saveAgentLimit(form) {
  const problem = form.querySelector('.field-error');
  problem.hidden = true;
  try {
    await postJson('/agents/limit', {limit: form.elements.limit.value}, 'PUT');
    toast(t('agent.own.saved'));
  } catch (e) {
    problem.textContent = e.errors?.limit ? t('error.' + e.errors.limit) : e.message;
    problem.hidden = false;
  }
}

async function describeAgent() {
  const typed = $('#agentText').value.trim(), at = $('#agentRead');
  if (!typed) { toast(t('message.agent_description')); return $('#agentText').focus(); }
  at.disabled = true;
  $('#agentDraft').innerHTML = `<div class="panel"><p class="answer-wait"><i></i>${t('agent.reading')}</p></div>`;
  try {
    const r = await postJson(agentsPath() + '/describe', {description: typed});
    if (view !== 'agents') return;
    agentDraft = {typed, ...r, job: r.job || {}, timing: r.timing || {every: 'manual'}};
    agentDraft.name = r.job?.check ? agentName(agentDraft.job) : '';
  } catch (e) {
    agentDraft = null;
    toast(e.message);
  }
  if ($('#agentRead')) $('#agentRead').disabled = false;
  drawAgentDraft();
  $('#agentDraft')?.scrollIntoView({behavior: 'smooth', block: 'start'});
}

/** A first name from what was read. It can be changed. */
function agentName(job) {
  const o = cache.agentSetup.options, name = (list, code) => o[list].find(x => x.code === code)?.name;
  return agentJob({...job, days: null, period: null}, {caseType: name('caseTypes', job.caseType), unitId: name('units', job.unitId), district: name('districts', job.district), officerId: name('officers', job.officerId)}).slice(0, 100);
}

function agentByHand() {
  agentDraft = {typed: $('#agentText').value.trim(), outcome: 'hand', unsure: [], job: {}, timing: {every: 'manual'}, name: ''};
  drawAgentDraft();
  $('#ag-name').focus();
}

function editAgent(id) {
  if (agentCreating) {
    agentCreating = false;
    agentDraft = null;
    return agentList().then(() => editAgent(id));
  }
  const a = cache.agentSetup.agents.find(x => x.id === id);
  agentDraft = {id, typed: a.description || '', outcome: 'edit', unsure: [], job: {...a.job}, timing: {...a.timing}, name: a.name};
  drawAgentDraft();
  $('#agentDraft').scrollIntoView({behavior: 'smooth', block: 'start'});
}

function closeAgentDraft() {
  agentDraft = null;
  if (agentCreating) {
    agentCreating = false;
    return agentList();
  }
  drawAgentDraft();
}

const agentUnsure = (u, options = cache.agentSetup.options) => {
  const words = u.field === 'stage' && u.words ? t('stage.' + u.words) : u.field === 'caseType' && u.words ? named(options.caseTypes.find(x => x.code === u.words)?.name) : u.reason === 'ai_differs' ? t('agent.check.' + u.words) : u.words || '';
  return t('agent.unsure.' + u.reason, {words});
};

function drawAgentDraft() {
  const box = $('#agentDraft'), d = agentDraft;
  if (!box) return;
  if (!d) return box.innerHTML = '';
  if (d.outcome === 'action' || d.outcome === 'not_stored') return box.innerHTML = `<section class="panel agent-refused" role="alert"><h2>${t('agent.refused')}</h2><blockquote>${esc(d.typed)}</blockquote><p>${esc(t('agent.refused.' + d.outcome, {words: d.words}))}</p></section>`;
  const o = cache.agentSetup.options, job = d.job, timing = d.timing, unsure = d.unsure;
  const field = (key, label, control, hint = '') => {
    const doubts = unsure.filter(u => u.field === key);
    return `<div class="field ${doubts.length ? 'agent-unsure' : ''}" id="agw-${key}"><label for="ag-${key}">${label}</label>${control}${doubts.map(u => `<p class="agent-doubt">${esc(agentUnsure(u))}</p>`).join('')}${hint ? `<p class="field-hint">${hint}</p>` : ''}<p class="field-error" id="age-${key}" hidden></p></div>`;
  };
  const select = (key, options, part = 'job') => `<select class="input" id="ag-${key}" onchange="changeAgent('${part}','${key}',this.value)">${options}</select>`;
  const codes = (list, value, name) => list.map(x => `<option value="${x}" ${String(x) === String(value ?? '') ? 'selected' : ''}>${esc(name(x))}</option>`).join('');
  const checks = `<option value="">${t('hint.choose')}</option>${codes(AGENT_CHECKS, job.check, x => t('agent.check.' + x))}<optgroup label="${t('agent.measures')}">${codes(AGENT_MEASURES, job.check, x => t('agent.check.' + x))}</optgroup>`;
  const general = unsure.filter(u => u.field === 'description'), count = unsure.length;
  box.innerHTML = `<section class="panel agent-make"><div class="agent-typed"><h2>${t('agent.typed')}</h2>${d.typed ? `<blockquote>${esc(d.typed)}</blockquote>` : `<p class="field-hint">${t('agent.typed.none')}</p>`}
      ${d.outcome === 'hand' || d.outcome === 'edit' ? '' : `<p class="agent-state ${count || !d.ai ? 'look' : 'fine'}">${d.outcome === 'unclear' ? t('agent.unclear') : count ? t('agent.look', {n: count}) : d.ai ? t('agent.clear') : ''}${d.ai ? '' : ' ' + t('agent.aiOff')}</p>`}
      ${general.map(u => `<p class="agent-doubt">${esc(agentUnsure(u))}</p>`).join('')}</div>
    <form class="agent-form" novalidate onsubmit="event.preventDefault();saveAgent()"><h2>${t(d.id ? 'agent.form.edit' : 'agent.form')}</h2>
      ${field('name', t('agent.name'), `<input class="input" id="ag-name" maxlength="100" value="${esc(d.name)}" oninput="agentDraft.name=this.value">`)}
      ${field('check', t('agent.what'), select('check', checks))}
      ${job.check === 'missing_document' ? field('documentType', t('agent.document'), select('documentType', `<option value="">${t('hint.choose')}</option>` + codes(o.documentTypes, job.documentType, agentDocument)), t('agent.document.hint')) : ''}
      ${field('stage', t('dash.stage'), select('stage', `<option value="">${t('figures.stage.all')}</option>` + o.stages.map(s => `<option value="${esc(s.code)}" ${s.code === job.stage ? 'selected' : ''}>${t('stage.' + s.code)}</option>`).join('')))}
      ${!job.check || agentHasDays(job.check) ? field('days', job.check ? t('agent.days.' + job.check) : t('agent.daysOnly'), `<input class="input" id="ag-days" type="number" min="1" max="3650" value="${esc(job.days)}" placeholder="${job.check === 'quiet' ? o.quietDays + 1 : ''}" oninput="agentDraft.job.days=this.value">`, t(job.check === 'quiet' ? 'agent.days.usual' : 'agent.days.hint', {n: o.quietDays + 1}))
        : field('period', t('dash.period'), select('period', codes([...new Set([...AGENT_PERIODS, job.period || 'all'])], job.period || 'all', periodName)))}
      ${field('caseType', t('dash.type'), select('caseType', optionList(o.caseTypes, job.caseType, t('dash.type.all'))))}
      ${field('unitId', t('dash.range'), select('unitId', optionList(o.units, job.unitId, t('dash.range.all'))))}
      ${field('district', t('dash.district'), select('district', optionList(o.districts, job.district, t('dash.district.all'))))}
      ${field('officerId', t('figures.officer'), select('officerId', optionList(o.officers, job.officerId, t('figures.officer.all'))))}
      ${field('every', t('agent.timing'), select('every', codes(['manual', 'daily', 'weekly', 'monthly'], timing.every, x => t('agent.every.' + x)), 'timing'))}
      ${timing.every === 'weekly' ? field('day', t('agent.weekday'), select('day', codes([1, 2, 3, 4, 5, 6, 7], timing.day, x => t('weekday.' + x)), 'timing')) : timing.every === 'monthly' ? field('day', t('agent.monthDay'), select('day', codes(Array.from({length: 28}, (_, i) => i + 1), timing.day, String), 'timing')) : ''}
      ${timing.every === 'manual' ? '' : field('hour', t('agent.hour'), select('hour', codes(Array.from({length: 24}, (_, i) => i), timing.hour, agentHour), 'timing'))}
      <p class="field-hint agent-wide">${t(can('configuration:read') ? 'agent.result.hint' : 'agent.result.own')}</p>
      <div class="field agent-wide"><label class="agent-confirm"><input type="checkbox" id="ag-confirmed"> <span>${t('agent.confirm')}</span></label><p class="field-error" id="age-confirmed" hidden></p></div>
      <div class="agent-go agent-wide"><button class="btn primary" id="agentSave">${t(d.id ? 'agent.save.edit' : 'agent.save')}</button>${plainButton(t('action.cancel'), 'closeAgentDraft()')}</div></form></section>`;
}

/** Only the check and the schedule change which fields there are. */
function changeAgent(part, key, value) {
  agentDraft[part][key] = value || undefined;
  if (key === 'every') Object.assign(agentDraft.timing, {day: value === 'weekly' || value === 'monthly' ? 1 : undefined, hour: value === 'manual' ? undefined : agentDraft.timing.hour ?? 8});
  if (key !== 'check' && key !== 'every') return;
  drawAgentDraft();
  $('#ag-' + key).focus();
}

async function saveAgent() {
  const d = agentDraft, at = $('#agentSave');
  for (const p of document.querySelectorAll('.agent-make .field-error')) p.hidden = true;
  at.disabled = true;
  try {
    await postJson(agentsPath() + (d.id ? '/' + d.id : ''), {name: d.name, description: d.typed, job: d.job, timing: d.timing, confirmed: $('#ag-confirmed').checked}, d.id ? 'PUT' : 'POST');
    agentDraft = null;
    agentCreating = false;
    toast(t('agent.saved'));
    if (view === 'agents') agents();
  } catch (e) {
    at.disabled = false;
    if (!e.errors) return toast(e.message);
    for (const [key, code] of Object.entries(e.errors)) {
      const p = $('#age-' + key);
      if (p) { p.textContent = t('error.' + code); p.hidden = false; }
    }
    document.getElementById('ag-' + Object.keys(e.errors)[0])?.focus();
  }
}

async function activateAgent(box, id) {
  try {
    await postJson(`/agents/${id}/active`, {active: box.checked}, 'PUT');
    toast(t(box.checked ? 'agent.activated' : 'agent.deactivated'));
    agentSetup();
  } catch (e) { box.checked = !box.checked; toast(e.message); }
}
