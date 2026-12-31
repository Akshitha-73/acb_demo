/* Old cases from an Excel or CSV file (RFP Module 8), for administrators. Uses $, esc, api, head, button, dialog and toast from app.js, askForm and postJson from workflow.js,
   and t and named from labels.js. The server reads the file and checks every row. Nothing is imported before the button is pressed. */

/** The file on screen, or null. */
let oldCases = null;

async function migration() {
  cache.migration = await api('/migration');
  const waiting = cache.migration.imports.find(x => x.status === 'open');
  oldCases = waiting ? await api('/migration/' + waiting.id) : null;
  if (view === 'migration') drawMigration();
}

const importField = code => t('import.field.' + code);

function drawMigration() {
  const {imports} = cache.migration, past = imports.filter(x => x.status !== 'open');
  $('#content').innerHTML = head(t('menu.migration'), t('import.sub'), button(t('import.sample'), "location.href='/api/migration/sample'")) + `
    ${oldCases ? importSteps() : `<div class="panel page-part"><h2>${t('import.step.file')}</h2><p class="field-hint">${t('import.file.sub')}</p>
      <form class="template-form" onsubmit="event.preventDefault();uploadOldCases(this)"><label for="importFile">${t('import.file')}<input class="input" id="importFile" name="file" type="file" accept=".xlsx,.csv" required></label><button class="btn primary">${t('import.upload')}</button></form><p class="field-error" id="importProblem" role="alert" hidden></p></div>`}
    <div class="panel page-part"><h2>${t('import.past')}</h2>${past.length ? `<div class="table-wrap"><table class="report-table"><thead><tr><th>${t('import.file')}</th><th>${t('import.when')}</th><th class="right">${t('import.read')}</th><th class="right">${t('import.imported')}</th><th class="right">${t('import.leftOut')}</th><th>${t('import.state')}</th><th></th></tr></thead><tbody>
      ${past.map(x => `<tr><td>${esc(x.fileName)}<br><small>${esc(x.by)}</small></td><td>${esc(x.at)}</td><td class="right">${x.rowsRead}</td><td class="right">${x.rowsImported}</td><td class="right">${x.rowsRead - x.rowsImported}</td>
        <td>${t('import.state.' + x.status)}${x.undoneAt ? `<br><small>${esc(x.undoneAt)} · ${esc(x.undoReason)}${x.stillThere ? '<br>' + t('import.kept', {n: x.stillThere}) : ''}</small>` : ''}</td><td>${x.status === 'imported' ? button(t('import.undo'), `undoOldCases('${esc(x.id)}')`, 'btn small') : ''}</td></tr>`).join('')}</tbody></table></div>` : `<p class="field-hint">${t('import.none')}</p>`}</div>`;
}

function importSteps() {
  const x = oldCases, used = Object.values(x.columns);
  const choice = f => `<tr><td><label for="col-${f.code}">${importField(f.code)}${f.required ? ' <b aria-hidden="true">*</b>' : ''}</label></td><td><select class="input" id="col-${f.code}" onchange="matchColumn('${f.code}',this.value)"><option value="">${t(f.required ? 'hint.choose' : 'import.notInFile')}</option>${x.headings.map((h, i) => `<option value="${i}" ${x.columns[f.code] === i ? 'selected' : ''} ${used.includes(i) && x.columns[f.code] !== i ? 'disabled' : ''}>${esc(h)}</option>`).join('')}</select></td>
    <td>${esc(x.columns[f.code] == null ? '' : x.examples.map(l => l[x.columns[f.code]]).filter(Boolean).slice(0, 2).join(' · ').slice(0, 90))}</td></tr>`;
  const left = x.headings.filter((h, i) => !used.includes(i));
  return `<div class="panel page-part"><div class="part-head"><h2>${t('import.step.columns')}</h2>${button(t('import.discard'), 'discardOldCases()')}</div><p class="field-hint">${esc(x.fileName)}. ${t('import.columns.sub')}</p>
      <div class="table-wrap"><table class="import-columns"><thead><tr><th>${t('import.inAcms')}</th><th>${t('import.inFile')}</th><th>${t('import.example')}</th></tr></thead><tbody>${cache.migration.fields.map(choice).join('')}</tbody></table></div>${left.length ? `<p class="field-hint">${t('import.unused')}: ${esc(left.join(', '))}</p>` : ''}</div>
    <div class="panel page-part"><h2>${t('import.step.check')}</h2>${x.missing.length ? `<p class="reg-note plain">${t('import.missing')}: ${x.missing.map(importField).join(', ')}</p>` : importCheck(x)}</div>`;
}

