/* The AI search page: a chat. On a computer the list of chats, the conversation and the source document stand side by side; on a phone one at a time.
   Uses $, esc, api, head, button, toast, dialog and showCase from app.js, startPaper and openPaper from drafting.js, and the labels of labels.js.
   Chats are kept on the server for their owner only. On this page everything is cleared on sign-out or change of user. */
let chat = newChat(), chatList = null;

/** topic: the case that the chat talks about, or null. doc: one chosen document. turns: the questions. viewing: the document on the right, or null for the list of documents. part: what a phone shows. */
function newChat() {
  return {id: null, title: null, topic: null, doc: null, filters: {}, choices: null, turns: [], running: null, viewing: null, draft: '', part: 'talk', checked: 0};
}

/** Forgets everything on screen. Called when the user changes or signs out, so one officer never sees another's questions. */
function resetChat() {
  chat.running?.abort();
  chat = newChat();
  chatList = null;
  summaries = {};
  if ($('#documentsPage')) $('#content').innerHTML = '';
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
    asking = null;
    resetChat();
    showUser();
    return false;
  }
  return true;
}

const plural = (n, word) => `${n} ${word}${n === 1 ? '' : 's'}`;
const say = t;
const documentType = code => LABELS.en['search.type.' + code] ? say('search.type.' + code) : String(code || '').replaceAll('_', ' ');

/* ---------- The page ---------- */

async function documents() {
  await checkSameUser();
  [cache.documents, cache.cases, chatList] = await Promise.all([api('/documents'), api('/cases'), api('/ai/chats')]);
  await refreshChat();
  drawSearch();
}

function drawSearch() {
  const typed = $('#searchInput')?.value ?? chat.draft;
  $('#content').innerHTML = head(say('search.title'), say('search.sub'))
    + `<div class="ai-search" id="documentsPage"><div class="chat-tabs" role="group" aria-label="${say('search.title')}">${['list', 'talk', 'source'].map(x => `<button type="button" class="btn chip" data-part="${x}" onclick="showPart('${x}')">${say('chat.part.' + x)}</button>`).join('')}</div>
      <div class="chat-grid"><section class="panel chat-list" id="chatList" aria-label="${say('chat.part.list')}"></section>
      <section class="panel search-answer" id="chatTalk" aria-label="${say('chat.part.talk')}"><div class="chat-topic" id="chatTopic" role="status"></div><div class="chat-log" id="searchAnswer" role="log" tabindex="0" aria-label="${say('chat.part.talk')}"></div>
        <form class="search-box" onsubmit="event.preventDefault();sendQuestion()"><div class="search-line"><input class="input" id="searchInput" maxlength="500" autocomplete="off" aria-label="${say('search.question')}" oninput="chat.draft=this.value"><button class="btn primary" id="searchSend"></button></div><div id="searchScope"></div></form></section>
      <section class="panel search-view" id="searchView" tabindex="-1" aria-label="${say('search.document')}"></section></div></div>`;
  $('#searchInput').value = chat.draft = typed;
  showPart(chat.part);
  drawChatList();
  drawTopic();
  drawScope();
  showSendButton();
  drawTalk();
  drawViewer();
  if (chat.turns.length) scrollToTurn(chat.turns.length - 1);
}

/** On a small screen only this part is shown. */
function showPart(part) {
  chat.part = part;
  $('#documentsPage').dataset.part = part;
  for (const b of document.querySelectorAll('.chat-tabs button')) b.setAttribute('aria-pressed', b.dataset.part === part);
}

/* ---------- The list of chats ---------- */

function drawChatList() {
  const box = $('#chatList');
  if (!box) return;
  const row = c => `<li class="${c.id === chat.id ? 'here' : ''}"><button type="button" class="chat-open" onclick="openChat('${esc(c.id)}')" ${c.id === chat.id ? 'aria-current="true"' : ''}><b class="${c.hidden ? 'hidden-title' : ''}">${c.hidden ? say('chat.hiddenTitle') : esc(c.title)}</b><small>${esc(dayText(c.lastUsed))}</small></button>
    <span>${c.hidden ? '' : `<button type="button" class="text-link" onclick="renameChat('${esc(c.id)}')">${say('chat.rename')}</button>`}<button type="button" class="text-link" onclick="deleteChat('${esc(c.id)}')">${say('chat.delete')}</button></span></li>`;
  box.innerHTML = `<button type="button" class="btn primary" id="newChat" onclick="startNewChat()">${say('chat.new')}</button>${chatList?.chats.length ? `<ul>${chatList.chats.map(row).join('')}</ul>` : `<p class="field-hint">${say('chat.none')}</p>`}<p class="chat-keep">${say('chat.keep', {days: chatList?.days ?? 90})}</p>`;
}

async function listChats() {
  const mine = chat, found = await api('/ai/chats');
  if (mine !== chat) return;
  chatList = found;
  drawChatList();
}

function startNewChat() {
  chat.running?.abort();
  chat = {...newChat(), choices: chat.choices};
  $('#searchInput').value = '';
  drawSearch();
  $('#searchInput').focus();
}

async function openChat(id) {
  if (id === chat.id && !chat.running) await refreshChat(); else {
    const before = chat;
    let found;
    try { found = await api('/ai/chats/' + id); } catch (e) { toast(e.message); return listChats(); }
    if (before !== chat) return;
    chat.running?.abort();
    chat = {...newChat(), choices: chat.choices, id: found.id, title: found.title, topic: found.caseId ? {id: found.caseId, caseNo: found.caseNo} : null, turns: found.turns.map(oldTurn), checked: Date.now()};
    $('#searchInput').value = '';
  }
  chat.part = 'talk';
  drawSearch();
}

