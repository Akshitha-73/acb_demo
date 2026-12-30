/* AI workflow rules: When, If and Then. An administrator sets them up and never sees a case. The DG sees the cases and decides.
   Uses $, esc, api, head, button, toast, dialog, closeDialog, setPage, can and icon from app.js, postJson from workflow.js, optionList from stats.js,
   plainButton and agentUnsure from agents.js, casePage from registration.js, and t and named from labels.js. */
const RULE_WHENS = ['case_registered', 'stage_changed', 'overdue', 'evidence_added', 'document_approved', 'closure_requested'], RULE_DOS = ['notify_officer', 'notify_supervisor', 'add_task', 'run_agent'];

/* ---------- A rule in words ---------- */

const ruleWhen = r => t('rule.when.' + r.when) + (r.when === 'overdue' ? ', ' + t('rule.daysLate', {n: r.days}) : '');

function ruleIf(r, names) {
  const parts = [];
  if (r.caseType) parts.push(named(names.caseType));
  if (r.stage) parts.push(t('stage.' + r.stage));
  for (const key of ['unitId', 'district', 'officerId']) if (r[key]) parts.push(named(names[key]));
  return parts.join(', ') || t('rule.if.all');
}

const ruleThen = (a, names) => a.do === 'add_task' ? t('rule.then.task', {title: a.title, n: a.dueDays}) : a.do === 'run_agent' ? t('rule.then.agent.' + a.who, {agent: named(names[a.agentId])}) : t('rule.do.' + a.do);

const ruleWords = x => `<dl class="rule-words"><dt>${t('rule.when')}</dt><dd>${esc(ruleWhen(x.rule))}</dd><dt>${t('rule.if')}</dt><dd>${esc(ruleIf(x.rule, x.names))}</dd><dt>${t('rule.then')}</dt><dd>${x.rule.then.map(a => `<span>${esc(ruleThen(a, x.names))}</span>`).join('')}</dd></dl>`;
const ruleState = x => x.paused ? 'paused' : x.status !== 'approved' ? x.status : x.on ? 'on' : 'off';
const rulePill = x => `<span class="pill ${{on: 'blue', waiting: 'warn', returned: 'red', paused: 'red'}[ruleState(x)] || ''}">${t('rule.state.' + ruleState(x))}</span>`;
const lastDecision = x => x.decisions[0] ? `<p class="field-hint">${esc(t(x.decisions[0].approved ? 'rule.approvedBy' : 'rule.returnedBy', {name: x.decisions[0].by, time: x.decisions[0].time}))}${x.decisions[0].reason ? `<br><q>${esc(x.decisions[0].reason)}</q>` : ''}</p>` : '';

const rules = () => can('director') ? ruleReview() : ruleSetup();

/* ---------- Administrator ---------- */

/** The form on the page: typed, outcome, words, unsure, ai, id, name and rule. Null if there is none. */
let ruleDraft = null;

async function ruleSetup() {
  const s = cache.ruleSetup = await api('/rules/setup');
  if (view !== 'rules') return;
  $('#content').innerHTML = head(titleMap.rules, t('rule.setup.sub')) + `<section class="panel agent-describe"><h2>${t('rule.describe')}</h2><p>${t('rule.describe.sub')}</p>
      <form onsubmit="event.preventDefault();describeRule()"><textarea class="input" id="ruleText" maxlength="500" rows="2" aria-label="${t('rule.describe')}" placeholder="${t('rule.sample.1')}">${esc(ruleDraft?.typed)}</textarea>
      <div class="agent-go"><button class="btn primary" id="ruleRead">${icon('spark')} ${t('agent.read')}</button>${plainButton(t('agent.byHand'), 'ruleByHand()')}</div></form>
      <div class="ask-samples agent-samples">${['rule.sample.1', 'rule.sample.2', 'rule.sample.3'].map(k => `<button type="button" onclick="$('#ruleText').value=this.textContent;describeRule()">${esc(t(k))}</button>`).join('')}</div></section>
    <div id="ruleDraft"></div><h2 class="rule-title">${t('rule.all')}</h2>` + (s.rules.length ? `<div class="rule-list">${s.rules.map(x => `<section class="panel rule-one"><div class="rule-head"><h3>${esc(x.name)}</h3>${rulePill(x)}</div>${ruleWords(x)}${lastDecision(x)}
      <div class="rule-foot">${x.status === 'approved' && !x.paused ? ruleSwitch(x, 'on') : `<small>${t('rule.why.' + ruleState(x))}</small>`}${button(t('action.edit'), `editRule('${esc(x.id)}')`, 'btn small')}</div>
      <details><summary>${t('rule.history')}</summary>${x.runs.length ? `<ul class="agent-runs">${x.runs.map(r => `<li>${esc(r.time)}: <b class="${r.status}">${t('rule.run.' + r.status)}</b></li>`).join('')}</ul>` : `<p class="field-hint">${t('agent.runs.none')}</p>`}</details></section>`).join('')}</div>` : `<div class="panel"><p class="agent-empty">${t('rule.none')}</p></div>`);
  drawRuleDraft();
}

