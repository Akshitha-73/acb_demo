/* Administrator overview, users and their supervisors, and the audit log. Uses $, esc, api, can, head, button, stat, pill, toast and dialog from app.js, and t from labels.js. */
const hasRank = u => u.rank !== null;
let auditKind = '';

async function adminOverview() {
  const [users, index] = await Promise.all([api('/admin/users'), api('/admin/search-index')]);
  const active = users.filter(u => u.status === 'Active');
  $('#caseCount').textContent = '';
  $('#content').innerHTML = head('Good morning, ' + esc(me.displayName) + '.', t('admin.overview.sub'), button(t('admin.manage'), 'setView("admin")', 'btn primary'))
    + `<div class="stats">${stat(t('admin.users'), users.length, t('admin.users.active', {n: active.length}), '⚙')}
      ${stat(t('admin.noSupervisor'), active.filter(u => u.rank > 1 && !u.supervisorId).length, t('admin.noSupervisor.sub'), '↗')}
      ${stat(t('admin.indexed'), `${index.indexedDocuments} / ${index.documents}`, t('admin.indexed.sub'), '▧')}
      ${stat(t('admin.passages'), index.passages, t('admin.passages.sub', {when: index.lastIndexedAt ? new Date(index.lastIndexedAt).toLocaleString('en-IN') : t('admin.never')}), '✳')}</div>`;
}

async function admin() {
  const manage = can('user:read');
  const [users, entries, sections, limits] = await Promise.all([manage ? api('/admin/users') : [], api('/audit' + (auditKind ? '?kind=' + auditKind : '')), legalSectionsPanel(), can('configuration:read') ? api('/time-limits') : []]);
  cache.users = users;
  cache.audit = entries;
  $('#content').innerHTML = head(t('admin.title'), t('admin.sub')) + (manage ? usersPanel() + indexPanel() : '') + sections + (limits.length ? limitsPanel(limits) : '') + auditPanel(entries);
  if (manage) {
    showUsers();
    watchIndexing();
  }
}

/* ---------- Users ---------- */

function usersPanel() {
  return `<div class="panel users-panel"><div class="panel-head"><div><h2>${t('users.title')}</h2><p>${t('users.sub')}</p></div></div>
    <input class="input" id="userSearch" aria-label="${t('users.search')}" placeholder="${t('users.search')}" oninput="showUsers()">
    <div class="table-wrap users-table"><table><thead><tr>${['name', 'role', 'unit', 'status', 'signIn', 'supervisor'].map(x => `<th>${t('users.' + x)}</th>`).join('')}<th></th></tr></thead><tbody id="userRows"></tbody></table></div></div>`;
}

function showUsers() {
  const words = $('#userSearch').value.toLowerCase().trim();
  $('#userRows').innerHTML = cache.users.filter(u => [u.name, u.login, u.role, u.unit].join(' ').toLowerCase().includes(words)).map(u => `<tr>
    <td><b>${esc(u.name)}</b><small class="login-name">${esc(u.login)}</small></td><td>${esc(u.role)}</td><td>${esc(u.unit)}</td><td>${pill(u.status)}</td><td>${esc(u.signIn)}</td>
    <td>${hasRank(u) ? esc(u.supervisor || t('users.noSupervisor')) : '–'}${u.rank > 1 ? ` <button class="text-link" onclick="chooseSupervisor('${esc(u.id)}')">${t('users.change')}</button>` : ''}</td>
    <td>${userActions(u)}</td></tr>`).join('') || `<tr><td colspan="7">${t('users.none')}</td></tr>`;
}

function userActions(u) {
  if (u.id === me.id) return '';
  const active = u.status === 'Active';
  return `<div class="row-actions">${active ? `<button class="text-link" onclick="askTemporaryPassword('${esc(u.id)}')">${t('users.temporary')}</button>` : ''}<button class="text-link" onclick="setActive('${esc(u.id)}',${!active})">${t(active ? 'users.disable' : 'users.enable')}</button></div>`;
}

async function setActive(id, active) {
  const name = cache.users.find(u => u.id === id).name;
  if (!confirm(t(active ? 'users.enable.ask' : 'users.disable.ask', {name}))) return;
  try {
    await api(`/admin/users/${id}/active`, {method: 'PUT', body: JSON.stringify({active})});
    toast(t('users.saved'));
    await refreshUsers();
  } catch (e) { toast(e.message); }
}

function askTemporaryPassword(id) {
  const name = cache.users.find(u => u.id === id).name;
  dialog(esc(t('temporary.title', {name})), `<p>${t('temporary.ask')}</p>`, button(t('action.cancel'), 'closeDialog()') + button(t('temporary.issue'), `issueTemporaryPassword('${esc(id)}')`, 'btn primary'));
}

