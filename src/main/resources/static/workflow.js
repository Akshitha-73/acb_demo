/* The workflow part of the case page: stages, investigation steps, who acts next, and the forms that move a case or change its officer.
   Uses $, esc, api, button, toast, dialog and closeDialog from app.js, showCase and casePage from registration.js, and t from labels.js.
   The server repeats every check. */
const stageName = code => t('stage.' + code);
const tile = (label, value, extra = '') => `<div class="detail"><small>${label}</small><b>${esc(value) || `<i>${t('record.none')}</i>`}${extra}</b></div>`;
const warning = (show, key) => show ? ` <span class="pill red">${t(key)}</span>` : '';

function workflowPart(c) {
  const w = c.workflow, s = w.stage, o = w.officer, who = w.next.who.join(', ');
  const next = `<p class="reg-note ${w.next.action === 'nothing' ? 'plain' : 'good'}"><b>${t('flow.next')}:</b> ${esc(t('next.' + w.next.action, {officer: w.next.officer, who: who || t('next.director')}))}</p>`;
  const tiles = `<div class="detail-grid flow-tiles">
    ${tile(t('case.stage'), s.code && stageName(s.code))}${tile(t('flow.days'), s.closed ? t('flow.closed') : s.days == null ? '' : t(s.days === 1 ? 'flow.day' : 'flow.nDays', {n: s.days}))}
    ${tile(t('flow.stageDue'), s.dueOn, warning(s.overdue, 'flow.overdue'))}
    ${tile(t('field.officerId'), o?.name, o ? o.suggestion ? ` <span class="pill warn">${t('flow.suggested')}</span>` : '' : '')}${tile(t('flow.officerDue'), o?.dueOn, warning(o?.overdue, 'flow.overdue'))}${tile(t('users.supervisor'), o?.supervisors.join(', '))}</div>`;
  const stages = `<ol class="flow-stages">${w.stages.map((x, i) => `<li class="${x.state}" ${x.state === 'current' ? 'aria-current="step"' : ''}><i aria-hidden="true">${x.state === 'done' ? '✓' : x.state === 'not_applicable' ? '–' : i + 1}</i>
    <div><b>${esc(stageName(x.code))}</b><small>${t('state.' + x.state)}${x.completedOn ? ' · ' + x.completedOn : x.state === 'current' && x.startedOn ? ' · ' + t('flow.since', {date: x.startedOn}) : ''}</small></div></li>`).join('')}</ol>`;
  const steps = `<ol class="flow-steps">${w.steps.map(x => `<li class="${x.state}"><b>${t('step.' + x.code + '.name')}</b><span>${t('state.' + x.state)}${warning(x.overdue, 'flow.overdue')}</span>
    <small>${[x.startedOn && t('flow.since', {date: x.startedOn}), x.completedOn && t('flow.until', {date: x.completedOn}), !x.completedOn && x.dueOn && t('flow.due', {date: x.dueOn}), x.code === 'closure' && x.state === 'pending' && t('flow.closureLater')].filter(Boolean).join('<br>')}</small></li>`).join('')}</ol>`;
  const m = w.moves, actions = [w.assign ? button(t(!o || o.suggestion ? 'assign.confirm' : 'assign.change'), 'assignForm()', m.forward ? 'btn' : 'btn primary') : '',
    m.back ? button(t('move.back', {stage: esc(stageName(m.back))}), "moveForm('back')") : '', m.forward ? button(t('move.forward', {stage: esc(stageName(m.forward))}), "moveForm('forward')", 'btn primary') : ''].join('');
  const history = w.history.map(h => `<section class="flow-event"><b>${esc(t('event.' + h.event, {from: h.event.startsWith('stage') ? stageName(h.from) : h.from || '', to: h.event.startsWith('stage') ? stageName(h.to) : h.to}))}</b>
    <small>${[h.time, h.actor, h.date && t('flow.date', {date: h.date})].filter(Boolean).map(esc).join(' · ')}</small>${h.reason ? `<p>${esc(h.reason)}</p>` : ''}</section>`).join('');
  const handovers = w.handovers.map(h => `<section class="review-part"><p class="field-hint">${esc(h.on)} · ${esc(h.from)} → ${esc(h.to)}</p>${lines([[t('assign.reason'), h.reason], [t('assign.handover'), h.notes, true],
    [t('assign.openTasks'), h.openTasks.join('\n') || t('assign.nothing')], [t('assign.evidenceHeld'), h.evidenceHeld.join('\n') || t('assign.nothing')]])}</section>`).join('');
  return `<div class="panel page-part flow"><h2>${t('flow.title')}</h2>${next}${s.doesNotApply ? `<p class="reg-note">${t('flow.doesNotApply')}</p>` : ''}${s.code === 'INVESTIGATION' ? `<p class="reg-note plain">${t('flow.investigationLocked')}</p>` : ''}
    ${tiles}${o?.instructions ? `<p class="flow-instructions"><b>${t('assign.instructions')}:</b> ${esc(o.instructions)}</p>` : ''}${actions ? `<div class="flow-actions">${actions}</div>` : ''}
    <h3>${t('flow.stages')}</h3>${stages}<h3>${t('flow.steps')}</h3>${steps}
    <details class="flow-history"><summary>${t('flow.history')} (${w.history.length})</summary>${history || `<p class="field-hint">${t('flow.noHistory')}</p>`}</details>
    ${handovers ? `<details class="flow-history"><summary>${t('assign.handovers')} (${w.handovers.length})</summary>${handovers}</details>` : ''}</div>`;
}

/* ---------- Forms in a dialog ---------- */

let openForm = null;

/** fields: [{name, label, type: text | textarea | date | select | file, options: [[value, text]], value, optional, max, min, hint}]. send gets the values and returns a promise. */
function askForm({title, note = '', fields, save, send, done}) {
  const mine = openForm = {fields, send, done};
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

const postJson = (path, body) => api(path, {method: 'POST', body: JSON.stringify(body)});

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
    fields: [{name: 'officerId', label: 'field.officerId', type: 'select', value: a.officerId, hint: 'assign.workload', options: a.officers.map(x => [x.id, `${x.name} · ${x.rank} · ${t(x.cases === 1 ? 'assign.case' : 'assign.cases', {n: x.cases})}${x.hasSupervisor ? '' : ' · ' + t('assign.noSupervisor')}`])},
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
