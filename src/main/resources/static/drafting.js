/* Documents written in the app: the documents part of the case page, starting a document, and the page of one document with its editor, AI help, checks, versions and review.
   Uses $, esc, api, head, button, dialog and toast from app.js, setPage, showCase and openEdit from registration.js, askForm and postJson from workflow.js, addEvidence from evidence.js,
   jsonLines and openDocument from chat.js, and t from labels.js. The server repeats every check, and stores only the block shapes described in Blocks.java. */

/* ---------- On the case page ---------- */

function documentsPart(c) {
  const d = c.documents;
  if (!d.items.length && !d.types.length) return '';
  const row = i => `<li><div class="work-main"><b>${esc(i.title)}</b> <span class="pill ${PAPER_PILL[i.status]}">${t('paper.status.' + i.status)}</span><br><small>${[t('paper.type.' + i.type), i.documentNo, i.author, i.updatedAt].filter(Boolean).map(esc).join(' · ')}${i.documentId ? ' ' + searchState(i.documentId) : ''}</small></div>
    <div class="work-actions">${button(t('action.open'), `openPaper('${esc(i.id)}')`)}</div></li>`;
  return `<div class="panel page-part work"><div class="part-head"><h2>${t('paper.part')} (${d.items.length})</h2>${d.types.length ? button(t('paper.create'), 'newPaper()', 'btn primary') : ''}</div>
    ${d.items.length ? `<ul class="work-list">${d.items.map(row).join('')}</ul>` : `<p class="field-hint">${t('paper.none')}</p>`}</div>`;
}

const PAPER_PILL = {draft: '', in_review: 'warn', returned: 'red', approved: 'blue'};

/* ---------- The menu page ---------- */

async function creation() {
  const d = await api('/drafts'), forMe = i => i.canDecide || i.canConfirm, waiting = d.items.filter(forMe), rest = d.items.filter(i => !forMe(i));
  const row = i => `<li><div class="work-main"><b>${esc(i.title)}</b> <span class="pill ${PAPER_PILL[i.status]}">${t('paper.status.' + i.status)}</span><br><small>${[i.caseNo, t('paper.type.' + i.type), i.documentNo, i.author, i.updatedAt].filter(Boolean).map(esc).join(' · ')}${i.documentId ? ' ' + searchState(i.documentId) : ''}</small></div>
    <div class="work-actions">${button(t('action.open'), `openPaper('${esc(i.id)}')`)}</div></li>`;
  const list = (title, items) => `<div class="panel page-part work"><h2>${t(title)} (${items.length})</h2>${items.length ? `<ul class="work-list">${items.map(row).join('')}</ul>` : `<p class="field-hint">${t('creation.none')}</p>`}</div>`;
  $('#content').innerHTML = head(t('creation.title'), t('creation.sub'), button(t('template.mine'), 'openMyTemplates()')) + `<div class="panel work"><h2 class="record-title">${t('creation.new')}</h2>${d.cases.length ? `<label class="field-hint" for="creationCase">${t('creation.case')}</label>
    <form class="search-row" onsubmit="event.preventDefault();startPaper($('#creationCase').value)"><select class="input" id="creationCase" required><option value="">${t('hint.choose')}</option>${d.cases.map(c => `<option value="${esc(c.id)}">${esc([c.caseNo, named(c.type), c.summary].filter(Boolean).join(' · '))}</option>`).join('')}</select><button class="btn primary">${t('paper.create')}</button></form>` : `<p class="field-hint">${t('creation.noCases')}</p>`}</div>`
    + (waiting.length ? list('creation.waiting', waiting) : '') + list('creation.documents', rest);
  showSearchStates();
}

/** The same steps as "Create document" on the case page. */
async function startPaper(id) {
  let c;
  try { c = await api('/cases/' + id); } catch (e) { return toast(e.message); }
  if (!c.documents.types.length) return toast(t('message.cannot_write_documents'));
  casePage = {id, returnTo: {view: 'creation'}, data: c};
  newPaper();
}

/* ---------- Starting a document ---------- */

/** What the user has typed stays in cache.newPaper, so it is still there after they added a missing detail to the case. */
function newPaper() {
  const c = casePage.data;
  if (cache.newPaper?.caseId !== c.caseId) cache.newPaper = {caseId: c.caseId, type: '', title: '', request: '', documents: new Set(), evidence: new Set()};
  if (!c.documents.types.includes(cache.newPaper.type)) cache.newPaper.type = '';
  setPage('newPaper', 'cases/' + c.caseId);
  $('#crumbName').textContent = t('paper.create');
  $('#content').innerHTML = head(t('paper.create'), esc(c.caseNo) + ' · ' + esc(named(c.category)), button(t('paper.back'), `showCase('${esc(c.caseId)}')`)) + `<div class="panel reg-form">
    <fieldset><legend>${t('paper.which')}</legend><div class="type-grid">${c.documents.types.map(type => `<label class="type-card"><input type="radio" name="paperType" value="${type}" ${type === cache.newPaper.type ? 'checked' : ''} onchange="choosePaperType(this.value)"><b>${t('paper.type.' + type)}</b><small>${t('paper.about.' + type)}</small></label>`).join('')}</div>
      <p class="field-hint">${t('paper.types.note')}</p></fieldset>
    <div id="paperRest"></div></div>`;
  if (cache.newPaper.type) choosePaperType(cache.newPaper.type);
}

async function choosePaperType(type) {
  const n = cache.newPaper, box = $('#paperRest');
  if (!n.title || n.title === labelIn('en', 'paper.type.' + n.type)) n.title = labelIn('en', 'paper.type.' + type);
  n.type = type;
  let o, layouts;
  try { [o, layouts] = await Promise.all([api(`/cases/${n.caseId}/draft-options?type=${type}`), api('/templates?type=' + type)]); } catch (e) { return box.innerHTML = `<p class="reg-note bad" role="alert">${esc(e.message)}</p>`; }
  if (n !== cache.newPaper || n.type !== type || !box.isConnected) return;
  const missing = o.checklist.filter(x => !x.present).length;
  const line = x => `<li class="${x.present ? 'ok' : ''}"><i aria-hidden="true">${x.present ? icon('check') : '!'}</i><div><b>${paperCaseField(x.code)}</b><small>${t(x.present ? 'paper.available' : 'paper.missing')}</small></div>${!x.present && o.canEditCase ? `<button type="button" class="text-link" onclick="fixPaperDetail('${x.link}')">${t('paper.fix.' + x.link)}</button>` : ''}</li>`;
  const pick = (kind, x, title, sub, off) => `<label class="tick ${off ? 'off-choice' : ''}"><input type="checkbox" ${off ? 'disabled' : n[kind].has(x.id) ? 'checked' : ''} onchange="pickPaperSource('${kind}','${esc(x.id)}',this.checked)"><span>${esc(title)}<small>${esc(sub)}</small></span></label>`;
  const none = `<p class="field-hint">${t('record.none')}</p>`;
  box.innerHTML = `<fieldset><legend>${t('paper.checklist')}</legend><p class="field-hint">${missing ? t('paper.checklist.missing', {n: missing}) : t('paper.checklist.complete')}</p><ul class="checklist paper-checklist">${o.checklist.map(line).join('')}</ul></fieldset>
    ${templateChoice(layouts)}
    <fieldset><legend>${t('paper.sources')}</legend><p class="field-hint">${t('paper.sources.note')}</p>
      <h3 class="record-title">${t('paper.sources.documents')}</h3>${o.documents.map(d => pick('documents', d, d.title, d.readable ? d.date : t('paper.unreadable'), !d.readable)).join('') || none}
      <h3 class="record-title">${t('paper.sources.evidence')}</h3>${o.evidence.map(e => pick('evidence', e, [e.number, named(e.type)].filter(Boolean).join(' · '), e.description || '')).join('') || none}</fieldset>
    <div class="field"><label for="paperTitle">${t('paper.title')} <b aria-hidden="true">*</b></label><input class="input" id="paperTitle" maxlength="150" value="${esc(n.title)}" oninput="cache.newPaper.title=this.value"><p class="field-error" id="pe-title" hidden></p></div>
    <div class="field"><label for="paperRequest">${t('paper.request')} ${type === 'other_document' ? '<b aria-hidden="true">*</b>' : `<small>(${t('hint.optional')})</small>`}</label><textarea class="input" id="paperRequest" maxlength="1000" rows="4" placeholder="${t('paper.request.example')}" oninput="cache.newPaper.request=this.value">${esc(n.request)}</textarea><p class="field-hint">${t('paper.request.note')}</p><p class="field-error" id="pe-request" hidden></p></div>
    <p class="reg-note bad" id="paperProblem" role="alert" hidden></p><div class="reg-actions">${button(t('paper.start'), 'createPaper(this)', 'btn primary')}</div>`;
}

const pickPaperSource = (kind, id, on) => on ? cache.newPaper[kind].add(id) : cache.newPaper[kind].delete(id);

async function fixPaperDetail(link) {
  const id = cache.newPaper.caseId;
  if (link === 'edit') return openEdit(id);
  await showCase(id);
  if (link === 'evidence' && casePage.data?.evidence.canAdd) addEvidence();
}