/** Kept only on the screen, and gone when the dialog closes. */
async function issueTemporaryPassword(id) {
  try {
    const issued = await api(`/admin/users/${id}/temporary-password`, {method: 'POST'});
    $('#modal .modal-body').innerHTML = `<output class="temporary-password">${esc(issued.password)}</output><p>${t('temporary.once')}</p>`;
    $('#modal .modal-actions').innerHTML = button(t('action.close'), 'closeDialog()', 'btn primary');
    $('#modal').addEventListener('close', () => $('#modal').replaceChildren(), {once: true});
    await refreshUsers();
  } catch (e) { toast(e.message); }
}

/** Keeps the search box as it is. */
async function refreshUsers() {
  cache.users = await api('/admin/users');
  showUsers();
}

function chooseSupervisor(id) {
  const u = cache.users.find(x => x.id === id);
  const seniors = cache.users.filter(x => hasRank(x) && x.rank < u.rank && x.status === 'Active').sort((a, b) => b.rank - a.rank || a.name.localeCompare(b.name));
  dialog(esc(t('supervisor.title', {name: u.name})), `<div class="field"><label for="supervisor">${t('supervisor.label')}</label><select class="input" id="supervisor"><option value="">${t('users.noSupervisor')}</option>
    ${seniors.map(s => `<option value="${esc(s.id)}" ${s.id === u.supervisorId ? 'selected' : ''}>${esc([s.name, s.role, s.unit].join(' · '))}</option>`).join('')}</select></div><div class="demo-warning">${t('supervisor.warning')}</div>`,
    button(t('action.cancel'), 'closeDialog()') + button(t('supervisor.save'), `saveSupervisor('${esc(id)}')`, 'btn primary'));
}

async function saveSupervisor(id) {
  try {
    await api(`/admin/users/${id}/supervisor`, {method: 'PUT', body: JSON.stringify({supervisorId: $('#supervisor').value || null})});
    closeDialog();
    toast(t('supervisor.saved'));
    render();
  } catch (e) { toast(e.message); }
}

/* ---------- Time limits ---------- */

function limitsPanel(limits) {
  return `<div class="panel users-panel"><div class="panel-head"><div><h2>${t('limits.title')}</h2><p>${t('limits.sub')}</p></div></div>${limits.map(x => `<form class="limit-row" onsubmit="event.preventDefault();saveLimit(this,'${esc(x.code)}')"><b>${t('step.' + x.code + '.name')}</b>
    <label>${t('limits.days')} <input class="input" name="days" inputmode="numeric" maxlength="4" value="${esc(x.days)}"></label><label>${t('limits.remind')} <input class="input" name="remindDays" inputmode="numeric" maxlength="4" value="${esc(x.remindDays)}"></label>
    <button class="btn">${t('limits.save')}</button><p class="field-error" role="alert" hidden></p></form>`).join('')}</div>`;
}

async function saveLimit(form, code) {
  const problem = form.querySelector('.field-error');
  problem.hidden = true;
  try {
    await api('/time-limits/' + code, {method: 'PUT', body: JSON.stringify({days: form.elements.days.value, remindDays: form.elements.remindDays.value})});
    toast(t('limits.saved'));
    render();
  } catch (e) {
    problem.textContent = Object.values(e.errors || {}).map(x => t('error.' + x))[0] || e.message;
    problem.hidden = false;
  }
}

/* ---------- Search index and audit log ---------- */

function indexPanel() {
  return `<div class="panel users-panel"><div class="panel-head"><div><h2>${t('admin.index.title')}</h2><p>${t('admin.index.sub')}</p></div><button class="btn soft" id="indexButton" onclick="startIndexing()">${t('admin.index')}</button></div><div class="index-status" id="indexStatus" role="status"></div></div>`;
}

function auditPanel(entries) {
  return `<div class="panel"><div class="panel-head"><div><h2>${t('audit.title')}</h2><p>${t(can('case:read') ? 'audit.sub.cases' : 'audit.sub.system')}</p></div><select aria-label="${t('audit.kind')}" onchange="auditKind=this.value;render()">${['', ...(can('case:read') ? ['cases', 'views'] : []), 'settings', 'sign-in'].map(k => `<option value="${k}" ${k === auditKind ? 'selected' : ''}>${t('audit.kind.' + (k || 'all'))}</option>`).join('')}</select></div><div class="table-wrap"><table><thead><tr><th>Time</th><th>Actor</th><th>Action</th><th>Detail</th><th>Result</th><th></th></tr></thead><tbody>${entries.slice(0, 50).map((x, i) => `<tr>
    <td>${esc(x.time?.replace('T', ' ').slice(0, 19))}</td><td>${esc(x.actor)}</td><td>${esc(x.action)}</td><td>${esc(x.detail)}${x.demo ? ` <span class="pill">${t('audit.demo')}</span>` : ''}</td><td>${pill(x.integrity)}</td>
    <td>${x.before || x.after ? `<button class="text-link" onclick="showChanges(${i})">${t('audit.changes')}</button>` : ''}</td></tr>`).join('') || `<tr><td colspan="6">${t('record.none')}</td></tr>`}</tbody></table></div></div>`;
}
