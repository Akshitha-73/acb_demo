/* The menu at the top right: your profile, your settings and the change of password. Uses $, esc, api, me, dialog, closeDialog, button and toast from app.js,
   askForm from workflow.js, signOut from session.js, and t from labels.js. */
const LOOK = 'acms.look', CHOICES = ['reminders', 'updates'], ALWAYS = ['assigned', 'overdue', 'supervisor'];

function applyLook({textSize, theme}) {
  Object.assign(document.documentElement.dataset, {text: textSize, theme});
  localStorage.setItem(LOOK, JSON.stringify({textSize, theme}));
}
// Before the first answer from the server, so that a dark page does not start with a white flash.
try { applyLook(JSON.parse(localStorage.getItem(LOOK)) || {textSize: 'normal', theme: 'light'}); } catch { /* damaged: the server's answer follows */ }

/* ---------- The menu ---------- */

function toggleProfileMenu(open = $('#profileMenu').hidden) {
  $('#profileMenu').hidden = !open;
  $('#profile').setAttribute('aria-expanded', open);
  if (open) $('#profileMenu button').focus();
}

function startProfileMenu() {
  $('#profileMenu').innerHTML = [['profile.title', 'showProfile'], ['settings.title', 'showSettings'], ['session.password', 'showPasswordForm'], ['session.signOut', 'signOut']]
    .map(([label, action]) => `<button role="menuitem" onclick="toggleProfileMenu(false);${action}()">${t(label)}</button>`).join('');
}

function listenProfileMenu() {
  $('#profile').addEventListener('click', () => toggleProfileMenu());
  document.addEventListener('click', event => { if (!event.target.closest('.profile-area')) toggleProfileMenu(false); });
  $('.profile-area').addEventListener('keydown', event => {
    const items = [...document.querySelectorAll('#profileMenu button')], at = items.indexOf(document.activeElement), step = {ArrowDown: 1, ArrowUp: -1}[event.key];
    if (event.key === 'Escape') { toggleProfileMenu(false); $('#profile').focus(); }
    if (step && at >= 0) { event.preventDefault(); items.at((at + step) % items.length).focus(); }
  });
}

const initials = name => name.split(' ').map(x => x[0]).slice(0, 2).join('');
const picture = p => p.hasPhoto ? `<img alt="" src="/api/profile/photo?at=${Date.now()}">` : esc(initials(p.name));

/* ---------- My profile ---------- */

async function showProfile() {
  let p;
  try { p = await api('/profile'); } catch (e) { return toast(e.message); }
  const none = `<i>${t('record.none')}</i>`, value = (label, text) => `<div class="detail"><small>${t(label)}</small><b>${esc(text) || none}</b></div>`;
  dialog(t('profile.title'), `<div class="photo-row"><span class="avatar big">${picture(p)}</span><div class="head-actions"><label class="btn" for="photoFile">${t('profile.photo.choose')}</label><input type="file" id="photoFile" accept="image/jpeg,image/png" onchange="savePhoto(this.files[0])">
      ${p.hasPhoto ? button(t('profile.photo.remove'), 'removePhoto()') : ''}</div></div><p class="field-hint">${t('profile.photo.hint')}</p><p class="field-error" id="photoError" role="alert"></p>
    <div class="detail-grid">${value('users.fullName', p.name)}${value('session.username', p.username)}${value('session.rank', named(p.rank))}${value('session.unit', named(p.unit))}${value('users.supervisor', p.supervisor)}${value('profile.lastSignIn', p.lastSignIn)}${value('profile.email', p.email)}${value('profile.phone', p.phone)}</div>
    <p class="field-hint">${t('profile.fixed')}</p>`, button(t('action.close'), 'closeDialog()') + button(t('profile.contact.change'), 'changeContact()', 'btn primary'));
  $('#modal').profile = p;
}

function changeContact() {
  const p = $('#modal').profile;
  closeDialog();
  askForm({title: t('profile.contact.change'), save: t('profile.contact.save'), done: t('profile.contact.saved'), after: showProfile, send: values => api('/profile/contact', {method: 'PUT', body: JSON.stringify(values)}),
    fields: [{name: 'email', label: 'profile.email', value: p.email, optional: true}, {name: 'phone', label: 'profile.phone', value: p.phone, optional: true, max: 20}]});
}

async function savePhoto(file) {
  if (!file) return;
  const body = new FormData();
  body.append('file', file);
  await changePhoto({method: 'POST', body}, 'profile.photo.saved');
}

const removePhoto = () => changePhoto({method: 'DELETE'}, 'profile.photo.removed');

async function changePhoto(request, done) {
  try {
    await api('/profile/photo', request);
  } catch (e) {
    $('#photoError').textContent = e.errors?.file ? t('error.' + e.errors.file) : e.message;
    return;
  }
  toast(t(done));
  closeDialog();
  showProfile();
  showAvatar();
}

async function showAvatar() {
  try { $('#avatar').innerHTML = picture(await api('/profile')); } catch { /* the initials stay */ }
}

/* ---------- General settings ---------- */

function showSettings() {
  const now = me.settings, choice = (group, value, checked) => `<label><input type="radio" name="${group}" value="${value}" ${checked ? 'checked' : ''}><span>${t(`settings.${group}.${value}`)}</span></label>`;
  dialog(t('settings.title'), `<fieldset class="setting"><legend>${t('settings.textSize')}</legend>${['normal', 'large', 'larger'].map(x => choice('textSize', x, now.textSize === x)).join('')}</fieldset>
    <fieldset class="setting"><legend>${t('settings.theme')}</legend>${['light', 'dark'].map(x => choice('theme', x, now.theme === x)).join('')}</fieldset>
    ${can('notification:read') ? `<fieldset class="setting"><legend>${t('settings.notices')}</legend>${CHOICES.map(x => `<label><input type="checkbox" name="notice" value="${x}" ${now.muted.includes(x) ? '' : 'checked'}><span>${t('settings.notices.' + x)}</span></label>`).join('')}
      ${ALWAYS.map(x => `<label><input type="checkbox" checked disabled><span>${t('settings.notices.' + x)}</span></label>`).join('')}<p class="field-hint">${t('settings.notices.always')}</p></fieldset>` : ''}
    <p class="field-error" id="settingsError" role="alert"></p>`, button(t('action.cancel'), 'closeDialog()') + button(t('settings.save'), 'saveSettings()', 'btn primary'));
}

async function saveSettings() {
  const chosen = name => $(`#modal input[name=${name}]:checked`).value;
  const boxes = [...document.querySelectorAll('#modal input[name=notice]')];
  const settings = {textSize: chosen('textSize'), theme: chosen('theme'), muted: boxes.length ? boxes.filter(x => !x.checked).map(x => x.value) : me.settings.muted};
  try {
    await api('/profile/settings', {method: 'PUT', body: JSON.stringify(settings)});
  } catch (e) {
    $('#settingsError').textContent = e.message;
    return;
  }
  me.settings = settings;
  applyLook(settings);
  closeDialog();
  toast(t('settings.saved'));
}