async function createPaper(at) {
  const n = cache.newPaper;
  at.disabled = true;
  try {
    const {id} = await postJson(`/cases/${n.caseId}/drafts`, {type: n.type, template: n.template || null, title: n.title, request: n.request, documents: [...n.documents], evidence: [...n.evidence]});
    cache.newPaper = null;
    openPaper(id);
  } catch (e) {
    for (const name of ['title', 'request']) {
      const out = $('#pe-' + name), problem = e.errors?.[name];
      out.hidden = !problem;
      out.textContent = problem ? t('error.' + problem) : '';
    }
    $('#paperProblem').hidden = !!(e.errors?.title || e.errors?.request);
    $('#paperProblem').textContent = e.message;
    at.disabled = false;
  }
}

/** The name of a case detail. Most are fields of the registration form. */
function paperCaseField(code) {
  for (const key of ['paper.field.' + code, 'field.' + code]) if (LABELS.en[key]) return t(key);
  return esc(code);
}

/* ---------- One document ---------- */

/** id, page: the answer of the server, content: the blocks, revision, aiText: the text of each AI sentence, undo and redo, dirty, saving, stopped: saving is not possible any more, ai: the running AI work, tab. */
let paper = null;

async function openPaper(id) {
  if (!leaveForm()) return;
  if ($('#modal').open) closeDialog();
  setPage('paper', 'drafts/' + id);
  $('#crumbName').textContent = t('paper.one');
  $('#content').innerHTML = head(t('paper.one'), '', button(t('action.close'), "setView('creation')"));
  const mine = paper = {id, page: null, content: [], revision: 0, aiText: {}, undo: [], redo: [], dirty: false, saving: null, ai: null, tab: null, found: null, blanks: []};
  try { await loadPaper(); } catch (e) {
    if (paper === mine) $('#content').innerHTML = head(t('paper.one'), '', button(t('action.close'), "setView('creation')")) + `<div class="panel">${esc(e.message)}</div>`;
  }
}

/** Reads the document again and draws the page. */
async function loadPaper() {
  const mine = paper, p = await api('/drafts/' + mine.id);
  if (paper !== mine) return;
  Object.assign(mine, {page: p, content: p.content, revision: p.revision, aiText: {}, undo: [], redo: [], dirty: false, stopped: false, found: null, blanks: []});
  for (const block of p.content) for (const runs of paperParts(block)) for (const [ai, text] of paperSentences(runs)) mine.aiText[ai] = text;
  mine.tab = p.canEdit ? 'ai' : p.canDecide ? 'comments' : 'info';
  drawPaper();
}

function drawPaper() {
  const p = paper.page, edit = p.canEdit;
  const actions = button(t('paper.back'), `showCase('${esc(p.caseId)}')`) + button('Word', "paperFile('docx',this)") + button('PDF', "paperFile('pdf',this)")
    + (edit ? button(t('paper.send'), 'sendPaper()', 'btn primary') : '') + (p.canDecide ? button(t('paper.return'), "decidePaper('return')") + button(t('paper.approve'), "decidePaper('approve')", 'btn primary') : '');
  const tool = (label, name, fn) => `<button type="button" class="tool" title="${t(name)}" aria-label="${t(name)}" onclick="${fn}">${label}</button>`;
  const word = (name, fn) => `<button type="button" class="tool" onclick="${fn}">${t(name)}</button>`;
  // The paragraphs of a Word template are fixed, so only the text tools are left.
  const free = !p.template;
  $('#content').innerHTML = head(edit ? `<input class="paper-title" id="paperName" maxlength="150" aria-label="${t('paper.title')}" value="${esc(p.title)}">` : esc(p.title), `${t('paper.type.' + p.type)} · ${esc(p.caseNo)}${p.documentNo ? ' · ' + esc(p.documentNo) : ''}`, actions) + paperState()
    + `<div class="paper-page"><section class="panel paper-sheet">${edit ? `<div class="paper-tools" role="toolbar" aria-label="${t('paper.tools')}">
        ${tool(icon('undo'), 'paper.undo', 'undoPaper()')}${tool(icon('redo'), 'paper.redo', 'redoPaper()')}<i></i>${tool('<b>B</b>', 'paper.bold', "document.execCommand('bold');paperTyped()")}${free ? word('paper.heading', "paperBlockType('heading')") + word('paper.text', "paperBlockType('paragraph')") + word('paper.list', "paperBlockType('list')") + word('paper.table', 'paperTable()') : ''}
        <span id="tableTools" hidden>${word('paper.row.add', "changePaperTable('row',1)")}${word('paper.row.remove', "changePaperTable('row',-1)")}${word('paper.column.add', "changePaperTable('column',1)")}${word('paper.column.remove', "changePaperTable('column',-1)")}</span>
        <i></i>${word('paper.rewrite', "changePaperText('rewrite')")}${word('paper.shorten', "changePaperText('shorten')")}${word('paper.expand', "changePaperText('expand')")}</div>` : ''}
      <div id="paper" class="paper-text" ${edit ? `contenteditable="true" role="textbox" aria-multiline="true" spellcheck="true" aria-label="${t('paper.one')}"` : ''}></div>${paperSign()}</section>
    <aside class="panel paper-side"><div class="page-tabs paper-tabs" role="group" aria-label="${t('paper.help')}">${(edit ? ['ai', 'sources', 'check', 'comments', 'info'] : p.canDecide ? ['comments', 'sources', 'check', 'info'] : p.status === 'approved' ? ['info', 'sources'] : ['comments', 'sources', 'info']).map(x => `<button data-side="${x}" onclick="showPaperSide('${x}')">${t('paper.side.' + x)}</button>`).join('')}</div><div id="paperSide"></div></aside></div>`;
  // A click on a tool must not take the selection away from the text.
  $('.paper-tools')?.addEventListener('mousedown', e => e.preventDefault());
  renderPaper();
  const box = $('#paper');
  box.addEventListener('click', paperClicked);
  if (edit) {
    box.addEventListener('beforeinput', paperBeforeInput);
    box.addEventListener('input', () => paperTyped(true));
    box.addEventListener('keydown', paperKey);
    box.addEventListener('paste', e => { e.preventDefault(); insertPaperText(e.clipboardData.getData('text/plain')); });
    box.addEventListener('drop', e => e.preventDefault());
    $('#paperName').addEventListener('input', () => { paper.page.title = $('#paperName').value; paperChanged(); });
  }
  showPaperSide(paper.tab);
}

/** The line above the text: what state the document is in, and what happens next. */
function paperState() {
  const p = paper.page, who = {name: p.reviewer || p.nextReviewer || '', by: p.decidedBy || '', time: p.decidedAt || p.sentAt || ''};
  const text = p.status === 'approved' ? 'paper.state.approved' : p.status === 'in_review' ? p.canDecide ? 'paper.state.review' : 'paper.state.sent' : p.status === 'returned' ? 'paper.state.returned' : p.nextReviewer ? 'paper.state.draft' : 'paper.state.nobody';
  return `<div class="reg-note paper-state ${p.status === 'approved' ? 'good' : p.status === 'returned' ? '' : 'plain'}"><span><b>${t('paper.status.' + p.status)}.</b> ${esc(t(text, who))}${p.decisionComments ? `<br><b>${t('paper.comments.general')}:</b> ${esc(p.decisionComments)}` : ''}</span><span id="paperSaved" role="status">${p.canEdit ? t('paper.saved') : ''}</span></div>`;
}

/* ---------- Who signs ---------- */

/** Under the text: the name and rank that will be printed, or what is still needed for that. */
function paperSign() {
  const s = paper.page.signatory, name = p => esc([p.name, p.rank].filter(Boolean).join(', ')), who = {name: s.chosen?.name || ''};
  if (paper.page.status === 'approved') return s.printed ? `<div class="paper-sign"><p class="sign-name">${esc(s.printed).replaceAll('\n', '<br>')}</p></div>` : '';
  const state = `<p class="field-hint" id="signState">${esc(t('paper.sign.' + s.state, who))} ${t('paper.sign.note')}</p>`;
  return `<div class="paper-sign">${s.canChoose ? `<div class="field"><label for="signatory">${t('paper.sign')} <b aria-hidden="true">*</b></label><select class="input" id="signatory" aria-describedby="signState" onchange="choosePaperSignatory(this)"><option value="">${t('paper.sign.choose')}</option>${s.options.map(p => `<option value="${esc(p.id)}" ${p.id === s.chosen?.id ? 'selected' : ''}>${name(p)}</option>`).join('')}</select></div>`
    : s.chosen ? `<p class="sign-name">${name(s.chosen)}</p>` : ''}${s.canChoose && !s.options.length ? `<p class="reg-note bad">${t('paper.sign.nobody')}</p>` : state}${s.canConfirm ? button(t('paper.sign.confirm'), 'confirmPaperSignatory()', 'btn primary') : ''}</div>`;
}

