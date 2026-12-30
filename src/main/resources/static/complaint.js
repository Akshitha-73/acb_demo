/* One complaint: its details, the cases it belongs to, corrections and their history. Uses $, esc, api, head, button, toast, setView, setPage from app.js,
   lines, showCase and leaveForm from registration.js, and t from labels.js. */
let complaint = null;

/** fromCase is the case the user came from, for the way back. */
async function openComplaint(id, fromCase) {
  if (!leaveForm()) return;
  if ($('#modal').open) closeDialog();
  complaint = {id, fromCase};
  setPage('complaint', 'complaint/' + id);
  $('#crumbName').textContent = t('complaint.title');
  $('#content').innerHTML = head(t('complaint.title'), '');
  const mine = complaint;
  try {
    const data = await api('/complaints/' + id);
    if (complaint !== mine) return;
    mine.data = data;
    drawComplaint();
  } catch (e) {
    if (complaint !== mine) return;
    $('#content').innerHTML = head(t('complaint.title'), '', button(t('done.list'), "setView('cases')")) + `<div class="panel">${esc(e.message)}</div>`;
  }
}

const sourceName = (c, code) => code ? named(c.sources.find(s => s.code === code)?.label) || t('source.' + code) : '';
const complaintValue = (c, field, value) => field === 'source' ? sourceName(c, value) : value;

function drawComplaint() {
  const c = complaint.data, back = c.cases.find(x => x.caseId === complaint.fromCase) || c.cases[0];
  const actions = (back ? button(t('complaint.back', {no: esc(back.caseNo)}), `showCase('${esc(back.caseId)}')`) : '')
    + (c.canCorrect && !complaint.editing ? button(t('complaint.correct'), 'correctComplaint()', 'btn primary') : '');
  $('#content').innerHTML = head(t('complaint.title') + ' ' + esc(c.complaintNo), t('complaint.sub'), actions)
    + (complaint.editing ? correctionForm(c) : `<div class="panel">${lines([[t('complaint.no'), c.complaintNo],
      [t('complaint.receipts'), c.receipts.map(r => [r.receiptNo, r.receivedOn, named(r.unit)].filter(Boolean).join(' · ')).join('\n')],
      ...['source', 'receivedOn', 'reference'].map(f => [t('field.complaint.' + f), complaintValue(c, f, c[f])]), [t('field.complaint.allegation'), c.allegation, true]])}</div>`)
    + `<div class="panel page-part"><h2>${t('complaint.cases')}</h2>${c.cases.map(x => `<div class="settings-row"><div><b>${esc(x.caseNo)}</b><small>${esc(named(x.category))}</small></div><button class="text-link" onclick="showCase('${esc(x.caseId)}')">${t('action.open')}</button></div>`).join('') || `<p class="field-hint">${t('complaint.noCases')}</p>`}</div>
    <div class="panel page-part"><h2>${t('complaint.history')}</h2>${c.history.map(h => `<section class="review-part"><p class="field-hint">${esc(h.time)} · ${esc(h.actor) || t('complaint.otherOfficer')}</p>
      ${lines([[t('field.reason'), h.reason, true], ...h.changes.flatMap(x => [[t('field.complaint.' + x.field) + ' · ' + t('audit.before'), complaintValue(c, x.field, x.before)], [t('field.complaint.' + x.field) + ' · ' + t('audit.after'), complaintValue(c, x.field, x.after)]])])}</section>`).join('') || `<p class="field-hint">${t('complaint.noHistory')}</p>`}</div>`;
}

/* ---------- Correcting ---------- */

function correctComplaint() {
  const c = complaint.data;
  complaint.editing = {source: c.source || '', reference: c.reference || '', receivedOn: c.receivedOn, allegation: c.allegation || '', reason: ''};
  complaint.errors = {};
  drawComplaint();
  $('#c-source').focus();
}

function correctionForm(c) {
  const v = complaint.editing, e = complaint.errors;
  const attrs = name => `id="c-${name}" name="${name}" class="input" aria-describedby="ce-${name}" ${e[name] ? 'aria-invalid="true"' : ''}`;
  const part = (name, control, {label, optional, wide, hint} = {}) => `<div class="field ${wide ? 'wide' : ''}"><label for="c-${name}">${t(label || 'field.complaint.' + name)}${optional ? ` <small>(${t('hint.optional')})</small>` : ' <b aria-hidden="true">*</b>'}</label>${control}${hint ? `<p class="field-hint">${t(hint)}</p>` : ''}<p class="field-error" id="ce-${name}" ${e[name] ? '' : 'hidden'}>${e[name] ? t('error.' + e[name]) : ''}</p></div>`;
  return `<form class="panel reg-form" novalidate oninput="complaint.editing[event.target.name]=event.target.value;complaint.dirty=true" onsubmit="event.preventDefault();saveCorrection()">
    <p class="reg-note plain">${t('complaint.correct.note')}</p><div class="reg-grid">
    ${part('source', `<select ${attrs('source')}><option value="">${t('hint.choose')}</option>${c.sources.map(s => `<option value="${esc(s.code)}" ${s.code === v.source ? 'selected' : ''}>${esc(sourceName(c, s.code))}</option>`).join('')}</select>`)}
    ${part('receivedOn', `<input ${attrs('receivedOn')} type="date" min="1950-01-01" value="${esc(v.receivedOn)}">`)}
    ${part('reference', `<input ${attrs('reference')} maxlength="200" value="${esc(v.reference)}">`, {optional: true})}
    ${part('allegation', `<textarea ${attrs('allegation')} maxlength="4000">${esc(v.allegation)}</textarea>`, {wide: true})}
    ${part('reason', `<textarea ${attrs('reason')} maxlength="500">${esc(v.reason)}</textarea>`, {label: 'field.reason', wide: true, hint: 'complaint.reason.hint'})}</div>
    <div class="reg-actions"><button type="button" class="btn" onclick="stopCorrecting()">${t('action.cancel')}</button><span class="grow"></span><button class="btn primary" id="saveCorrectionButton">${t('complaint.save')}</button></div></form>`;
}

function stopCorrecting() {
  complaint.editing = null;
  complaint.dirty = false;
  drawComplaint();
}

async function saveCorrection() {
  const mine = complaint;
  $('#saveCorrectionButton').disabled = true;
  try {
    const saved = await api('/complaints/' + mine.id, {method: 'PUT', body: JSON.stringify({...mine.editing, version: mine.data.version})});
    if (complaint !== mine) return;
    mine.data = saved;
    stopCorrecting();
    toast(t('complaint.saved'));
  } catch (e) {
    if (complaint !== mine) return;
    mine.errors = e.errors || {};
    drawComplaint();
    document.querySelector('.reg-form [aria-invalid]')?.focus();
    toast(e.message);
  }
}
