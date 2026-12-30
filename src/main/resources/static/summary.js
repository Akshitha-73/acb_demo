/* The case summary. One summary for each case, drawn wherever a page has a box for it: the page of a case summary, which the menu and the case page open, and the answer of the AI search.
   Uses $, esc, api, can, head, button, toast, setPage and leaveForm from app.js, lines and caseRows from registration.js, tile, warning, stageName, eventText, nextText and
   escalationText from workflow.js, openDocument, jsonLines and chat from chat.js, csrf from session.js, and t and named from labels.js.
   Everything is read from the database, except "From its documents", in which the server has checked each sentence against a source. */

/** By case ID, for this visit only. data: the case, items: the checked sentences, state: loading, writing, written, nothing_supported, ai_unavailable, lost or stopped. */
let summaries = {};
/** The case page or the menu page, for the way back. */
let summaryFrom = 'summary';

/* ---------- The menu page: choose a case ---------- */

async function summaryPage() {
  cache.cases = await api('/cases');
  if (view !== 'summary') return;
  $('#caseCount').textContent = cache.cases.length;
  $('#content').innerHTML = head(titleMap.summary, t('summary.menu.sub')) + `<div class="panel"><input class="input" id="summaryFind" type="search" autocomplete="off" aria-label="${t('summary.find')}" placeholder="${t('summary.find')}" oninput="drawSummaryCases()"><ul class="work-list summary-cases" id="summaryCases"></ul></div>`;
  drawSummaryCases();
}

function drawSummaryCases() {
  const words = $('#summaryFind').value.toLowerCase().split(/\s+/).filter(Boolean);
  const found = cache.cases.filter(c => { const text = [c.id, c.category, named(c.category), c.unit, c.officer, c.stage, c.title, c.summary].join(' ').toLowerCase(); return words.every(w => text.includes(w)); });
  $('#summaryCases').innerHTML = found.map(c => `<li><div class="work-main"><b>${esc(c.id)}</b> <span class="pill">${esc(named(c.stage))}</span><br><small>${[named(c.category), named(c.unit), named(c.officer)].filter(Boolean).map(esc).join(' · ')}</small></div>
    <div class="work-actions">${button(t('summary.button'), `showSummary('${esc(c.caseId)}')`)}</div></li>`).join('') || `<li>${t('summary.none')}</li>`;
}

/* ---------- The page of one summary ---------- */

function showSummary(id) {
  if (!leaveForm()) return;
  if (view !== 'caseSummary') summaryFrom = view === 'case' ? 'case' : 'summary';
  setPage('caseSummary', 'summary/' + id);
  $('#crumbName').textContent = titleMap.summary;
  $('#content').innerHTML = `<div class="summary-back">${button(t('figures.list.back'), `leaveSummary('${id}')`)}${button(t('summary.openCase'), `showCase('${id}')`)}</div>` + summaryBox(id);
  openSummary(id);
}

function leaveSummary(id) {
  if (summaryFrom === 'case') return showCase(id);
  setView('summary');
}

/* ---------- The summary itself ---------- */

const summaryBox = id => `<div class="summary-page" data-case="${esc(id)}"></div>`;
const summaryBoxes = id => [...document.querySelectorAll(`.summary-page[data-case="${id}"]`)];

/** Shows the summary that was made earlier in this visit, unless the case has changed since or it was not finished. */
async function openSummary(id) {
  const kept = summaries[id];
  if (!kept || ['loading', 'lost', 'stopped'].includes(kept.state)) return makeSummary(id);
  drawSummary(id);
  await checkSummary(id);
  if (summaries[id] === kept && kept.changed && kept.state !== 'writing') makeSummary(id);
}

async function makeSummary(id) {
  summaries[id]?.stop?.abort();
  const mine = summaries[id] = {id, items: [], state: 'loading'};
  drawSummary(id);
  try {
    // The state first: a change while the case is being read is then noticed.
    Object.assign(mine, await api(`/cases/${id}/summary`));
    mine.data = await api('/cases/' + id);
  } catch (e) {
    if (summaries[id] !== mine) return;
    delete summaries[id];
    for (const box of summaryBoxes(id)) box.innerHTML = `<div class="panel">${esc(e.message)}</div>`;
    return;
  }
  if (summaries[id] !== mine) return;
  mine.state = 'writing';
  drawSummary(id);
  await writeSummary(mine);
}