async function choosePaperSignatory(select) {
  if (!select.value) return select.value = paper.page.signatory.chosen?.id || '';
  if (paper.page.canEdit && !await savePaper()) return;
  try {
    await postJson(`/drafts/${paper.id}/signatory`, {user: select.value}, 'PUT');
    await loadPaper();
    $('#signatory')?.focus();
  } catch (e) { toast(e.message); select.value = paper.page.signatory.chosen?.id || ''; }
}

function confirmPaperSignatory() {
  dialog(t('paper.sign.confirm'), `<p>${t('paper.sign.confirm.text')}</p><p class="field-hint">${t('paper.sign.note')}</p><p class="reg-note bad" id="paperProblem" role="alert" hidden></p>`,
    button(t('action.cancel'), 'closeDialog()') + button(t('paper.sign.confirm'), "paperAction('/signatory/confirm',{},'paper.sign.confirmed')", 'btn primary'));
}

/* ---------- Blocks to HTML and back ---------- */

/** Not crypto.randomUUID: browsers leave that out when the address is neither HTTPS nor localhost. */
const paperId = () => 'b' + [...crypto.getRandomValues(new Uint8Array(6))].map(x => x.toString(16).padStart(2, '0')).join('');
const paperParts = block => block.type === 'list' ? block.items : block.type === 'table' ? block.rows.flat() : [block.runs];
const paperPlain = block => paperParts(block).map(runs => runs.map(r => r.t).join('')).join('\n');
const PAPER_TAGS = {title: 'h2', heading: 'h3', paragraph: 'p'};

/** [id, text] of each AI sentence in these runs. Bold cuts a sentence into several runs. */
function paperSentences(runs) {
  const found = [];
  runs.forEach((r, i) => {
    if (!r.ai) return;
    if (i && runs[i - 1].ai === r.ai) found.at(-1)[1] += r.t;
    else found.push([r.ai, r.t]);
  });
  return found.map(([ai, text]) => [ai, text.trim()]);
}

function runsHtml(runs) {
  const html = runs.map(r => {
    // What is still open is marked, so that it is easy to find.
    let text = esc(r.t).replace(/\[\s*To be completed\b[^\]\n]*]?/gi, '<mark>$&</mark>').replace(/\{\{\s*(?:signatory|document_number)\s*}}/gi, `<mark class="late" title="${t('template.late')}">$&</mark>`).replaceAll('\n', '<br>');
    if (r.b) text = `<b>${text}</b>`;
    return r.ai ? `<span class="ai-text" data-ai="${esc(r.ai)}">${text}</span>` : text;
  }).join('');
  return html && !html.endsWith('<br>') ? html : html + '<br>'; // an empty line needs something to stand on
}

function blockHtml(b) {
  const attrs = `data-id="${esc(b.id)}" data-type="${b.type}"${b.key ? ` data-key="${esc(b.key)}"` : ''}`;
  if (b.type === 'list') return `<ul ${attrs}>${b.items.map(i => `<li>${runsHtml(i)}</li>`).join('')}</ul>`;
  if (b.type === 'table') return `<table ${attrs}><tbody>${b.rows.map(row => `<tr>${row.map(cell => `<td>${runsHtml(cell)}</td>`).join('')}</tr>`).join('')}</tbody></table>`;
  return `<${PAPER_TAGS[b.type]} ${attrs}>${runsHtml(b.runs)}</${PAPER_TAGS[b.type]}>`;
}

function renderPaper(caret) {
  $('#paper').innerHTML = paper.content.map(blockHtml).join('');
  markCommented();
  if (caret) placeCaret(caret);
}

/** The text of one element as runs. */
function readRuns(element) {
  const runs = [];
  const add = (text, at) => {
    const run = {t: text}, holder = at.closest('[data-ai]');
    if (at.closest('b,strong') && element.contains(at.closest('b,strong'))) run.b = true;
    if (holder) run.ai = holder.dataset.ai;
    const last = runs.at(-1);
    if (last && last.b === run.b && last.ai === run.ai) last.t += text; else if (text) runs.push(run);
  };
  const walk = node => {
    if (node.nodeType === 3) return add(node.data.replaceAll('\u00a0', ' '), node.parentElement);
    if (node.nodeName === 'BR') return add('\n', node.parentElement);
    if (/^(DIV|P)$/.test(node.nodeName) && node !== element && runs.length) add('\n', element);
    node.childNodes.forEach(walk);
  };
  walk(element);
  // The browser keeps a line break at the end so that the last line can be seen.
  let end = element;
  while (end.lastChild) end = end.lastChild;
  if (end.nodeName === 'BR' && runs.length) {
    runs.at(-1).t = runs.at(-1).t.slice(0, -1);
    if (!runs.at(-1).t) runs.pop();
  }
  return runs;
}

/** The page as blocks. Elements that the browser made or copied while typing get their own ID. */
function readPaper() {
  const box = $('#paper'), seen = new Set(), blocks = [];
  let loose = null;
  for (const node of [...box.childNodes]) {
    if (node.nodeType === 3 || !/^(H[1-6]|P|UL|OL|TABLE|DIV)$/.test(node.nodeName)) {
      if (!node.textContent && node.nodeName !== 'BR') continue;
      if (!loose) { loose = document.createElement('p'); node.before(loose); }
      loose.append(node);
      continue;
    }
    loose = null;
  }
  for (const el of box.children) {
    if (!el.dataset.id || seen.has(el.dataset.id)) {
      el.dataset.id = paperId();
      delete el.dataset.key;
    }
    seen.add(el.dataset.id);
    const block = {id: el.dataset.id, type: /^(UL|OL)$/.test(el.nodeName) ? 'list' : el.nodeName === 'TABLE' ? 'table' : el.nodeName === 'H2' ? 'title' : /^H/.test(el.nodeName) ? 'heading' : 'paragraph'};
    el.dataset.type = block.type;
    if (el.dataset.key) block.key = el.dataset.key;
    if (block.type === 'list') block.items = [...el.querySelectorAll('li')].map(readRuns);
    else if (block.type === 'table') block.rows = [...el.rows].map(row => [...row.cells].map(readRuns));
    else block.runs = readRuns(el);
    blocks.push(block);
  }
  return blocks;
}

/** An AI sentence that the user has changed is the user's own text: it loses its mark. The server does the same. */
function dropOldMarks() {
  for (const block of $('#paper').querySelectorAll('p,li,td,h2,h3')) {
    const marks = [...block.querySelectorAll('[data-ai]')];
    marks.forEach((mark, i) => {
      if (i && marks[i - 1].dataset.ai === mark.dataset.ai && marks[i - 1].nextSibling === mark) return;
      const group = [mark];
      while (group.at(-1).nextSibling?.dataset?.ai === mark.dataset.ai) group.push(group.at(-1).nextSibling);
      if (group.map(g => g.textContent).join('').replaceAll('\u00a0', ' ').trim() !== paper.aiText[mark.dataset.ai]) group.forEach(g => { g.className = ''; g.removeAttribute('data-ai'); });
    });
  }
}

/* ---------- Caret, undo and typing ---------- */

/** {id, part, from, to}: the selection inside one part (paragraph, list item or table cell) of one block, or null. */
function paperSelection() {
  const s = getSelection(), box = $('#paper');
  if (!s.rangeCount || !box?.contains(s.anchorNode)) return null;
  const range = s.getRangeAt(0), partOf = node => (node.nodeType === 1 ? node : node.parentElement).closest('#paper li,#paper td,#paper>p,#paper>h2,#paper>h3,#paper>div');
  const part = partOf(range.startContainer);
  if (!part) return null;
  const block = part.closest('#paper>*'), before = document.createRange(), inside = part.contains(range.endContainer);
  const length = (node, offset) => { before.selectNodeContents(part); before.setEnd(node, offset); const copy = before.cloneContents(); return copy.textContent.length + copy.querySelectorAll('br').length; };
  return {id: block.dataset.id, part: /^(LI|TD)$/.test(part.nodeName) ? [...block.querySelectorAll('li,td')].indexOf(part) : 0, from: length(range.startContainer, range.startOffset), to: inside ? length(range.endContainer, range.endOffset) : null};
}

function placeCaret({id, part = 0, from = 0, to = from}) {
  const block = $(`#paper>[data-id="${CSS.escape(id)}"]`), at = block && (block.matches('ul,table') ? block.querySelectorAll('li,td')[part] : block);
  if (!at) return;
  const find = wanted => {
    let left = wanted;
    const walker = document.createTreeWalker(at, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      if (node.nodeType === 3) { if (left <= node.length) return [node, left]; left -= node.length; }
      else if (node.nodeName === 'BR') { if (!left) return [node.parentNode, [...node.parentNode.childNodes].indexOf(node)]; left--; }
    }
    return [at, at.childNodes.length];
  };
  $('#paper').focus({preventScroll: true});
  getSelection().setBaseAndExtent(...find(from), ...find(to ?? from));
}

/** Keeps the text as it was before a change. Typing without a pause in one place is one step. typing: true, or the number of the box. */
function keepForUndo(typing) {
  const now = Date.now(), last = paper.undo.at(-1);
  if (!typing || last?.typing !== typing || now - last.time > 900) {
    paper.undo.push({content: structuredClone(paper.content), caret: paperSelection(), typing, time: now});
    if (paper.undo.length > 200) paper.undo.shift();
  } else last.time = now;
  paper.redo = [];
}

