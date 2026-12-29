/* The login page: username and password, a forced change of a temporary password, and the development picker when it is switched on. */
const $ = selector => document.querySelector(selector);
let minLength = 12;
const MESSAGES = {timeout: 'You were signed out after 30 minutes without activity.', signedout: 'You have signed out.', expired: 'Your session has ended. Please sign in again.'};

/** Only a page name of this app, never an address, so a link cannot send anyone elsewhere after signing in. */
const wantedPage = () => /^#[a-z]+(\/[0-9a-f-]{36})?$/.test(location.hash) ? location.hash : '';
const openApp = () => location.replace('/' + wantedPage());
const csrf = () => decodeURIComponent(document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1] ?? '');

async function send(path, body, type = 'application/json') {
  let response;
  try {
    response = await fetch('/api/auth/' + path, body === undefined ? {} : {method: 'POST', headers: {'Content-Type': type, 'X-XSRF-TOKEN': csrf()}, body});
  } catch {
    throw Error('The server cannot be reached. Check the connection and try again.');
  }
  const answer = response.status === 204 ? null : await response.json().catch(() => null);
  if (!response.ok) throw Error(answer?.message || 'Sign-in is not available right now. Try again in a minute.');
  return answer;
}

function show(form) {
  for (const id of ['loginForm', 'changeForm']) $('#' + id).hidden = id !== form;
  $('#picker').hidden = form !== 'loginForm' || !$('#pickerUsers').children.length;
  [...$('#' + form).querySelectorAll('input:not([hidden])')].find(input => !input.value)?.focus();
}

function problem(id, message, field) {
  document.querySelectorAll('[aria-invalid]').forEach(x => x.removeAttribute('aria-invalid'));
  $(id).textContent = message;
  $(id).hidden = !message;
  if (message) $('#info').hidden = true;
  if (field) { $(field).setAttribute('aria-invalid', 'true'); $(field).focus(); }
}

/** One request at a time, so a double click does not count as two attempts. */
async function busy(button, work) {
  if ($(button).disabled) return;
  $(button).disabled = true;
  try { await work(); } finally { $(button).disabled = false; }
}

async function start() {
  const me = await send('me');
  if (me.signedIn && !me.mustChangePassword) return openApp();
  minLength = me.passwordMinLength;
  $('#rule').textContent = `At least ${minLength} characters. A few unrelated words are easy to remember.`;
  $('#devBanner').hidden = !me.demoLogin;
  if (me.demoLogin) for (const user of await send('demo-users')) {
    const choice = document.createElement('button');
    choice.append(Object.assign(document.createElement('b'), {textContent: user.displayName}), Object.assign(document.createElement('small'), {textContent: `${user.role} · ${user.unit}`}));
    choice.onclick = async () => { try { await send('demo-login', JSON.stringify({username: user.user})); await start(); } catch (e) { problem('#loginError', e.message); } };
    $('#pickerUsers').append(choice);
  }
  if (me.signedIn) $('#changeUser').value = me.user;
  show(me.signedIn ? 'changeForm' : 'loginForm');
}

$('#loginForm').onsubmit = event => {
  event.preventDefault();
  const username = $('#username').value.trim(), password = $('#password').value;
  if (!username) return problem('#loginError', 'Enter your username.', '#username');
  if (!password) return problem('#loginError', 'Enter your password.', '#password');
  problem('#loginError', '');
  busy('#loginButton', async () => {
    try {
      await send('login', new URLSearchParams({username, password}), 'application/x-www-form-urlencoded');
      const me = await send('me');
      if (!me.mustChangePassword) return openApp();
      $('#changeUser').value = username;
      $('#current').value = password;
      show('changeForm');
    } catch (e) { problem('#loginError', e.message, '#password'); $('#password').select(); }
  });
};

$('#changeForm').onsubmit = event => {
  event.preventDefault();
  const current = $('#current').value, password = $('#fresh').value;
  if (!current) return problem('#changeError', 'Enter the temporary password.', '#current');
  if ([...password].length < minLength) return problem('#changeError', `Use at least ${minLength} characters.`, '#fresh');
  if (password !== $('#repeat').value) return problem('#changeError', 'The two new passwords are different.', '#repeat');
  problem('#changeError', '');
  busy('#changeButton', async () => {
    try { await send('password', JSON.stringify({current, password})); openApp(); } catch (e) { problem('#changeError', e.message, '#fresh'); }
  });
};

$('#leave').onclick = async () => { try { await send('logout', ''); } finally { location.replace('/login?reason=signedout'); } };

document.querySelectorAll('.show').forEach(button => button.onclick = () => {
  const input = $('#' + button.getAttribute('aria-controls')), visible = input.type === 'password';
  input.type = visible ? 'text' : 'password';
  button.textContent = visible ? 'Hide' : 'Show';
  button.setAttribute('aria-label', button.textContent + ' password');
  input.focus();
});

const reason = MESSAGES[new URLSearchParams(location.search).get('reason')];
$('#info').textContent = reason ?? '';
$('#info').hidden = !reason;
start().catch(e => { show('loginForm'); problem('#loginError', e.message); });
