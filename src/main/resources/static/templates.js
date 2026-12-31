/* Word templates for documents: a person's own ones, and the default ones that an administrator manages. Uses $, esc, api, head, button, dialog and toast from app.js,
   postJson from workflow.js, paperCaseField, PAPER_PILL and startPaper from drafting.js, and t from labels.js. The server checks every file, and says which fields it cannot fill. */
const TEMPLATE_TYPES = ['press_note', 'witness_notice', 'enquiry_report', 'government_letter', 'chargesheet_draft', 'other_document'];

/** base: the address of the templates on screen. back: what the back button does. */
let shelf = null;

/** The administrator's page. */
async function templatesPage() {
  shelf = {base: '/default-templates', type: 'press_note'};
  await drawTemplates();
}

/** An officer's own templates. type: the kind of document that is being started, or nothing. */
async function openMyTemplates(type, back = "setView('creation')") {
  shelf = {base: '/templates', type: type || 'press_note', back};
  setPage('myTemplates', 'creation');
  $('#crumbName').textContent = t('template.mine');
  $('#content').innerHTML = head(t('template.mine'), t('app.loading'));
  try { await drawTemplates(); } catch (e) { $('#content').innerHTML = head(t('template.mine'), '', button(t('action.back'), back)) + `<div class="panel">${esc(e.message)}</div>`; }
}