const ruleSwitch = (x, path) => `<label class="agent-switch"><input type="checkbox" role="switch" ${x.on ? 'checked' : ''} onchange="switchRule(this,'${esc(x.id)}','${path}')"><span>${t(x.on ? 'agent.active' : 'agent.inactive')}</span></label>`;

async function switchRule(box, id, path) {
  try {
    await postJson(`/rules/${id}/${path}`, {on: box.checked}, 'PUT');
    toast(t(box.checked ? 'rule.switchedOn' : 'rule.switchedOff'));
    if (view === 'rules') rules();
  } catch (e) { box.checked = !box.checked; toast(e.message); }
}

async function describeRule() {
  const typed = $('#ruleText').value.trim(), at = $('#ruleRead');
  if (!typed) { toast(t('message.rule_description')); return $('#ruleText').focus(); }
  at.disabled = true;
  $('#ruleDraft').innerHTML = `<div class="panel"><p class="answer-wait"><i></i>${t('agent.reading')}</p></div>`;
  try {
    const r = await postJson('/rules/describe', {description: typed});
    if (view !== 'rules') return;
    ruleDraft = {typed, ...r, rule: {then: [], ...r.rule}, name: r.rule?.when ? t('rule.when.' + r.rule.when) : ''};
    if (ruleDraft.rule.then[0]) ruleDraft.name = (ruleDraft.name + ': ' + t('rule.do.' + ruleDraft.rule.then[0].do)).slice(0, 100);
  } catch (e) {
    ruleDraft = null;
    toast(e.message);
  }
  if ($('#ruleRead')) $('#ruleRead').disabled = false;
  drawRuleDraft();
  $('#ruleDraft')?.scrollIntoView({behavior: 'smooth', block: 'start'});
}

function ruleByHand() {
  ruleDraft = {typed: $('#ruleText').value.trim(), outcome: 'hand', unsure: [], rule: {then: [{do: ''}]}, name: ''};
  drawRuleDraft();
  $('#ru-name').focus();
}

function editRule(id) {
  const x = cache.ruleSetup.rules.find(r => r.id === id);
  ruleDraft = {id, typed: x.description || '', outcome: 'edit', unsure: [], rule: structuredClone(x.rule), name: x.name};
  drawRuleDraft();
  $('#ruleDraft').scrollIntoView({behavior: 'smooth', block: 'start'});
}

function closeRuleDraft() {
  ruleDraft = null;
  drawRuleDraft();
}