/** Asks the server again which questions may be shown and which cases have changed. New answers on the page stay as they are. */
async function refreshChat() {
  const mine = chat;
  if (!mine.id || mine.running) return;
  mine.checked = Date.now();
  let found;
  try { found = await api('/ai/chats/' + mine.id); } catch (e) {
    if (e.status === 404 && mine === chat) chat = newChat();
    return;
  }
  if (mine !== chat || mine.running) return;
  const here = Object.fromEntries(mine.turns.map(x => [x.id, x]));
  mine.turns = found.turns.map(x => x.hidden || !here[x.id] || here[x.id].hidden ? oldTurn(x) : Object.assign(here[x.id], {changed: x.changed}));
  mine.title = found.title;
  if (mine.topic && !cache.cases?.some(c => c.caseId === mine.topic.id)) mine.topic = null;
  if (mine.viewing?.turn && !mine.turns.some(x => x === mine.viewing.turn && !x.hidden)) mine.viewing = null;
}

/** When the user comes back to the window. There is no timer, because that would keep an idle session signed in. */
async function noticeChat() {
  if (document.hidden || view !== 'documents' || !$('#documentsPage') || leaving) return;
  if (!await checkSameUser()) return render();
  if (chat.running || Date.now() - chat.checked < 20000) return;
  cache.cases = await api('/cases');
  await refreshChat();
  if (!$('#documentsPage')) return;
  drawTopic();
  drawTalk();
  drawViewer();
  await listChats();
}
document.addEventListener('visibilitychange', noticeChat);
window.addEventListener('focus', noticeChat);

function renameChat(id) {
  const found = chatList.chats.find(c => c.id === id);
  dialog(say('chat.rename'), `<form id="renameForm" onsubmit="event.preventDefault();saveChatName('${esc(id)}')"><label for="chatName">${say('chat.name')}</label><input class="input" id="chatName" maxlength="80" value="${esc(found.title)}"><p class="field-error" id="chatNameError" role="alert"></p></form>`, button(say('search.close'), 'closeDialog()') + button(say('chat.save'), `saveChatName('${esc(id)}')`, 'btn primary'));
  $('#chatName').select();
}

async function saveChatName(id) {
  try {
    await api('/ai/chats/' + id, {method: 'PUT', body: JSON.stringify({title: $('#chatName').value})});
    closeDialog();
    await listChats();
  } catch (e) { $('#chatNameError').textContent = e.message; }
}

function deleteChat(id) {
  dialog(say('chat.delete'), `<p>${say('chat.delete.text')}</p>`, button(say('search.close'), 'closeDialog()') + button(say('chat.delete'), `reallyDeleteChat('${esc(id)}')`, 'btn primary'));
}

async function reallyDeleteChat(id) {
  try { await api('/ai/chats/' + id, {method: 'DELETE'}); } catch (e) { if (e.status !== 404) return toast(e.message); }
  closeDialog();
  if (id === chat.id) startNewChat();
  toast(say('chat.deleted'));
  await listChats();
}

/* ---------- What the chat talks about, and the filters ---------- */

function drawTopic() {
  const box = $('#chatTopic');
  if (!box) return;
  const clear = `<button type="button" onclick="clearTopic()" aria-label="${say('chat.clearTopic')}" title="${say('chat.clearTopic')}">${icon('close')}</button>`;
  box.innerHTML = chat.doc ? `<span>${say('chat.about')}</span><b class="topic">${esc(chat.doc.name)}, ${esc(chat.doc.caseNo)}${clear}</b>` : chat.topic ? `<span>${say('chat.about')}</span><b class="topic">${esc(chat.topic.caseNo)}${clear}</b>`
    : `<span>${say('chat.about')}</span><b>${say('chat.about.all')}</b><select class="input" id="searchCase" aria-label="${say('record.choose')}" onchange="chooseSearchCase(this.value)"><option value="">${say('record.choose')}</option>${cache.cases.map(c => `<option value="${esc(c.caseId)}">${esc(c.id)}, ${esc(named(c.category))}</option>`).join('')}</select>`;
}

function clearTopic() {
  if (chat.doc) chat.doc = null; else chat.topic = null;
  drawTopic();
  drawScope();
  showSendButton();
  $('#searchInput').focus();
}

function chooseSearchCase(id) {
  const found = cache.cases.find(c => c.caseId === id);
  if (!found) return;
  chat.topic = {id, caseNo: found.id};
  drawTopic();
  drawScope();
  $('#searchInput').focus();
}

