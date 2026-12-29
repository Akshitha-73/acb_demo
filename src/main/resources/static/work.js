/* Tasks and progress notes on the case page. Uses esc, button from app.js, casePage from registration.js,
   askForm, postJson and warning from workflow.js, and t from labels.js. The server repeats every check. */
const TASK_STATUSES = ['open', 'in_progress', 'completed'];
const patchJson = (path, body) => api(path, {method: 'PATCH', body: JSON.stringify(body)});

function workPart(c) {
  const w = c.work, open = w.tasks.filter(x => x.status !== 'completed').length;
  const task = x => `<li class="${x.status === 'completed' ? 'finished' : ''}"><div class="work-main"><b>${esc(x.title)} <span class="pill ${x.status === 'completed' ? '' : 'warn'}">${t('task.status.' + x.status)}</span>${warning(x.overdue, 'flow.overdue')}</b>
      ${x.description ? `<p>${esc(x.description)}</p>` : ''}<small>${[t('task.owner') + ': ' + (esc(x.owner) || t('record.none')), x.completedOn ? t('task.completedOn', {date: x.completedOn}) : x.dueOn && t('flow.due', {date: x.dueOn}), t('field.priority') + ': ' + t('priority.' + x.priority)].filter(Boolean).join(' · ')}</small></div>
    <div class="work-actions">${x.canUpdate ? button(t('task.update'), `taskStatus('${x.id}')`) : ''}${x.canChange ? button(t('task.change'), `changeTask('${x.id}')`) : ''}</div></li>`;
  const note = n => `<li class="${n.corrected ? 'corrected' : ''}"><div class="work-main"><b>${esc(n.on)}${n.corrects ? ` <span class="pill">${t('note.corrects', {date: n.correctsOn})}</span>` : ''}${n.corrected ? ` <span class="pill warn">${t('note.corrected')}</span>` : ''}</b>
      <p>${esc(n.text)}</p><small>${t('note.written', {author: esc(n.author), time: esc(n.writtenAt)})}</small></div>
    <div class="work-actions">${w.canAdd && !n.corrected ? button(t('note.correct'), `addNote('${n.id}')`) : ''}</div></li>`;
  return `<div class="panel page-part work"><div class="part-head"><h2>${t('task.title')} (${open})</h2>${w.canAdd ? button(t('task.add'), 'addTask()') : ''}</div>
      ${w.tasks.length ? `<ul class="work-list">${w.tasks.map(task).join('')}</ul>` : `<p class="field-hint">${t('task.empty')}</p>`}</div>
    <div class="panel page-part work"><div class="part-head"><h2>${t('note.title')} (${w.notes.length})</h2>${w.canAdd ? button(t('note.add'), 'addNote()') : ''}</div>
      <p class="field-hint">${t('note.rule')}</p>${w.notes.length ? `<ul class="work-list">${w.notes.map(note).join('')}</ul>` : `<p class="field-hint">${t('note.empty')}</p>`}</div>`;
}

const taskFields = (task, w) => [{name: 'ownerId', label: 'task.owner', type: 'select', value: task?.ownerId, options: w.owners.map(o => [o.id, o.name])}, {name: 'dueOn', label: 'field.dueDate', type: 'date', value: task?.dueOn, min: w.today},
  {name: 'priority', label: 'field.priority', type: 'select', value: task?.priority || 'normal', options: ['low', 'normal', 'high', 'urgent'].map(p => [p, t('priority.' + p)])}];

function addTask() {
  const id = casePage.id;
  askForm({title: t('task.add'), save: t('task.save'), done: t('task.added'), send: values => postJson(`/cases/${id}/tasks`, values),
    fields: [{name: 'title', label: 'task.name'}, {name: 'description', label: 'task.description', type: 'textarea', max: 2000, optional: true}, ...taskFields(null, casePage.data.work)]});
}

function taskStatus(id) {
  const task = casePage.data.work.tasks.find(x => x.id === id);
  askForm({title: esc(task.title), save: t('task.status.save'), done: t('task.changed'), send: values => patchJson('/tasks/' + id, values),
    fields: [{name: 'status', label: 'task.status', type: 'select', value: task.status, options: TASK_STATUSES.map(s => [s, t('task.status.' + s)])}]});
}

function changeTask(id) {
  const task = casePage.data.work.tasks.find(x => x.id === id);
  askForm({title: esc(task.title), save: t('task.save'), done: t('task.changed'), send: values => patchJson('/tasks/' + id, values),
    fields: [...taskFields(task, casePage.data.work), {name: 'reason', label: 'move.reason', type: 'textarea'}]});
}

function addNote(corrects) {
  const id = casePage.id, w = casePage.data.work, wrong = w.notes.find(n => n.id === corrects);
  askForm({title: t(wrong ? 'note.correct' : 'note.add'), save: t('note.save'), done: t('note.added'), note: wrong ? `<p class="reg-note plain">${t('note.correct.note')}</p>` : '',
    send: values => postJson(`/cases/${id}/notes`, {...values, corrects}),
    fields: [{name: 'on', label: 'note.on', type: 'date', value: wrong?.on || w.today, latest: w.today}, {name: 'text', label: 'note.text', type: 'textarea', value: wrong?.text, max: 4000}]});
}