function drawRuleDraft() {
  const box = $('#ruleDraft'), d = ruleDraft;
  if (!box) return;
  if (!d) return box.innerHTML = '';
  if (d.outcome === 'action') return box.innerHTML = `<section class="panel agent-refused" role="alert"><h2>${t('rule.refused')}</h2><blockquote>${esc(d.typed)}</blockquote><p>${esc(t('rule.refused.action', {words: d.words}))}</p></section>`;
  const o = cache.ruleSetup.options, r = d.rule, unsure = d.unsure;
  const doubt = u => u.reason === 'ai_differs' ? t('agent.unsure.ai_differs', {words: t('rule.when.' + u.words)}) : ['whom', 'three_only', 'no_days'].includes(u.reason) ? t('rule.unsure.' + u.reason, {words: u.words || ''}) : agentUnsure(u, o);
  const field = (key, label, control, hint = '') => {
    const doubts = unsure.filter(u => u.field === key), id = key.replaceAll(':', '-');
    return `<div class="field ${doubts.length ? 'agent-unsure' : ''}" id="ruw-${id}"><label for="ru-${id}">${label}</label>${control}${doubts.map(u => `<p class="agent-doubt">${esc(doubt(u))}</p>`).join('')}${hint ? `<p class="field-hint">${hint}</p>` : ''}<p class="field-error" id="rue-${id}" hidden></p></div>`;
  };
  const codes = (list, value, name) => `<option value="">${t('hint.choose')}</option>` + list.map(x => `<option value="${x}" ${x === value ? 'selected' : ''}>${esc(name(x))}</option>`).join('');
  const select = (key, options) => `<select class="input" id="ru-${key}" onchange="changeRule('${key}',this.value)">${options}</select>`;
  const action = (a, i) => {
    const at = `then:${i}:`, id = `then-${i}-`;
    return `<fieldset class="rule-action"><legend>${t('rule.action', {n: i + 1})}</legend>${field(at + 'do', t('rule.what'), `<select class="input" id="ru-${id}do" onchange="changeAction(${i},'do',this.value)">${codes(RULE_DOS, a.do, x => t('rule.do.' + x))}</select>`)}
      ${a.do === 'add_task' ? field(at + 'title', t('rule.title'), `<input class="input" id="ru-${id}title" maxlength="200" value="${esc(a.title)}" oninput="ruleDraft.rule.then[${i}].title=this.value">`, t('rule.title.hint')) + field(at + 'dueDays', t('rule.dueDays'), `<input class="input" id="ru-${id}dueDays" type="number" min="1" max="365" value="${esc(a.dueDays)}" oninput="ruleDraft.rule.then[${i}].dueDays=this.value">`) : ''}
      ${a.do === 'run_agent' ? field(at + 'agentId', t('agent.agent'), `<select class="input" id="ru-${id}agentId" onchange="changeAction(${i},'agentId',this.value)"><option value="">${t('hint.choose')}</option>${o.agents.map(x => `<option value="${esc(x.code)}" ${x.code === a.agentId ? 'selected' : ''}>${esc(named(x.name))}${x.active ? '' : ' · ' + t('agent.inactive')}</option>`).join('')}</select>`) + field(at + 'who', t('rule.who'), `<select class="input" id="ru-${id}who" onchange="changeAction(${i},'who',this.value)">${codes(['officer', 'supervisor'], a.who, x => t('rule.who.' + x))}</select>`, t('rule.who.hint')) : ''}
      ${r.then.length > 1 ? plainButton(t('rule.removeAction'), `removeAction(${i})`).replace('class="btn"', 'class="text-link"') : ''}</fieldset>`;
  };
  const count = unsure.length, general = unsure.filter(u => u.field === 'description');
  box.innerHTML = `<section class="panel agent-make"><div class="agent-typed"><h2>${t('agent.typed')}</h2>${d.typed ? `<blockquote>${esc(d.typed)}</blockquote>` : `<p class="field-hint">${t('agent.typed.none')}</p>`}
      ${d.outcome === 'hand' || d.outcome === 'edit' ? '' : `<p class="agent-state ${count || !d.ai ? 'look' : 'fine'}">${d.outcome === 'unclear' ? t('rule.unclear') : count ? t('agent.look', {n: count}) : d.ai ? t('agent.clear') : ''}${d.ai ? '' : ' ' + t('agent.aiOff')}</p>`}
      ${general.map(u => `<p class="agent-doubt">${esc(doubt(u))}</p>`).join('')}</div>
    <form class="agent-form" novalidate onsubmit="event.preventDefault();saveRule()"><h2>${t(d.id ? 'rule.form.edit' : 'agent.form')}</h2>
      <div class="agent-wide">${field('name', t('agent.name'), `<input class="input" id="ru-name" maxlength="100" value="${esc(d.name)}" oninput="ruleDraft.name=this.value">`)}</div>
      <h3 class="agent-wide">${t('rule.when')}</h3>${field('when', t('rule.event'), select('when', codes(RULE_WHENS, r.when, x => t('rule.when.' + x))))}
      ${r.when === 'overdue' ? field('days', t('rule.days'), `<input class="input" id="ru-days" type="number" min="1" max="365" value="${esc(r.days)}" oninput="ruleDraft.rule.days=this.value">`) : '<span></span>'}
      <h3 class="agent-wide">${t('rule.if')}</h3>${field('stage', t(r.when === 'stage_changed' ? 'rule.newStage' : 'dash.stage'), select('stage', `<option value="">${t('figures.stage.all')}</option>` + o.stages.map(s => `<option value="${esc(s.code)}" ${s.code === r.stage ? 'selected' : ''}>${t('stage.' + s.code)}</option>`).join('')))}
      ${field('caseType', t('dash.type'), select('caseType', optionList(o.caseTypes, r.caseType, t('dash.type.all'))))}${field('unitId', t('dash.range'), select('unitId', optionList(o.units, r.unitId, t('dash.range.all'))))}
      ${field('district', t('dash.district'), select('district', optionList(o.districts, r.district, t('dash.district.all'))))}${field('officerId', t('figures.officer'), select('officerId', optionList(o.officers, r.officerId, t('figures.officer.all'))))}
      <h3 class="agent-wide">${t('rule.then')}</h3><div class="agent-wide rule-actions" id="ruw-then">${r.then.map(action).join('')}${unsure.filter(u => u.field === 'then').map(u => `<p class="agent-doubt">${esc(doubt(u))}</p>`).join('')}<p class="field-error" id="rue-then" hidden></p>
        ${r.then.length < 3 ? plainButton(t('rule.addAction'), 'addAction()') : ''}</div>
      <p class="field-hint agent-wide">${t('rule.hint')}</p>
      <div class="field agent-wide"><label class="agent-confirm"><input type="checkbox" id="ru-confirmed"> <span>${t('agent.confirm')}</span></label><p class="field-error" id="rue-confirmed" hidden></p></div>
      <div class="agent-go agent-wide"><button class="btn primary" id="ruleSave">${t('rule.save')}</button>${plainButton(t('action.cancel'), 'closeRuleDraft()')}</div></form></section>`;
}