function drawScope() {
  const box = $('#searchScope');
  if (!box) return;
  const f = chat.filters, option = (value, text, on) => `<option value="${esc(value)}" ${on ? 'selected' : ''}>${esc(text)}</option>`;
  const papers = cache.documents.filter(d => !chat.topic || d.caseUuid === chat.topic.id), cases = [...new Map(papers.map(d => [d.caseUuid, d.caseId]))], types = ['case_record', ...new Set(cache.documents.map(d => d.type))].sort();
  const date = (key, label) => `<label>${say(label)}<input class="input" type="date" value="${esc(f[key] || '')}" onchange="setFilter('${key}',this.value)"></label>`;
  box.innerHTML = `<details class="search-pop" ontoggle="if(this.open)loadFilters()"><summary class="btn" id="filterCount"></summary><div>
      <label>${say('search.thisDocument')}<select class="input" id="searchDocument" onchange="chooseSearchDocument(this.value)">${option('', say('search.any'))}${cases.map(([id, no]) => `<optgroup label="${esc(no)}">${papers.filter(d => d.caseUuid === id).map(d => option(d.id, d.name, chat.doc?.id === d.id)).join('')}</optgroup>`).join('')}</select></label>
      ${chat.doc ? '' : `<label>${say('search.type')}<select class="input" id="searchType" onchange="setFilter('documentType',this.value)">${option('', say('search.any'))}${types.map(x => option(x, documentType(x), f.documentType === x)).join('')}</select></label>
      ${chat.topic ? '' : date('from', 'search.from') + date('to', 'search.to') + `<div id="filterFields">${say('search.loading')}</div>`}`}
      <button type="button" class="text-link" onclick="clearFilters()">${say('search.clear')}</button></div></details>`;
  countFilters();
}

/** Only the filters that apply now: a chosen document needs none, and a chosen case has only one type, stage and unit. */
const usedFilters = () => Object.fromEntries(Object.entries(chat.filters).filter(([key, value]) => value && !chat.doc && (!chat.topic || key === 'documentType')));

function countFilters() {
  const n = Object.keys(usedFilters()).length + (chat.doc ? 1 : 0);
  $('#filterCount').innerHTML = `${say('chat.filters')}${n ? ` (${n})` : ''}${icon('down')}`;
}

function chooseSearchDocument(id) {
  const found = cache.documents.find(d => d.id === id);
  chat.doc = found ? {id, name: found.name, caseNo: found.caseId} : null;
  if (found) chat.topic = {id: found.caseUuid, caseNo: found.caseId};
  drawTopic();
  drawScope();
  showSendButton();
  if (found) viewDocument(id);
}

/** Also called from the window of an open document, which other pages show too. */
async function askAboutDocument(id) {
  if ($('#modal').open) closeDialog();
  if (view !== 'documents') setView('documents');
  for (let i = 0; i < 50 && !$('#documentsPage'); i++) await new Promise(r => setTimeout(r, 100));
  if (!$('#documentsPage') || !cache.documents.some(d => d.id === id)) return;
  chooseSearchDocument(id);
  showPart('talk');
  $('#searchInput').focus();
}

async function loadFilters() {
  const box = $('#filterFields');
  if (!box) return;
  try {
    const c = chat.choices ||= await api('/ai/search/filters');
    const select = (key, items, value) => `<label>${say('search.filter.' + key)}<select class="input" onchange="setFilter('${key}',this.value)"><option value="">${say('search.any')}</option>${items.map(i => `<option value="${esc(i[value])}" ${chat.filters[key] === i[value] ? 'selected' : ''}>${esc(named(i.name))}</option>`).join('')}</select></label>`;
    box.innerHTML = select('caseType', c.caseTypes, 'code') + select('stage', c.stages, 'code') + select('unitId', c.units, 'id');
  } catch (e) {
    box.textContent = say('search.filters.failed') + ' ' + e.message;
  }
}

function setFilter(key, value) {
  chat.filters[key] = value;
  countFilters();
}

function clearFilters() {
  chat.filters = {};
  chat.doc = null;
  drawTopic();
  drawScope();
  showSendButton();
}

function showSendButton() {
  const send = $('#searchSend');
  if (!send) return;
  send.textContent = say(chat.running ? 'search.stop' : 'chat.ask');
  send.classList.toggle('primary', !chat.running);
  $('#searchInput').placeholder = say(chat.doc ? 'search.example.doc' : chat.turns.length ? 'chat.next' : 'search.example');
}

/* ---------- Asking ---------- */

function sendQuestion() {
  if (chat.running) return chat.running.abort();
  const question = $('#searchInput').value.trim();
  if (!question) { toast(say('search.typeFirst')); return $('#searchInput').focus(); }
  document.querySelectorAll('.search-pop[open]').forEach(x => { x.open = false; });
  $('#searchInput').value = chat.draft = '';
  ask(question);
}

/** The same question as it was understood, in the same place. The new answer is added at the end. */
function askAgain(i, more = {}) {
  const turn = chat.turns[i], {caseNo, ...scope} = turn.scope;
  ask(turn.understood || turn.question, {...scope, caseId: cache.cases.find(c => c.id === caseNo)?.caseId ?? null, ...more});
}

/** The same question, answered from the documents of the case. */
const askDocuments = i => askAgain(i, {caseId: chat.turns[i].record.caseId, documentsOnly: true});

/** The same question without a case and without filters. */
function askEverywhere(i) {
  chat.topic = chat.doc = null;
  ask(chat.turns[i].understood || chat.turns[i].question, {});
}

/** The answer to "Which case?". The question that was not answered makes room for it. */
function askInCase(i, id) {
  const turn = chat.turns[i];
  chooseSearchCase(id);
  chat.turns.splice(i, 1);
  drawTalk();
  ask(turn.question, {caseId: id, replaces: turn.id});
}