function importCheck(x) {
  const lines = new Set(x.mistakes.map(m => m.line)).size;
  return `<div class="report-totals"><div><span>${t('import.read')}</span><strong>${x.rows}</strong></div><div><span>${t('import.ready')}</span><strong>${x.ready}</strong></div><div><span>${t('import.withMistakes')}</span><strong>${lines}</strong></div></div>
    ${x.mistakes.length ? `<p class="field-hint">${t('import.mistakes.sub')}</p><div class="table-wrap"><table class="report-table"><thead><tr><th class="right">${t('import.line')}</th><th>${t('import.inAcms')}</th><th>${t('import.value')}</th><th>${t('import.problem')}</th></tr></thead><tbody>
      ${x.mistakes.slice(0, 100).map(m => `<tr><td class="right">${m.line}</td><td>${importField(m.field)}</td><td>${esc(m.value) || '–'}</td><td>${t('import.wrong.' + m.code)}</td></tr>`).join('')}</tbody></table></div>${x.mistakes.length > 100 ? `<p class="field-hint">${t('import.mistakes.more', {n: x.mistakes.length - 100})}</p>` : ''}` : ''}
    <div class="flow-actions">${x.mistakes.length ? button(t('import.mistakes.download'), 'downloadMistakes()') : ''}${x.ready ? button(t('import.run', {n: x.ready}), 'askImport()', 'btn primary') : ''}</div>`;
}

async function uploadOldCases(form) {
  const file = form.elements.file.files[0], problem = $('#importProblem'), data = new FormData();
  if (!file) return;
  data.append('file', file);
  problem.hidden = true;
  form.querySelector('button').disabled = true;
  try {
    oldCases = await api('/migration', {method: 'POST', body: data});
    drawMigration();
  } catch (e) {
    problem.textContent = e.message;
    problem.hidden = false;
    form.querySelector('button').disabled = false;
  }
}

async function matchColumn(code, at) {
  const columns = {...oldCases.columns};
  if (at === '') delete columns[code]; else columns[code] = Number(at);
  try {
    oldCases = await postJson(`/migration/${oldCases.id}/columns`, columns, 'PUT');
  } catch (e) { toast(e.message); }
  drawMigration();
  document.getElementById('col-' + code)?.focus();
}

function askImport() {
  const x = oldCases, lines = new Set(x.mistakes.map(m => m.line)).size;
  dialog(t('import.run', {n: x.ready}), `<p>${t('import.ask', {n: x.ready})}</p>${lines ? `<p>${t('import.ask.leftOut', {n: lines})}</p>` : ''}<p class="field-hint">${t('import.ask.note')}</p>`, button(t('action.cancel'), 'closeDialog()') + `<button class="btn primary" onclick="importNow(this)">${t('import.now')}</button>`);
}

async function importNow(at) {
  at.disabled = true;
  try {
    const done = await postJson(`/migration/${oldCases.id}/import`, {ready: oldCases.ready});
    closeDialog();
    toast(t('import.done', {n: done.imported, left: done.leftOut}));
  } catch (e) {
    closeDialog();
    toast(e.message);
  }
  await migration();
}

async function discardOldCases() {
  try {
    await api('/migration/' + oldCases.id, {method: 'DELETE'});
    toast(t('import.discarded'));
  } catch (e) { toast(e.message); }
  await migration();
}

function undoOldCases(id) {
  const x = cache.migration.imports.find(i => i.id === id);
  askForm({title: t('import.undo'), save: t('import.undo'), done: t('import.undone'), note: `<p>${t('import.undo.ask', {n: x.rowsImported})}</p><p class="field-hint">${t('import.undo.note')}</p>`, fields: [{name: 'reason', label: 'move.reason', type: 'textarea'}],
    send: values => postJson(`/migration/${id}/undo`, values), after: () => migration()});
}

/** A value that a spreadsheet would run as a formula gets an apostrophe. */
function downloadMistakes() {
  const cell = v => `"${(/^[=+\-@\t]/.test(v) ? "'" + v : v).replaceAll('"', '""')}"`;
  const lines = [[t('import.line'), t('import.inAcms'), t('import.value'), t('import.problem')], ...oldCases.mistakes.map(m => [String(m.line), importField(m.field), m.value, t('import.wrong.' + m.code)])];
  const link = Object.assign(document.createElement('a'), {href: URL.createObjectURL(new Blob(['\uFEFF' + lines.map(l => l.map(cell).join(',')).join('\r\n')], {type: 'text/csv'})), download: 'acms-import-mistakes.csv'});
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}