function stepPaper(from, to) {
  const step = from.pop();
  if (!step || paper.ai) return;
  to.push({content: structuredClone(paper.content), caret: paperSelection()});
  paper.content = step.content;
  renderPaper(step.caret || {id: step.content[0].id});
  paperChanged();
}
const undoPaper = () => stepPaper(paper.undo, paper.redo), redoPaper = () => stepPaper(paper.redo, paper.undo);

function paperKey(e) {
  if (!(e.ctrlKey || e.metaKey) || e.altKey) return;
  const key = e.key.toLowerCase();
  if (key === 'z' || key === 'y') {
    e.preventDefault();
    key === 'y' || e.shiftKey ? redoPaper() : undoPaper();
  } else if (key === 's') {
    e.preventDefault();
    savePaperVersion();
  } else if (key === 'i' || key === 'u') e.preventDefault(); // there is no italic or underline
}

function paperBeforeInput(e) {
  if (e.inputType === 'historyUndo' || e.inputType === 'historyRedo') return e.preventDefault();
  if (e.inputType !== 'insertParagraph') return;
  const at = paperSelection(), type = at && paper.content.find(b => b.id === at.id)?.type;
  if (type === 'list') return;
  e.preventDefault();
  if (type === 'table' || at?.to === null || paper.page.template) return document.execCommand('insertLineBreak');
  if (!at) return;
  paper.content = readPaper();
  keepForUndo();
  const index = paper.content.findIndex(b => b.id === at.id), block = paper.content[index], runs = block.runs, next = {id: paperId(), type: 'paragraph', runs: cutRuns(runs, at.to, Infinity)};
  // Enter at the start puts an empty line above, and the block keeps its place in the document.
  if (!at.from && block.runs.length) paper.content.splice(index, 0, {id: paperId(), type: 'paragraph', runs: []});
  else { block.runs = cutRuns(runs, 0, at.from); paper.content.splice(index + 1, 0, next); }
  renderPaper({id: !at.from && runs.length ? block.id : next.id});
  dropOldMarks();
  paper.content = readPaper();
  paperChanged();
}

/** After the browser has changed the text. */
function paperTyped(typing) {
  if (keepLayout(paper.content)) return;
  keepForUndo(typing);
  if (!$('#paper').children.length) {
    $('#paper').innerHTML = blockHtml({id: paperId(), type: 'paragraph', runs: []});
    placeCaret({id: $('#paper').firstChild.dataset.id});
  }
  dropOldMarks();
  paper.content = readPaper();
  paperChanged();
}

function insertPaperText(text) {
  text.replace(/\r/g, '').replace(/\n{2,}/g, '\n').replace(/\n$/, '').split('\n').forEach((line, i) => {
    if (i) document.execCommand('insertLineBreak');
    if (line) document.execCommand('insertText', false, line);
  });
}

/** The part of the runs between two positions. A sentence that is cut loses its AI mark when the text is read again. */
function cutRuns(runs, from, to) {
  const result = [];
  let at = 0;
  for (const r of runs) {
    const text = r.t.slice(Math.max(0, from - at), Math.max(0, to - at));
    if (text) result.push({...r, t: text});
    at += r.t.length;
  }
  return result;
}

/* ---------- Tools ---------- */

/** Changes the content with fn, and draws it again. */
function editPaper(fn, caret) {
  paper.content = readPaper();
  keepForUndo();
  fn(paper.content);
  renderPaper(caret);
  dropOldMarks();
  paper.content = readPaper();
  paperChanged();
}

function paperBlockType(type) {
  const at = paperSelection();
  if (!at) return toast(t('paper.place.first'));
  const block = paper.content.find(b => b.id === at.id);
  if (block.type === 'table') return toast(t('paper.table.type'));
  const wanted = block.type === type ? 'paragraph' : type;
  if (block.type === wanted) return;
  editPaper(content => {
    const index = content.findIndex(b => b.id === at.id), old = content[index], key = old.key ? {key: old.key} : {};
    if (old.type === 'list') content.splice(index, 1, ...old.items.map((runs, i) => ({id: i ? paperId() : old.id, type: wanted, runs, ...(i ? {} : key)})));
    else content[index] = wanted === 'list' ? {id: old.id, type: 'list', items: [old.runs], ...key} : {id: old.id, type: wanted, runs: old.runs, ...key};
  }, {id: at.id, from: at.from});
}

function paperTable() {
  const at = paperSelection(), id = paperId();
  if (!at) return toast(t('paper.place.first'));
  editPaper(content => content.splice(content.findIndex(b => b.id === at.id) + 1, 0, {id, type: 'table', rows: Array.from({length: 3}, () => [[], []])}, {id: paperId(), type: 'paragraph', runs: []}), {id});
}

function changePaperTable(what, by) {
  const at = paperSelection(), table = at && paper.content.find(b => b.id === at.id && b.type === 'table');
  if (!table) return toast(t('paper.place.table'));
  const width = table.rows[0].length, row = Math.floor(at.part / width), column = at.part % width;
  if (by < 0 && (what === 'row' ? table.rows.length : width) === 1) return editPaper(content => content.splice(content.findIndex(b => b.id === at.id), 1));
  if (by > 0 && (what === 'row' ? table.rows.length >= 300 : width >= 12)) return toast(t('paper.table.full'));
  editPaper(content => {
    const rows = content.find(b => b.id === at.id).rows;
    if (what === 'row') by > 0 ? rows.splice(row + 1, 0, Array.from({length: width}, () => [])) : rows.splice(row, 1);
    else rows.forEach(cells => by > 0 ? cells.splice(column + 1, 0, []) : cells.splice(column, 1));
  }, {id: at.id});
}

document.addEventListener('selectionchange', () => {
  const tools = $('#tableTools');
  if (tools && $('#paper')?.contains(getSelection().anchorNode)) tools.hidden = !(getSelection().anchorNode.nodeType === 1 ? getSelection().anchorNode : getSelection().anchorNode.parentElement).closest('#paper table');
});

/* ---------- Saving ---------- */

function paperChanged() {
  const mine = paper;
  mine.dirty = true;
  mine.found = null;
  Object.keys(mine.counted || {}).forEach(countSentences);
  paperSaved('paper.unsaved');
  clearTimeout(mine.timer);
  mine.timer = setTimeout(() => savePaper(mine), 1500);
  // The boxes follow the text, but not while the user types in one of them.
  if (mine.tab === 'ai' && !document.activeElement?.closest('#paperBlanks')) drawBlanks();
}

function paperSaved(key) {
  if ($('#paperSaved')) $('#paperSaved').textContent = t(key);
}

/** Saves what has changed, one request at a time. Goes on when the user has left the page. Returns whether everything is saved. */
async function savePaper(mine = paper) {
  clearTimeout(mine.timer);
  while (mine.saving) await mine.saving;
  if (!mine.dirty) return true;
  if (mine.stopped) return false;
  mine.dirty = false;
  if (paper === mine) paperSaved('paper.saving');
  mine.saving = api('/drafts/' + mine.id, {method: 'PUT', body: JSON.stringify({title: mine.page.title, content: mine.content, revision: mine.revision})}).then(r => {
    mine.revision = r.revision;
    if (paper === mine && !mine.dirty) paperSaved('paper.saved');
    return true;
  }, e => {
    mine.dirty = true;
    // Another window, a review or an approval: this text can no longer be saved here.
    mine.stopped = e.status === 409 || e.status === 403 || e.status === 404;
    if (paper !== mine) toast(e.message);
    else if (mine.stopped) paperConflict(e.message);
    else {
      paperSaved('paper.unsaved');
      toast(e.errors?.title ? t('paper.title.needed') : e.message);
    }
    return false;
  }).finally(() => { mine.saving = null; });
  const done = await mine.saving;
  return done && (!mine.dirty || savePaper(mine));
}

function paperConflict(message) {
  paperSaved('paper.unsaved');
  dialog(t('paper.conflict'), `<p class="reg-note bad" role="alert">${esc(message)}</p><p class="field-hint">${t('paper.conflict.note')}</p><textarea class="input" rows="8" readonly aria-label="${t('paper.conflict.text')}">${esc(paper.content.map(paperPlain).join('\n\n'))}</textarea>`, button(t('action.close'), 'closeDialog()') + button(t('paper.reload'), 'closeDialog();loadPaper()', 'btn primary'));
}

/** Called by leaveForm. The last words are saved in the background. */
function leavePaper() {
  if (!paper) return true;
  if (paper.stopped && paper.dirty && !confirm(t('leave'))) return false;
  paper.ai?.abort();
  if (paper.dirty && !paper.stopped) savePaper(paper);
  paper = null;
  return true;
}

/* ---------- The panel beside the text ---------- */