function changeRule(key, value) {
  ruleDraft.rule[key] = value || undefined;
  if (key !== 'when') return;
  ruleDraft.rule.days = value === 'overdue' ? ruleDraft.rule.days || 1 : undefined;
  drawRuleDraft();
  $('#ru-when').focus();
}

function changeAction(i, key, value) {
  const a = ruleDraft.rule.then[i];
  a[key] = value || undefined;
  if (key !== 'do') return;
  ruleDraft.rule.then[i] = {do: value, ...(value === 'add_task' ? {dueDays: 3} : value === 'run_agent' ? {who: 'officer'} : {})};
  forgetDoubts();
  drawRuleDraft();
  $(`#ru-then-${i}-do`).focus();
}

/** The marks belong to actions by their number, so they go when the actions change. */
const forgetDoubts = () => { ruleDraft.unsure = ruleDraft.unsure.filter(u => !u.field.startsWith('then')); };

function addAction() {
  ruleDraft.rule.then.push({do: ''});
  drawRuleDraft();
  $(`#ru-then-${ruleDraft.rule.then.length - 1}-do`).focus();
}

function removeAction(i) {
  ruleDraft.rule.then.splice(i, 1);
  forgetDoubts();
  drawRuleDraft();
}

async function saveRule() {
  const d = ruleDraft, at = $('#ruleSave');
  for (const p of document.querySelectorAll('.agent-make .field-error')) p.hidden = true;
  at.disabled = true;
  try {
    await postJson('/rules' + (d.id ? '/' + d.id : ''), {name: d.name, description: d.typed, rule: d.rule, confirmed: $('#ru-confirmed').checked}, d.id ? 'PUT' : 'POST');
    ruleDraft = null;
    toast(t('rule.saved'));
    if (view === 'rules') ruleSetup();
  } catch (e) {
    at.disabled = false;
    if (!e.errors) return toast(e.message);
    for (const [key, code] of Object.entries(e.errors)) {
      const p = $('#rue-' + key.replaceAll(':', '-'));
      if (p) { p.textContent = t('error.' + code); p.hidden = false; }
    }
    document.getElementById('ru-' + Object.keys(e.errors)[0].replaceAll(':', '-'))?.focus();
  }
}

/* ---------- DG ---------- */

async function ruleReview() {
  const list = cache.ruleReview = await api('/rules');
  if (view !== 'rules') return;
  const waiting = list.filter(x => x.status === 'waiting'), others = list.filter(x => x.status !== 'waiting');
  const card = x => `<section class="panel rule-one"><div class="rule-head"><h3>${esc(x.name)}</h3>${rulePill(x)}</div>${x.description ? `<blockquote>${esc(x.description)}</blockquote>` : ''}${ruleWords(x)}${lastDecision(x)}
    <div class="rule-foot">${x.status === 'waiting' ? button(t('rule.review'), `openRule('${esc(x.id)}')`, 'btn primary') : `${x.status === 'approved' ? ruleSwitch(x, 'director-on') : ''}${x.paused ? `<small>${t('rule.why.paused')}</small>` : ''}${button(t('rule.history'), `openRule('${esc(x.id)}')`, 'btn small')}`}</div></section>`;
  $('#content').innerHTML = head(titleMap.rules, t('rule.review.sub')) + `<h2 class="rule-title">${t('rule.waiting', {n: waiting.length})}</h2>${waiting.length ? `<div class="rule-list">${waiting.map(card).join('')}</div>` : `<div class="panel"><p class="agent-empty">${t('rule.waiting.none')}</p></div>`}
    <h2 class="rule-title">${t('rule.decided')}</h2>${others.length ? `<div class="rule-list">${others.map(card).join('')}</div>` : `<div class="panel"><p class="agent-empty">${t('rule.decided.none')}</p></div>`}`;
}

