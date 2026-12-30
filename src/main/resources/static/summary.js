/* One case on one page. Uses $, esc, api, head, button, toast, setPage and leaveForm from app.js, lines and caseRows from registration.js, tile, warning, stageName, eventText and
   escalationText from workflow.js, caseFile from evidence.js, jsonLines from chat.js, csrf from session.js, and t and named from labels.js.
   Everything is read from the database, except the part marked AI, in which the server has checked each sentence against a source. */

/** The menu page: choose a case. */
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

/** data: the case, papers: the documents with the sentences or the quote about each, state: writing, written, nothing_supported, ai_unavailable or lost. */
let summary = null;

async function showSummary(id) {
  if (!leaveForm()) return;
  // Another language: the text on screen stays, so the AI does not have to write it again.
  const kept = view === 'caseSummary' && summary?.id === id && summary.data ? summary : null, returnTo = titleMap[view] ? view : view === 'case' ? 'case' : summary?.returnTo || 'summary';
  if (!kept) summary?.stop?.abort();
  const mine = summary = kept || {id, returnTo, papers: [], state: 'writing'};
  setPage('caseSummary', 'summary/' + id);
  $('#crumbName').textContent = titleMap.summary;
  const back = button(t('figures.list.back'), 'leaveSummary()');
  if (!mine.data) {
    $('#content').innerHTML = head(titleMap.summary, t('app.loading'), back);
    try { mine.data = await api('/cases/' + id); } catch (e) {
      if (summary === mine && view === 'caseSummary') $('#content').innerHTML = head(titleMap.summary, '', back) + `<div class="panel">${esc(e.message)}</div>`;
      return;
    }
    if (summary !== mine || view !== 'caseSummary') return;
  }
  drawSummary();
  if (!kept) writeSummary();
}

function leaveSummary() {
  const {id, returnTo} = summary;
  if (returnTo === 'case') return showCase(id);
  setView(returnTo);
}

function drawSummary() {
  const c = summary.data, w = c.workflow, s = w.stage, o = w.officer, {extra, details} = caseRows(c), panel = (title, body) => `<section class="panel page-part"><h2>${title}</h2>${body}</section>`;
  const list = items => `<ul class="summary-list">${items.map(x => `<li>${x}</li>`).join('')}</ul>`, given = rows => rows.filter(([, value]) => value);
  const now = `<div class="detail-grid flow-tiles">${tile(t('field.type'), named(c.category))}${tile(t('case.stage'), s.code && stageName(s.code))}${tile(t('flow.stageDue'), s.dueOn, warning(s.overdue, 'flow.overdue'))}${tile(t('field.officerId'), o?.name)}${tile(t('field.unit'), named(c.unit))}${tile(t('case.status'), named(c.status))}</div>`;
  const files = c.evidence.items.filter(i => i.status !== 'withdrawn' && !i.fileName).map(i => i.number);
  const todo = [...(s.overdue ? [esc(t('summary.todo.stage', {stage: stageName(s.code), date: s.dueOn}))] : []), ...c.deadlines.escalations.map(e => esc(escalationText(e))),
    ...c.work.tasks.filter(x => x.status !== 'completed').map(x => esc([x.title, x.owner, x.dueOn && t('flow.due', {date: x.dueOn})].filter(Boolean).join(' · ')) + warning(x.overdue, 'flow.overdue')), ...(files.length ? [esc(t('summary.todo.evidence', {items: files.join(', ')}))] : [])];
  const steps = w.history.slice(0, 6).map(h => `<b>${esc(eventText(h))}</b> <small>${[h.time, h.actor].filter(Boolean).map(esc).join(' · ')}</small>`);
  const evidence = c.evidence.items.filter(i => i.status !== 'withdrawn').map(i => `<b>${esc(i.number)}</b> ${esc([named(i.type), i.description].filter(Boolean).join(' · '))}`);
  $('#content').innerHTML = `<div class="summary-page">${head(esc(t('summary.title', {case: c.caseNo})), t('summary.sub', {date: c.work.today}), button(t('figures.list.back'), 'leaveSummary()') + button(t('summary.openCase'), `showCase('${esc(c.caseId)}')`) + button(t('summary.copy'), 'copySummary()') + button(t('summary.print'), 'window.print()', 'btn primary'))}
    ${panel(t('summary.now'), now + (c.description ? `<p class="summary-text">${esc(c.description)}</p>` : ''))}
    <section class="panel page-part" id="summaryAi" aria-live="polite"></section>
    ${panel(t('summary.todo'), todo.length ? list(todo) : `<p class="field-hint">${t('summary.todo.none')}</p>`)}
    ${given([...extra, ...details]).length ? panel(t('summary.facts'), lines(given([...extra, ...details]))) : ''}
    ${evidence.length ? panel(`${t('summary.evidence')} (${evidence.length})`, list(evidence)) : ''}
    ${panel(t('summary.progress'), steps.length ? list(steps) : `<p class="field-hint">${t('summary.progress.none')}</p>`)}</div>`;
  drawSummaryText();
}