function showPaperSide(tab) {
  paper.tab = tab;
  document.querySelectorAll('.paper-tabs button').forEach(b => b.setAttribute('aria-pressed', b.dataset.side === tab));
  $('#paperSide').innerHTML = {ai: paperAiSide, sources: paperSourcesSide, check: paperCheckSide, comments: paperCommentsSide, info: paperInfoSide}[tab]();
  if (tab === 'ai') drawBlanks();
  if (tab === 'check' && !paper.found) checkPaper();
}

function goToBlock(id) {
  const block = $(`#paper>[data-id="${CSS.escape(id)}"]`);
  if (!block) return;
  block.scrollIntoView({behavior: 'smooth', block: 'center'});
  block.classList.add('here');
  setTimeout(() => block.classList.remove('here'), 1800);
}

/* ---------- Writing with AI ---------- */

function paperAiSide() {
  const p = paper.page;
  return `<h3 class="record-title">${t('paper.ai.title')}</h3><p class="field-hint">${t(p.sections.length ? 'paper.ai.note' : 'paper.ai.fixed')}</p>${p.request ? `<p class="field-hint"><b>${t('paper.request')}:</b> ${esc(p.request)}</p>` : ''}
    <ul class="paper-sections">${p.sections.map(s => `<li id="ps-${s.key}"><div class="part-head"><b>${esc(s.heading)}</b>${button(t(sectionIsOpen(s.key) ? 'paper.ai.write' : 'paper.ai.again'), `writeSection('${s.key}')`)}</div><p class="answer-note" role="status" hidden></p></li>`).join('')}</ul>
    ${p.sections.length ? `<div class="flow-actions" id="aiAll">${button(t('paper.ai.all'), 'writeOpenSections()', 'btn primary')}</div>` : ''}<p class="field-hint">${p.documents.length ? t('paper.ai.sources') + ' ' + p.documents.map(d => esc(d.title)).join(', ') : t('paper.ai.recordOnly')}</p><div id="paperBlanks"></div>`;
}

/* ---------- Boxes for the blanks ---------- */

const blankText = b => b.value || b.mark;
const blankRuns = b => { const block = paper.content.find(x => x.id === b.id); return block && paperParts(block)[b.part]; };

/** Finds what the box stands for in the text again, near the place where it was. Returns false if the user has removed it there. */
function findBlank(b) {
  const text = blankRuns(b)?.map(r => r.t).join(''), wanted = blankText(b);
  if (text === undefined) return false;
  let best = -1;
  for (let at = text.indexOf(wanted); at >= 0; at = text.indexOf(wanted, at + 1)) if (best < 0 || Math.abs(at - b.from) < Math.abs(best - b.from)) best = at;
  // One or two letters are found anywhere.
  if (best < 0 || best !== b.from && wanted.length < 4) return false;
  b.from = best;
  return true;
}

/** One box for each "[To be completed: ...]" that is not a part for the AI, and for those filled in here. In the order of the text. */
function readBlanks() {
  const old = paper.blanks, blanks = old.filter(b => b.value && findBlank(b));
  paper.content.forEach(block => {
    if (paper.page.sections.some(s => s.key === block.key)) return;
    paperParts(block).forEach((runs, part) => {
      for (const m of runs.map(r => r.t).join('').matchAll(/\[\s*To be completed\s*:?\s*([^\]\n]*)]/gi)) {
        const known = old.find(b => !b.value && b.id === block.id && b.part === part && b.mark === m[0] && !blanks.includes(b));
        blanks.push(Object.assign(known || {n: ++paperBlankNo, value: ''}, {id: block.id, part, from: m.index, mark: m[0], what: m[1].trim()}));
      }
    });
  });
  const place = b => paper.content.findIndex(x => x.id === b.id);
  return paper.blanks = blanks.sort((a, b) => place(a) - place(b) || a.part - b.part || a.from - b.from);
}
let paperBlankNo = 0;

const LONG_BLANKS = ['papers to bring, or none', 'recommendation of the officer', 'what the Government is asked to do', 'opinion of the investigating officer', 'list of witnesses'];

function drawBlanks() {
  const box = $('#paperBlanks');
  if (!box) return;
  const blanks = readBlanks(), decision = b => paper.page.decisions.includes(b.what);
  box.innerHTML = !blanks.length ? '' : `<div class="part-head"><h3 class="record-title">${t('paper.blanks')}</h3>${blanks.some(b => !b.value && !decision(b)) ? button(t('paper.blanks.all'), 'suggestAllBlanks()') : ''}</div><p class="field-hint">${t('paper.blanks.note')}</p>
    ${blanks.map(b => {
      const attrs = `class="input" id="blank-${b.n}" onfocus="showBlank(${b.n})"`, name = b.what ? b.what[0].toUpperCase() + b.what.slice(1) : t('paper.blanks.one');
      return `<div class="paper-blank${b.value ? ' done' : ''}"><div class="part-head"><label for="blank-${b.n}">${esc(name)}</label>${decision(b) || b.value ? '' : `<button class="text-link" onclick="suggestBlank(${b.n})">${t('paper.blanks.ask')}</button>`}</div>
        ${b.what === 'date and time' ? `<input ${attrs} type="datetime-local" value="${esc(b.raw || '')}" oninput="fillBlankTime(${b.n},this.value)">` : LONG_BLANKS.includes(b.what) ? `<textarea ${attrs} rows="3" maxlength="2000" oninput="fillBlank(${b.n},this.value)">${esc(b.value)}</textarea>` : `<input ${attrs} maxlength="300" value="${esc(b.value)}" oninput="fillBlank(${b.n},this.value)">`}
        ${decision(b) ? `<small class="field-hint">${t('paper.blanks.yours')}</small>` : ''}<div class="blank-hint" role="status">${blankHint(b)}</div></div>`;
    }).join('')}`;
}

/** What the AI found for this box. Nothing is used until the user clicks it. */
const blankHint = b => b.value || !b.hint ? '' : b.hint.busy ? `<span class="answer-wait"><i></i>${t('paper.ai.reading')}</span> <button class="text-link" onclick="paper.ai?.abort()">${t('paper.ai.stop')}</button>`
  : b.hint.found.length ? `<small>${t('paper.blanks.choose')}</small>${b.hint.found.map((f, i) => `<button class="btn blank-use" onclick="useBlank(${b.n},${i})">${esc(f.text)}<small>${f.sources[0].documentId ? esc(f.sources[0].title) : t('paper.source.record')}${f.sources[0].page ? ', ' + t('paper.source.page', {n: f.sources[0].page}) : ''}</small></button>`).join('')}`
  : `<small>${esc(b.hint.note)}</small>`;

function showBlank(n) {
  const b = paper.blanks.find(x => x.n === n);
  if (b) goToBlock(b.id);
}

/** Puts the value into the text in place of the blank, or the blank again if the box is empty. ai: the ID of the AI sentence. */
function fillBlank(n, value, ai) {
  const b = paper.blanks.find(x => x.n === n);
  if (!b || paper.ai) return;
  paper.content = readPaper();
  if (!findBlank(b)) { toast(t('paper.blanks.gone')); document.activeElement?.blur(); return drawBlanks(); }
  keepForUndo(!ai && 'box' + n);
  const text = value.trim(), runs = blankRuns(b), end = b.from + blankText(b).length, put = {t: text || b.mark};
  if (cutRuns(runs, b.from, end)[0]?.b) put.b = true;
  if (ai) put.ai = ai;
  runs.splice(0, runs.length, ...cutRuns(runs, 0, b.from), put, ...cutRuns(runs, end, Infinity));
  for (const other of paper.blanks) if (other !== b && other.id === b.id && other.part === b.part && other.from > b.from) other.from += put.t.length - (end - b.from);
  b.value = text;
  renderPaper();
  dropOldMarks();
  paper.content = readPaper();
  paperChanged();
}

/** 5 January 2027, 10:30: as the other dates in the document. */
function fillBlankTime(n, value) {
  const b = paper.blanks.find(x => x.n === n), m = /^(\d{4})-(\d\d)-(\d\d)T(\d\d:\d\d)/.exec(value);
  if (!b || value && !m) return;
  b.raw = value;
  fillBlank(n, m ? `${+m[3]} ${['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'][m[2] - 1]} ${m[1]}, ${m[4]}` : '');
}

/** Asks for one box. Returns false if the user pressed Stop or the AI is off. */
async function suggestBlank(n) {
  const mine = paper, b = mine.blanks.find(x => x.n === n), found = [];
  if (!b || mine.ai || !await savePaper()) return false;
  document.activeElement?.blur();
  b.hint = {busy: true};
  paperBusy(true);
  drawBlanks();
  const done = await askPaperAi('/suggest', {blank: b.what}, s => found.push(s));
  if (paper !== mine) return false;
  paperBusy(false);
  b.hint = done.outcome === 'stopped' ? null : {found, note: done.outcome === 'error' ? done.message : done.outcome === 'ai_unavailable' ? t('paper.ai.off') : t('paper.blanks.nothing')};
  drawBlanks();
  return !['stopped', 'error', 'ai_unavailable'].includes(done.outcome);
}

async function suggestAllBlanks() {
  for (const b of paper.blanks.filter(x => !x.value && !paper.page.decisions.includes(x.what))) if (!await suggestBlank(b.n)) return;
}

