/* The "Ask your documents" panel on the Documents page. Uses $, esc, api, toast, dialog and showCase from app.js.
   Nothing here is saved: the chat is cleared on refresh, sign-out or change of user. */
let chat = newChat();

function newChat() {
  return {mode: 'all', doc: null, filters: {}, choices: null, turns: [], running: null, tab: 'documents'};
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

const highlight = text => esc(text).replaceAll('\u0001', '<mark>').replaceAll('\u0002', '</mark>');
const plural = (n, word) => `${n} ${word}${n === 1 ? '' : 's'}`;

/* ---------- Panel ---------- */

function chatPanel() {
  if (!me.canReadDocuments) {
    return `<section class="panel chat"><div class="chat-empty"><h3>Ask your documents</h3><p>Your role does not include reading case documents, so there is nothing to search.</p></div></section>`;
  }
  return `<section class="panel chat" aria-label="Ask your documents">
    <div class="chat-head">
      <div class="chat-title"><h2>Ask your documents</h2><button class="text-link" id="chatClear" onclick="clearChat()">Clear chat</button></div>
      <div class="chat-modes" role="group" aria-label="Where to search">
        <button id="modeAll" onclick="setChatMode('all')">All my documents</button>
        <button id="modeDoc" onclick="setChatMode('doc')">This document</button>
      </div>
      <div id="chatScope"></div>
    </div>
    <div class="chat-turns" id="chatTurns"></div>
    <form class="chat-form" onsubmit="event.preventDefault();sendQuestion()">
      <textarea class="input" id="chatInput" rows="2" maxlength="500" aria-label="Your question" onkeydown="chatKey(event)"></textarea>
      <button class="btn primary" id="chatSend" type="submit">Ask</button>
    </form>
  </section>`;
}

/** Fills the panel after the page has been drawn. */
function startChatPanel() {
  setDocumentsTab(chat.tab);
  if (!me.canReadDocuments) return;
  showChatScope();
  showTurns();
  showSendButton();
}

function setDocumentsTab(tab) {
  chat.tab = tab;
  $('#documentsPage')?.setAttribute('data-tab', tab);
  document.querySelectorAll('.page-tabs button').forEach(b => b.setAttribute('aria-pressed', b.dataset.tab === tab));
}

function setChatMode(mode) {
  chat.mode = mode;
  showChatScope();
  showSendButton();
}

function askAboutDocument(id) {
  const found = cache.documents?.find(d => d.id === id);
  if (!found) return;
  if ($('#modal').open) closeDialog();
  chat.doc = {id: found.id, name: found.name, caseNo: found.caseId};
  setDocumentsTab('ask');
  setChatMode('doc');
  $('#chatInput')?.focus();
}

function showChatScope() {
  const box = $('#chatScope');
  if (!box) return;
  $('#modeAll').setAttribute('aria-pressed', chat.mode === 'all');
  $('#modeDoc').setAttribute('aria-pressed', chat.mode === 'doc');
  $('#chatInput').placeholder = chat.mode === 'doc' ? 'Ask about this document' : 'Ask in English or Telugu';
  if (chat.mode === 'doc') {
    box.innerHTML = chat.doc
      ? `<div class="chat-doc"><b>${esc(chat.doc.name)}</b><span>${esc(chat.doc.caseNo)}</span></div>`
      : `<div class="chat-doc none">Choose a document first: press <b>Ask</b> next to it in the document list. <button type="button" class="text-link only-small" onclick="setDocumentsTab('documents')">Show documents</button></div>`;
    return;
  }
  const active = Object.values(chat.filters).filter(Boolean).length;
  box.innerHTML = `<details class="chat-filters" ontoggle="if(this.open)loadFilters()"><summary>Filters${active ? ` (${active} on)` : ''}</summary><div id="filterFields">Loading filters…</div></details>`;
}

async function loadFilters() {
  const box = $('#filterFields');
  try {
    const c = chat.choices ||= await api('/ai/search/filters');
    const select = (key, label, all, items, value) => `<label>${label}<select class="input" onchange="setFilter('${key}',this.value)"><option value="">${all}</option>${items.map(i => `<option value="${esc(i[value])}" ${chat.filters[key] === i[value] ? 'selected' : ''}>${esc(i.name)}</option>`).join('')}</select></label>`;
    const date = (key, label) => `<label>${label}<input class="input" type="date" value="${esc(chat.filters[key] || '')}" onchange="setFilter('${key}',this.value)"></label>`;
    box.innerHTML = select('caseType', 'Case type', 'All types', c.caseTypes, 'code') + select('stage', 'Stage', 'All stages', c.stages, 'code')
      + select('unitId', 'Unit', 'All units', c.units, 'id') + date('from', 'Case registered from') + date('to', 'Case registered to')
      + '<button type="button" class="text-link" onclick="clearFilters()">Clear filters</button>';
  } catch (e) {
    box.textContent = 'The filters could not be loaded: ' + e.message;
  }
}

function setFilter(key, value) {
  chat.filters[key] = value;
  const active = Object.values(chat.filters).filter(Boolean).length;
  $('.chat-filters summary').textContent = 'Filters' + (active ? ` (${active} on)` : '');
}

function clearFilters() {
  chat.filters = {};
  showChatScope();
}

function clearChat() {
  chat.running?.abort();
  chat.turns = [];
  showTurns();
}

function chatKey(event) {
  // isComposing: Enter is also used to pick a word on some Telugu keyboards.
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    if (!chat.running) sendQuestion();
  }
}

