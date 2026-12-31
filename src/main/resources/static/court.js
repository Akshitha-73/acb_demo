/* The court result and the municipality on the case page. Uses esc and button from app.js, casePage and lines from registration.js, askForm and postJson from workflow.js,
   and t and named from labels.js. The server repeats every check. */
const COURT_RESULTS = ['convicted', 'acquitted', 'other'];

function courtPart(c) {
  const x = c.court, r = x.result;
  const rows = [[t('court.municipality'), named(x.municipality?.name)], ...(x.judgedOn ? [[t('court.date'), x.judgedOn], [t('court.result'), r ? t('court.result.' + r.result) : ''], [t('court.court'), r?.court]] : []),
    ...(r?.note ? [[t('court.note'), r.note, true]] : []), ...(r ? [[t('court.by'), `${r.by} · ${r.at}`]] : [])];
  const actions = (x.canSetMunicipality ? button(t(x.municipality ? 'court.municipality.change' : 'court.municipality.set'), 'askMunicipality()') : '') + (x.canSetResult ? button(t(r ? 'court.result.change' : 'court.result.set'), 'askCourtResult()', r ? 'btn' : 'btn primary') : '');
  return `<div class="panel page-part"><h2>${t('court.title')}</h2>${lines(rows)}${x.judgedOn ? '' : `<p class="field-hint">${t('court.later')}</p>`}${actions ? `<div class="flow-actions">${actions}</div>` : ''}</div>`;
}

function askMunicipality() {
  const id = casePage.id, x = casePage.data.court;
  askForm({title: t('court.municipality'), save: t('action.save'), done: t('court.saved'), note: `<p class="field-hint">${t('court.municipality.note')}</p>`,
    fields: [{name: 'municipality', label: 'court.municipality', type: 'select', value: x.municipality?.code, options: x.municipalities.map(m => [m.code, named(m.name)])}],
    send: values => postJson(`/cases/${id}/municipality`, values, 'PUT')});
}

function askCourtResult() {
  const id = casePage.id, r = casePage.data.court.result;
  askForm({title: t(r ? 'court.result.change' : 'court.result.set'), save: t('action.save'), done: t('court.saved'), note: `<p class="field-hint">${t('court.result.hint')}</p>`,
    fields: [{name: 'result', label: 'court.result', type: 'select', value: r?.result, options: COURT_RESULTS.map(x => [x, t('court.result.' + x)])}, {name: 'court', label: 'court.court', value: r?.court, optional: true},
      {name: 'note', label: 'court.note', type: 'textarea', value: r?.note, optional: true}, ...(r ? [{name: 'reason', label: 'move.reason', type: 'textarea'}] : [])],
    send: values => postJson(`/cases/${id}/court-result`, values, 'PUT')});
}