function useBlank(n, index) {
  const f = paper.blanks.find(x => x.n === n)?.hint?.found[index];
  if (f) fillBlank(n, f.text, f.id);
}

const sectionBlock = key => paper.content.find(b => b.key === key);
/** Nothing of the user or the AI is there yet. */
const sectionIsOpen = key => { const b = sectionBlock(key); return !b || /^\s*(\[\s*To be completed\b[^\]]*]\s*)?$/i.test(paperPlain(b)); };

function sectionNote(key, text, cls = '', working) {
  const note = $(`#ps-${key} .answer-note`);
  if (!note) return;
  note.hidden = false;
  note.className = 'answer-note ' + cls;
  note.innerHTML = working ? `<span class="answer-wait"><i></i>${text}</span><button class="btn" onclick="paper.ai?.abort()">${t('paper.ai.stop')}</button>` : text;
}

/** How many sentences of the AI are in this part of the document now. */
const sentencesIn = key => { const b = sectionBlock(key); return b ? new Set(paperParts(b).flat().map(r => r.ai).filter(Boolean)).size : 0; };

/** The number follows the text, also when the user deletes a sentence. */
function countSentences(key) {
  const {label, more} = paper.counted[key];
  sectionNote(key, esc(t(label, {n: sentencesIn(key)}) + more));
}

function paperBusy(on) {
  document.querySelectorAll('#paperSide .part-head .btn,#aiAll .btn,#paperBlanks .part-head button,#paperBlanks .input,#paperBlanks .blank-use,.paper-tools button,.head-actions .btn').forEach(b => { b.disabled = on; });
  $('#paper').contentEditable = String(!on);
}

/** The words the user reads when the AI did not write. */
const aiProblem = done => done.outcome === 'ai_unavailable' ? t('paper.ai.off') : done.outcome === 'nothing_supported' ? t('paper.ai.nothing', {n: done.removed}) : done.outcome === 'already_written' ? t('paper.ai.already') : '';

/** Calls the AI, and gives each checked sentence to onSentence. Returns the last line, or {outcome: 'stopped' | 'error', message}. */
async function askPaperAi(path, body, onSentence) {
  const mine = paper, controller = mine.ai = new AbortController();
  try {
    const response = await fetch(API + '/drafts/' + mine.id + path, {method: 'POST', headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf()}, body: JSON.stringify(body), signal: controller.signal});
    if (response.status === 401) { goToLogin('expired'); return new Promise(() => {}); }
    noteCall();
    if (!response.ok) {
      const b = await response.json().catch(() => ({}));
      return {outcome: 'error', message: b.code && LABELS.en['message.' + b.code] ? t('message.' + b.code) : t('paper.ai.lost')};
    }
    for await (const line of jsonLines(response.body)) {
      if (paper !== mine) return {outcome: 'stopped'};
      if (line.type === 'sentence') { mine.aiText[line.id] = line.text; mine.page.sentences[line.id] = line.sources; onSentence(line); }
      if (line.type === 'done') return line;
    }
    return {outcome: 'error', message: t('paper.ai.lost')};
  } catch (e) {
    return e.name === 'AbortError' ? {outcome: 'stopped'} : {outcome: 'error', message: t('paper.ai.lost')};
  } finally { mine.ai = null; }
}

/** Writes one section. Text that is already there is only replaced after the user has seen both. Returns false if the user pressed Stop or the AI is off. */
async function writeSection(key) {
  const mine = paper;
  if (mine.ai || !await savePaper()) return false;
  const open = sectionIsOpen(key), runs = [];
  let id = sectionBlock(key)?.id;
  keepForUndo();
  paperBusy(true);
  delete mine.counted?.[key];
  sectionNote(key, t('paper.ai.reading'), '', true);
  const done = await askPaperAi(`/sections/${key}/write`, {}, s => {
    if (runs.length) runs.push({t: ' '});
    runs.push({t: s.text, ai: s.id});
    if (open) id = putSection(key, runs);
    sectionNote(key, t('paper.ai.progress', {n: open ? sentencesIn(key) : (runs.length + 1) / 2}), '', true);
  });
  if (paper !== mine) return false;
  paperBusy(false);
  const written = (runs.length + 1) >> 1, removed = done.removed ? ' ' + t('paper.ai.removed', {n: done.removed}) : '';
  sectionNote(key, esc(done.outcome === 'error' ? done.message : !written ? aiProblem(done) || t('paper.ai.stopped') : t('paper.ai.offered', {n: written}) + removed), done.outcome === 'error' ? 'error' : !written ? 'not_answered' : '');
  const count = () => {
    (mine.counted ||= {})[key] = {label: done.outcome === 'stopped' ? 'paper.ai.stopped.some' : done.outcome === 'ai_unavailable' ? 'paper.ai.cut' : 'paper.ai.done', more: removed};
    countSentences(key);
  };
  if (written && open) {
    count();
    $(`#ps-${key} .part-head .btn`).textContent = t('paper.ai.again');
    await keepAiVersion();
  } else if (written) offerPaperText(paperPlain(sectionBlock(key)), runs, '', async () => { putSection(key, runs); count(); await keepAiVersion(); });
  if (id && written && open) goToBlock(id);
  return !['stopped', 'ai_unavailable', 'error'].includes(done.outcome);
}

/** Puts the runs into the paragraph of this section, and makes the paragraph if the user has deleted it. Returns its ID. */
function putSection(key, runs) {
  let block = sectionBlock(key);
  const copy = structuredClone(runs);
  if (!block) {
    const s = paper.page.sections.find(x => x.key === key), at = paper.content.findIndex(b => b.type === 'heading' && paperPlain(b).trim() === s.heading);
    block = {id: paperId(), type: 'paragraph', key, runs: copy};
    if (at < 0) paper.content.push({id: paperId(), type: 'heading', runs: [{t: s.heading}]}, block); else paper.content.splice(at + 1, 0, block);
  } else {
    for (const part of ['items', 'rows']) delete block[part];
    Object.assign(block, {type: 'paragraph', runs: copy});
  }
  renderPaper();
  paperChanged();
  return block.id;
}

async function writeOpenSections() {
  const open = paper.page.sections.filter(s => sectionIsOpen(s.key));
  if (!open.length) return toast(t('paper.ai.allDone'));
  for (const s of open) if (!await writeSection(s.key)) return;
}

async function keepAiVersion() {
  const mine = paper;
  if (await savePaper()) await postJson(`/drafts/${mine.id}/versions`, {reason: 'ai'}).catch(() => {});
}

/** Before and after, side by side. Nothing changes until the user accepts. */
function offerPaperText(before, runs, note, accept) {
  paper.offer = accept;
  dialog(t('paper.offer'), `<p class="field-hint">${t('paper.offer.note')}${note}</p><div class="changes"><div><h3 class="record-title">${t('audit.before')}</h3><p class="offer">${esc(before)}</p></div><div><h3 class="record-title">${t('audit.after')}</h3><p class="offer">${esc(runs.map(r => r.t).join(''))}</p></div></div>`,
    button(t('paper.offer.keep'), 'closeDialog()') + button(t('paper.offer.accept'), 'closeDialog();paper.offer()', 'btn primary'));
}

async function changePaperText(action) {
  const mine = paper, at = paperSelection();
  if (mine.ai) return;
  if (!at || at.to === null || at.from === at.to) return toast(t(at?.to === null ? 'paper.select.one' : 'message.choose_text'));
  const block = mine.content.find(b => b.id === at.id), chosen = cutRuns(paperParts(block)[at.part], at.from, at.to), text = chosen.map(r => r.t).join('');
  if (!await savePaper()) return;
  paperBusy(true);
  const runs = [], stop = `<button class="btn" onclick="paper.ai?.abort()">${t('paper.ai.stop')}</button>`;
  dialog(t('paper.' + action), `<div class="answer-note"><span class="answer-wait"><i></i>${t('paper.ai.changing')}</span></div>`, stop);
  // Closing the window stops the AI too.
  const closed = () => mine.ai?.abort();
  $('#modal').addEventListener('close', closed, {once: true});
  const done = await askPaperAi('/change', {action, text, sentences: [...new Set(chosen.map(r => r.ai).filter(Boolean))]}, s => { if (runs.length) runs.push({t: ' '}); runs.push({t: s.text, ai: s.id}); });
  $('#modal').removeEventListener('close', closed);
  if (paper !== mine) return;
  paperBusy(false);
  if ($('#modal').open) closeDialog();
  if (done.outcome === 'stopped') return toast(t('paper.ai.stopped'));
  if (done.outcome === 'error' || !runs.length || done.outcome === 'ai_unavailable') return dialog(t('paper.' + action), `<p class="reg-note" role="alert">${esc(done.message || aiProblem(done))}</p>`, button(t('action.close'), 'closeDialog()', 'btn primary'));
  if (runs.map(r => r.t).join('').replace(/\s+/g, ' ').trim() === text.replace(/\s+/g, ' ').trim()) return dialog(t('paper.' + action), `<p class="reg-note" role="status">${t('paper.ai.same')}</p>`, button(t('action.close'), 'closeDialog()', 'btn primary'));
  offerPaperText(text, runs, done.removed ? ' ' + t('paper.ai.removed', {n: done.removed}) : '', async () => {
    editPaper(content => {
      const parts = paperParts(content.find(b => b.id === at.id))[at.part], all = [...cutRuns(parts, 0, at.from), ...(/^\s/.test(text) ? [{t: ' '}] : []), ...runs, ...(/\s$/.test(text) ? [{t: ' '}] : []), ...cutRuns(parts, at.to, Infinity)];
      parts.splice(0, parts.length, ...all);
    }, {id: at.id, part: at.part, from: at.from});
    await keepAiVersion();
  });
}

