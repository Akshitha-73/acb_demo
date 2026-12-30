/* The workflow part of the case page: stages, investigation steps, who acts next, and the forms that move a case or change its officer.
   Uses $, esc, api, button, toast, dialog and closeDialog from app.js, showCase and casePage from registration.js, and t from labels.js.
   The server repeats every check. */
const stageName = code => t('stage.' + code);
const tile = (label, value, extra = '') => `<div class="detail"><small>${label}</small><b>${esc(value) || `<i>${t('record.none')}</i>`}${extra}</b></div>`;
const warning = (show, key) => show ? ` <span class="pill red">${t(key)}</span>` : '';

const nextText = w => t('next.' + w.next.action, {officer: w.next.officer, who: w.next.who.join(', ') || t('next.director')});

function workflowPart(c) {
  const w = c.workflow, s = w.stage, o = w.officer;
  const next = `<p class="reg-note ${{nothing: 'plain', reassign: 'bad'}[w.next.action] || 'good'}"><b>${t('flow.next')}:</b> ${esc(nextText(w))}</p>`;
  const tiles = `<div class="detail-grid flow-tiles">
    ${tile(t('case.stage'), s.code && stageName(s.code))}${tile(t('flow.days'), s.closed ? t('flow.closed') : s.days == null ? '' : t(s.days === 1 ? 'flow.day' : 'flow.nDays', {n: s.days}))}
    ${tile(t('flow.stageDue'), s.dueOn, warning(s.overdue, 'flow.overdue'))}
    ${tile(t('field.officerId'), o?.name, o?.inactive ? ` <span class="pill red officer-gone">${t('officer.gone')}</span>` : o ? o.suggestion ? ` <span class="pill warn">${t('flow.suggested')}</span>` : '' : '')}${tile(t('flow.officerDue'), o?.dueOn, warning(o?.overdue, 'flow.overdue'))}${tile(t('users.supervisor'), o?.supervisors.join(', '))}</div>`;
  const stages = `<ol class="flow-stages">${w.stages.map((x, i) => `<li class="${x.state}" ${x.state === 'current' ? 'aria-current="step"' : ''}><i aria-hidden="true">${x.state === 'done' ? icon('check') : x.state === 'not_applicable' ? '–' : i + 1}</i>
    <div><b>${esc(stageName(x.code))}</b><small>${t('state.' + x.state)}${x.completedOn ? ' · ' + x.completedOn : x.state === 'current' && x.startedOn ? ' · ' + t('flow.since', {date: x.startedOn}) : ''}</small></div></li>`).join('')}</ol>`;
  const steps = `<ol class="flow-steps">${w.steps.map(x => `<li class="${x.state}"><b>${t('step.' + x.code + '.name')}</b><span>${t('state.' + x.state)}${warning(x.overdue, 'flow.overdue')}</span>
    <small>${[x.startedOn && t('flow.since', {date: x.startedOn}), x.completedOn && t('flow.until', {date: x.completedOn}), !x.completedOn && x.dueOn && t('flow.due', {date: x.dueOn})].filter(Boolean).join('<br>')}</small></li>`).join('')}</ol>`;
  const m = w.moves, actions = [w.assign ? button(t(!o || o.suggestion ? 'assign.confirm' : 'assign.change'), 'assignForm()', m.forward ? 'btn' : 'btn primary') : '',
    m.back ? button(t('move.back', {stage: esc(stageName(m.back))}), "moveForm('back')") : '', m.forward ? button(t('move.forward', {stage: esc(stageName(m.forward))}), "moveForm('forward')", 'btn primary') : ''].join('');
  const d = c.deadlines, more = [w.canFinishEvidence ? button(t('evidence.finish'), 'finishEvidence()') : '', d.extend.length ? button(t('extend.title'), 'extendDate()') : '', d.canEscalate ? button(t('escalate.title'), 'escalateCase()') : ''].join('');
  const escalations = d.escalations.map(e => `<div class="reg-note escalation"><div><b>${esc(escalationText(e))}</b><br>${esc(t('escalate.sent', {from: e.from || '', to: e.to, time: e.time}))}${e.reason ? `<br>${esc(e.reason)}` : ''}</div>${e.canAnswer ? button(t('escalate.answer'), `answerEscalation('${e.id}')`) : ''}</div>`).join('');
  const history = w.history.map(h => `<section class="flow-event"><b>${esc(eventText(h))}</b>
    <small>${[h.time, h.actor, h.date && t('flow.date', {date: h.date})].filter(Boolean).map(esc).join(' · ')}</small>${h.reason ? `<p>${esc(h.reason)}</p>` : ''}</section>`).join('');
  const handovers = w.handovers.map(h => `<section class="review-part"><p class="field-hint">${esc(h.on)} · ${esc(h.from)} → ${esc(h.to)}</p>${lines([[t('assign.reason'), h.reason], [t('assign.handover'), h.notes, true],
    [t('assign.openTasks'), h.openTasks.join('\n') || t('assign.nothing')], [t('assign.evidenceHeld'), h.evidenceHeld.join('\n') || t('assign.nothing')]])}</section>`).join('');
  return `<div class="panel page-part flow"><h2>${t('flow.title')}</h2>${next}${s.doesNotApply ? `<p class="reg-note">${t('flow.doesNotApply')}</p>` : ''}${s.code === 'INVESTIGATION' && !s.closed ? `<p class="reg-note plain">${t('flow.investigationLocked')}</p>` : ''}
    ${tiles}${o?.instructions ? `<p class="flow-instructions"><b>${t('assign.instructions')}:</b> ${esc(o.instructions)}</p>` : ''}${escalations}${actions || more ? `<div class="flow-actions">${actions}${more}</div>` : ''}
    <h3>${t('flow.stages')}</h3>${stages}<h3>${t('flow.steps')}</h3>${steps}
    <details class="flow-history"><summary>${t('flow.history')} (${w.history.length})</summary>${history || `<p class="field-hint">${t('flow.noHistory')}</p>`}</details>
    ${handovers ? `<details class="flow-history"><summary>${t('assign.handovers')} (${w.handovers.length})</summary>${handovers}</details>` : ''}</div>`;
}

