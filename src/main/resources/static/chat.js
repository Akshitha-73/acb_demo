/* The AI search page: the question, the answer with its sources, and the source document next to it. The design is docs/design/ACB_AI_Search_mockup.png.
   Uses $, esc, api, head, button, toast, dialog and showCase from app.js, startPaper and openPaper from drafting.js, and the labels of labels.js.
   Nothing here is saved: everything is cleared on refresh, sign-out or change of user. */
let chat = newChat();

/** turns: the questions of this visit. shown: the place of the one on screen. viewing: the document on the right, or null for the list of documents. */
function newChat() {
  return {mode: 'all', case: null, doc: null, filters: {}, choices: null, turns: [], shown: -1, running: null, viewing: null, language: 'en', draft: ''};
}

/** Forgets everything on screen. Called when the user changes, so one officer never sees another's questions. */
function resetChat() {
  chat.running?.abort();
  chat = newChat();
}

/** The user may have been changed in another browser tab, which shares the same session. */
async function checkSameUser() {
  const now = await api('/auth/me');
  if (!now.signedIn || now.mustChangePassword) {
    resetChat();
    goToLogin('expired');
    return new Promise(() => {});
  }
  if (now.id !== me.id) {
    me = now;
    cache = {};
    resetChat();
    showUser();
    return false;
  }
  return true;
}

const plural = (n, word) => `${n} ${word}${n === 1 ? '' : 's'}`;
/** The words of this page, in the language chosen at the top right. The rest of the app has no Telugu yet. */
const say = (key, values) => labelIn(chat.language, key, values);
const documentType = code => LABELS.en['search.type.' + code] ? say('search.type.' + code) : String(code || '').replaceAll('_', ' ');

/* ---------- The page ---------- */

async function documents() {
  await checkSameUser();
  cache.documents = await api('/documents');
  // The case that was open last is the one the user most likely asks about.
  const last = casePage?.data && cache.documents.find(d => d.caseUuid === casePage.data.caseId);
  if (last && !chat.case) chat.case = {id: last.caseUuid, caseNo: last.caseId};
  drawSearch();
}

function drawSearch() {
  const typed = $('#searchInput')?.value ?? chat.draft;
  $('#content').innerHTML = head(say('search.title'), say('search.sub'), [['en', 'English'], ['te', 'తెలుగు']].map(([code, name]) => `<button class="btn chip" lang="${code}" aria-pressed="${chat.language === code}" onclick="setSearchLanguage('${code}')">${name}</button>`).join(''))
    + `<div class="ai-search" id="documentsPage" lang="${chat.language}">
      <form class="panel search-box" onsubmit="event.preventDefault();sendQuestion()">
        <div class="search-line"><input class="input" id="searchInput" maxlength="500" autocomplete="off" aria-label="${say('search.question')}" oninput="chat.draft=this.value"><button class="btn primary" id="searchSend"></button></div>
        <div id="searchScope"></div>
      </form>
      <div class="search-split"><section class="panel search-answer" id="searchAnswer" aria-label="${say('search.answer')}"></section><section class="panel search-view" id="searchView" tabindex="-1" aria-label="${say('search.document')}"></section></div></div>`;
  $('#searchInput').value = chat.draft = typed;
  drawScope();
  showSendButton();
  drawAnswer();
  drawViewer();
}

function setSearchLanguage(code) {
  chat.language = code;
  drawSearch();
  document.querySelector(`.chip[lang=${code}]`)?.focus();
}

