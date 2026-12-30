/* The evidence part of the case page, and one item in a dialog. Uses $, esc, api, button, toast and dialog from app.js, casePage and lines from registration.js,
   askForm, postJson and tile from workflow.js, and t from labels.js. The server repeats every check. */
const MAX_FILE = 200 * 1024 * 1024;
const FILE_KINDS = '.pdf,.docx,.doc,.jpg,.jpeg,.png,.mp3,.wav,.m4a,.ogg,.oga,.opus,.mp4,.m4v,.mov,.3gp,.webm';
const fileSize = bytes => bytes < 1024 ? bytes + ' B' : bytes < 1048576 ? (bytes / 1024).toFixed(1) + ' KB' : (bytes / 1048576).toFixed(1) + ' MB';

function evidencePart(c) {
  const e = c.evidence, mine = e.items.filter(i => i.canConfirm);
  const row = i => `<li class="${i.status === 'withdrawn' ? 'withdrawn' : ''}"><div class="evidence-main"><b>${esc(i.number)} <span class="pill ${i.status === 'withdrawn' ? 'red' : ''}">${t('evidence.status.' + i.status)}</span>${i.transferId ? ` <span class="pill warn">${esc(t('evidence.onTheWay', {name: i.transferTo}))}</span>` : ''}${i.outsideId ? ` <span class="pill warn">${esc(t('outside.at', {name: i.outsideName}))}</span>` : ''}</b>
      <p>${esc(named(i.type))}${i.description ? ' · ' + esc(i.description) : ''}</p>
      <small>${t('evidence.holder')}: ${holderText(i.holder)} · ${t('evidence.location')}: ${esc(i.location) || t('record.none')}<br>${i.fileName ? `${t('evidence.file')}: ${esc(i.fileName)} (${fileSize(i.fileSize)})` : t('evidence.noFile')}${i.outsideId ? `<br><b class="outside-label">${t('outside.recorded')}</b> · ${esc(t('outside.short', {person: i.outsidePerson, date: i.outsideOn, reference: i.outsideReference}))}` : ''}</small></div>
    <div class="evidence-actions">${i.canConfirm ? button(t('evidence.confirm'), `confirmTransfer('${i.id}')`, 'btn primary') : ''}${button(t('action.open'), `openEvidence('${i.id}')`)}${i.canTransfer ? button(t('evidence.send'), `sendEvidence('${i.id}')`) + button(t('outside.send'), `sendOutside('${i.id}')`) : ''}${i.canReturn ? button(t('outside.return'), `returnFromOutside('${i.id}')`, 'btn primary') : ''}
      ${i.canCancel ? button(t('evidence.cancel'), `cancelTransfer('${i.id}')`) : ''}${i.canWithdraw ? button(t('evidence.withdraw'), `withdrawEvidence('${i.id}')`) : ''}</div></li>`;
  return `<div class="panel page-part evidence"><div class="part-head"><h2>${t('step.evidence.name')} (${e.items.length})</h2>${e.canAdd ? button(t('evidence.add'), 'addEvidence()', 'btn primary') : ''}</div>
    ${mine.length ? `<p class="reg-note">${t(mine.length === 1 ? 'evidence.waiting.one' : 'evidence.waiting', {n: mine.length})}</p>` : ''}${e.notStarted ? `<p class="field-hint">${t('evidence.notStarted')}</p>` : ''}
    ${e.items.length ? `<ul class="evidence-list">${e.items.map(row).join('')}</ul>` : `<p class="field-hint">${t('evidence.empty')}</p>`}</div>`;
}

const holderText = name => esc(name) || `<span class="pill warn">${t('evidence.noHolder')}</span>`;
const evidenceItem = id => casePage.data.evidence.items.find(i => i.id === id);

/* ---------- One item ---------- */

