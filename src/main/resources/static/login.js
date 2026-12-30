/* The login page: username and password, a forced change of a temporary password, and the development picker when it is switched on. */
const $ = selector => document.querySelector(selector);
let minLength = 12;
/* The words of this page. labels.js is only served after signing in. Telugu: TO BE CHECKED by a Telugu reader of ACB. */
const TEXT = {
  en: {'title': 'Sign in', 'password': 'Password', 'show': 'Show', 'hide': 'Hide', 'forgot': 'Forgot your password, or locked out? Ask an administrator for a temporary password.', 'own': 'Choose your own password',
    'own.note': 'You signed in with a temporary password. Choose a new one to continue.', 'rule': 'At least {n} characters. A few unrelated words are easy to remember.', 'repeat': 'Type it again',
    'continue': 'Save and continue', 'picker': 'Development user picker', 'timeout': 'You were signed out after 30 minutes without activity.', 'signedout': 'You have signed out.', 'expired': 'Your session has ended. Please sign in again.',
    'unreachable': 'The server cannot be reached. Check the connection and try again.', 'unavailable': 'Sign-in is not available right now. Try again in a minute.', 'needUsername': 'Enter your username.',
    'needPassword': 'Enter your password.', 'needTemporary': 'Enter the temporary password.', 'username': 'Username', 'temporary': 'Temporary password', 'fresh': 'New password', 'leave': 'Sign out',
    'short': 'Use at least {n} characters.', 'different': 'The two new passwords are different.', 'name': 'Case Management System', 'bureau': 'Anti-Corruption Bureau, Andhra Pradesh', 'demo': 'Demo, fictional data only',
    'dev': 'Development mode.', 'dev.note': 'Anyone can sign in here without a password. Never use this with real data.', 'language': 'Language'},
  te: {'title': 'సైన్ ఇన్', 'password': 'పాస్‌వర్డ్', 'show': 'చూపించు', 'hide': 'దాచు', 'forgot': 'పాస్‌వర్డ్ మర్చిపోయారా, లేదా లాక్ అయిందా? తాత్కాలిక పాస్‌వర్డ్ కోసం నిర్వాహకులను అడగండి.',
    'own': 'మీ సొంత పాస్‌వర్డ్ ఎంచుకోండి', 'own.note': 'మీరు తాత్కాలిక పాస్‌వర్డ్‌తో సైన్ ఇన్ చేశారు. కొనసాగడానికి కొత్తది ఎంచుకోండి.', 'rule': 'కనీసం {n} అక్షరాలు. సంబంధం లేని కొన్ని పదాలు గుర్తుంచుకోవడం సులభం.',
    'repeat': 'మళ్ళీ రాయండి', 'continue': 'భద్రపరచి కొనసాగించు', 'picker': 'అభివృద్ధి వినియోగదారుల ఎంపిక', 'timeout': '30 నిమిషాలు పని లేనందున సైన్ అవుట్ అయింది.', 'signedout': 'మీరు సైన్ అవుట్ అయ్యారు.',
    'expired': 'మీ సెషన్ ముగిసింది. దయచేసి మళ్ళీ సైన్ ఇన్ చేయండి.', 'unreachable': 'సర్వర్ అందుబాటులో లేదు. కనెక్షన్ చూసి మళ్ళీ ప్రయత్నించండి.', 'unavailable': 'ఇప్పుడు సైన్ ఇన్ కుదరడం లేదు. ఒక నిమిషం తర్వాత ప్రయత్నించండి.',
    'needUsername': 'మీ వినియోగదారు పేరు రాయండి.', 'needPassword': 'మీ పాస్‌వర్డ్ రాయండి.', 'needTemporary': 'తాత్కాలిక పాస్‌వర్డ్ రాయండి.', 'username': 'వినియోగదారు పేరు', 'temporary': 'తాత్కాలిక పాస్‌వర్డ్',
    'fresh': 'కొత్త పాస్‌వర్డ్', 'leave': 'సైన్ అవుట్', 'short': 'కనీసం {n} అక్షరాలు వాడండి.', 'different': 'రెండు కొత్త పాస్‌వర్డ్‌లు వేరుగా ఉన్నాయి.', 'name': 'కేసుల నిర్వహణ వ్యవస్థ', 'bureau': 'అవినీతి నిరోధక శాఖ, ఆంధ్రప్రదేశ్',
    'demo': 'డెమో, కల్పిత సమాచారం మాత్రమే', 'dev': 'అభివృద్ధి విధానం.', 'dev.note': 'ఇక్కడ పాస్‌వర్డ్ లేకుండా ఎవరైనా సైన్ ఇన్ చేయవచ్చు. నిజమైన సమాచారంతో ఎప్పుడూ వాడవద్దు.', 'language': 'భాష'},
};
/** Fixed messages of the server. */
const SERVER = {'The current password is wrong': 'ప్రస్తుత పాస్‌వర్డ్ తప్పు',
  'Choose a different password': 'వేరే పాస్‌వర్డ్ ఎంచుకోండి',
  'Wrong username or password.': 'వినియోగదారు పేరు లేదా పాస్‌వర్డ్ తప్పు.',
  'This temporary password has expired. Ask an administrator for a new one.': 'ఈ తాత్కాలిక పాస్‌వర్డ్ గడువు ముగిసింది. కొత్తదాని కోసం నిర్వాహకులను అడగండి.',
  'This page is out of date. Reload it and try again.': 'ఈ పేజీ పాతది. మళ్ళీ లోడ్ చేసి ప్రయత్నించండి.'};