/** Where to search, and the filters. */
function drawScope() {
  const box = $('#searchScope');
  if (!box) return;
  const f = chat.filters, chip = (mode, label) => `<button type="button" class="btn chip" id="mode-${mode}" aria-pressed="${chat.mode === mode}" onclick="setChatMode('${mode}')">${label}</button>`;
  const cases = [...new Map(cache.documents.map(d => [d.caseUuid, d.caseId]))], types = [...new Set(cache.documents.map(d => d.type))].sort();
  const option = (value, text, on) => `<option value="${esc(value)}" ${on ? 'selected' : ''}>${esc(text)}</option>`;
  const choose = chat.mode === 'case' ? `<label class="search-choose">${say('search.whichCase')}<select class="input" id="searchCase" onchange="chooseSearchCase(this.value)">${option('', say('search.choose'))}${cases.map(([id, no]) => option(id, no, chat.case?.id === id)).join('')}</select></label>`
    : chat.mode === 'doc' ? `<label class="search-choose">${say('search.whichDocument')}<select class="input" id="searchDocument" onchange="chooseSearchDocument(this.value)">${option('', say('search.choose'))}${cases.map(([id, no]) => `<optgroup label="${esc(no)}">${cache.documents.filter(d => d.caseUuid === id).map(d => option(d.id, d.name, chat.doc?.id === d.id)).join('')}</optgroup>`).join('')}</select></label>` : '';
  const more = ['caseType', 'stage', 'unitId'].filter(k => f[k]).length;
  box.innerHTML = `<div class="search-scope"><span id="searchIn">${say('search.in')}</span><div class="chips" role="group" aria-labelledby="searchIn">${chip('case', chat.case ? say('search.thisCaseNo', {no: esc(chat.case.caseNo)}) : say('search.thisCase'))}${chip('doc', say('search.thisDocument'))}${chip('all', say('search.all'))}</div>
    ${chat.mode === 'doc' ? '' : `<div class="chips filters"><select class="btn" id="searchType" aria-label="${say('search.type')}" onchange="setFilter('documentType',this.value)">${option('', say('search.type.all'))}${types.map(x => option(x, `${say('search.type')}: ${documentType(x)}`, f.documentType === x)).join('')}</select>
      <details class="search-pop"><summary class="btn">${f.from || f.to ? say('search.date.on') : say('search.date.any')}${icon('down')}</summary><div><label>${say('search.from')}<input class="input" type="date" value="${esc(f.from || '')}" onchange="setFilter('from',this.value)"></label><label>${say('search.to')}<input class="input" type="date" value="${esc(f.to || '')}" onchange="setFilter('to',this.value)"></label></div></details>
      ${chat.mode === 'all' ? `<details class="search-pop" ontoggle="if(this.open)loadFilters()"><summary class="btn">${say('search.more')}${more ? ` (${more})` : ''}${icon('down')}</summary><div id="filterFields">${say('search.loading')}</div></details>` : ''}
      ${Object.values(f).some(Boolean) ? `<button type="button" class="text-link" onclick="clearFilters()">${say('search.clear')}</button>` : ''}</div>`}</div>${choose}`;
}

function setChatMode(mode) {
  chat.mode = mode;
  drawScope();
  showSendButton();
  $('#mode-' + mode).focus();
}

function chooseSearchCase(id) {
  const found = cache.documents.find(d => d.caseUuid === id);
  chat.case = found ? {id, caseNo: found.caseId} : null;
  drawScope();
  showSendButton();
  $('#searchCase').focus();
}

function chooseSearchDocument(id) {
  const found = cache.documents.find(d => d.id === id);
  chat.doc = found ? {id, name: found.name, caseNo: found.caseId} : null;
  showSendButton();
  if (found) viewDocument(id);
}

/** Also called from the window of an open document, which other pages show too. */
async function askAboutDocument(id) {
  if ($('#modal').open) closeDialog();
  if (view !== 'documents') setView('documents');
  for (let i = 0; i < 50 && !$('#documentsPage'); i++) await new Promise(r => setTimeout(r, 100));
  const found = $('#documentsPage') && cache.documents.find(d => d.id === id);
  if (!found) return;
  chat.mode = 'doc';
  drawScope();
  $('#searchDocument').value = id;
  chooseSearchDocument(id);
  $('#searchInput').focus();
}

async function loadFilters() {
  const box = $('#filterFields');
  try {
    const c = chat.choices ||= await api('/ai/search/filters');
    const select = (key, items, value) => `<label>${say('search.filter.' + key)}<select class="input" onchange="setFilter('${key}',this.value)"><option value="">${say('search.any')}</option>${items.map(i => `<option value="${esc(i[value])}" ${chat.filters[key] === i[value] ? 'selected' : ''}>${esc(i.name)}</option>`).join('')}</select></label>`;
    box.innerHTML = select('caseType', c.caseTypes, 'code') + select('stage', c.stages, 'code') + select('unitId', c.units, 'id');
  } catch (e) {
    box.textContent = say('search.filters.failed') + ' ' + e.message;
  }
}