/* ---------- Due dates and escalation ---------- */

const deadlineName = code => t('deadline.' + code);
/** One line of the history of a case. */
function eventText(h) {
  const word = {stage_changed: stageName, stage_moved_back: stageName, case_reopened: stageName, escalated: deadlineName, date_extended: deadlineName, instructions_sent: deadlineName};
  return t('event.' + h.event, {outcome: h.event.startsWith('closure') || h.event === 'demo_closed' ? t('closure.outcome.' + h.to) : '', from: h.from ? (word[h.event] || String)(h.from) : '', to: h.to ? (h.event.startsWith('stage') || h.event === 'case_reopened' ? stageName(h.to) : h.to) : ''});
}
const escalationText = e => e.deadline === 'manual' ? t('escalate.byHand') : t('escalate.overdue', {what: e.task ? t('deadline.task.named', {task: e.task}) : deadlineName(e.deadline), date: e.dueOn});

function escalationsPanel(items) {
  return `<div class="panel" style="margin-bottom:13px"><div class="panel-head"><div><h2>${t('escalate.list')} (${items.length})</h2><p>${t('escalate.list.sub')}</p></div></div>${items.map(e => `<div class="settings-row"><div><b>${esc(e.caseNo)} · ${esc(escalationText(e))}</b><small>${esc(t('escalate.waiting', {to: e.to, date: e.on}))}${e.reason ? ' · ' + esc(e.reason) : ''}</small></div><button class="text-link" onclick="showCase('${esc(e.caseId)}')">${t('action.open')}</button></div>`).join('') || `<p class="field-hint">${t('escalate.none')}</p>`}</div>`;
}

async function runOverdueCheck() {
  try { await api('/workflow/overdue-check', {method: 'POST'}); } catch (e) { return toast(e.message); }
  toast(t('check.done'));
  setView('workflow');
}