const templateIssue = (code, field) => t('template.issue.' + code, {field: /^\{\{/.test(field) ? field : `{{${field}}}`});

async function drawTemplates() {
  const mine = shelf, own = mine.base === '/templates', [list, fields] = await Promise.all([api(mine.base).then(x => own ? x.mine : x), api(`${mine.base}/fields?type=${mine.type}`)]);
  if (shelf !== mine || !['templates', 'myTemplates'].includes(view)) return;
  mine.list = list;
  $('#content').innerHTML = head(t(own ? 'template.mine' : 'menu.templates'), t(own ? 'template.mine.sub' : 'template.defaults.sub'), own ? button(t('action.back'), mine.back) : '')
    + `<div class="panel page-part"><h2>${t('template.upload')}</h2><p class="field-hint">${t('template.upload.sub')}</p>
      <form class="template-form" onsubmit="event.preventDefault();uploadTemplate(this)"><label for="templateType">${t('template.kind')}<select class="input" id="templateType" name="type" onchange="shelf.type=this.value;drawTemplateFields()">${TEMPLATE_TYPES.map(x => `<option value="${x}" ${x === mine.type ? 'selected' : ''}>${t('paper.type.' + x)}</option>`).join('')}</select></label>
        <label for="templateName">${t('template.name')}<input class="input" id="templateName" name="title" maxlength="100"></label><label for="templateFile">${t('template.file')}<input class="input" id="templateFile" name="file" type="file" accept=".docx"></label><button class="btn primary">${t('template.send')}</button></form>
      <div id="templateProblem" role="alert"></div>
      <details class="figure-change" id="templateFields"><summary>${t('template.fields')}</summary><div id="templateFieldList">${templateFields(fields)}</div></details></div>
    <div class="panel page-part"><h2>${t(own ? 'template.list.mine' : 'template.list.defaults')} (${list.length})</h2><p class="field-hint">${t('template.format')}</p>${list.length ? `<div class="table-wrap"><table><thead><tr><th>${t('template.name')}</th><th>${t('template.kind')}</th><th>${t('template.version')}</th><th>${t('template.changed')}</th><th></th></tr></thead><tbody>
      ${list.map(x => `<tr><td><b>${esc(x.name)}</b></td><td>${t('paper.type.' + x.type)}</td><td>${esc(x.version)}</td><td>${esc(x.time)}</td><td class="template-actions">${button(t('action.open'), `openTemplate('${esc(x.id)}')`, 'btn small')}${button(t('template.download'), `downloadTemplate('${esc(x.id)}')`, 'btn small')}${button(t('template.delete'), `deleteTemplate('${esc(x.id)}')`, 'btn small')}</td></tr>`).join('')}</tbody></table></div>` : `<p class="field-hint">${t('template.none')}</p>`}</div>`;
}

const templateFieldName = f => f.label === 'ai' ? t('template.field.ai', {text: f.text}) : paperCaseField(f.label);

function templateFields(fields) {
  return `<p class="field-hint">${t('template.fields.sub')}</p><div class="table-wrap template-fields"><table><thead><tr><th>${t('template.field')}</th><th>${t('template.field.meaning')}</th></tr></thead><tbody>${fields.map(f => `<tr><td><code>{{${esc(f.code)}}}</code></td><td>${templateFieldName(f)}</td></tr>`).join('')}</tbody></table></div>`;
}

async function drawTemplateFields() {
  const mine = shelf, type = mine.type;
  try {
    const fields = await api(`${mine.base}/fields?type=${type}`);
    if (shelf === mine && mine.type === type && $('#templateFieldList')) $('#templateFieldList').innerHTML = templateFields(fields);
  } catch (e) { toast(e.message); }
}

/** The list of what is wrong with a file, or the one message. */
function templateProblem(e) {
  if (e.errors?.name) return `<p class="reg-note bad">${t('template.name')}: ${t('error.' + e.errors.name)}</p>`;
  return `<div class="reg-note bad">${e.errors ? `<b>${t('template.issues')}</b><ul>${Object.entries(e.errors).map(([field, code]) => `<li>${esc(templateIssue(code, field))}</li>`).join('')}</ul>` : esc(e.message)}</div>`;
}

async function uploadTemplate(form) {
  const body = new FormData(), file = form.elements.file.files[0], send = form.querySelector('button');
  body.append('type', form.elements.type.value);
  body.append('name', form.elements.title.value || (file?.name || '').replace(/\.docx$/i, ''));
  if (file) body.append('file', file);
  send.disabled = true;
  $('#templateProblem').innerHTML = '';
  try {
    const made = await api(shelf.base, {method: 'POST', body});
    await drawTemplates();
    toast(t('template.uploaded'));
    showTemplate(made);
  } catch (e) {
    $('#templateProblem').innerHTML = templateProblem(e);
    if (e.errors) $('#templateFields').open = true;
  } finally { send.disabled = false; }
}

async function openTemplate(id) {
  try { showTemplate(await api(`${shelf.base}/${id}`)); } catch (e) { toast(e.message); }
}

async function showTemplate(x) {
  let fields = [];
  if (x.suggestions.length) try { fields = await api(`${shelf.base}/fields?type=${x.type}`); } catch (e) { return toast(e.message); }
  if ($('#modal').open) closeDialog();
  const choices = value => fields.map(f => `<option value="${esc(f.code)}" ${f.code === value ? 'selected' : ''}>${templateFieldName(f)}</option>`).join('');
  dialog(esc(x.name), `<p class="field-hint">${t('paper.type.' + x.type)} · ${t('template.version')} ${esc(x.version)}</p>
    ${x.fields.length ? `<h3 class="record-title">${t('template.found')}</h3><p class="template-found">${x.fields.map(f => `<code>{{${esc(f)}}}</code>`).join(' ')}</p>` : `<p class="reg-note">${t(x.suggestions.length ? 'template.noFields' : 'template.noFields.none')}</p>`}
    ${x.suggestions.length ? `<h3 class="record-title">${t('template.suggest')}</h3><p class="field-hint">${t('template.suggest.sub')}</p><div id="templatePlaces">${x.suggestions.map(s => `<div class="template-place"><label class="tick"><input type="checkbox" data-at="${Number(s.at)}" ${s.chosen ? 'checked' : ''}><span>${esc(s.before)}</span></label><select class="input" aria-label="${esc(t('template.suggest.field', {text: s.before}))}">${choices(s.field)}</select></div>`).join('')}</div>${button(t('template.suggest.save'), `confirmPlaces('${esc(x.id)}')`, 'btn primary')}` : ''}
    <h3 class="record-title">${t('template.newVersion')}</h3><p class="field-hint">${t('template.newVersion.sub')}</p><form class="template-form" onsubmit="event.preventDefault();uploadTemplateVersion(this,'${esc(x.id)}')"><label for="versionFile">${t('template.file')}<input class="input" id="versionFile" name="file" type="file" accept=".docx"></label><button class="btn">${t('template.send')}</button></form><div id="versionProblem" role="alert"></div>
    <h3 class="record-title">${t('paper.versions')}</h3><ul class="work-list">${x.versions.map(v => `<li><div class="work-main"><b>${t('paper.version', {n: v.no})}</b> · ${esc(v.fileName)}<br><small>${esc(v.author)} · ${esc(v.time)}</small></div><div class="work-actions">${button(t('template.download'), `downloadTemplate('${esc(x.id)}',${Number(v.no)})`, 'btn small')}</div></li>`).join('')}</ul>`, button(t('action.close'), 'closeDialog()', 'btn primary'));
}

async function confirmPlaces(id) {
  const places = [...document.querySelectorAll('#templatePlaces .template-place')].filter(x => x.querySelector('input').checked).map(x => ({at: Number(x.querySelector('input').dataset.at), field: x.querySelector('select').value}));
  try {
    const x = await postJson(`${shelf.base}/${id}/places`, {places}, 'PUT');
    toast(t('template.places.saved', {n: places.length}));
    showTemplate(x);
  } catch (e) { $('#versionProblem').innerHTML = templateProblem(e); }
}

async function uploadTemplateVersion(form, id) {
  const body = new FormData(), file = form.elements.file.files[0];
  if (file) body.append('file', file);
  $('#versionProblem').innerHTML = '';
  try {
    const x = await api(`${shelf.base}/${id}/versions`, {method: 'POST', body});
    await drawTemplates();
    toast(t('template.uploaded'));
    showTemplate(x);
  } catch (e) { $('#versionProblem').innerHTML = templateProblem(e); }
}

function deleteTemplate(id) {
  dialog(t('template.delete'), `<p>${esc(t('template.delete.ask', {name: shelf.list.find(x => x.id === id).name}))}</p>`, button(t('action.cancel'), 'closeDialog()') + button(t('template.delete'), `deleteTemplateNow('${id}')`, 'btn primary'));
}

async function deleteTemplateNow(id) {
  try {
    await api(`${shelf.base}/${id}`, {method: 'DELETE'});
    closeDialog();
    await drawTemplates();
    toast(t('template.deleted'));
  } catch (e) { toast(e.message); }
}

async function downloadTemplate(id, version) {
  try {
    const r = await fetch(`${API}${shelf.base}/${id}/file${version ? '?version=' + version : ''}`);
    if (!r.ok) throw Error(t('paper.file.failed'));
    const link = Object.assign(document.createElement('a'), {href: URL.createObjectURL(await r.blob()), download: decodeURIComponent(r.headers.get('Content-Disposition')?.match(/filename\*=UTF-8''([^;]+)/)?.[1] || 'template.docx')});
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 10000);
  } catch (e) { toast(e.message); }
}

/* ---------- Choosing one for a new document, and the document itself ---------- */

function templateChoice(list) {
  const n = cache.newPaper, line = (id, name, sub) => `<label class="tick"><input type="radio" name="paperTemplate" value="${esc(id)}" ${id === (n.template || '') ? 'checked' : ''} onchange="cache.newPaper.template=this.value"><span>${esc(name)}<small>${esc(sub)}</small></span></label>`;
  if (![...list.defaults, ...list.mine].some(x => x.id === n.template)) n.template = '';
  return `<fieldset><legend>${t('template.layout')}</legend><p class="field-hint">${t('template.layout.sub')}</p>${line('', t('template.layout.plain'), t('template.layout.plain.sub'))}
    ${list.defaults.map(x => line(x.id, x.name, t('template.format'))).join('')}${list.mine.map(x => line(x.id, x.name, t('template.layout.mine', {n: x.version}))).join('')}
    <p><button type="button" class="text-link" onclick="openMyTemplates('${n.type}','newPaper()')">${t('template.manage')}</button></p></fieldset>`;
}

/** Only for a document with a template: how its layout is changed. */
function paperLayoutPart() {
  return `<h3 class="record-title">${t('template.document')}</h3><p class="field-hint">${esc(t('template.document.sub', {name: paper.page.template}))}</p>${paper.page.canEdit ? `<form class="template-form" onsubmit="event.preventDefault();uploadPaperFile(this)"><label for="paperWord">${t('template.document.file')}<input class="input" id="paperWord" name="file" type="file" accept=".docx"></label><button class="btn">${t('template.document.send')}</button></form><div id="paperWordProblem" role="alert"></div>` : ''}`;
}

async function uploadPaperFile(form) {
  const mine = paper, body = new FormData(), file = form.elements.file.files[0];
  $('#paperWordProblem').innerHTML = '';
  if (!file) return $('#paperWordProblem').innerHTML = `<p class="reg-note bad">${t('message.template_choose_file')}</p>`;
  if (!await savePaper()) return;
  body.append('file', file);
  body.append('revision', mine.revision);
  form.querySelector('button').disabled = true;
  try {
    const found = await api(`/drafts/${mine.id}/file`, {method: 'POST', body});
    if (paper !== mine) return;
    await loadPaper();
    paper.found = found;
    showPaperSide('check');
    toast(t('template.document.done'));
  } catch (e) {
    if ($('#paperWordProblem')) $('#paperWordProblem').innerHTML = templateProblem(e);
    form.querySelector('button').disabled = false;
  }
}

const paperShape = blocks => JSON.stringify(blocks.map(b => [b.id, b.type, b.rows?.map(r => r.length)]));

/** With a template the paragraphs are fixed. If typing joined or removed one, the text goes back to how it was. Returns whether that happened. */
function keepLayout(before) {
  if (!paper.page.template) return false;
  const now = readPaper();
  if (paperShape(now) === paperShape(before)) return false;
  paper.content = before;
  renderPaper(before.length ? {id: before[0].id} : null);
  toast(t('template.fixed'));
  return true;
}