function showSendButton() {
  const send = $('#chatSend');
  if (!send) return;
  send.textContent = chat.running ? 'Stop' : 'Ask';
  send.classList.toggle('primary', !chat.running);
  send.disabled = !chat.running && chat.mode === 'doc' && !chat.doc;
}

/* ---------- Asking ---------- */

function sendQuestion() {
  if (chat.running) return chat.running.abort();
  const question = $('#chatInput').value.trim();
  if (!question) return toast('Type a question first');
  if (chat.mode === 'doc' && !chat.doc) return toast('Choose a document first');
  $('#chatInput').value = '';
  ask(question, chat.mode === 'doc' ? chat.doc : null, chat.mode === 'doc' ? {} : {...chat.filters});
}

function askAgain(index) {
  const turn = chat.turns[index];
  if (!chat.running) ask(turn.question, turn.doc, turn.filters);
}

async function ask(question, doc, filters) {
  const mine = chat, controller = new AbortController();
  const turn = {question, doc, filters, state: 'searching', results: [], sentences: [], citations: [], message: null};
  chat.running = controller;
  chat.turns.push(turn);
  showTurns();
  showSendButton();
  try {
    if (!await checkSameUser()) {
      toast('The signed-in user has changed. Please ask again.');
      return render();
    }
    const body = {question, documentId: doc?.id};
    for (const [key, value] of Object.entries(filters)) if (value) body[key] = value;
    const response = await fetch(API + '/ai/search/answer', {method: 'POST', headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf()}, body: JSON.stringify(body), signal: controller.signal});
    if (response.status === 401) {
      resetChat();
      return goToLogin('expired');
    }
    if (!response.ok) throw Error((await response.json().catch(() => ({}))).message || 'The question could not be sent.');
    for await (const event of jsonLines(response.body)) {
      if (mine !== chat) return;
      if (event.type === 'passages') {
        turn.results = event.results;
        turn.state = event.results.length && event.aiAvailable ? 'checking' : 'searching';
        showPassages(turn);
      } else if (event.type === 'sentence') {
        turn.sentences.push(event.text);
      } else if (event.type === 'progress') {
        turn.state = 'checking';
        turn.progress = event;
      } else if (event.type === 'done') {
        turn.state = event.outcome;
        turn.message = event.message;
        turn.citations = event.citations || [];
        if (event.answer && !turn.progress) turn.sentences = [event.answer]; // a summary keeps its line for each part
        showPassages(turn);
      }
      showAnswer(turn);
      keepNewestInView(false);
    }
    if (['searching', 'checking'].includes(turn.state)) throw Error('The connection was lost before the answer was finished.');
  } catch (e) {
    turn.state = e.name === 'AbortError' ? 'stopped' : 'error';
    turn.message = e.name === 'AbortError' ? 'Stopped.' : e instanceof TypeError ? 'The server could not be reached.' : e.message;
    if (mine === chat) showAnswer(turn);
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

/* ---------- Showing questions and answers ---------- */

function showTurns() {
  const box = $('#chatTurns');
  if (!box) return;
  $('#chatClear').hidden = !chat.turns.length;
  box.innerHTML = chat.turns.length ? chat.turns.map((t, i) => `<article class="turn" id="turn${i}">
      <div class="turn-question">${esc(t.question)}${t.doc ? `<small>In: ${esc(t.doc.name)}, ${esc(t.doc.caseNo)}</small>` : ''}</div>
      <div class="turn-answer" aria-live="polite"></div>
      <div class="turn-passages"></div>
    </article>`).join('')
    : `<div class="chat-empty"><h3>Ask a question about your cases</h3><p>Answers come only from documents you can open, and each one shows its source. Every question is separate, so include the details you need.</p></div>`;
  chat.turns.forEach(t => { showAnswer(t); showPassages(t); });
  keepNewestInView(true);
}

/** Keeps the newest question at the top while its answer grows, unless the reader has scrolled away. */
function keepNewestInView(always) {
  const box = $('#chatTurns'), last = $('#turn' + (chat.turns.length - 1));
  if (!last || (!always && Math.abs(box.scrollTop - chat.scrolledTo) > 2)) return;
  box.scrollTop = last.offsetTop - box.offsetTop;
  chat.scrolledTo = box.scrollTop;
}

function showAnswer(turn) {
  const index = chat.turns.indexOf(turn), box = $(`#turn${index} .turn-answer`);
  if (!box) return;
  const waiting = turn.state === 'searching' ? 'Searching your documents...' : turn.state === 'checking' ? turn.progress ? t('chat.reading', turn.progress) : 'Checking sources...' : '';
  const text = esc(turn.sentences.join('')).replace(/\[(\d+)\]/g, (all, n) => turn.results[n - 1] ? `<button class="cite" onclick="showSource(${index},${n})" aria-label="Show source ${n}">${n}</button>` : '');
  const again = ['error', 'stopped', 'ai_unavailable'].includes(turn.state) ? `<button class="text-link" onclick="askAgain(${index})">Ask again</button>` : '';
  const hint = !turn.results.length && ['not_found', 'ai_unavailable'].includes(turn.state) ? (Object.values(turn.filters).some(Boolean) ? ' Try other words or clear the filters.' : ' Try other words.') : '';
  const part = turn.progress, reading = part && waiting;
  box.innerHTML = (part && text ? `<p class="answer-summary">${t('chat.summary')}</p>` : '') + (text ? `<p class="answer-text">${text}</p>` : '')
    + (waiting ? `<p class="answer-wait"><i></i>${waiting}</p>${reading && part.parts > 1 ? `<progress class="answer-progress" max="${Number(part.parts)}" value="${Number(part.part) - 1}">${waiting}</progress><p class="answer-care">${t('chat.long')}</p>` : ''}` : '')
    + (turn.message ? `<p class="answer-note ${turn.state}">${esc(turn.message)}${hint} ${again}</p>` : '')
    + (text && !waiting && !part ? '<p class="answer-care">AI-written. Read the source before you rely on it.</p>' : '');
}

function showPassages(turn) {
  const index = chat.turns.indexOf(turn), box = $(`#turn${index} .turn-passages`);
  if (!box || !turn.results.length) return;
  const cards = turn.results.map((r, i) => ({html: passageCard(index, r, i + 1, turn.citations.includes(i + 1)), cited: turn.citations.includes(i + 1)}));
  const first = cards.filter((c, i) => c.cited || (!turn.citations.length && i < 3)), rest = cards.filter(c => !first.includes(c));
  box.innerHTML = `<h4>${turn.citations.length ? 'Sources' : 'Matching passages'}</h4>` + first.map(c => c.html).join('')
    + (rest.length ? `<details><summary>${plural(rest.length, turn.citations.length ? 'other matching passage' : 'more passage')}</summary>${rest.map(c => c.html).join('')}</details>` : '');
}

function passageCard(turn, r, n, cited) {
  const pages = r.pageFrom ? `, page ${r.pageFrom}${r.pageTo && r.pageTo !== r.pageFrom ? '–' + r.pageTo : ''}` : '';
  return `<div class="passage ${cited ? 'cited' : ''}" id="source${turn}-${n}" tabindex="-1">
    <div class="passage-head"><span class="cite">${n}</span><b>${esc(r.title)}</b><small>${esc(r.caseNo)}${pages}</small></div>
    <p>${highlight(r.highlighted)}</p>
    <div class="passage-links"><button class="text-link" onclick="openDocument('${esc(r.documentId)}',${Number(r.pageFrom) || 0})">Open document</button><button class="text-link" onclick="openCase('${esc(r.caseUuid)}')">Open case</button>${r.similarCount ? `<small>${plural(r.similarCount, 'similar passage')} in other documents</small>` : ''}</div>
  </div>`;
}

function showSource(turn, n) {
  const card = $(`#source${turn}-${n}`);
  if (!card) return;
  const hidden = card.closest('details');
  if (hidden) hidden.open = true;
  card.scrollIntoView({block: 'nearest', behavior: 'smooth'});
  card.focus({preventScroll: true});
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