function extendDate() {
  const id = casePage.id, dates = casePage.data.deadlines.extend;
  askForm({title: t('extend.title'), save: t('extend.save'), done: t('extend.done'), send: values => postJson(`/cases/${id}/deadline`, values),
    fields: [{name: 'deadline', label: 'extend.what', type: 'select', value: dates.length === 1 ? dates[0].code : '', options: dates.map(d => [d.code, `${deadlineName(d.code)} · ${t('flow.due', {date: d.dueOn})}`])},
      {name: 'dueOn', label: 'extend.to', type: 'date', min: casePage.data.workflow.moves.today}, {name: 'reason', label: 'move.reason', type: 'textarea'}]});
}

function escalateCase() {
  const id = casePage.id;
  askForm({title: t('escalate.title'), save: t('escalate.save'), done: t('escalate.done'), note: `<p class="field-hint">${t('escalate.note')}</p>`, fields: [{name: 'reason', label: 'move.reason', type: 'textarea'}], send: values => postJson(`/cases/${id}/escalations`, values)});
}

function answerEscalation(id) {
  askForm({title: t('escalate.answer'), save: t('escalate.answer.save'), done: t('escalate.answered'), note: `<p class="field-hint">${t('escalate.answer.note')}</p>`, fields: [{name: 'instructions', label: 'assign.instructions', type: 'textarea', max: 2000}], send: values => postJson(`/escalations/${id}/answer`, values)});
}

function finishEvidence() {
  const id = casePage.id;
  askForm({title: t('evidence.finish'), save: t('evidence.finish'), done: t('evidence.finished'), note: `<p class="field-hint">${t('evidence.finish.note')}</p>`, fields: [{name: 'note', label: 'move.note', type: 'textarea'}], send: values => postJson(`/cases/${id}/evidence/finished`, values)});
}

/* ---------- Forms in a dialog ---------- */

let openForm = null;

/** fields: [{name, label, type: text | textarea | date | select | file, options: [[value, text]], value, optional, max, min, hint}]. send gets the values and returns a promise. after gets its answer. Without after, the case page opens again. */
function askForm({title, note = '', fields, save, send, done, after}) {
  const mine = openForm = {fields, send, done, after};
  const control = f => {
    const attrs = `id="f-${f.name}" name="${f.name}" class="input" aria-describedby="fe-${f.name}" ${f.optional ? '' : 'required'}`;
    if (f.type === 'textarea') return `<textarea ${attrs} maxlength="${f.max || 1000}">${esc(f.value)}</textarea>`;
    if (f.type === 'select') return `<select ${attrs}><option value="">${t('hint.choose')}</option>${f.options.map(([value, text]) => `<option value="${esc(value)}" ${value === f.value ? 'selected' : ''}>${esc(text)}</option>`).join('')}</select>`;
    if (f.type === 'file') return `<input ${attrs} type="file" accept="${f.accept || ''}">`;
    return `<input ${attrs} type="${f.type || 'text'}" value="${esc(f.value)}" ${f.type === 'date' ? `min="${f.min || '1950-01-01'}" ${f.latest ? `max="${f.latest}"` : ''}` : `maxlength="${f.max || 200}"`}>`;
  };
  dialog(title, `<form id="askForm" class="ask-form" novalidate onsubmit="event.preventDefault();sendForm()">${note}${fields.map(f => `<div class="field" id="fw-${f.name}"><label for="f-${f.name}">${t(f.label)}${f.optional ? ` <small>(${t('hint.optional')})</small>` : ' <b aria-hidden="true">*</b>'}</label>${control(f)}
    ${f.hint ? `<p class="field-hint">${t(f.hint)}</p>` : ''}<p class="field-error" id="fe-${f.name}" hidden></p></div>`).join('')}<p class="reg-note bad" id="formProblem" role="alert" hidden></p></form>`,
    `<button class="btn" onclick="closeDialog()">${t('action.cancel')}</button><button class="btn primary" id="sendForm" onclick="sendForm()">${save}</button>`);
  return mine;
}