function setFilter(key, value) {
  chat.filters[key] = value;
  // Drawing the row again would close the list the user is still working in.
  const open = document.activeElement?.closest('.search-pop[open]');
  if (!open) { drawScope(); $('#searchType')?.focus(); return; }
  open.addEventListener('toggle', () => { if (open.isConnected && !open.open) drawScope(); }, {once: true});
}

function clearFilters() {
  chat.filters = {};
  drawScope();
}

const readyToAsk = () => chat.mode === 'all' || !!chat[chat.mode];

function showSendButton() {
  const send = $('#searchSend');
  if (!send) return;
  send.textContent = say(chat.running ? 'search.stop' : 'search.button');
  send.classList.toggle('primary', !chat.running);
  $('#searchInput').placeholder = say(chat.mode === 'doc' ? 'search.example.doc' : 'search.example');
}

/* ---------- Asking ---------- */

function sendQuestion() {
  if (chat.running) return chat.running.abort();
  const question = $('#searchInput').value.trim();
  if (!question) { toast(say('search.typeFirst')); return $('#searchInput').focus(); }
  if (!readyToAsk()) { toast(say(chat.mode === 'case' ? 'search.caseFirst' : 'search.documentFirst')); return $(chat.mode === 'case' ? '#searchCase' : '#searchDocument').focus(); }
  document.querySelectorAll('.search-pop[open]').forEach(x => { x.open = false; });
  const {documentType, from, to, ...caseFilters} = chat.filters;
  ask(question, chat.mode === 'doc' ? {doc: chat.doc, filters: {documentId: chat.doc.id}} : chat.mode === 'case' ? {case: chat.case, filters: {caseId: chat.case.id, documentType, from, to}} : {filters: {documentType, from, to, ...caseFilters}});
}

function askAgain() {
  const turn = chat.turns[chat.shown];
  if (!chat.running) ask(turn.question, turn.scope);
}

async function ask(question, scope) {
  const mine = chat, controller = new AbortController();
  const turn = {question, scope, state: 'searching', results: [], sentences: [], citations: [], lines: {}, differences: [], message: null};
  chat.running = controller;
  chat.shown = chat.turns.push(turn) - 1;
  chat.viewing = chat.wanted = null;
  drawAnswer();
  drawViewer();
  showSendButton();
  try {
    if (!await checkSameUser()) {
      toast(say('search.userChanged'));
      return render();
    }
    const body = {question};
    for (const [key, value] of Object.entries(scope.filters)) if (value) body[key] = value;
    const response = await fetch(API + '/ai/search/answer', {method: 'POST', headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf()}, body: JSON.stringify(body), signal: controller.signal});
    if (response.status === 401) {
      resetChat();
      return goToLogin('expired');
    }
    if (!response.ok) throw Error((await response.json().catch(() => ({}))).message || say('search.failed'));
    for await (const event of jsonLines(response.body)) {
      if (mine !== chat) return;
      if (event.type === 'passages') {
        turn.results = event.results;
        turn.state = event.results.length && event.aiAvailable ? 'checking' : 'searching';
      } else if (event.type === 'sentence') {
        turn.sentences.push(event.text);
      } else if (event.type === 'progress') {
        turn.state = 'checking';
        turn.progress = event;
      } else if (event.type === 'done') {
        turn.state = event.outcome;
        turn.message = event.message;
        turn.citations = event.citations || [];
        turn.lines = Object.fromEntries((event.sources || []).map(s => [s.n, s.lines]));
        turn.differences = event.differences || [];
        if (event.answer && !turn.progress) turn.sentences = [event.answer]; // a summary keeps its line for each part
      }
      if (chat.turns[chat.shown] === turn) drawAnswer();
    }
    if (['searching', 'checking'].includes(turn.state)) throw Error(say('search.lost'));
    if (turn.results.length && chat.turns[chat.shown] === turn) viewSource(turn.citations[0] || 1);
  } catch (e) {
    turn.state = e.name === 'AbortError' ? 'stopped' : 'error';
    turn.message = e.name === 'AbortError' ? say('search.stopped') : e instanceof TypeError ? say('search.offline') : e.message;
    if (mine === chat && chat.turns[chat.shown] === turn) drawAnswer();
  } finally {
    if (mine.running === controller) mine.running = null;
    if (mine === chat) showSendButton();
  }
}

