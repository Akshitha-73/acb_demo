/* The user manual, for everybody, and the API documentation, for administrators. Uses $, esc, api, head, button and can from app.js, and t from labels.js.
   Both texts are in English. The manual is one page, manual/manual.html, and every user sees only the parts for them. */

const MANUALS = ['inspector', 'dsp', 'dg', 'administrator'];
/** Which manual this user reads. The ranks from DSP to ADG share one. */
const myManual = () => can('migration:create') ? 'administrator' : can('director') ? 'dg' : can('case:approve') ? 'dsp' : 'inspector';
let manualFor = '';

async function manual() {
  if (!manualFor || !can('migration:create')) manualFor = myManual();
  if (!cache.manual) {
    const answer = await fetch('/manual/manual.html');
    if (!answer.ok) throw Error(t('app.requestFailed'));
    cache.manual = await answer.text();
  }
  if (view === 'manual') drawManual();
}

function drawManual() {
  const choice = can('migration:create') ? `<label class="manual-for">${t('manual.for')} <select class="input" onchange="manualFor=this.value;drawManual()">${MANUALS.map(m => `<option value="${m}" ${m === manualFor ? 'selected' : ''}>${t('manual.for.' + m)}</option>`).join('')}</select></label>` : '';
  $('#content').innerHTML = head(t('menu.manual'), t('manual.sub', {who: t('manual.for.' + manualFor)}), choice + `<a class="btn" href="/manual/acms-manual-${manualFor}.pdf" download>${t('manual.pdf')}</a>`) + `<div class="panel manual" lang="en">${cache.manual}</div>`;
  const box = $('.manual');
  box.querySelectorAll('[data-for]').forEach(x => { if (!x.dataset.for.split(' ').includes(manualFor)) x.remove(); });
  const chapters = [...box.querySelectorAll('h2')];
  chapters.forEach((h, i) => { h.id = 'chapter-' + (i + 1); h.textContent = `${i + 1}. ${h.textContent}`; });
  box.insertAdjacentHTML('afterbegin', `<nav class="manual-contents" aria-label="Contents"><strong>Contents</strong><ol>${chapters.map((h, i) => `<li><button type="button" onclick="document.getElementById('chapter-${i + 1}').scrollIntoView({block:'start'})">${esc(h.textContent.replace(/^\d+\. /, ''))}</button></li>`).join('')}</ol></nav>`);
}

async function apiDocs() {
  cache.routes = await api('/routes');
  if (view === 'apidocs') {
    $('#content').innerHTML = head(t('menu.apidocs'), t('apidocs.sub', {n: cache.routes.routes.length}), button(t('apidocs.file'), "location.href='/api/routes/openapi'")) + `
      <div class="panel page-part" lang="en"><h2>How to use it</h2><ul class="api-rules"><li>Sign in first with <code>POST /api/auth/login</code>. The answer sets a session cookie.</li><li>Every change also needs the header <code>X-XSRF-TOKEN</code> with the value of the cookie <code>XSRF-TOKEN</code>.</li>
      <li>Values are sent and received as JSON. Files and the sign-in are sent as a form.</li><li>An error has a <code>status</code>, a <code>code</code> and a <code>message</code>. 401: not signed in. 403: not for this rank. 404: missing, or a case this user may not open. 422: something in the form is wrong.</li><li>A rank in the list still sees only the cases that person can open. A Discreet Enquiry looks like a missing case for everybody else.</li></ul></div>
      <div class="panel page-part"><label for="apiSearch">${t('apidocs.search')}<input class="input" id="apiSearch" type="search" oninput="drawRoutes()"></label><div id="apiRoutes" lang="en"></div></div>`;
    drawRoutes();
  }
}

function drawRoutes() {
  const {routes, ranks} = cache.routes, words = $('#apiSearch').value.toLowerCase().split(/\s+/).filter(Boolean), all = Object.keys(ranks).length;
  const who = r => r.needs === 'nothing' ? 'Everybody, also without signing in' : r.needs === 'sign-in' || r.ranks.length === all ? 'Everybody who is signed in' : r.ranks.length === all - 1 && !r.ranks.includes('ADMINISTRATOR') ? 'All officers, not the administrator' : r.ranks.map(x => ranks[x] || x).join(', ');
  const shown = routes.filter(r => words.every(w => `${r.method} ${r.path} ${r.about} ${r.group} ${who(r)}`.toLowerCase().includes(w)));
  const sends = r => [...r.values.map(v => `${v.name}${v.in === 'path' ? '' : v.required ? ' (needed)' : ' (optional)'}`), ...(r.body === 'json' ? ['JSON'] : r.body === 'file' ? ['a file'] : r.body === 'form' ? ['as a form'] : [])].join(', ') || '–';
  $('#apiRoutes').innerHTML = shown.length ? [...new Set(shown.map(r => r.group))].map(g => `<h3>${esc(g)}</h3><div class="table-wrap"><table class="report-table api-table"><thead><tr><th>Address</th><th>What it does</th><th>Send</th><th>Who</th></tr></thead><tbody>
    ${shown.filter(r => r.group === g).map(r => `<tr><td><b class="api-${r.method.toLowerCase()}">${r.method}</b> <code>${esc(r.path).replaceAll('/', '/<wbr>')}</code></td><td>${esc(r.about)}</td><td>${esc(sends(r))}</td><td>${esc(who(r))}</td></tr>`).join('')}</tbody></table></div>`).join('') : `<p class="field-hint">${t('apidocs.none')}</p>`;
}