/** where: for a question that is asked again, the case, document and filters it had. */
async function ask(question, where) {
  if (chat.running) return;
  const mine = chat, controller = new AbortController();
  const turn = {question, scope: {}, state: 'searching', results: [], sentences: [], citations: [], lines: {}, differences: [], message: null};
  mine.running = controller;
  mine.turns.push(turn);
  mine.viewing = mine.wanted = null;
  showPart('talk');
  drawTalk();
  scrollToTurn(mine.turns.length - 1);
  drawViewer();
  showSendButton();
  try {
    if (!await checkSameUser()) {
      toast(say('search.userChanged'));
      return render();
    }
    const body = {question, chat: true, chatId: mine.id, ...(where || (mine.doc ? {documentId: mine.doc.id} : {caseId: mine.topic?.id, ...usedFilters()}))};
    const response = await fetch(API + '/ai/search/answer', {method: 'POST', headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf()}, body: JSON.stringify(body), signal: controller.signal});
    if (response.status === 401) {
      resetChat();
      return goToLogin('expired');
    }
    if (!response.ok) {
      const problem = await response.json().catch(() => ({}));
      throw Error(problem.code && LABELS.en['message.' + problem.code] ? say('message.' + problem.code) : named(problem.message) || say('search.failed'));
    }
    for await (const event of jsonLines(response.body)) {
      if (mine !== chat) return;
      takeEvent(turn, event);
      if (event.type === 'chat') startedChat(event);
      if (event.type === 'done' && event.caseId && !mine.topic && !mine.doc) {
        mine.topic = {id: event.caseId, caseNo: event.caseNo};
        turn.talkingAbout = event.caseNo;
        drawTopic();
        drawScope();
      }
      drawTurn(mine.turns.indexOf(turn));
      if (event.type === 'record' && event.record.outcome === 'summary') {
        const id = event.record.caseId;
        controller.signal.addEventListener('abort', () => summaries[id]?.stop?.abort());
        scrollToTurn(mine.turns.indexOf(turn));
        return await openSummary(id);
      }
    }
    if (['searching', 'checking'].includes(turn.state)) throw Error(say('search.lost'));
    if (turn.results.length) viewSource(mine.turns.indexOf(turn), turn.citations[0] || 1);
  } catch (e) {
    turn.state = e.name === 'AbortError' ? 'stopped' : 'error';
    turn.message = e.name === 'AbortError' ? say('search.stopped') : e instanceof TypeError ? say('search.offline') : e.message;
    if (mine === chat) drawTurn(mine.turns.indexOf(turn));
  } finally {
    if (mine.running === controller) mine.running = null;
    if (mine === chat) {
      showSendButton();
      // A summary takes long enough to scroll down meanwhile.
      if (!turn.summary) scrollToTurn(mine.turns.indexOf(turn));
    }
  }
}

/** The first line of an answer: the server has kept the question, and says which case the chat talks about now. */
function startedChat(event) {
  chat.id = event.chatId;
  chat.title = event.title;
  chat.topic = event.caseId ? {id: event.caseId, caseNo: event.caseNo} : null;
  if (!event.scope.documentId) chat.doc = null;
  chatList.chats = [{id: event.chatId, title: event.title, hidden: false, lastUsed: event.askedAt}, ...chatList.chats.filter(c => c.id !== event.chatId)];
  drawChatList();
  drawTopic();
  drawScope();
}

/** Puts one line of the server into the question it belongs to. Old answers are kept as the same lines. */
function takeEvent(turn, event) {
  if (event.type === 'chat') {
    Object.assign(turn, {id: event.turnId, askedAt: event.askedAt, understood: event.understood, scope: event.scope});
    if (event.switched) turn.talkingAbout = event.caseNo;
  } else if (event.type === 'record') {
    turn.record = event.record;
    turn.state = event.record.outcome;
    if (turn.state === 'summary') turn.summary = event.record.caseId;
  } else if (event.type === 'passages') {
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
    if (event.answer && (!turn.progress || !turn.sentences.length)) turn.sentences = [event.answer]; // a new summary keeps its line for each part
  }
}

function oldTurn(x) {
  const turn = {id: x.id, question: x.question, understood: x.understood, askedAt: x.askedAt, hidden: x.hidden, changed: x.changed, scope: x.scope, old: true, results: [], sentences: [], citations: [], lines: {}, differences: [], message: null};
  for (const event of x.events) takeEvent(turn, event);
  turn.state = x.outcome;
  if (x.outcome === 'stopped') turn.message = say('search.stopped');
  return turn;
}

/* ---------- Recorded details of one case ---------- */

/** One piece of a value, in the language of the user. What people wrote stays as it is. */
function recordPart({kind, value}) {
  if (kind === 'date' || kind === 'time') return dayText(value);
  if (kind === 'due') return say('record.due', {date: dayText(value)});
  if (kind === 'collected') return say('record.collected', {date: dayText(value)});
  if (kind === 'holder') return say('record.holder', {name: value});
  if (kind === 'state') return say('record.' + value);
  if (kind === 'stage') return say('stage.' + value);
  if (kind === 'days') return say(value === '1' ? 'record.day' : 'record.days', {n: value});
  if (kind === 'name') return named(value);
  if (kind === 'excessPercentage') return Number(value) + '%';
  if (CASE_AMOUNTS.includes(kind)) return rupees(value);
  return ['priority', 'status', 'outcome', 'documentType', 'evidenceStatus', 'taskStatus', 'source', 'sections', 'confidentiality', 'courtResult', 'municipality'].includes(kind) ? valueName(kind, value) : value;
}
const CASE_AMOUNTS = ['amountDemanded', 'amountRecovered', 'openingAssets', 'closingAssets', 'income', 'expenditure', 'excess', 'estimatedLoss', 'unaccountedCash'];