/** Reads one JSON object per line. A Telugu letter can be split between two network packets, so decode as a stream. */
async function* jsonLines(stream) {
  const reader = stream.getReader(), decoder = new TextDecoder();
  let rest = '';
  while (true) {
    const {value, done} = await reader.read();
    rest += decoder.decode(value, {stream: !done});
    const lines = rest.split('\n');
    rest = lines.pop();
    for (const line of lines) if (line.trim()) yield JSON.parse(line);
    if (done) return;
  }
}

/* ---------- The answer and its sources ---------- */

function showTurn(index) {
  chat.shown = index;
  chat.viewing = chat.wanted = null;
  const turn = chat.turns[index];
  $('#searchInput').value = chat.draft = turn.question;
  drawAnswer();
  drawViewer();
  if (turn.results.length && !['searching', 'checking'].includes(turn.state)) viewSource(turn.citations[0] || 1);
}

const citeButton = (n, text = n) => `<button type="button" class="cite" onclick="viewSource(${Number(n)},true)" aria-label="${say('search.showSource', {n: Number(n)})}">${Number(text)}</button>`;

/** What the server says about the outcome is English. The usual ones have a label. */
function outcomeText(turn) {
  if (turn.state === 'not_found') return say('search.none');
  if (turn.state === 'not_answered') return say('search.notReliable');
  if (turn.state === 'ai_unavailable') return say(turn.results.length ? 'search.keywordsOnly' : 'search.none.noAi');
  return turn.message || '';
}