async function openEvidence(id) {
  let e;
  try { e = await api('/evidence/' + id); } catch (x) { return toast(x.message); }
  const f = e.file, words = f && (f.text === 'complete' || f.text === 'partial') ? f.searchable ? 'evidence.text.' + f.text : 'evidence.text.waiting' : f && f.text !== 'none' ? 'evidence.text.' + f.text : '';
  const history = e.history.map(h => `<section class="flow-event"><b>${esc(t('evidence.event.' + h.event, {from: h.from || t('record.none'), to: h.to || ''}))}</b><small>${[h.time, h.actor].filter(Boolean).map(esc).join(' · ')}</small>${h.notes ? `<p>${esc(h.notes)}</p>` : ''}</section>`).join('');
  dialog(esc(e.number), `<div class="flow">${e.withdrawalReason ? `<p class="reg-note bad"><b>${t('evidence.status.withdrawn')}:</b> ${esc(e.withdrawalReason)}</p>` : ''}
    ${lines([[t('evidence.type'), named(e.type)], [t('evidence.state'), t('evidence.status.' + e.status)], [t('evidence.description'), e.description, true], [t('evidence.collectedOn'), e.collectedOn], [t('evidence.collectedPlace'), e.collectedPlace],
      [t('evidence.collectedBy'), e.collectedBy], [t('evidence.holder'), e.holder || t('evidence.noHolder')], [t('evidence.location'), e.location, true]])}
    <h3>${t('evidence.file')}</h3>${f ? `${lines([[t('evidence.fileName'), `${f.name} (${fileSize(f.size)})`, true], [t('evidence.uploaded'), [f.uploadedAt, f.uploadedBy].filter(Boolean).join(' · '), true], [t('evidence.fingerprint'), f.sha256, true]])}
      ${words ? `<p class="field-hint">${t(words)}</p>` : ''}<p class="field-hint">${t('evidence.notScanned')}</p>
      <div class="flow-actions">${button(t('evidence.verify'), `verifyEvidence('${e.id}')`)}${e.canPreview ? button(t('evidence.preview'), `previewEvidence('${e.id}')`) : ''}<a class="btn" href="/api/evidence/${e.id}/file" download>${t('evidence.download')}</a></div>
      <p id="verifyResult" class="reg-note" role="status" hidden></p><div id="evidencePreview"></div>` : `<p class="field-hint">${t('evidence.noFile')}</p>`}
    ${e.outside.length ? `<h3>${t('outside.title')}</h3>${e.outside.map(x => outsideTransfer(e, x)).join('')}` : ''}
    <h3>${t('evidence.history')}</h3>${history || `<p class="field-hint">${t('evidence.noHistory')}</p>`}</div>`, `<button class="btn primary" onclick="closeDialog()">${t('action.close')}</button>`);
}

const caseFile = (caseId, id, label) => `<a class="btn" href="/api/cases/${caseId}/files/${id}" download>${label}</a>`;

function outsideTransfer(e, x) {
  return `<section class="review-part outside-transfer"><p><span class="pill">${t('outside.recorded')}</span> <small>${esc(x.recordedBy)} · ${esc(x.recordedAt)}</small></p>
    ${lines([[t('outside.organisation'), `${x.organisation} (${t('outside.kind.' + x.kind)})`], [t('outside.person'), x.person], [t('outside.sentOn'), x.sentOn], [t('outside.reference'), x.reference], [t('evidence.purpose'), x.purpose, true],
      [t('outside.returnedOn'), x.returnedOn || t('outside.notReturned')], ...(x.returnNote ? [[t('outside.note'), x.returnNote, true]] : [])])}
    <div class="flow-actions">${caseFile(e.caseId, x.receiptId, t('outside.receipt.open'))}${x.reportId ? caseFile(e.caseId, x.reportId, t('outside.report.open')) : ''}</div></section>`;
}

async function verifyEvidence(id) {
  const out = $('#verifyResult');
  out.hidden = false;
  out.className = 'reg-note plain';
  out.textContent = t('evidence.verifying');
  try {
    const {result} = await postJson('/evidence/' + id + '/verify', {});
    out.className = 'reg-note ' + (result === 'same' ? 'good' : 'bad');
    out.textContent = t('evidence.verify.' + result);
  } catch (e) {
    out.className = 'reg-note bad';
    out.textContent = e.message;
  }
}

function previewEvidence(id) {
  $('#evidencePreview').innerHTML = `<img src="/api/evidence/${id}/preview" alt="${t('evidence.preview.alt')}" onerror="this.replaceWith(t('evidence.preview.failed'))">`;
}

/* ---------- Forms ---------- */

/** Sends a form that has a file, and says so on the button while it is uploading. */
async function sendFile(path, values) {
  if (values.file?.size > MAX_FILE) throw Object.assign(Error(t('message.details_need_attention')), {errors: {file: 'file_too_large'}});
  const body = new FormData(), saveButton = $('#sendForm'), label = saveButton.textContent;
  for (const [name, value] of Object.entries(values)) if (value !== undefined) body.append(name, value);
  if (values.file) saveButton.textContent = t('evidence.uploading');
  try { return await api(path, {method: 'POST', body}); } finally { saveButton.textContent = label; }
}