async function writeSummary(mine) {
  const stop = mine.stop = new AbortController();
  try {
    const response = await fetch(`${API}/cases/${mine.id}/summary`, {method: 'POST', headers: {'X-XSRF-TOKEN': csrf()}, signal: stop.signal});
    if (response.status === 401) return goToLogin('expired');
    if (!response.ok) throw Error();
    for await (const line of jsonLines(response.body)) {
      // Nobody is looking any more, so the AI is free for the next question.
      if (summaries[mine.id] !== mine || !summaryBoxes(mine.id).length) { mine.state = 'stopped'; return stop.abort(); }
      if (line.type === 'document') mine.reading = line;
      if (line.type === 'sentence') mine.items.push(line);
      if (line.type === 'done') Object.assign(mine, {state: line.outcome, removed: line.removed});
      drawSummary(mine.id);
    }
    if (mine.state === 'writing') mine.state = 'lost';
  } catch (e) {
    mine.state = e.name === 'AbortError' ? 'stopped' : 'lost';
  }
  drawSummary(mine.id);
}

/** Asks the server whether the case has changed. A case that the user may no longer open disappears. */
async function checkSummary(id) {
  const mine = summaries[id];
  if (!mine?.version) return;
  mine.checked = Date.now();
  try {
    const now = await api(`/cases/${id}/summary`);
    if (now.version === mine.version || mine.changed) return;
    mine.changed = true;
    drawSummary(id);
  } catch (e) {
    if (e.status !== 404) return;
    delete summaries[id];
    for (const box of summaryBoxes(id)) box.innerHTML = `<div class="panel">${esc(e.message)}</div>`;
  }
}

/** When the user comes back to the window or works on the page. There is no timer, because that would keep an idle session signed in. */
function noticeChanges() {
  if (document.hidden) return;
  for (const box of document.querySelectorAll('.summary-page')) if (Date.now() - (summaries[box.dataset.case]?.checked || 0) > 20000) checkSummary(box.dataset.case);
}
document.addEventListener('visibilitychange', noticeChanges);
window.addEventListener('focus', noticeChanges);
document.addEventListener('click', noticeChanges);

function drawSummary(id) {
  const s = summaries[id];
  if (s) for (const box of summaryBoxes(id)) box.innerHTML = s.data ? summaryHtml(s) : `<div class="panel"><p class="answer-wait"><i></i>${t('summary.reading')}</p></div>`;
}

function summaryHtml(s) {
  const c = s.data, w = c.workflow, stage = w.stage, r = c.registration, {extra, details} = caseRows(c), panel = (title, body) => `<section class="panel page-part"><h2>${title}</h2>${body}</section>`;
  const list = items => `<ul class="summary-list">${items.map(x => `<li>${x}</li>`).join('')}</ul>`, evidence = c.evidence.items.filter(i => i.status !== 'withdrawn'), tasks = c.work.tasks;
  const about = [t('summary.about', {type: named(c.category), unit: named(c.unit)}), r.accused.length ? t('summary.about.accused', {names: r.accused.map(a => a.name).join(', ')}) : ''].filter(Boolean).join(' ');
  const facts = [[t('case.stage'), stage.code && stageName(stage.code)], [t('flow.stageDue'), stage.dueOn], [t('field.officerId'), w.officer?.name], [t('case.status'), named(c.status)], ...extra, ...details].filter(([, value]) => value);
  const finished = tasks.filter(x => x.status === 'completed').length, papers = c.documents.items.filter(i => i.status === 'approved').length;
  const done = [...(evidence.length ? [esc(t('summary.done.evidence', {n: evidence.length, items: evidence.map(i => i.number).join(', ')}))] : []), ...(finished ? [esc(t('summary.done.tasks', {n: finished, of: tasks.length}))] : []),
    ...(papers ? [esc(t('summary.done.papers', {n: papers}))] : []), ...w.history.slice(0, 5).map(h => `${esc(eventText(h))} <small>${esc(h.time)}</small>`)];
  const noFile = evidence.filter(i => !i.fileName).map(i => i.number);
  const todo = [...(stage.overdue ? [esc(t('summary.todo.stage', {stage: stageName(stage.code), date: stage.dueOn}))] : []), ...c.deadlines.escalations.map(e => esc(escalationText(e))),
    ...tasks.filter(x => x.status !== 'completed').map(x => esc([x.title, x.owner, x.dueOn && t('flow.due', {date: x.dueOn})].filter(Boolean).join(' · ')) + warning(x.overdue, 'flow.overdue')), ...(noFile.length ? [esc(t('summary.todo.evidence', {items: noFile.join(', ')}))] : [])];
  const none = key => `<p class="field-hint">${t(key)}</p>`, busy = s.state === 'writing';
  return `<div class="page-head"><div><h1>${esc(t('summary.title', {case: c.caseNo}))}</h1><p class="sub">${t('summary.madeAt', {time: s.madeAt})}</p></div><div class="head-actions">${button(t('summary.copy'), `copySummary('${esc(s.id)}')`)}${button(t('summary.print'), 'window.print()')}${button(t('summary.refresh'), `makeSummary('${esc(s.id)}')`, 'btn primary')}</div></div>
    <p class="reg-note summary-care">${t('summary.care')}</p>${s.changed ? `<p class="reg-note bad" role="status">${t('summary.changed')}</p>` : ''}
    ${panel(t('summary.what'), `<p class="summary-text">${esc(about)}</p>${c.description ? `<p class="summary-text">${esc(c.description)}</p>` : ''}`)}
    ${panel(t('summary.facts'), lines(facts))}
    ${panel(t('summary.done'), done.length ? list(done) : none('summary.done.none'))}
    ${panel(t('summary.todo'), todo.length ? list(todo) : none('summary.todo.none'))}
    ${panel(t('summary.next'), `<p class="summary-text"><b>${esc(nextText(w))}</b></p>`)}
    <section class="panel page-part" aria-live="polite"><h2>${t('summary.ai')}</h2>${s.items.length ? `<ul class="summary-papers">${s.items.map(summaryItem).join('')}</ul>${language === 'en' || s.items.every(i => i.quoted) ? '' : none('summary.ai.english')}` : ''}
      ${busy ? `<p class="answer-wait"><i></i>${s.reading ? t('summary.progress.ai', {n: s.reading.no, of: s.reading.of}) : t('summary.reading')}</p>` : {nothing_supported: none('summary.nothing'), ai_unavailable: none('summary.off'), lost: none('summary.lost'), stopped: none('summary.lost')}[s.state] || ''}</section>`;
}