function drawAnswer() {
  const box = $('#searchAnswer'), turn = chat.turns[chat.shown];
  if (!box) return;
  const past = chat.turns.map((x, i) => [x, i]).filter(([, i]) => i !== chat.shown).reverse();
  const earlier = past.length ? `<details class="search-past"><summary>${say('search.earlier')} (${past.length})</summary><ul>${past.map(([x, i]) => `<li><button type="button" class="text-link" onclick="showTurn(${i})">${esc(x.question)}</button></li>`).join('')}</ul></details>` : '';
  if (!turn) return box.innerHTML = `<div class="search-start"><h2>${say('search.start')}</h2><p>${say('search.start.text')}</p></div>`;
  const waiting = turn.state === 'searching' ? say('search.searching') : turn.state === 'checking' ? turn.progress ? say('chat.reading', turn.progress) : say('search.checking') : '';
  const part = turn.progress, text = esc(turn.sentences.join('')).replace(/\[(\d+)\]/g, (all, n) => turn.results[n - 1] ? citeButton(n) : '');
  const filtered = Object.keys(turn.scope.filters).some(k => turn.scope.filters[k]);
  const hint = !turn.results.length && ['not_found', 'ai_unavailable'].includes(turn.state) ? ' ' + say(filtered ? 'search.tryWider' : 'search.tryOther') : '';
  const again = ['error', 'stopped', 'ai_unavailable'].includes(turn.state) ? ` <button type="button" class="text-link" onclick="askAgain()">${say('search.again')}</button>` : '';
  const note = waiting ? '' : outcomeText(turn);
  const main = turn.results.map((r, i) => i + 1).filter(n => turn.citations.includes(n) || turn.lines[n]), first = main.length ? main : turn.results.slice(0, 3).map((r, i) => i + 1), rest = turn.results.map((r, i) => i + 1).filter(n => !first.includes(n));
  const scope = turn.scope.doc ? `${turn.scope.doc.name}, ${turn.scope.doc.caseNo}` : turn.scope.case ? turn.scope.case.caseNo : say('search.all');
  const done = !waiting && turn.results.length > 0;
  box.innerHTML = `<h2>${say('search.answer')}</h2><p class="search-asked">${esc(turn.question)} <small>${say('search.askedIn', {where: esc(scope)})}</small></p>
    <div aria-live="polite">${part && text ? `<p class="answer-summary">${say('chat.summary')}</p>` : ''}${text ? `<p class="answer-text">${text}</p>` : ''}
    ${waiting ? `<p class="answer-wait"><i></i>${waiting}</p>${part?.parts > 1 ? `<progress class="answer-progress" max="${Number(part.parts)}" value="${Number(part.part) - 1}">${waiting}</progress><p class="answer-care">${say('chat.long')}</p>` : ''}` : ''}
    ${note ? `<p class="answer-note ${turn.state}">${esc(note)}${hint}${again}</p>` : ''}
    ${turn.differences.map(d => `<p class="search-check"><b>${say('search.check')}</b> ${say('search.differ.' + d.kind)} ${d.values.map(v => `${esc(v.text)} ${citeButton(v.n)}`).join(` ${say('search.and')} `)}. ${say('search.differ.note')}</p>`).join('')}</div>
    ${turn.results.length ? `<h2>${say(main.length ? 'search.sources' : 'search.passages')}</h2><ul class="source-list">${first.map(n => sourceRow(turn, n)).join('')}</ul>
      ${rest.length ? `<details class="search-rest"><summary>${say('search.others', {n: rest.length})}</summary><ul class="source-list">${rest.map(n => sourceRow(turn, n)).join('')}</ul></details>` : ''}` : ''}
    ${done ? `<div class="search-actions">${text ? `<button type="button" class="btn" onclick="copyAnswer()">${say('search.copy')}</button>` : ''}${main.length ? `<button type="button" class="btn" onclick="useInDraft()">${say('search.use')}</button>` : ''}${text ? `<button type="button" class="btn" onclick="reportAnswer()">${say('search.report')}</button>` : ''}</div>` : ''}
    ${earlier}${text ? `<p class="search-foot">${say('search.care')}</p>` : ''}`;
}

const pagesOf = r => r.pageFrom ? say('search.page', {n: r.pageFrom + (r.pageTo && r.pageTo !== r.pageFrom ? '–' + r.pageTo : '')}) : '';

function sourceRow(turn, n) {
  const r = turn.results[n - 1], here = chat.viewing?.source === n;
  return `<li><button type="button" class="source ${here ? 'here' : ''}" ${here ? 'aria-current="true"' : ''} data-source="${n}" onclick="viewSource(${n},true)"><span class="cite">${n}</span><span class="source-main"><b>${esc(r.title)}</b><small>${[documentType(r.documentType), pagesOf(r)].filter(Boolean).map(esc).join(', ')}</small><small class="source-case">${esc(r.caseNo)}</small></span><span class="source-view">${say(here ? 'search.viewing' : 'search.view')}</span></button></li>`;
}

/* ---------- The document on the right ---------- */

/** scroll: the user pressed something, so on a phone the document, which is below the answer, comes into view. */
async function viewSource(n, scroll) {
  const turn = chat.turns[chat.shown], r = turn?.results[n - 1];
  if (!r) return;
  const focus = document.activeElement?.dataset?.source;
  await viewDocument(r.documentId, {source: n, pageFrom: r.pageFrom, pageTo: r.pageTo, lines: turn.lines[n] || keywordLines(r)});
  if (focus) $(`#searchAnswer [data-source="${focus}"]`)?.focus();
  if (scroll && matchMedia('(max-width:900px)').matches) $('#searchView').scrollIntoView({behavior: matchMedia('(prefers-reduced-motion:reduce)').matches ? 'auto' : 'smooth'});
}

/** The lines of a passage with the words of the question in them, when no answer names a line. */
const keywordLines = r => String(r.highlighted || '').split(/\n+|(?<=[.!?])\s+/).filter(x => x.includes('\u0001')).map(x => x.replace(/[\u0001\u0002]/g, ''));