async function sendForm() {
  const mine = openForm, form = $('#askForm'), values = {};
  for (const f of mine.fields) values[f.name] = f.type === 'file' ? form.elements[f.name].files[0] : form.elements[f.name].value;
  $('#sendForm').disabled = true;
  $('#formProblem').hidden = true;
  try {
    const answer = await mine.send(values);
    if (openForm !== mine || !$('#modal').open) return;
    closeDialog();
    toast(mine.done);
    if (mine.after) return mine.after(answer);
    if (answer?.canOpen === false) return toast(t('assign.noAccess')), setView('cases');
    showCase(casePage.id);
  } catch (e) {
    if (openForm !== mine || !$('#askForm')) return;
    for (const f of mine.fields) {
      const problem = e.errors?.[f.name], at = $('#fe-' + f.name);
      at.hidden = !problem;
      at.textContent = problem ? t('error.' + problem) : '';
      form.elements[f.name].toggleAttribute('aria-invalid', !!problem);
    }
    const shown = mine.fields.some(f => e.errors?.[f.name]);
    $('#formProblem').textContent = e.message;
    $('#formProblem').hidden = shown;
    form.querySelector('[aria-invalid]')?.focus();
    $('#sendForm').disabled = false;
  }
}

const postJson = (path, body, method = 'POST') => api(path, {method, body: JSON.stringify(body)});

function moveForm(move) {
  const m = casePage.data.workflow.moves, forward = move === 'forward', stage = esc(stageName(m[move]));
  askForm({
    title: t('move.' + move, {stage}), save: t('move.save'), done: t('move.done'),
    note: `<p class="field-hint">${t(forward ? 'move.forward.note' : 'move.back.note')}</p>`,
    fields: forward ? [{name: 'date', label: 'move.date', type: 'date', value: m.today, latest: m.today}, {name: 'note', label: 'move.note', type: 'textarea'}] : [{name: 'reason', label: 'move.reason', type: 'textarea'}],
    send: values => postJson(`/cases/${casePage.id}/stage`, {move, from: m.from, ...values}),
  });
}

function assignForm() {
  const w = casePage.data.workflow, a = w.assign, o = w.officer, confirmed = o && !o.suggestion;
  if (!a.officers.length) return toast(t('assign.noOfficers'));
  const list = (key, items) => `<b>${t(key)}:</b> ${items.length ? esc(items.join(', ')) : t('assign.nothing')}`;
  askForm({
    title: t(confirmed ? 'assign.change' : 'assign.confirm'), save: t(confirmed ? 'assign.save' : 'assign.confirm'), done: t('assign.done'),
    note: confirmed ? `<p class="reg-note plain">${t('assign.changeNote', {name: esc(o.name)})}<br>${list('assign.openTasks', a.openTasks)}<br>${list('assign.evidenceHeld', a.evidenceHeld)}</p>` : `<p class="field-hint">${t('assign.confirmNote')}</p>`,
    fields: [{name: 'officerId', label: 'field.officerId', type: 'select', value: a.officerId, hint: 'assign.workload', options: a.officers.map(x => [x.id, `${x.name} · ${named(x.rank)} · ${t(x.cases === 1 ? 'assign.case' : 'assign.cases', {n: x.cases})}${x.hasSupervisor ? '' : ' · ' + t('assign.noSupervisor')}`])},
      {name: 'dueOn', label: 'field.dueDate', type: 'date', value: o?.dueOn || '', min: w.moves.today}, {name: 'instructions', label: 'assign.instructions', type: 'textarea', value: o?.instructions, max: 2000},
      ...(confirmed ? [{name: 'reason', label: 'assign.reason', type: 'textarea'}, {name: 'handover', label: 'assign.handover', type: 'textarea', max: 4000, hint: 'assign.handoverHint'}] : [])],
    send: values => postJson(`/cases/${casePage.id}/assignment`, {from: a.from, ...values}),
  });
  if (!confirmed) return;
  // The reason and the handover are only for a change of officer.
  const show = () => { for (const f of ['reason', 'handover']) $('#fw-' + f).hidden = $('#f-officerId').value === a.officerId; };
  $('#f-officerId').onchange = show;
  show();
}