/** One checked sentence, with the line it rests on. A quoted line is its own source. */
function summaryItem(item) {
  const source = x => `${item.quoted ? '' : `“${esc(x.line)}” `}<button type="button" class="text-link" onclick="openDocument('${esc(x.documentId)}',${Number(x.page) || 'null'})">${esc(x.title)}${x.page ? ', ' + t('summary.page', {n: x.page}) : ''}</button>`;
  return `<li><p class="summary-text">${item.quoted ? `“${esc(item.text)}”` : esc(item.text)}</p><small class="summary-source">${t(item.quoted ? 'summary.quote' : 'summary.source')}: ${item.sources.filter(x => x.documentId).map(source).join('; ')}</small></li>`;
}

/** The summary as plain text, without its buttons. */
async function copySummary(caseId) {
  const page = summaryBoxes(caseId)[0].cloneNode(true);
  page.querySelectorAll('.head-actions,.answer-wait').forEach(x => x.remove());
  page.querySelectorAll('.detail small').forEach(x => x.append(': '));
  page.querySelectorAll('h1,h2,p,li,.detail').forEach(x => x.append('\n'));
  const text = page.textContent.replace(/[^\S\n]+/g, ' ').replace(/ ?\n[\s]*\n\s*/g, '\n\n').replace(/\n +/g, '\n').trim();
  try {
    await navigator.clipboard.writeText(text);
    toast(t('summary.copied'));
  } catch {
    // Some browsers refuse that without HTTPS. The text can then be copied by hand.
    dialog(t('summary.copy'), `<textarea class="input" id="copyText" rows="14" readonly aria-label="${t('summary.copy')}">${esc(text)}</textarea><p class="field-hint">${t('search.copyByHand')}</p>`, button(t('action.close'), 'closeDialog()'));
    $('#copyText').select();
  }
}

/* ---------- Asked in the AI search ---------- */

const CASE_NUMBER = /(?:ACB\/\d{4}\/\d+|ACB-\d{4}-[0-9A-F]{8}|DEMO-\d+)(?![\dA-F])/gi;
const SUMMARY_FILLERS = new Set('a an the this that of for on to me us my our please kindly can could you i we want need give show write make create prepare get full whole complete short brief quick case file no number in about with and its'.split(' '));

/** The case, if a question asks for the summary of one whole case, like "Summarise DEMO-014". Any other word makes it an ordinary question. */
async function caseToSummarise(question) {
  const numbers = [...new Set((question.match(CASE_NUMBER) || []).map(x => x.toUpperCase()))], words = question.replace(CASE_NUMBER, ' ').toLowerCase().split(/[^\p{L}\p{M}\p{N}\u200c\u200d]+/u).filter(Boolean);
  const asks = w => /^summar(y|ies|i[sz]e[sd]?|i[sz]ing)$/.test(w) || /^(సారాంశ|సంక్షిప్త|సంగ్రహ)/.test(w), filler = w => SUMMARY_FILLERS.has(w) || /^(కేస|ఈ$|ఆ$|యొక్క|ఇవ్వ|చెప్ప|రాయ|రాస|చూప|చేయ|చేస|నాకు|దయచేసి|మొత్తం|పూర్తి)/.test(w);
  if (!words.some(asks) || !words.every(w => asks(w) || filler(w)) || numbers.length > 1) return null;
  if (!numbers.length) return chat.mode === 'case' ? chat.case : null;
  const found = (await api('/cases')).find(c => c.id.toUpperCase() === numbers[0]);
  return found ? {id: found.caseId, caseNo: found.id} : null;
}