/** 2026-12-22 11:15 as "22 Dec 2026, 11:15". */
function dayText(value) {
  const [day, time] = value.split(/[ T]/), [y, m, d] = day.split('-');
  return `${Number(d)} ${named(MONTH_NAMES[m - 1])} ${y}${time ? ', ' + time.slice(0, 5) : ''}`;
}

/** One row of values. Two dates next to each other are a period. */
const recordRow = row => row.map((p, n) => (!n ? '' : p.kind === 'date' && row[n - 1].kind === 'date' ? ' – ' : ', ') + recordPart(p)).join('');

function recordHtml(record, i) {
  const value = l => l.state === 'other_type' ? `<span class="record-none">${say('record.otherType')}</span>` : l.state === 'missing' ? `<span class="record-none">${say('figures.notRecorded')}</span>`
    : l.rows.length === 1 ? esc(recordRow(l.rows[0])) : `<ul>${l.rows.map(r => `<li>${esc(recordRow(r))}</li>`).join('')}</ul>`;
  return `<dl class="record">${record.lines.map(l => `<div><dt>${esc(fieldName(l.field))}</dt><dd>${value(l)}</dd></div>`).join('')}</dl><p class="answer-care">${say('record.from', {no: esc(record.caseNo)})}</p>
    <div class="search-actions"><button type="button" class="btn" onclick="openCase('${esc(record.caseId)}')">${say('record.open_case')}</button><button type="button" class="btn" onclick="askDocuments(${i})">${say('record.documents')}</button></div>`;
}

