/* The bell in the top bar. Uses $, esc, api, button, can, toast and dialog from app.js, showCase from registration.js, deadlineName from workflow.js, and t from labels.js.
   It is refreshed whenever the user opens a page. There is no timer, because that would keep an idle session signed in. */
async function refreshBell() {
  const bell = $('#bell');
  bell.hidden = !me.signedIn || !can('notification:read');
  if (bell.hidden) return;
  try {
    const news = cache.news = await api('/notifications'), count = $('#bellCount');
    count.hidden = !news.unread;
    count.textContent = news.unread > 99 ? '99+' : news.unread;
    bell.setAttribute('aria-label', t('bell.label', {n: news.unread}));
  } catch { /* The bell keeps its last number. */ }
}

const newsText = n => n.runId || n.reportId || !n.caseId ? t('notice.' + n.code) : n.code === 'RULE' ? n.ruleWhen === 'due_in' && n.dueOn ? t('notice.RULE_DUE', {date: n.dueOn, rule: n.rule}) : t('notice.RULE', {what: t('rule.when.' + n.ruleWhen), rule: n.rule}) : t('notice.' + n.code, {what: n.task ? t('deadline.task.named', {task: n.task}) : n.deadline ? deadlineName(n.deadline) : '', date: n.dueOn || '', task: n.task || ''});

async function showBell() {
  await refreshBell();
  const news = cache.news;
  if (!news) return;
  dialog(t('bell.title'), news.items.length ? `<ul class="news">${news.items.map(n => `<li class="${n.read ? '' : 'unread'}"><button onclick="openNews('${esc(n.id)}','${esc(n.caseId)}','${esc(n.runId)}','${esc(n.reportId)}')"><b>${n.reportId ? esc(n.report) : n.runId ? esc(named(n.agent)) : !n.caseId ? esc(n.rule) : n.caseNo ? esc(n.caseNo) : t('bell.hidden')}${n.read ? '' : ` <span class="pill warn">${t('bell.new')}</span>`}</b>
      <span>${esc(newsText(n))}</span><small>${esc(n.time)}</small></button></li>`).join('')}</ul>` : `<p class="field-hint">${t('bell.empty')}</p>`,
    (news.unread ? button(t('bell.readAll'), 'readAllNews()') : '') + button(t('action.close'), 'closeDialog()', 'btn primary'));
}

async function openNews(id, caseId, runId, reportId) {
  try { await api(`/notifications/${id}/read`, {method: 'POST'}); } catch (e) { return toast(e.message); }
  closeDialog();
  if (reportId) return leaveForm() ? openReadyReport(reportId) : undefined;
  if (runId) return leaveForm() ? openAgentRun(runId) : undefined;
  if (!/^[0-9a-f-]{36}$/.test(caseId)) return setView('rules');
  showCase(caseId);
}

async function readAllNews() {
  try { await api('/notifications/read', {method: 'POST'}); } catch (e) { return toast(e.message); }
  closeDialog();
  refreshBell();
}