/** One rule: before the decision the cases of the last 30 days, and after it what the rule has done. */
async function openRule(id) {
  const x = cache.ruleReview.find(r => r.id === id), waits = x.status === 'waiting';
  let found;
  try { found = await postJson(`/rules/${id}/${waits ? 'preview' : 'runs'}`, undefined, 'GET'); } catch (e) { return toast(e.message); }
  casePage = {returnTo: {view: 'rules'}};
  setPage('ruleReview', 'rules');
  $('#crumbName').textContent = titleMap.rules;
  const open = c => `<button class="text-link" onclick="showCase('${esc(c.caseId)}')">${esc(c.caseNo)}</button>`;
  $('#content').innerHTML = head(esc(x.name), rulePill(x), button(t('rule.back'), "setView('rules')")) + `<div class="panel">${x.description ? `<blockquote class="rule-typed">${esc(x.description)}</blockquote>` : ''}${ruleWords(x)}</div>` + (waits ? `
    <div class="panel table-panel agent-table"><div class="panel-head"><div><h2>${t('rule.preview', {n: found.count})}</h2><p>${t(x.rule.when === 'overdue' ? 'rule.preview.overdue' : 'rule.preview.sub')}</p></div></div>
      ${found.count ? `<div class="table-wrap rule-cases"><table><thead><tr><th>${t('cases.id')}</th><th>${t('rule.on')}</th></tr></thead><tbody>${found.cases.map(c => `<tr><td>${open(c)}</td><td>${esc(c.on)}</td></tr>`).join('')}</tbody></table></div>` : `<p class="agent-empty">${t('agent.nothing')}</p>`}</div>
    <form class="panel rule-decide" novalidate onsubmit="event.preventDefault()"><p>${t('rule.decide.sub')}</p><label for="ruleReason">${t('rule.reason')}</label><textarea class="input" id="ruleReason" maxlength="1000" rows="2"></textarea><p class="field-hint">${t('rule.reason.hint')}</p><p class="field-error" id="ruleReasonError" hidden></p>
      <div class="agent-go">${plainButton(t('rule.approve'), `decideRule('${esc(id)}',true)`).replace('class="btn"', 'class="btn primary"')}${plainButton(t('rule.return'), `decideRule('${esc(id)}',false)`)}</div></form>`
    : `<div class="panel table-panel agent-table"><div class="panel-head"><div><h2>${t('rule.history')}</h2></div></div>${found.length ? `<div class="table-wrap"><table><thead><tr><th>${t('agent.time')}</th><th>${t('cases.id')}</th><th>${t('agent.result')}</th></tr></thead><tbody>
      ${found.map(r => `<tr><td>${esc(r.time)}</td><td>${open(r)}</td><td><ul class="agent-runs">${r.results.map(a => `<li>${t('rule.do.' + a.do)}${a.who ? ', ' + esc(a.who) : ''}: <b class="${a.result}">${t('rule.result.' + a.result)}</b>${a.reason ? '. ' + t('rule.skip.' + a.reason) : ''}</li>`).join('')}</ul></td></tr>`).join('')}</tbody></table></div>` : `<p class="agent-empty">${t('rule.history.none')}</p>`}</div>`);
}

async function decideRule(id, approve) {
  const x = cache.ruleReview.find(r => r.id === id), problem = $('#ruleReasonError');
  problem.hidden = true;
  try {
    await postJson(`/rules/${id}/decision`, {approve, version: x.version, reason: $('#ruleReason').value});
    toast(t(approve ? 'rule.approved' : 'rule.returned'));
    setView('rules');
  } catch (e) {
    if (!e.errors?.reason) return toast(e.message);
    problem.textContent = t('error.' + e.errors.reason);
    problem.hidden = false;
    $('#ruleReason').focus();
  }
}