/** One short question: which case? The cases of this chat come first. */
function whichCase(turn, i) {
  const first = turn.record.choices || [], option = c => `<option value="${esc(c.caseId)}">${esc(c.id)}, ${esc(named(c.category))}</option>`;
  return `<p class="which-ask">${say('record.which')}</p>${first.length ? `<div class="chips">${first.slice(0, 6).map(c => `<button type="button" class="btn chip" onclick="askInCase(${i},'${esc(c.id)}')">${esc(c.no)}</button>`).join('')}</div>` : ''}
    <label class="which-case">${first.length ? say('chat.otherCase') : ''}<select class="input" aria-label="${say('record.choose')}" onchange="if(this.value)askInCase(${i},this.value)"><option value="">${say('record.choose')}</option>${cache.cases.map(option).join('')}</select></label>`;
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

/* ---------- The conversation ---------- */

const citeButton = (i, n) => `<button type="button" class="cite" onclick="viewSource(${i},${Number(n)},true)" aria-label="${say('search.showSource', {n: Number(n)})}">${Number(n)}</button>`;

/** What the server says about the outcome is English. The usual ones have a label. */
function outcomeText(turn) {
  if (turn.state === 'not_found') return say('search.none');
  if (turn.state === 'not_answered') return say('search.notReliable');
  if (turn.state === 'ai_unavailable') return say(turn.results.length ? 'search.keywordsOnly' : 'search.none.noAi');
  return turn.message || '';
}

function drawTalk() {
  const box = $('#searchAnswer');
  if (!box) return;
  box.innerHTML = chat.turns.length ? chat.turns.map((x, i) => `<article class="turn" data-turn="${i}"></article>`).join('') : startHtml();
  chat.turns.forEach((x, i) => drawTurn(i));
}

function drawTurn(i) {
  const box = $(`#searchAnswer [data-turn="${i}"]`), turn = chat.turns[i];
  if (!box) return;
  box.innerHTML = turnHtml(turn, i);
  if (turn.summary && !turn.old) drawSummary(turn.summary);
}

/** The question at the top, or the end of the conversation if there is less to show. */
function scrollToTurn(i) {
  const log = $('#searchAnswer'), box = $(`#searchAnswer [data-turn="${i}"]`);
  if (box) log.scrollTop = box.offsetTop - 12;
}

/** Four questions about cases of this user: their own ones first, and those with documents. */
function samples() {
  const papers = new Set(cache.documents.map(d => d.caseUuid)), last = casePage?.data?.caseId, worth = c => (c.caseId === last ? 8 : 0) + (c.officer === me.displayName ? 4 : 0) + (papers.has(c.caseId) ? 2 : 0) + (c.stage === 'Judgement' ? 0 : 1);
  const cases = [...cache.cases].sort((a, b) => worth(b) - worth(a)), a = cases[0], b = cases.find(c => c.category !== a.category && worth(c) >= 3) || cases[1] || a;
  if (!a) return [];
  const byType = {'Trap': 'demanded', 'Disproportionate Assets': 'excess', 'Criminal Misconduct': 'loss', 'Surprise Check': 'irregularities'}[b.category] || 'sections';
  return [['explain', a], [byType, b], ['evidence', a], ['stages', b]].map(([key, c]) => say('chat.sample.' + key, {no: c.id}));
}

function startHtml() {
  const questions = samples();
  return `<div class="search-start"><h2>${say('search.start')}</h2><p>${say('search.start.text')}</p>${questions.length ? `<ul class="samples">${questions.map(q => `<li><button type="button" class="btn" onclick="ask(this.textContent)">${esc(q)}</button></li>`).join('')}</ul>` : ''}</div>`;
}

function turnHtml(turn, i) {
  const time = turn.askedAt ? `<small>${esc(dayText(turn.askedAt))}</small>` : '';
  if (turn.hidden) return `<p class="answer-note turn-hidden">${say('chat.hidden')} ${time}</p>`;
  const again = `<button type="button" class="text-link" onclick="askAgain(${i})">${say('search.again')}</button>`;
  return `<div class="turn-question"><p>${esc(turn.question)}</p>${time}</div><div class="turn-answer">${turn.talkingAbout ? `<p class="turn-topic">${say('chat.nowAbout', {no: esc(turn.talkingAbout)})}</p>` : ''}
    ${turn.understood ? `<p class="answer-care">${say('chat.understood', {question: esc(turn.understood)})}</p>` : ''}${turn.changed ? `<p class="answer-note not_answered" role="status">${say('chat.changed')} ${again}</p>` : ''}${answerHtml(turn, i, again)}</div>`;
}

function answerHtml(turn, i, askAgainButton) {
  if (turn.summary) return turn.old ? `<p class="answer-note">${say('chat.oldSummary', {no: esc(turn.record.caseNo)})} ${askAgainButton}</p>` : summaryBox(turn.summary);
  if (turn.record) return (turn.record.corrected ? `<p class="answer-care">${esc(say('figures.corrected', {question: turn.record.corrected}))}</p>` : '') + (turn.state === 'which_case' ? whichCase(turn, i) : recordHtml(turn.record, i));
  const waiting = turn.state === 'searching' ? say('search.searching') : turn.state === 'checking' ? turn.progress ? say('chat.reading', turn.progress) : say('search.checking') : '';
  const part = turn.progress, text = esc(turn.sentences.join('')).replace(/\[(\d+)\]/g, (all, n) => turn.results[n - 1] ? citeButton(i, n) : '');
  const narrow = Object.keys(turn.scope).some(k => k !== 'documentsOnly'), empty = !turn.results.length && ['not_found', 'ai_unavailable'].includes(turn.state);
  const again = ['error', 'stopped', 'ai_unavailable'].includes(turn.state) ? ' ' + askAgainButton : '';
  const everywhere = narrow && (empty || turn.state === 'not_answered') ? ` <button type="button" class="text-link" onclick="askEverywhere(${i})">${say('chat.everywhere')}</button>` : '';
  const note = waiting ? '' : outcomeText(turn);
  const main = turn.results.map((r, k) => k + 1).filter(n => turn.citations.includes(n) || turn.lines[n]), first = main.length ? main : turn.results.slice(0, 3).map((r, k) => k + 1), rest = turn.results.map((r, k) => k + 1).filter(n => !first.includes(n));
  // A question about two cases that only one of them answers must not look like a comparison.
  const about = [...new Set((turn.question.toUpperCase().match(/\b(?:DEMO-\d+|ACB\/\d+\/\d+)\b/g) || []))], answeredFrom = new Set(turn.results.filter((r, k) => main.includes(k + 1)).map(r => r.caseNo)), missing = about.length > 1 ? about.filter(no => !answeredFrom.has(no)) : [];
  const paper = turn.scope.documentId && cache.documents.find(d => d.id === turn.scope.documentId), where = paper ? `${paper.name}, ${paper.caseId}` : turn.scope.caseNo;
  return `<div aria-live="polite">${part && text ? `<p class="answer-summary">${say('chat.summary')}</p>` : ''}${text ? `<p class="answer-text">${text}</p>` : ''}
    ${waiting ? `<p class="answer-wait"><i></i>${waiting}</p>${part?.parts > 1 ? `<progress class="answer-progress" max="${Number(part.parts)}" value="${Number(part.part) - 1}">${waiting}</progress><p class="answer-care">${say('chat.long')}</p>` : ''}` : ''}
    ${!waiting && text && missing.length ? `<p class="search-check">${say('chat.onlyFrom', {no: esc(missing.join(', '))})}</p>` : ''}
    ${note ? `<p class="answer-note ${turn.state}">${esc(note)}${empty && !narrow ? ' ' + say('search.tryOther') : ''}${again}${everywhere}</p>` : ''}
    ${turn.differences.map(d => `<p class="search-check"><b>${say('search.check')}</b> ${say('search.differ.' + d.kind)} ${d.values.map(v => `${esc(v.text)} ${citeButton(i, v.n)}`).join(` ${say('search.and')} `)}. ${say('search.differ.note')}</p>`).join('')}</div>
    ${where ? `<p class="answer-care">${say('search.askedIn', {where: esc(where)})}</p>` : ''}
    ${turn.results.length ? `<h3>${say(main.length ? 'search.sources' : 'search.passages')}</h3><ul class="source-list">${first.map(n => sourceRow(turn, i, n)).join('')}</ul>
      ${rest.length ? `<details class="search-rest"><summary>${say('search.others', {n: rest.length})}</summary><ul class="source-list">${rest.map(n => sourceRow(turn, i, n)).join('')}</ul></details>` : ''}` : ''}
    ${!waiting && turn.results.length ? `<div class="search-actions">${text ? `<button type="button" class="btn" onclick="copyAnswer(${i})">${say('search.copy')}</button>` : ''}${main.length ? `<button type="button" class="btn" onclick="useInDraft(${i})">${say('search.use')}</button>` : ''}${text ? `<button type="button" class="btn" onclick="reportAnswer(${i})">${say('search.report')}</button>` : ''}</div>` : ''}
    ${text ? `<p class="search-foot">${say('search.care')}</p>` : ''}`;
}

const pagesOf = r => r.pageFrom ? say('search.page', {n: r.pageFrom + (r.pageTo && r.pageTo !== r.pageFrom ? '–' + r.pageTo : '')}) : '';

/** The details of a case are a source too. They have no document. */
const sourceTitle = r => r.documentId ? r.title : say('search.type.case_record');

function sourceRow(turn, i, n) {
  const r = turn.results[n - 1], here = chat.viewing?.turn === turn && chat.viewing.source === n;
  return `<li><button type="button" class="source ${here ? 'here' : ''}" ${here ? 'aria-current="true"' : ''} data-source="${n}" onclick="viewSource(${i},${n},true)"><span class="cite">${n}</span><span class="source-main"><b>${esc(sourceTitle(r))}</b><small>${[r.documentId ? documentType(r.documentType) : r.caseNo, pagesOf(r)].filter(Boolean).map(esc).join(', ')}</small><small class="source-case">${esc(r.caseNo)}</small></span><span class="source-view">${say(here ? 'search.viewing' : 'search.view')}</span></button></li>`;
}

/* ---------- The document on the right ---------- */

/** Marks the source that is open in the conversation. */
function setViewing(viewing) {
  const before = chat.viewing;
  chat.viewing = viewing;
  for (const turn of new Set([before?.turn, viewing?.turn])) if (turn) drawTurn(chat.turns.indexOf(turn));
  drawViewer();
}

/** pressed: the user chose it, so a phone goes from the conversation to the document. */
async function viewSource(i, n, pressed) {
  const turn = chat.turns[i], r = turn?.results[n - 1];
  if (!r) return;
  const focus = document.activeElement?.dataset?.source;
  if (!r.documentId) {
    chat.wanted = null;
    setViewing({turn, document: {id: 'case-' + r.caseUuid, record: true, name: sourceTitle(r), caseUuid: r.caseUuid, caseId: r.caseNo, type: 'case_record', classification: ''}, pages: [{page: null, text: r.text}], index: 0, source: n, lines: turn.lines[n] || keywordLines(r)});
  } else await viewDocument(r.documentId, {turn, source: n, pageFrom: r.pageFrom, pageTo: r.pageTo, lines: turn.lines[n] || keywordLines(r)});
  if (focus) $(`#searchAnswer [data-turn="${i}"] [data-source="${focus}"]`)?.focus();
  if (pressed) showPart('source');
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
  setViewing({turn: at.turn, document: d, pages, index, source: at.source, lines: at.lines || []});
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
    box.innerHTML = `<div class="view-head"><h2>${say('search.yourDocuments')}</h2><span>${cache.documents.length}</span></div>${cache.documents.length ? `<ul class="view-list">${cache.documents.map(d => `<li><div><b>${esc(d.name)}</b><small>${esc([documentType(d.type), d.caseId].join(' · '))} ${searchState(d.id)}</small></div><button type="button" class="text-link" onclick="viewDocument('${esc(d.id)}')" aria-label="${say('search.view')}: ${esc(d.name)}, ${esc(d.caseId)}">${say('search.view')}</button><button type="button" class="text-link" onclick="askAboutDocument('${esc(d.id)}')" aria-label="${say('search.ask')}: ${esc(d.name)}, ${esc(d.caseId)}">${say('search.ask')}</button></li>`).join('')}</ul>` : `<p>${say('search.noDocuments')}</p>`}`;
    return showSearchStates();
  }
  const d = v.document, page = v.pages[v.index], secret = /restricted|confidential|secret/i.test(d.classification);
  box.innerHTML = `<div class="view-head"><h2>${esc(d.name)}</h2>${d.classification ? `<span class="view-class ${secret ? 'secret' : ''}">${esc(named(d.classification.charAt(0).toUpperCase() + d.classification.slice(1)))}</span>` : ''}<span id="viewPage" role="status">${v.pages.length ? say('search.pageOf', {n: v.index + 1, all: v.pages.length}) : ''}</span></div>
    <p class="view-from"><button type="button" class="text-link" onclick="openCase('${esc(d.caseUuid)}')">${esc(d.caseId)}</button> · ${esc(documentType(d.type))}<button type="button" class="text-link view-all" onclick="setViewing(null)">${say('search.yourDocuments')}</button></p>
    <div class="view-desk" tabindex="0" role="region" aria-label="${esc(d.name)}"><div class="view-paper">${page ? markedText(page.text, v.lines) : say('search.noText')}</div></div>
    <div class="view-foot"><button type="button" class="btn" id="viewBack" onclick="turnPage(-1)" ${v.index > 0 ? '' : 'disabled'}>‹ ${say('search.previous')}</button><button type="button" class="btn" id="viewNext" onclick="turnPage(1)" ${v.index < v.pages.length - 1 ? '' : 'disabled'}>${say('search.next')} ›</button><button type="button" class="btn view-open" onclick="${d.record ? `openCase('${esc(d.caseUuid)}')` : `openDocument('${esc(d.id)}',${Number(page?.page) || 0})`}">${say(d.record ? 'summary.openCase' : 'search.openFull')}</button></div>`;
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

const namedSource = r => [sourceTitle(r), pagesOf(r), r.caseNo].filter(Boolean).join(', ');

async function copyAnswer(i) {
  const turn = chat.turns[i], used = turn.results.map((r, i) => [r, i + 1]).filter(([, n]) => turn.citations.includes(n) || turn.lines[n]);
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
function draftLines(turn, caseNo) {
  return Object.entries(turn.lines).filter(([n]) => turn.results[n - 1].caseNo === caseNo).flatMap(([n, lines]) => lines.map(line => `${[turn.results[n - 1].title, turn.results[n - 1].pageFrom && labelIn('en', 'search.page', {n: turn.results[n - 1].pageFrom})].filter(Boolean).join(', ')}: “${line}”`));
}

async function useInDraft(i) {
  const turn = chat.turns[i], first = turn.results[(turn.citations[0] || Number(Object.keys(turn.lines)[0])) - 1], lines = draftLines(turn, first.caseNo);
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

function reportAnswer(i) {
  dialog(say('search.report'), `<p>${say('search.report.text')}</p><label for="wrongNote">${say('search.report.what')}</label><textarea class="input" id="wrongNote" rows="4" maxlength="500"></textarea><p class="reg-note bad" id="wrongProblem" role="alert" hidden></p>`,
    button(say('search.close'), 'closeDialog()') + button(say('search.report.send'), `sendReport(this,${Number(i)})`, 'btn primary'));
  $('#wrongNote').focus();
}

async function sendReport(at, i) {
  const turn = chat.turns[i], r = turn.results[(turn.citations[0] || 1) - 1], note = $('#wrongNote').value.trim(), problem = text => { $('#wrongProblem').hidden = false; $('#wrongProblem').textContent = text; };
  if (!note) { problem(say('search.report.empty')); return $('#wrongNote').focus(); }
  at.disabled = true;
  try {
    await api('/ai/search/report', {method: 'POST', body: JSON.stringify({question: turn.question, documentId: r.documentId, caseId: r.documentId ? null : r.caseUuid, note})});
    closeDialog();
    toast(say('search.report.sent'));
  } catch (e) { problem(e.message); at.disabled = false; }
}

/* ---------- Opening a document or case ---------- */

async function openDocument(id, page) {
  try {
    const d = await api('/documents/' + encodeURIComponent(id));
    dialog(esc(d.name), `<p class="doc-meta">${esc(d.caseId)} · ${esc(documentType(d.type))} · ${esc(named(d.classification.charAt(0).toUpperCase() + d.classification.slice(1)))}</p>
      <div class="doc-text">${d.pages.length ? d.pages.map(p => `<section class="${page && p.page === page ? 'here' : ''}">${p.page ? `<small>${t('document.page', {n: esc(p.page)})}</small>` : ''}<p>${esc(p.text)}</p></section>`).join('') : `<p>${t('search.noText')}</p>`}</div>`,
      `<button class="btn" onclick="closeDialog()">${t('action.close')}</button>${me.canReadDocuments ? `<button class="btn primary" onclick="askAboutDocument('${esc(d.id)}')">${t('document.ask')}</button>` : ''}`);
    $('.doc-text .here')?.scrollIntoView({block: 'nearest'});
  } catch (e) {
    toast(t('document.failed', {why: e.message}));
  }
}

async function openCase(id) {
  try {
    await showCase(id);
  } catch (e) {
    toast(t('document.caseFailed', {why: e.message}));
  }
}

/* ---------- Whether the AI search can find a document ---------- */

const searchStates = {};
let statesTimer;

/** Put beside a document. showSearchStates() fills it in after the page is drawn. */
const searchState = id => id ? `<span class="search-state" data-document="${esc(id)}">${searchStateText(id)}</span>` : '';

function searchStateText(id) {
  const s = searchStates[id];
  if (!s) return '';
  const colour = s.state === 'ready' ? 'good' : s.state === 'waiting' ? 'warn' : s.reason === 'not_text' ? '' : 'red';
  return `<span class="pill ${colour}">${t('search.state.' + s.state)}</span>${s.reason ? ` <span class="state-why">${t('search.state.' + s.reason)}</span>` : ''}`;
}

/** While a document is getting ready it asks again, for at most three minutes, because a request keeps an idle session signed in. */
async function showSearchStates(tries = 60) {
  clearTimeout(statesTimer);
  const boxes = () => [...document.querySelectorAll('[data-document]')], ids = [...new Set(boxes().map(b => b.dataset.document))];
  if (!ids.length || !can('document:read')) return;
  try {
    for (const s of await api('/ai/search/states', {method: 'POST', body: JSON.stringify({ids})})) searchStates[s.id] = s;
  } catch { return; }
  for (const b of boxes()) {
    const text = searchStateText(b.dataset.document);
    if (b.innerHTML !== text) b.innerHTML = text;
  }
  clearTimeout(statesTimer);
  if (tries && ids.some(i => searchStates[i]?.state === 'waiting')) statesTimer = setTimeout(() => showSearchStates(tries - 1), 3000);
}

/* ---------- Search index, for administrators ---------- */

async function startIndexing() {
  try {
    await api('/admin/search-index', {method: 'POST'});
  } catch (e) {
    if (e.status !== 409) return toast(t('index.notStarted', {why: e.message}));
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
      ? `<b>${t('index.updating')}</b><progress max="${p.total || 1}" value="${finished}"></progress><span>${t('index.progress', {done: finished, all: p.total})}</span>`
      : `<b>${t('menu.index')}</b><span>${[t('index.ready', {done: s.indexedDocuments, all: s.documents}), s.failedDocuments && t('index.failed', {n: s.failedDocuments}), p.error && t('index.stopped', {why: esc(p.error)})].filter(Boolean).join(', ')}</span>`;
    if (p.running) setTimeout(watchIndexing, 1500);
  } catch (e) {
    box.textContent = t('index.unread', {why: e.message});
  }
}
