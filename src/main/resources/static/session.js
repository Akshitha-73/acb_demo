/* Signing out, the inactivity warning and changing your password. Uses $, esc, api, me, dialog, button and toast from app.js, and t from labels.js. */
const WARN_SECONDS = 120, CALL = 'acms.lastCall';
let leaving = false;

const csrf = () => decodeURIComponent(document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1] ?? '');
/** Every request restarts the server's 30 minutes. Shared between tabs, because they share one session. */
const noteCall = () => localStorage.setItem(CALL, Date.now());
const idleSeconds = () => (Date.now() - Number(localStorage.getItem(CALL))) / 1000;

/** The page is kept in the address, so signing in again returns to it. */
function goToLogin(reason) {
  if (leaving) return;
  leaving = true;
  reg = null; // no "leave without saving?" question: the session has already ended
  location.replace('/login?reason=' + reason + location.hash);
}

async function signOut(reason = 'signedout') {
  if (reason === 'signedout' && !leaveForm()) return;
  try { await api('/auth/logout', {method: 'POST'}); } catch { /* the session may already have ended */ }
  if (reason === 'signedout') history.replaceState(null, '', '/');
  goToLogin(reason);
}

function checkIdle() {
  if (!me.signedIn || leaving) return;
  const left = Math.ceil(me.sessionSeconds - idleSeconds()), box = $('#idle');
  if (left <= 0) return signOut('timeout');
  if (left > WARN_SECONDS) { if (box.open) box.close(); return; }
  if (!box.open) {
    box.innerHTML = `<div class="modal-head"><h2>${t('idle.title')}</h2></div><div class="modal-body"><p>${t('idle.text')} <b id="idleLeft"></b></p><p>${t('idle.save')}</p></div><div class="modal-actions">${button(t('session.signOut'), 'signOut()')}${button(t('idle.stay'), 'staySignedIn()', 'btn primary')}</div>`;
    box.showModal();
  }
  $('#idleLeft').textContent = `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}`;
}

async function staySignedIn() {
  try { await api('/meta'); checkIdle(); } catch (e) { toast(e.message); }
}

/** Typing a long form is activity too, but the server does not see it. Tell it at most every five minutes. */
function noteActivity() {
  if (me.signedIn && !leaving && !$('#idle').open && idleSeconds() > 300) { noteCall(); api('/meta').catch(() => {}); }
}

function showProfile() {
  dialog(esc(me.displayName), `<div class="detail-grid"><div class="detail"><small>${t('session.rank')}</small><b>${esc(me.role)}</b></div><div class="detail"><small>${t('session.unit')}</small><b>${esc(me.unit)}</b></div><div class="detail"><small>${t('session.username')}</small><b>${esc(me.user)}</b></div></div>`,
    button(t('session.password'), 'showPasswordForm()') + button(t('session.signOut'), 'signOut()', 'btn primary'));
}

function showPasswordForm() {
  const field = (id, label, auto) => `<div class="field"><label for="${id}">${t(label)}</label><input class="input" id="${id}" type="password" autocomplete="${auto}"></div>`;
  closeDialog();
  dialog(t('session.password'), field('oldPassword', 'password.current', 'current-password') + field('newPassword', 'password.new', 'new-password') + field('newPassword2', 'password.repeat', 'new-password') + `<p class="field-hint">${t('password.rule')}</p><p class="field-error" id="passwordError" role="alert"></p>`,
    button(t('action.cancel'), 'closeDialog()') + button(t('password.save'), 'savePassword()', 'btn primary'));
}

async function savePassword() {
  const current = $('#oldPassword').value, password = $('#newPassword').value, error = $('#passwordError');
  if ([...password].length < 12) return error.textContent = t('password.rule');
  if (password !== $('#newPassword2').value) return error.textContent = t('password.different');
  try {
    await api('/auth/password', {method: 'POST', body: JSON.stringify({current, password})});
    closeDialog();
    toast(t('password.saved'));
  } catch (e) { error.textContent = e.message; }
}

setInterval(checkIdle, 1000);
for (const type of ['keydown', 'pointerdown']) document.addEventListener(type, noteActivity, {passive: true});