/** For each document its sentences, and under them the lines they rest on. */
function drawSummaryText() {
  const box = $('#summaryAi'), {papers, state, removed} = summary;
  if (!box) return;
  const source = s => s.sources.map(x => `“${esc(x.line)}”${x.page ? ' (' + t('summary.page', {n: x.page}) + ')' : ''}`).join('<br>');
  const part = p => `<li><h3>${esc(p.title)}</h3>${p.sentences.length ? `<p class="summary-text">${p.sentences.map(s => esc(s.text)).join(' ')}</p>` : ''}
      ${p.quote ? `<p class="field-hint">${t('summary.quote')}</p><ul class="summary-list">${p.quote.map(x => `<li>“${esc(x)}”</li>`).join('')}</ul>` : ''}
      ${p.sentences.length ? `<details class="summary-sources"><summary>${t('summary.sources')}</summary><ol>${p.sentences.map(s => `<li>${source(s)}</li>`).join('')}</ol></details>` : ''}</li>`;
  const last = papers.at(-1), note = state === 'writing' ? last ? t('summary.progress.ai', {n: last.no, of: last.of}) : t('summary.reading') : {nothing_supported: t('summary.nothing'), ai_unavailable: t('summary.off'), lost: t('summary.lost')}[state];
  box.innerHTML = `<div class="part-head"><h2>${t('summary.ai')}</h2>${state === 'writing' ? '' : button(t('summary.again'), 'writeSummary()')}</div>
    ${papers.length ? `<p class="field-hint">${t('summary.ai.note')}${language === 'en' ? '' : ' ' + t('summary.ai.english')}</p><ol class="summary-papers">${papers.map(part).join('')}</ol>` : ''}
    ${note ? `<p class="${state === 'writing' ? 'answer-wait' : 'reg-note'}">${state === 'writing' ? '<i></i>' : ''}${note}</p>` : ''}
    ${removed && state === 'written' ? `<p class="field-hint">${t('summary.removed', {n: removed})}</p>` : ''}${last && state !== 'writing' && last.of > papers.length ? `<p class="field-hint">${t('summary.tooMany', {n: papers.length, of: last.of})}</p>` : ''}`;
}

async function writeSummary() {
  const mine = summary, stop = mine.stop = new AbortController();
  Object.assign(mine, {papers: [], state: 'writing', removed: 0});
  drawSummaryText();
  try {
    const response = await fetch(`${API}/cases/${mine.id}/summary`, {method: 'POST', headers: {'X-XSRF-TOKEN': csrf()}, signal: stop.signal});
    if (response.status === 401) return goToLogin('expired');
    if (!response.ok) throw Error();
    for await (const line of jsonLines(response.body)) {
      if (summary !== mine || view !== 'caseSummary') return stop.abort();
      const paper = mine.papers.find(p => p.id === line.document);
      if (line.type === 'document') mine.papers.push({...line, sentences: []});
      if (line.type === 'sentence') paper.sentences.push(line);
      if (line.type === 'quote') paper.quote = line.lines;
      if (line.type === 'done') Object.assign(mine, {state: line.outcome, removed: line.removed});
      drawSummaryText();
    }
    if (mine.state === 'writing') mine.state = 'lost';
  } catch (e) {
    if (e.name === 'AbortError') return;
    mine.state = 'lost';
  }
  if (summary === mine && view === 'caseSummary') drawSummaryText();
}

/** The page as plain text, without its buttons. */
async function copySummary() {
  const page = $('.summary-page').cloneNode(true);
  page.querySelectorAll('button,.summary-sources,.answer-wait').forEach(x => x.remove());
  page.querySelectorAll('.detail small').forEach(x => x.append(': '));
  page.querySelectorAll('h1,h2,h3,p,li,.detail,.sub').forEach(x => x.append('\n'));
  try {
    await navigator.clipboard.writeText(page.textContent.replace(/[^\S\n]+/g, ' ').replace(/ ?\n[\s]*\n\s*/g, '\n\n').replace(/\n +/g, '\n').trim());
    toast(t('summary.copied'));
  } catch (e) { toast(t('summary.copyFailed')); }
}