let language = localStorage.getItem('acms.language') === 'te' ? 'te' : 'en';
const t = (key, values = {}) => TEXT[language][key].replace(/\{(\w+)}/g, (_, name) => values[name] ?? '');

/** Only a page name of this app, never an address, so a link cannot send anyone elsewhere after signing in. */
const wantedPage = () => /^#[a-z]+(\/[0-9a-f-]{36})?$/.test(location.hash) ? location.hash : '';
const openApp = () => location.replace('/' + wantedPage());
const csrf = () => decodeURIComponent(document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1] ?? '');

async function send(path, body, type = 'application/json') {
  let response;
  try {
    response = await fetch('/api/auth/' + path, body === undefined ? {} : {method: 'POST', headers: {'Content-Type': type, 'X-XSRF-TOKEN': csrf()}, body});
  } catch {
    throw Error(t('unreachable'));
  }
  const answer = response.status === 204 ? null : await response.json().catch(() => null);
  if (!response.ok) throw Error((language === 'te' && SERVER[answer?.message]) || answer?.message || t('unavailable'));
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
  drawText();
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
  if (!username) return problem('#loginError', t('needUsername'), '#username');
  if (!password) return problem('#loginError', t('needPassword'), '#password');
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
  if (!current) return problem('#changeError', t('needTemporary'), '#current');
  if ([...password].length < minLength) return problem('#changeError', t('short', {n: minLength}), '#fresh');
  if (password !== $('#repeat').value) return problem('#changeError', t('different'), '#repeat');
  problem('#changeError', '');
  busy('#changeButton', async () => {
    try { await send('password', JSON.stringify({current, password})); openApp(); } catch (e) { problem('#changeError', e.message, '#fresh'); }
  });
};

$('#leave').onclick = async () => { try { await send('logout', ''); } finally { location.replace('/login?reason=signedout'); } };

document.querySelectorAll('.show').forEach(button => button.onclick = () => {
  const input = $('#' + button.getAttribute('aria-controls')), visible = input.type === 'password';
  input.type = visible ? 'text' : 'password';
  drawText();
  input.focus();
});

const reason = new URLSearchParams(location.search).get('reason'), known = ['timeout', 'signedout', 'expired'].includes(reason);
$('#info').hidden = !known;

function drawText() {
  document.documentElement.lang = language;
  document.title = t('title') + ' · ACMS';
  document.querySelectorAll('[data-text]').forEach(x => { x.textContent = t(x.dataset.text, {n: minLength}); });
  document.querySelectorAll('.show').forEach(x => {
    x.textContent = t($('#' + x.getAttribute('aria-controls')).type === 'password' ? 'show' : 'hide');
    x.setAttribute('aria-label', x.textContent + ' · ' + t('password'));
  });
  if (known) $('#info').textContent = t(reason);
  $('#languages').setAttribute('aria-label', t('language'));
  document.querySelectorAll('#languages button').forEach(x => x.setAttribute('aria-pressed', x.lang === language));
}

document.querySelectorAll('#languages button').forEach(button => button.onclick = () => {
  language = button.lang;
  localStorage.setItem('acms.language', language);
  for (const id of ['#loginError', '#changeError']) problem(id, '');
  drawText();
});
drawText();
start().catch(e => { show('loginForm'); problem('#loginError', e.message); });