async function viewDocument(id, at = {}) {
  const mine = chat, wanted = chat.wanted = Symbol();
  let d;
  try {
    // Opening a document is recorded, so the pages of one document are read once.
    d = chat.viewing?.document.id === id ? chat.viewing.document : await api('/documents/' + encodeURIComponent(id));
  } catch (e) {
    return toast(say('search.notOpened') + ' ' + e.message);
  }
  if (mine !== chat || chat.wanted !== wanted) return;
  const pages = [];
  for (const p of d.pages) {
    const last = pages.at(-1);
    if (last && p.page && last.page === p.page) last.text += '\n\n' + p.text; else pages.push({...p});
  }
  const inPassage = p => !at.pageFrom || (p.page >= at.pageFrom && p.page <= (at.pageTo || at.pageFrom));
  let index = pages.findIndex(p => inPassage(p) && linePlaces(p.text, at.lines).length);
  if (index < 0) index = Math.max(0, pages.findIndex(inPassage));
  chat.viewing = {document: d, pages, index, source: at.source, lines: at.lines || []};
  drawAnswer();
  drawViewer();
}

/** Where these lines stand in the text, in order. Spaces and line breaks may differ. */
function linePlaces(text, lines = []) {
  const places = [];
  for (const line of lines) {
    const words = line.trim().split(/\s+/).filter(Boolean).map(w => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    const found = words.length && text.match(new RegExp(words.join('\\s+')));
    if (found && !places.some(p => found.index < p[1] && p[0] < found.index + found[0].length)) places.push([found.index, found.index + found[0].length]);
  }
  return places.sort((a, b) => a[0] - b[0]);
}

function markedText(text, lines) {
  let html = '', at = 0;
  for (const [from, to] of linePlaces(text, lines)) {
    html += esc(text.slice(at, from)) + `<mark>${esc(text.slice(from, to))}</mark>`;
    at = to;
  }
  return html + esc(text.slice(at));
}

function drawViewer() {
  const box = $('#searchView'), v = chat.viewing;
  if (!box) return;
  if (!v) {
    return box.innerHTML = `<div class="view-head"><h2>${say('search.yourDocuments')}</h2><span>${cache.documents.length}</span></div>${cache.documents.length ? `<ul class="view-list">${cache.documents.map(d => `<li><div><b>${esc(d.name)}</b><small>${esc([documentType(d.type), d.caseId].join(' · '))}</small></div><button type="button" class="text-link" onclick="viewDocument('${esc(d.id)}')" aria-label="${say('search.view')}: ${esc(d.name)}, ${esc(d.caseId)}">${say('search.view')}</button><button type="button" class="text-link" onclick="askAboutDocument('${esc(d.id)}')" aria-label="${say('search.ask')}: ${esc(d.name)}, ${esc(d.caseId)}">${say('search.ask')}</button></li>`).join('')}</ul>` : `<p>${say('search.noDocuments')}</p>`}`;
  }
  const d = v.document, page = v.pages[v.index], secret = /restricted|confidential|secret/i.test(d.classification);
  box.innerHTML = `<div class="view-head"><h2>${esc(d.name)}</h2>${d.classification ? `<span class="view-class ${secret ? 'secret' : ''}">${esc(d.classification.charAt(0).toUpperCase() + d.classification.slice(1))}</span>` : ''}<span id="viewPage" role="status">${v.pages.length ? say('search.pageOf', {n: v.index + 1, all: v.pages.length}) : ''}</span></div>
    <p class="view-from"><button type="button" class="text-link" onclick="openCase('${esc(d.caseUuid)}')">${esc(d.caseId)}</button> · ${esc(documentType(d.type))}<button type="button" class="text-link view-all" onclick="chat.viewing=null;drawAnswer();drawViewer()">${say('search.yourDocuments')}</button></p>
    <div class="view-desk" tabindex="0" role="region" aria-label="${esc(d.name)}"><div class="view-paper">${page ? markedText(page.text, v.lines) : say('search.noText')}</div></div>
    <div class="view-foot"><button type="button" class="btn" id="viewBack" onclick="turnPage(-1)" ${v.index > 0 ? '' : 'disabled'}>‹ ${say('search.previous')}</button><button type="button" class="btn" id="viewNext" onclick="turnPage(1)" ${v.index < v.pages.length - 1 ? '' : 'disabled'}>${say('search.next')} ›</button><button type="button" class="btn view-open" onclick="openDocument('${esc(d.id)}',${Number(page?.page) || 0})">${say('search.openFull')}</button></div>`;
  const mark = $('.view-paper mark'), desk = $('.view-desk');
  if (mark) desk.scrollTop = Math.max(0, mark.getBoundingClientRect().top - desk.getBoundingClientRect().top - 60);
}

function turnPage(by) {
  chat.viewing.index += by;
  drawViewer();
  const same = $(by < 0 ? '#viewBack' : '#viewNext');
  (same.disabled ? $(by < 0 ? '#viewNext' : '#viewBack') : same).focus();
}

/* ---------- Copy, use in a document, report ---------- */

const namedSource = r => [r.title, pagesOf(r), r.caseNo].filter(Boolean).join(', ');

async function copyAnswer() {
  const turn = chat.turns[chat.shown], used = turn.results.map((r, i) => [r, i + 1]).filter(([, n]) => turn.citations.includes(n) || turn.lines[n]);
  const text = [turn.question, turn.sentences.join('').trim(), ...turn.differences.map(d => `${say('search.check')} ${say('search.differ.' + d.kind)} ${d.values.map(v => `${v.text} [${v.n}]`).join(` ${say('search.and')} `)}.`),
    say('search.sources') + ':\n' + used.map(([r, n]) => `[${n}] ${namedSource(r)}`).join('\n'), say('search.care')].join('\n\n');
  try {
    await navigator.clipboard.writeText(text);
    toast(say('search.copied'));
  } catch {
    // Some browsers refuse that without HTTPS. The text can then be copied by hand.
    dialog(say('search.copy'), `<textarea class="input" id="copyText" rows="12" readonly aria-label="${say('search.copy')}">${esc(text)}</textarea><p class="field-hint">${say('search.copyByHand')}</p>`, button(say('search.close'), 'closeDialog()'));
    $('#copyText').select();
  }
}

/** The lines behind the answer, word for word from the documents of one case. The AI's own sentences are not used: a document may only hold AI text that was written and checked there. */
function draftLines(caseNo) {
  const turn = chat.turns[chat.shown];
  return Object.entries(turn.lines).filter(([n]) => turn.results[n - 1].caseNo === caseNo).flatMap(([n, lines]) => lines.map(line => `${[turn.results[n - 1].title, pagesOf(turn.results[n - 1])].filter(Boolean).join(', ')}: “${line}”`));
}

async function useInDraft() {
  const turn = chat.turns[chat.shown], first = turn.results[(turn.citations[0] || Number(Object.keys(turn.lines)[0])) - 1], lines = draftLines(first.caseNo);
  if (!lines.length) return toast(say('search.use.noLines'));
  let d;
  try { d = await api('/drafts'); } catch (e) { return toast(e.message); }
  const open = d.items.filter(i => i.canEdit && i.caseNo === first.caseNo), mayStart = d.cases.some(c => c.id === first.caseUuid);
  cache.quoted = {caseId: first.caseUuid, lines};
  dialog(say('search.use'), `<p>${say('search.use.text', {no: esc(first.caseNo)})}</p><ul class="quoted">${lines.map(x => `<li>${esc(x)}</li>`).join('')}</ul>${open.length ? `<label>${say('search.use.which')}<select class="input" id="quoteInto">${open.map(i => `<option value="${esc(i.id)}">${esc(i.title)}</option>`).join('')}</select></label>` : `<p class="field-hint">${say(mayStart ? 'search.use.none' : 'search.use.cannot')}</p>`}`,
    button(say('search.close'), 'closeDialog()') + (mayStart ? button(say('search.use.new'), "closeDialog();startPaper(cache.quoted.caseId)", open.length ? 'btn' : 'btn primary') : '') + (open.length ? button(say('search.use.add'), "putQuotes($('#quoteInto').value)", 'btn primary') : ''));
}

/** Opens the document and adds the lines at its end, as text of the user. */
async function putQuotes(id) {
  const {lines} = cache.quoted, done = say('search.use.added');
  closeDialog();
  await openPaper(id);
  if (paper?.id !== id || !paper.page?.canEdit) return;
  editPaper(content => content.push(...lines.map(line => ({id: paperId(), type: 'paragraph', runs: [{t: line}]}))));
  $('#paper').lastElementChild?.scrollIntoView({block: 'center'});
  toast(done);
}

function reportAnswer() {
  dialog(say('search.report'), `<p>${say('search.report.text')}</p><label for="wrongNote">${say('search.report.what')}</label><textarea class="input" id="wrongNote" rows="4" maxlength="500"></textarea><p class="reg-note bad" id="wrongProblem" role="alert" hidden></p>`,
    button(say('search.close'), 'closeDialog()') + button(say('search.report.send'), 'sendReport(this)', 'btn primary'));
  $('#wrongNote').focus();
}

async function sendReport(at) {
  const turn = chat.turns[chat.shown], r = turn.results[(turn.citations[0] || 1) - 1], note = $('#wrongNote').value.trim(), problem = text => { $('#wrongProblem').hidden = false; $('#wrongProblem').textContent = text; };
  if (!note) { problem(say('search.report.empty')); return $('#wrongNote').focus(); }
  at.disabled = true;
  try {
    await api('/ai/search/report', {method: 'POST', body: JSON.stringify({question: turn.question, documentId: r.documentId, note})});
    closeDialog();
    toast(say('search.report.sent'));
  } catch (e) { problem(e.message); at.disabled = false; }
}

/* ---------- Opening a document or case ---------- */

async function openDocument(id, page) {
  try {
    const d = await api('/documents/' + encodeURIComponent(id));
    dialog(esc(d.name), `<p class="doc-meta">${esc(d.caseId)} · ${esc(d.type)} · ${esc(d.classification)}</p>
      <div class="doc-text">${d.pages.length ? d.pages.map(p => `<section class="${page && p.page === page ? 'here' : ''}">${p.page ? `<small>Page ${esc(p.page)}</small>` : ''}<p>${esc(p.text)}</p></section>`).join('') : '<p>This document has no readable text.</p>'}</div>`,
      `<button class="btn" onclick="closeDialog()">Close</button>${me.canReadDocuments ? `<button class="btn primary" onclick="askAboutDocument('${esc(d.id)}')">Ask about this document</button>` : ''}`);
    $('.doc-text .here')?.scrollIntoView({block: 'nearest'});
  } catch (e) {
    toast(e.status === 401 ? 'Please sign in again' : 'The document could not be opened: ' + e.message);
  }
}

async function openCase(id) {
  try {
    await showCase(id);
  } catch (e) {
    toast('The case could not be opened: ' + e.message);
  }
}

/* ---------- Search index, for administrators ---------- */

async function startIndexing() {
  try {
    await api('/admin/search-index', {method: 'POST'});
  } catch (e) {
    if (e.status !== 409) return toast('Indexing could not start: ' + e.message);
  }
  watchIndexing();
}

async function watchIndexing() {
  const box = $('#indexStatus');
  if (!box) return;
  try {
    const s = await api('/admin/search-index'), p = s.progress, finished = p.indexed + p.unchanged + p.failed, button = $('#indexButton');
    if (!box.isConnected) return;
    button.disabled = p.running;
    box.innerHTML = p.running
      ? `<b>Updating the search index</b><progress max="${p.total || 1}" value="${finished}"></progress><span>${finished} of ${p.total} documents</span>`
      : `<b>Search index</b><span>${s.indexedDocuments} of ${s.documents} documents ready${s.failedDocuments ? `, ${s.failedDocuments} failed` : ''}${p.error ? `. Last update stopped: ${esc(p.error)}` : ''}</span>`;
    if (p.running) setTimeout(watchIndexing, 1500);
  } catch (e) {
    box.textContent = 'The index status could not be read: ' + e.message;
  }
}