function sendOutside(id) {
  const latest = casePage.data.workflow.moves.today;
  askForm({
    title: t('outside.send') + ' ' + esc(evidenceItem(id).number), save: t('outside.save'), done: t('outside.saved'), note: `<p class="reg-note plain">${t('outside.send.note')}</p>`,
    fields: [{name: 'kind', label: 'outside.kind', type: 'select', options: ['laboratory', 'court', 'other'].map(k => [k, t('outside.kind.' + k)])}, {name: 'organisation', label: 'outside.organisation'}, {name: 'person', label: 'outside.person', hint: 'outside.person.hint'},
      {name: 'purpose', label: 'evidence.purpose', type: 'textarea', max: 500}, {name: 'sentOn', label: 'outside.sentOn', type: 'date', value: latest, latest}, {name: 'reference', label: 'outside.reference', max: 100},
      {name: 'file', label: 'outside.receipt', type: 'file', accept: FILE_KINDS, hint: 'outside.receipt.hint'}],
    send: values => sendFile(`/evidence/${id}/outside`, values),
  });
}

function returnFromOutside(id) {
  const item = evidenceItem(id), latest = casePage.data.workflow.moves.today;
  askForm({
    title: t('outside.return') + ' ' + esc(item.number), save: t('outside.return'), done: t('outside.returned'), note: `<p class="field-hint">${esc(t('outside.return.note', {name: item.outsideName, date: item.outsideOn}))}</p>`,
    fields: [{name: 'returnedOn', label: 'outside.returnedOn', type: 'date', value: latest, min: item.outsideOn, latest}, {name: 'location', label: 'evidence.location', max: 300, hint: 'evidence.location.hint'},
      {name: 'note', label: 'outside.note', type: 'textarea', optional: true}, {name: 'file', label: 'outside.report', type: 'file', accept: FILE_KINDS, optional: true}],
    send: values => sendFile(`/evidence/${id}/outside/${item.outsideId}/return`, values),
  });
}

function addEvidence() {
  const e = casePage.data.evidence, id = casePage.id;
  askForm({
    title: t('evidence.add'), save: t('evidence.add.save'), done: t('evidence.added'), note: `<p class="field-hint">${t('evidence.add.note')}</p>`,
    fields: [{name: 'type', label: 'evidence.type', type: 'select', options: e.types.map(x => [x.code, named(x.label)])}, {name: 'description', label: 'evidence.description', type: 'textarea'},
      {name: 'collectedOn', label: 'evidence.collectedOn', type: 'date', latest: casePage.data.workflow.moves.today}, {name: 'collectedPlace', label: 'evidence.collectedPlace', max: 300},
      {name: 'collectedBy', label: 'evidence.collectedBy', type: 'select', value: e.me, options: e.collectors.map(x => [x.id, x.name])}, {name: 'location', label: 'evidence.location', max: 300, hint: 'evidence.location.hint'},
      {name: 'file', label: 'evidence.file', type: 'file', accept: FILE_KINDS, optional: true, hint: 'evidence.file.hint'}],
    send: async values => {
      const saved = await sendFile(`/cases/${id}/evidence`, values);
      if (saved.text === 'no_text' || saved.text === 'failed') openForm.done = t('evidence.added') + '. ' + t('evidence.text.' + saved.text);
      return saved;
    },
  });
}

function sendEvidence(id) {
  const item = evidenceItem(id);
  askForm({
    title: t('evidence.send') + ' ' + esc(item.number), save: t('evidence.send'), done: t('evidence.sent'), note: `<p class="field-hint">${t('evidence.send.note')}</p>`,
    fields: [{name: 'to', label: 'evidence.to', type: 'select', options: casePage.data.evidence.receivers.filter(r => r.name !== item.holder).map(r => [r.id, r.name])}, {name: 'purpose', label: 'evidence.purpose', type: 'textarea', max: 500}],
    send: values => postJson(`/evidence/${id}/transfers`, values),
  });
}

function confirmTransfer(id) {
  const item = evidenceItem(id);
  askForm({
    title: t('evidence.confirm') + ' ' + esc(item.number), save: t('evidence.confirm'), done: t('evidence.confirmed'), note: `<p class="field-hint">${t('evidence.confirm.note')}</p>`,
    fields: [{name: 'location', label: 'evidence.location', max: 300, hint: 'evidence.location.hint'}],
    send: values => postJson(`/evidence/${id}/transfers/${item.transferId}/confirm`, values),
  });
}

function cancelTransfer(id) {
  const item = evidenceItem(id);
  askForm({title: t('evidence.cancel') + ' ' + esc(item.number), save: t('evidence.cancel'), done: t('evidence.cancelled'), fields: [{name: 'reason', label: 'move.reason', type: 'textarea'}],
    send: values => postJson(`/evidence/${id}/transfers/${item.transferId}/cancel`, values)});
}

function withdrawEvidence(id) {
  askForm({title: t('evidence.withdraw') + ' ' + esc(evidenceItem(id).number), save: t('evidence.withdraw'), done: t('evidence.withdrawn'), note: `<p class="field-hint">${t('evidence.withdraw.note')}</p>`,
    fields: [{name: 'reason', label: 'move.reason', type: 'textarea'}], send: values => postJson(`/evidence/${id}/withdraw`, values)});
}