/* ---------- Sources ---------- */

function paperClicked(e) {
  const mark = e.target.closest('[data-ai]'), block = e.target.closest('#paper>*');
  if (mark) {
    showPaperSide('sources');
    const item = document.getElementById('source-' + mark.dataset.ai);
    item?.scrollIntoView({block: 'nearest'});
    item?.classList.add('here');
  } else if (paper.page.canDecide && block) commentPaper(block.dataset.id);
}

function paperSourcesSide() {
  const all = paper.content.flatMap(b => paperParts(b).flatMap(runs => paperSentences(runs).map(([ai, text]) => ({ai, text, block: b.id}))));
  const source = s => `<li><b>${s.documentId ? esc(s.title) : t(s.title ? 'paper.source.record' : 'paper.source.own')}${s.page ? ', ' + t('paper.source.page', {n: s.page}) : ''}</b><q>${esc(s.line)}</q>${s.translated ? `<small>${t('paper.source.translated')}</small>` : ''}${s.documentId ? `<button class="text-link" onclick="openDocument('${esc(s.documentId)}',${Number(s.page) || 'null'})">${t('action.open')}</button>` : ''}</li>`;
  return `<p class="field-hint">${t(all.length ? 'paper.sources.compare' : 'paper.sources.none')}</p>${all.map(x => `<section class="paper-source" id="source-${esc(x.ai)}"><button class="text-link" onclick="goToBlock('${esc(x.block)}')">${esc(x.text)}</button><ul>${(paper.page.sentences[x.ai] || []).map(source).join('') || `<li>${t('record.none')}</li>`}</ul></section>`).join('')}`;
}

/* ---------- Final check ---------- */

async function checkPaper() {
  const mine = paper;
  if (mine.page.canEdit && !await savePaper()) return null;
  try {
    const found = await api(`/drafts/${mine.id}/check`);
    if (paper !== mine) return null;
    mine.found = found;
    if (mine.tab === 'check') showPaperSide('check');
    return found;
  } catch (e) { toast(e.message); return null; }
}

const paperFinding = f => esc(t('check.' + f.code, {text: f.code === 'case_changed' ? paperCaseField(f.text) : f.text || '', expected: f.expected || ''}));

function paperCheckSide() {
  const found = paper.found;
  if (!found) return `<p class="answer-wait"><i></i>${t('paper.checking')}</p>`;
  const group = (title, list, cls) => list.length ? `<h3 class="record-title">${t(title)} (${list.length})</h3><ul class="paper-findings ${cls}">${list.map(f => `<li>${f.blockId ? `<button class="text-link" onclick="goToBlock('${esc(f.blockId)}')">${paperFinding(f)}</button>` : paperFinding(f)}</li>`).join('')}</ul>` : '';
  const changed = found.filter(f => f.code === 'case_changed'), open = found.filter(f => f.code === 'unfinished'), notice = found.filter(f => f.code.startsWith('notice_')), privacy = found.filter(f => f.blocks === 'send' && !open.includes(f) && !notice.includes(f)), rest = found.filter(f => !changed.includes(f) && !f.blocks);
  return `<p class="reg-note ${found.length ? '' : 'good'}">${t(found.length ? 'paper.check.found' : 'paper.check.nothing', {n: found.length})}</p>${group('paper.check.privacy', privacy.filter(f => f.code !== 'signature_in_text'), 'bad')}${group('paper.sign', privacy.filter(f => f.code === 'signature_in_text'), 'bad')}${group('paper.check.notice', notice, 'bad')}${group('paper.check.changed', changed, '')}${changed.length && paper.page.canEdit ? button(t('paper.check.seen'), 'caseSeen()') : ''}${group('paper.check.differs', rest, '')}${group('paper.check.unfinished', open, '')}
    <p class="field-hint">${t('paper.check.limits')}</p><div class="flow-actions">${button(t('paper.check.again'), "paper.found=null;showPaperSide('check')")}</div>`;
}

async function caseSeen() {
  try { await postJson(`/drafts/${paper.id}/case-seen`, {}); } catch (e) { return toast(e.message); }
  paper.found = null;
  showPaperSide('check');
}

/* ---------- Comments, review and decision ---------- */

function markCommented() {
  const open = new Set(paper.page.comments.filter(c => !c.resolved).map(c => c.blockId));
  for (const el of $('#paper').children) el.classList.toggle('commented', open.has(el.dataset.id));
}

function paperCommentsSide() {
  const p = paper.page, item = c => `<li class="${c.resolved ? 'corrected' : ''}"><div class="work-main"><button class="text-link" onclick="goToBlock('${esc(c.blockId)}')">${esc(c.quote)}</button><p>${esc(c.body)}</p><small>${esc(c.author)} · ${esc(c.time)}${c.resolved ? ' · ' + t('paper.comment.resolved') : ''}</small></div>${p.canEdit && !c.resolved ? `<div class="work-actions">${button(t('paper.comment.resolve'), `resolvePaperComment('${esc(c.id)}')`)}</div>` : ''}</li>`;
  return `${p.canDecide ? `<p class="field-hint">${t('paper.comment.how')}</p>
    <form onsubmit="event.preventDefault();commentPaper($('#commentBlock').value)"><label class="field-hint" for="commentBlock">${t('paper.comment.choose')}</label><div class="search-row"><select class="input" id="commentBlock">${paper.content.map(b => [b.id, paperPlain(b).replace(/\s+/g, ' ').trim().slice(0, 60)]).filter(b => b[1]).map(([id, text]) => `<option value="${esc(id)}">${esc(text)}</option>`).join('')}</select><button class="btn">${t('paper.comment.add')}</button></div></form>` : ''}
    ${p.comments.length ? `<ul class="work-list">${p.comments.map(item).join('')}</ul>` : `<p class="field-hint">${t('paper.comment.none')}</p>`}`;
}

function commentPaper(blockId) {
  const block = paper.content.find(b => b.id === blockId), id = paper.id;
  if (!block || !paperPlain(block).trim()) return;
  goToBlock(blockId);
  askForm({title: t('paper.comment.add'), save: t('paper.comment.save'), done: t('paper.comment.saved'), note: `<p class="offer">${esc(paperPlain(block).slice(0, 300))}</p>`, fields: [{name: 'body', label: 'paper.comment', type: 'textarea'}],
    send: values => postJson(`/drafts/${id}/comments`, {blockId, ...values}), after: refreshPaperComments});
}

async function refreshPaperComments() {
  const mine = paper, p = await api('/drafts/' + mine.id);
  if (paper !== mine) return;
  mine.page.comments = p.comments;
  markCommented();
  showPaperSide('comments');
}

async function resolvePaperComment(commentId) {
  try { await postJson(`/drafts/${paper.id}/comments/${commentId}/resolve`, {}); await refreshPaperComments(); } catch (e) { toast(e.message); }
}

const paperFindings = (found, most = 8) => found.slice(0, most).map(f => `<li>${paperFinding(f)}</li>`).join('') + (found.length > most ? `<li>${t('paper.more', {n: found.length - most})}</li>` : '');

async function sendPaper() {
  const found = await checkPaper();
  if (!found) return;
  const mine = paper, ai = mine.content.some(b => paperParts(b).some(runs => runs.some(r => r.ai)));
  const stops = found.filter(f => f.blocks);
  if (stops.length) {
    showPaperSide('check');
    return dialog(t('paper.send'), `<div class="reg-note bad" role="alert"><b>${t(stops.every(f => f.code === 'unfinished') ? 'paper.send.unfinished' : 'paper.send.blocked')}</b><ul>${paperFindings(stops, 20)}</ul></div>`, button(t('action.close'), 'closeDialog()', 'btn primary'));
  }
  if (!mine.page.signatory.chosen) return dialog(t('paper.send'), `<p class="reg-note bad" role="alert">${t(mine.page.signatory.state === 'again' ? 'message.signatory_again' : 'message.choose_signatory')}</p>`, button(t('action.close'), "closeDialog();$('#signatory')?.focus()", 'btn primary'));
  if (!mine.page.nextReviewer) return dialog(t('paper.send'), `<p class="reg-note" role="alert">${t('message.no_reviewer')}</p>`, button(t('action.close'), 'closeDialog()', 'btn primary'));
  dialog(t('paper.send'), `<p>${esc(t('paper.send.to', {name: mine.page.nextReviewer}))}</p>${found.length ? `<div class="reg-note"><b>${t('paper.check.found', {n: found.length})}</b><ul>${paperFindings(found)}</ul></div><p class="field-hint">${t('paper.send.anyway')}</p>` : `<p class="reg-note good">${t('paper.check.nothing')}</p>`}
    ${ai ? `<label class="tick"><input type="checkbox" id="compared" onchange="$('#sendPaperNow').disabled=!this.checked"><span>${t('paper.compared')}</span></label>` : ''}<p class="reg-note bad" id="paperProblem" role="alert" hidden></p>`,
    button(t('action.cancel'), 'closeDialog()') + `<button class="btn primary" id="sendPaperNow" ${ai ? 'disabled' : ''} onclick="paperAction('/send',{compared:!!$('#compared')?.checked},'paper.sent')">${t('paper.send')}</button>`);
}

