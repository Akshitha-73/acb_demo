/* The closure part of the case page: asking, deciding, reopening, and the reminder to register a new case. Uses esc, button from app.js, casePage, lines and openCreate from registration.js,
   askForm, postJson and stageName from workflow.js, sendFile and caseFile from evidence.js, and t from labels.js. The server repeats every check. */
function closurePart(c) {
  const x = c.closure;
  if (!x.investigating && !x.requests.length && !x.reopenTo) return '';
  const check = (done, label, items) => `<li class="${done ? 'ok' : ''}"><i aria-hidden="true">${done ? icon('check') : '!'}</i><div><b>${t(label)}</b>${items.length ? `<small>${items.map(esc).join('<br>')}</small>` : ''}</div></li>`;
  const list = x.investigating ? `<ul class="checklist">${check(!x.openTasks.length, x.openTasks.length ? 'closure.tasks.open' : 'closure.tasks.done', x.openTasks)}${check(!x.evidence.length, x.evidence.length ? 'closure.evidence.open' : 'closure.evidence.done', x.evidence)}
    ${x.outside.length ? check(false, 'closure.outside', x.outside) : ''}${x.requestId ? check(true, 'closure.report.done', []) : check(false, 'closure.report.open', [])}</ul>` : '';
  const request = q => `<section class="review-part closure-request"><p><b>${t('closure.outcome.' + q.outcome)}</b> <span class="pill ${q.reopenedAt ? '' : {pending: 'warn', returned: 'red', approved: ''}[q.status]}">${t(q.reopenedAt ? 'closure.status.reopened' : 'closure.status.' + q.status)}</span></p>${outsideWarning(q)}
    ${lines([[t('field.summary'), q.summary, true], [t('closure.requested'), `${q.requestedBy} · ${q.requestedAt}`], ...(q.decidedAt ? [[t(q.status === 'approved' ? 'closure.approved' : 'closure.returned'), `${q.decidedBy} · ${q.decidedAt}`]] : []), ...(q.comments ? [[t('closure.comments'), q.comments, true]] : []),
      ...(q.reopenedAt ? [[t('closure.reopened'), `${q.reopenedBy} · ${q.reopenedAt}`], [t('closure.reopen.reason'), q.reopenReason, true]] : [])])}<div class="flow-actions">${caseFile(c.caseId, q.reportId, t('closure.report.open.file'))}${searchState(q.reportId)}</div></section>`;
  const actions = (x.canRequest ? button(t('closure.request'), 'askClosure()', 'btn primary') : '') + (x.canDecide ? button(t('closure.return'), "decideClosure('return')") + button(t('closure.approve'), "decideClosure('approve')", 'btn primary') : '')
    + (x.reopenTo ? button(t('closure.reopen'), 'reopenCase()') : '');
  return `<div class="panel page-part flow"><h2>${t('step.closure.name')}</h2>${c.workflow.stage.closed ? `<p class="reg-note plain">${t('closure.readOnly')}</p>` : ''}
    ${x.mustRegister ? `<div class="reg-note escalation"><div><b>${t('closure.mustRegister')}</b><br>${t('closure.mustRegister.note')}</div>${c.canRegisterLinked ? button(t('action.linked'), `openCreate({id:'${esc(c.caseId)}',no:'${esc(c.caseNo)}'})`, 'btn primary') : ''}</div>` : ''}
    ${x.ownRequest ? `<p class="reg-note plain">${t('closure.waiting')}</p>` : ''}${list}${actions ? `<div class="flow-actions">${actions}</div>` : ''}${x.requests.map(request).join('')}</div>`;
}

/** Shown to everyone who opens the request, and again to the person who approves it. */
const outsideWarning = q => q.outsideItems ? `<div class="reg-note outside-warning"><b>${t('closure.outside.warning')}</b><br>${esc(q.outsideItems).replaceAll('\n', '<br>')}<br><b>${t('closure.outside.reason')}:</b> ${esc(q.outsideReason)}</div>` : '';

/** The warning and the reason belong only to a chargesheet that is recommended while evidence is outside. */
function showOutsideReason() {
  const needed = $('#f-outcome').value === 'chargesheet';
  $('#outsideWarning').hidden = $('#fw-outsideReason').hidden = !needed;
  if (!needed) $('#f-outsideReason').value = '';
}

function askClosure() {
  const id = casePage.id, x = casePage.data.closure;
  if (x.openTasks.length || x.evidence.length) return toast(t('message.closure_not_ready'));
  askForm({title: t('closure.request'), save: t('closure.send'), done: t('closure.sent'), note: `<p class="field-hint">${t('closure.request.note')}</p>${x.outside.length ? `<p class="reg-note plain">${t('closure.outside.note')}</p><div class="reg-note outside-warning" id="outsideWarning" role="alert" hidden><b>${t('closure.outside.warning')}</b><br>${x.outside.map(esc).join('<br>')}</div>` : ''}`,
    fields: [{name: 'outcome', label: 'closure.outcome', type: 'select', options: x.outcomes.map(o => [o, t('closure.outcome.' + o)])}, {name: 'summary', label: 'field.summary', type: 'textarea', max: 4000},
      ...(x.outside.length ? [{name: 'outsideReason', label: 'closure.outside.reason', type: 'textarea', hint: 'closure.outside.reason.hint'}] : []), ...(x.approvedReports.length ? [{name: 'approvedReport', label: 'closure.report.approved', type: 'select', options: x.approvedReports.map(r => [r.id, `${r.no} · ${r.title}`]), optional: true, hint: 'closure.report.approved.hint'}] : []),
      {name: 'file', label: 'closure.report', type: 'file', accept: '.pdf,.docx,.doc', optional: x.approvedReports.length > 0}],
    send: values => sendFile(`/cases/${id}/closure`, values.approvedReport ? {...values, file: undefined} : values)});
  if (x.outside.length) {
    $('#f-outcome').addEventListener('change', showOutsideReason);
    showOutsideReason();
  }
}

function decideClosure(decision) {
  const id = casePage.id, x = casePage.data.closure, approve = decision === 'approve', q = x.requests[0];
  askForm({title: t(approve ? 'closure.approve' : 'closure.return'), save: t(approve ? 'closure.approve' : 'closure.return'), done: t(approve ? 'closure.approved' : 'closure.returned'),
    note: `<p class="reg-note plain">${t('closure.outcome')}: <b>${t('closure.outcome.' + q.outcome)}</b>${approve ? `<br>${t('closure.effect.' + q.outcome)}` : ''}</p>${outsideWarning(q)}`, fields: [{name: 'comments', label: 'closure.comments', type: 'textarea', max: 2000, optional: approve}],
    send: values => postJson(`/cases/${id}/closure/decision`, {requestId: x.requestId, decision, ...values})});
}

function reopenCase() {
  const id = casePage.id, x = casePage.data.closure;
  askForm({title: t('closure.reopen'), save: t('closure.reopen'), done: t('closure.reopened'), note: `<p class="field-hint">${t('closure.reopen.note', {stage: stageName(x.reopenTo)})}</p>`,
    fields: [{name: 'reason', label: 'closure.reopen.reason', type: 'textarea'}, ...(x.needsDueDate ? [{name: 'dueOn', label: 'closure.reopen.due', type: 'date', min: casePage.data.workflow.moves.today}] : [])],
    send: values => postJson(`/cases/${id}/reopening`, values)});
}