function decidePaper(decision) {
  const approve = decision === 'approve', open = paper.page.comments.filter(c => !c.resolved).length;
  dialog(t(approve ? 'paper.approve' : 'paper.return'), `<p class="field-hint">${t(approve ? 'paper.approve.note' : 'paper.return.note', {n: open})}</p><div id="decisionCheck">${approve ? `<p class="answer-wait"><i></i>${t('paper.checking')}</p>` : ''}</div>
    <div class="field ask-form"><label for="decisionComments">${t('paper.comments.general')}${approve || open ? ` <small>(${t('hint.optional')})</small>` : ' <b aria-hidden="true">*</b>'}</label><textarea class="input" id="decisionComments" maxlength="2000" rows="4"></textarea><p class="field-error" id="paperProblem" role="alert" hidden></p></div>`,
    button(t('action.cancel'), 'closeDialog()') + `<button class="btn primary" id="decideNow" ${approve ? 'disabled' : ''} onclick="paperAction('/decision',{decision:'${decision}',comments:$('#decisionComments').value},'${approve ? 'paper.approved' : 'paper.returned'}')">${t(approve ? 'paper.approve' : 'paper.return')}</button>`);
  if (approve) checkPaper().then(found => {
    const out = $('#decisionCheck');
    if (!found || !out) return;
    const blocked = found.some(f => f.blocks), sign = paper.page.signatory, ready = ['ready', 'approver'].includes(sign.state);
    out.innerHTML = found.length ? `<div class="reg-note ${blocked ? 'bad' : ''}"><b>${t(blocked ? 'paper.approve.blocked' : 'paper.check.found', {n: found.length})}</b><ul>${paperFindings(found)}</ul></div>` : `<p class="reg-note good">${t('paper.check.nothing')}</p>`;
    out.innerHTML += `<p class="reg-note ${ready ? 'plain' : 'bad'}">${esc(t('paper.sign.' + sign.state, {name: sign.chosen?.name || ''}))} ${t('paper.sign.note')}</p>`;
    $('#decideNow').disabled = blocked || !ready;
  });
}

/** Sending and deciding: with the revision that is on the screen. */
async function paperAction(path, body, done) {
  const mine = paper;
  try {
    await postJson(`/drafts/${mine.id}${path}`, {revision: mine.revision, ...body});
    closeDialog();
    toast(t(done));
    await loadPaper();
    refreshBell();
  } catch (e) {
    const out = $('#paperProblem');
    if (!out) return toast(e.message);
    out.hidden = false;
    out.textContent = e.errors?.comments ? t('paper.return.needs') : e.message;
  }
}

/* ---------- Versions, details and files ---------- */

function paperInfoSide() {
  const p = paper.page, insider = p.canEdit || p.canDecide || p.request !== null || p.status !== 'approved';
  return lines([[t('paper.author'), p.author], [t('case.status'), t('paper.status.' + p.status)], ...(p.reviewer ? [[t('paper.reviewer'), p.reviewer]] : []), ...(p.sentAt ? [[t('paper.sentAt'), p.sentAt]] : []), ...(p.decidedAt ? [[t('paper.decided'), `${p.decidedBy} · ${p.decidedAt}`]] : []),
    ...(p.documentNo ? [[t('paper.number'), p.documentNo]] : []), ...p.fingerprints.map(f => [t('paper.fingerprint', {kind: f.kind}), f.sha256, true]), [t('paper.sources.documents'), p.documents.map(d => d.title).join('\n'), true]])
    + (p.template ? paperLayoutPart() : '') + (insider ? `<div class="flow-actions">${button(t('paper.versions'), 'showPaperVersions()')}${p.canEdit ? button(t('paper.version.save'), 'savePaperVersion()') : ''}</div>` : '');
}

async function savePaperVersion() {
  if (!await savePaper()) return;
  try { await postJson(`/drafts/${paper.id}/versions`, {reason: 'saved'}); toast(t('paper.version.saved')); } catch (e) { toast(e.message); }
}

async function showPaperVersions() {
  const mine = paper;
  if (mine.page.canEdit && !await savePaper()) return;
  let list;
  try { list = await api(`/drafts/${mine.id}/versions`); } catch (e) { return toast(e.message); }
  if ($('#modal').open) closeDialog();
  dialog(t('paper.versions'), `<p class="field-hint">${t('paper.versions.note')}</p><ul class="work-list">${list.map(v => `<li><div class="work-main"><b>${t('paper.version', {n: v.no})}</b> · ${t('paper.reason.' + v.reason)}<br><small>${esc(v.author)} · ${esc(v.time)}</small></div><div class="work-actions">${button(t('paper.compare'), `comparePaper(${v.no})`)}${mine.page.canEdit ? button(t('paper.restore'), `restorePaper(${v.no})`) : ''}</div></li>`).join('')}</ul>`, button(t('action.close'), 'closeDialog()', 'btn primary'));
}

async function comparePaper(no) {
  let old;
  try { old = await api(`/drafts/${paper.id}/versions/${no}`); } catch (e) { return toast(e.message); }
  const rows = diffLists(old.content.flatMap(paperLines), paper.content.flatMap(paperLines)).map(([kind, text]) => `<p class="${kind}">${kind === 'del' ? '<b>−</b> ' : kind === 'ins' ? '<b>+</b> ' : ''}${esc(text)}</p>`).join('');
  closeDialog();
  dialog(t('paper.compare.title', {n: no}), `<p class="field-hint">${t('paper.compare.note')}</p><div class="paper-diff">${rows}</div>`, button(t('paper.versions'), 'showPaperVersions()') + (paper.page.canEdit ? button(t('paper.restore'), `restorePaper(${no})`) : '') + button(t('action.close'), 'closeDialog()', 'btn primary'));
}

/** One line for each paragraph, list item and table row. */
const paperLines = b => b.type === 'table' ? b.rows.map(row => row.map(runs => runs.map(r => r.t).join('')).join(' | ')) : paperParts(b).map(runs => (b.type === 'list' ? '• ' : '') + runs.map(r => r.t).join(''));

/** The longest common part of two lists, as ['same' | 'del' | 'ins', text]. */
function diffLists(a, b) {
  const best = Array.from({length: a.length + 1}, () => new Uint16Array(b.length + 1)), result = [];
  for (let i = a.length - 1; i >= 0; i--) for (let j = b.length - 1; j >= 0; j--) best[i][j] = a[i] === b[j] ? best[i + 1][j + 1] + 1 : Math.max(best[i + 1][j], best[i][j + 1]);
  let i = 0, j = 0;
  while (i < a.length || j < b.length) {
    if (i < a.length && j < b.length && a[i] === b[j]) { result.push(['same', a[i++]]); j++; }
    else if (j >= b.length || i < a.length && best[i + 1][j] >= best[i][j + 1]) result.push(['del', a[i++]]);
    else result.push(['ins', b[j++]]);
  }
  return result;
}

async function restorePaper(no) {
  if (!confirm(t('paper.restore.sure', {n: no}))) return;
  try {
    await postJson(`/drafts/${paper.id}/versions/${no}/restore`, {revision: paper.revision});
    closeDialog();
    await loadPaper();
    toast(t('paper.restored', {n: no}));
  } catch (e) { toast(e.message); }
}

/** Fetched here and not by a link, so that a problem is shown as a message. */
async function paperFile(format, at) {
  const mine = paper, label = at.textContent;
  if (mine.page.canEdit && !await savePaper()) return;
  at.disabled = true;
  at.textContent = t('paper.file.making');
  try {
    const response = await fetch(`${API}/drafts/${mine.id}/file?format=${format}`);
    if (response.status === 401) return goToLogin('expired');
    noteCall();
    if (!response.ok) { const b = await response.json().catch(() => ({})); throw Error(b.code && LABELS.en['message.' + b.code] ? t('message.' + b.code) : t('paper.file.failed')); }
    const link = document.createElement('a');
    link.href = URL.createObjectURL(await response.blob());
    link.download = decodeURIComponent(response.headers.get('Content-Disposition')?.match(/filename\*=UTF-8''([^;]+)/)?.[1] || `document.${format}`);
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 10000);
  } catch (e) { toast(e instanceof TypeError ? t('paper.file.failed') : e.message); } finally {
    at.disabled = false;
    at.textContent = label;
  }
}
