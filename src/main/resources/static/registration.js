/* The four-step registration form, case details and drafts. Uses $, esc, api, head, button, toast, dialog and setView from app.js, and t from labels.js.
   The checks here only help the user. The server repeats every one of them. */
const STEPS = ['type', 'common', 'details', 'review'];
let reg = null;

const typeOf = code => reg.options.types.find(x => x.code === code);
const today = () => reg.options.today;

function emptyForm(type) {
  return {type, source: '', sourceDetails: '', district: '', incidentDate: '', incidentPlace: '', summary: '', priority: 'normal', officerId: '', legalSections: [], accused: [], complaint: {mode: 'none'}, details: {}};
}

/* ---------- Opening and leaving ---------- */

async function openCreate(origin) {
  if (!leaveForm()) return;
  try {
    const [options, from] = await Promise.all([api('/registration/options'), origin && api('/cases/' + origin.id)]);
    if (!options.canRegister) return toast(t('message.cannot_register'));
    reg = {options, data: from ? filledFrom(from, options) : emptyForm(''), step: 0, reached: 0, errors: {}, origin: from ? {...origin, type: from.registration.type} : undefined, dirty: !!from};
    showRegistration();
  } catch (e) { toast(e.message); }
}

/** The new form with everything the enquiry already says. The officer checks it, chooses the case type and adds the rest. */
function filledFrom(c, options) {
  const r = c.registration, data = emptyForm(''), offered = (list, code) => list.some(x => x.code === code) ? code : '';
  data.source = offered(options.complaint_source, r.source);
  data.district = offered(options.district, r.district);
  for (const key of ['sourceDetails', 'incidentDate', 'incidentPlace']) data[key] = r[key] || '';
  data.summary = r.summary || c.description || '';
  data.priority = r.priority || 'normal';
  data.officerId = options.officers.some(o => o.sameUnit && o.code === r.officerId) ? r.officerId : '';
  data.legalSections = r.legalSections.map(x => x.code).filter(code => offered(options.legal_section, code));
  data.accused = r.accused.map(a => ({name: a.name, designation: a.designation, departmentId: a.departmentId}));
  const complaint = c.complaints[0];
  if (complaint) data.complaint = {mode: 'link', id: complaint.id, complaintNo: complaint.complaintNo, receiptNo: complaint.receiptNo, summary: ''};
  return data;
}

async function openDraft(id) {
  if (!leaveForm()) return;
  try {
    const [options, draft] = await Promise.all([api('/registration/options'), api('/registration/drafts/' + id)]);
    if (draft.submitted) { toast(t('draft.submitted')); return setView('cases'); }
    let origin;
    if (draft.originCaseId) {
      try { const c = await api('/cases/' + draft.originCaseId); origin = {id: draft.originCaseId, no: c.caseNo}; } catch { origin = {id: draft.originCaseId, no: ''}; }
    }
    const base = emptyForm('');
    reg = {options, draftId: id, version: draft.version, data: {...base, ...draft.data, complaint: draft.data.complaint || base.complaint, details: draft.data.details || {}}, step: 1, reached: 3, errors: {}, origin};
    showRegistration();
  } catch (e) { toast(e.message); }
}

async function openEdit(caseId) {
  try {
    const [options, c] = await Promise.all([api('/registration/options'), api('/cases/' + caseId)]);
    const r = c.registration, base = emptyForm(r.type), data = {...base, details: {}};
    for (const key of ['source', 'sourceDetails', 'district', 'incidentDate', 'incidentPlace', 'summary', 'priority', 'officerId']) data[key] = r[key] ?? base[key];
    data.legalSections = r.legalSections.map(x => x.code);
    data.accused = r.accused.map(a => ({name: a.name, designation: a.designation, departmentId: a.departmentId}));
    for (const f of c.fields) data.details[f.name] = r.details?.[f.name] ?? '';
    // Keep choices that have since been switched off.
    for (const s of r.legalSections) if (!options.legal_section.some(x => x.code === s.code)) options.legal_section.push(s);
    if (r.officerId && !options.officers.some(x => x.code === r.officerId)) options.officers.push({code: r.officerId, label: r.officerName});
    closeDialog();
    reg = {options, edit: {caseId, no: c.caseNo, version: r.version, unit: c.unit, canChangeOfficer: c.canChangeOfficer}, data, step: 1, reached: 3, errors: {}};
    showRegistration();
  } catch (e) { toast(e.message); }
}

function showRegistration() {
  setPage('register', 'cases');
  $('#crumbName').textContent = t(reg.edit ? 'title.edit' : 'title.new');
  drawForm();
}

/** True if it is fine to leave the form. Asks first when there are unsaved changes. */
function leaveForm() {
  if ((reg?.dirty || complaint?.dirty) && !confirm(t('leave'))) return false;
  if (!leavePaper()) return false;
  reg = null;
  complaint = null;
  return true;
}

window.addEventListener('beforeunload', e => { if (reg?.dirty || complaint?.dirty || paper?.dirty) e.preventDefault(); });

/* ---------- Drawing ---------- */

function drawForm() {
  const edit = reg.edit, step = STEPS[reg.step];
  const title = edit ? 'title.edit' : reg.origin ? 'title.linked' : 'title.new';
  const sub = edit ? t('sub.edit', edit) : reg.origin ? t('sub.linked', reg.origin) : t('sub.new', {unit: named(reg.options.unit)});
  const last = reg.step === 3;
  $('#content').innerHTML = head(t(title), esc(sub), `<button class="btn" data-do="close">${t('action.close')}</button>`) + `
    <ol class="steps">${STEPS.map((s, i) => `<li class="${i === reg.step ? 'current' : i < reg.step ? 'done' : ''}"><button data-do="step" data-n="${i}" ${i > reg.reached || (edit && i === 0) ? 'disabled' : ''} ${i === reg.step ? 'aria-current="step"' : ''}><i>${i + 1}</i><span>${t('step.' + s)}</span></button></li>`).join('')}</ol>
    <form class="panel reg-form" id="regForm" novalidate>
      <p class="step-count">${t('step.count', {n: reg.step + 1})} · ${t('step.' + step)}</p>
      ${{type: typeStep, common: commonStep, details: detailsStep, review: reviewStep}[step]()}
      <div class="reg-actions">
        ${reg.step > (edit ? 1 : 0) ? `<button type="button" class="btn" data-do="back">${t('action.back')}</button>` : ''}
        <span class="grow"></span>
        ${!edit && reg.data.type ? `<button type="button" class="btn" data-do="draft">${t('action.draft')}</button>` : ''}
        ${last ? `<button type="button" class="btn primary" data-do="submit" id="submitButton" disabled>${t(edit ? 'action.save' : 'action.submit')}</button>`
               : `<button type="submit" class="btn primary" ${reg.data.type ? '' : 'disabled'}>${t('action.next')}</button>`}
      </div>
    </form>`;
  const form = $('#regForm');
  form.addEventListener('submit', e => { e.preventDefault(); nextStep(); });
  form.addEventListener('input', changed);
  $('#content').onclick = clicked;
  if (last) runCheck();
}

const wrong = path => reg.errors[path] ? `<p class="field-error" id="e-${path}">${t('error.' + reg.errors[path])}</p>` : `<p class="field-error" id="e-${path}" hidden></p>`;
const read = path => path.split('.').reduce((o, k) => o?.[k], reg.data);

/** One labelled control. The path says where its value lives in the form, and which server error belongs to it. */
function field(path, control, {label, required, hint, wide} = {}) {
  return `<div class="field ${wide ? 'wide' : ''}"><label for="f-${path}">${label || t('field.' + path)}${required ? ' <b aria-hidden="true">*</b>' : ` <small>(${t('hint.optional')})</small>`}</label>${control}${hint ? `<p class="field-hint">${hint}</p>` : ''}${wrong(path)}</div>`;
}

const attrs = (path, required) => `id="f-${path}" data-path="${path}" class="input" aria-describedby="e-${path}" ${reg.errors[path] ? 'aria-invalid="true"' : ''} ${required ? 'aria-required="true"' : ''}`;
const input = (path, required, more = 'type="text" maxlength="200"') => `<input ${attrs(path, required)} ${more} value="${esc(read(path))}">`;
const area = (path, required, more = '') => `<textarea ${attrs(path, required)} maxlength="4000" ${more}>${esc(read(path))}</textarea>`;
const select = (path, required, choices) => `<select ${attrs(path, required)}><option value="">${t('hint.choose')}</option>${choices.map(c => `<option value="${esc(c.code)}" ${String(read(path) ?? '') === c.code ? 'selected' : ''}>${esc(named(c.label))}</option>`).join('')}</select>`;

function typeStep() {
  return `${reg.origin ? `<p class="reg-note plain">${t('linked.filled', {no: esc(reg.origin.no)})}</p>${reg.origin.type === 'DISCREET_ENQUIRY' ? `<p class="reg-note">${t('linked.discreet')}</p>` : ''}` : ''}<div class="type-grid" role="radiogroup" aria-label="${t('step.type')}">${reg.options.types.map(x => `<label class="type-card"><input type="radio" name="type" value="${x.code}" ${reg.data.type === x.code ? 'checked' : ''}><b>${esc(named(x.name))}</b><small>${t('type.' + x.code)}</small></label>`).join('')}</div>
    ${reg.data.type === 'DISCREET_ENQUIRY' ? `<p class="reg-note">${t('hint.discreet')}</p>` : ''}`;
}

function officers() {
  // An edit can be of another unit's case. An officer already chosen stays in the list.
  const kept = [reg.data.officerId, reg.data.details.enquiryOfficerId];
  return reg.options.officers.filter(o => reg.edit ? o.label.endsWith(' · ' + reg.edit.unit) || kept.includes(o.code) : o.sameUnit);
}

function commonStep() {
  const type = typeOf(reg.data.type), discreet = type.code === 'DISCREET_ENQUIRY';
  return `<fieldset><legend>${t('section.source')}</legend><div class="reg-grid">
      ${field('source', select('source', true, reg.options.complaint_source), {required: true})}
      ${field('sourceDetails', input('sourceDetails', discreet, 'type="text" maxlength="500"'), {required: discreet})}
    </div>${reg.edit ? '' : complaintPart(type)}</fieldset>
    <fieldset><legend>${t('section.incident')}</legend><div class="reg-grid">
      <div class="field"><label>${t('field.unit')}</label><p class="fixed-value">${esc(named(reg.edit ? reg.edit.unit : reg.options.unit))}</p></div>
      ${field('district', select('district', true, reg.options.district), {required: true, hint: t('hint.district')})}
      ${field('incidentDate', input('incidentDate', type.incidentRequired, `type="date" min="1950-01-01" max="${today()}"`), {required: type.incidentRequired})}
      ${field('incidentPlace', input('incidentPlace', type.incidentRequired), {required: type.incidentRequired})}
      ${field('summary', area('summary', true), {required: true, wide: true})}
    </div></fieldset>
    <fieldset><legend>${t('section.accused')}</legend>${type.accusedRequired ? '' : `<p class="field-hint">${t('hint.accusedOptional')}</p>`}
      ${reg.data.accused.map((_, i) => `<div class="accused"><div class="accused-head"><b>${t('field.accused.n', {n: i + 1})}</b><button type="button" class="text-link" data-do="removeAccused" data-n="${i}">${t('action.remove')}</button></div><div class="reg-grid three">
        ${field(`accused.${i}.name`, input(`accused.${i}.name`, true), {required: true, label: t('field.accused.name')})}
        ${field(`accused.${i}.designation`, input(`accused.${i}.designation`, true), {required: true, label: t('field.accused.designation')})}
        ${field(`accused.${i}.departmentId`, select(`accused.${i}.departmentId`, true, reg.options.departments), {required: true, label: t('field.accused.departmentId')})}</div></div>`).join('')}
      <button type="button" class="btn soft" data-do="addAccused">${t('action.addAccused')}</button>${wrong('accused')}</fieldset>
    <fieldset><legend>${t('section.legal')}${type.sectionsRequired ? ' <b aria-hidden="true">*</b>' : ` <small>(${t('hint.optional')})</small>`}</legend><p class="reg-note">${t('hint.legal')}</p>
      <div class="checks">${reg.options.legal_section.map(s => `<label><input type="checkbox" name="legal" value="${esc(s.code)}" ${reg.data.legalSections.includes(s.code) ? 'checked' : ''}><span>${esc(s.label)}</span></label>`).join('')}</div>${wrong('legalSections')}</fieldset>
    <fieldset><legend>${t('section.officer')}</legend><div class="reg-grid">
      ${reg.edit && !reg.edit.canChangeOfficer ? `<div class="field"><label>${t('field.officerId')}</label><p class="fixed-value">${esc(nameIn(reg.options.officers, reg.data.officerId))}</p><p class="field-hint">${t('error.use_assignment')}</p></div>` : field('officerId', select('officerId', true, officers()), {required: true, hint: 'assign.suggestHint'})}
      ${field('priority', select('priority', false, ['low', 'normal', 'high', 'urgent'].map(code => ({code, label: t('priority.' + code)}))), {required: true})}</div></fieldset>`;
}

function complaintPart(type) {
  const c = reg.data.complaint, needed = type.complaintRequired && !reg.origin;
  const modes = needed ? ['link', 'create'] : ['none', 'link', 'create'];
  return `<div class="field"><label>${t('field.complaint')}${needed ? ' <b aria-hidden="true">*</b>' : ` <small>(${t('hint.optional')})</small>`}</label>
    ${reg.origin && type.complaintRequired ? `<p class="field-hint">${t('complaint.fromOrigin', reg.origin)}</p>` : ''}
    <div class="choice-row" role="radiogroup" aria-label="${t('field.complaint')}">${modes.map(m => `<label><input type="radio" name="complaintMode" value="${m}" ${c.mode === m ? 'checked' : ''}><span>${t('complaint.' + m)}</span></label>`).join('')}</div>${wrong('complaint')}</div>
    ${c.mode === 'link' ? (c.id ? `<div class="chosen"><div><b>${esc(c.complaintNo)}</b> ${esc(c.receiptNo)}<small>${esc(c.summary)}</small>${c.linked ? `<small class="warn-text">${t('complaint.linked')}</small>` : ''}</div><button type="button" class="text-link" data-do="clearComplaint">${t('action.change')}</button></div>${wrong('complaint.id')}`
      : `<div class="search-row"><input class="input" id="complaintQuery" maxlength="200" aria-label="${t('complaint.search')}" placeholder="${t('complaint.search')}"><button type="button" class="btn" data-do="findComplaint">${t('action.search')}</button></div>${wrong('complaint.id')}<div id="complaintResults" role="status"></div>`) : ''}
    ${c.mode === 'create' ? `<div class="reg-grid">
      ${field('complaint.receivedOn', input('complaint.receivedOn', true, `type="date" min="1950-01-01" max="${today()}"`), {required: true})}
      ${field('complaint.reference', input('complaint.reference', false))}
      ${field('complaint.allegation', area('complaint.allegation', true), {required: true, wide: true, hint: t('complaint.numbers')})}</div>` : ''}`;
}

function detailsStep() {
  const type = typeOf(reg.data.type);
  return `<p class="reg-note plain">${t('hint.later')}</p><div class="reg-grid">${type.fields.map(f => {
    const path = 'details.' + f.name, must = f.required;
    const control = {
      TEXT: () => input(path, must), LONG_TEXT: () => area(path, must),
      MONEY: () => input(path, must, 'type="text" inputmode="decimal" maxlength="20"'),
      DATE: () => input(path, must, 'type="date" min="1950-01-01"'), PAST_DATE: () => input(path, must, `type="date" min="1950-01-01" max="${today()}"`),
      DATE_TIME: () => input(path, must, 'type="datetime-local" min="1950-01-01T00:00"'), PAST_DATE_TIME: () => input(path, must, `type="datetime-local" min="1950-01-01T00:00" max="${today()}T23:59"`),
      OFFICER: () => select(path, must, officers()), CONFIDENTIALITY: () => select(path, must, reg.options.confidentiality),
    }[f.kind]();
    return field(path, control, {label: t('field.' + f.name), required: must, wide: f.kind === 'LONG_TEXT', hint: f.name === 'witnesses' ? t('hint.witnesses') : ''});
  }).join('')}</div>${type.code === 'DA' ? `<p class="field-hint">${t('hint.calculated')}</p>` : ''}`;
}

/* ---------- Showing values ---------- */

/** 250000 as ₹2,50,000 and 250000.5 as ₹2,50,000.50. */
const rupees = value => '₹' + Number(value).toLocaleString('en-IN', {minimumFractionDigits: Number.isInteger(Number(value)) ? 0 : 2, maximumFractionDigits: 2});
const nameIn = (list, code) => named(list.find(x => x.code === code)?.label);

function shown(kind, value) {
  if (value === null || value === undefined || value === '') return '';
  if (kind === 'MONEY') return isNaN(value) ? value : rupees(value);
  if (kind?.includes('DATE')) return String(value).replace('T', ' ');
  return value;
}

const lines = rows => `<div class="detail-grid">${rows.map(([label, value, wide]) => `<div class="detail ${wide ? 'wide' : ''}"><small>${label}</small><b>${esc(value) || `<i>${t('record.none')}</i>`}</b></div>`).join('')}</div>`;

function reviewStep() {
  const d = reg.data, o = reg.options, type = typeOf(d.type), c = d.complaint;
  const part = (n, title, rows) => `<section class="review-part"><div class="accused-head"><h2>${title}</h2>${reg.edit && n === 0 ? '' : `<button type="button" class="text-link" data-do="step" data-n="${n}">${t('action.change')}</button>`}</div>${lines(rows)}</section>`;
  return `<div id="reviewResult" role="status" aria-live="polite"><p class="reg-note plain">${t('review.checking')}</p></div>
    ${part(1, t('step.common'), [[t('field.type'), named(type.name)], [t('field.unit'), named(reg.edit ? reg.edit.unit : o.unit)], [t('field.source'), nameIn(o.complaint_source, d.source)], [t('field.sourceDetails'), d.sourceDetails],
      ...(reg.edit ? [] : [[t('field.complaint'), c.mode === 'link' ? c.complaintNo : c.mode === 'create' ? t('complaint.create') + ': ' + (c.allegation || '') : t('complaint.none'), true]]),
      [t('field.district'), nameIn(o.district, d.district)], [t('field.incidentDate'), d.incidentDate], [t('field.incidentPlace'), d.incidentPlace], [t('field.summary'), d.summary, true],
      ...d.accused.map((a, i) => [t('field.accused.n', {n: i + 1}), [a.name, a.designation, nameIn(o.departments, a.departmentId)].filter(Boolean).join(' · '), true]),
      [t('field.legalSections'), d.legalSections.map(s => nameIn(o.legal_section, s)).join('\n'), true], [t('field.officerId'), nameIn(o.officers, d.officerId)], [t('field.priority'), t('priority.' + d.priority)]])}
    ${part(2, t('step.details'), type.fields.map(f => [t('field.' + f.name), f.kind === 'OFFICER' ? nameIn(o.officers, d.details[f.name]) : f.kind === 'CONFIDENTIALITY' ? nameIn(o.confidentiality, d.details[f.name]) : shown(f.kind, d.details[f.name]), f.kind === 'LONG_TEXT']))}
    ${reg.edit ? '' : `<p class="field-hint">${t('hint.number')}</p>`}`;
}

const calculation = c => `<div class="calc"><div><small>${t('field.excess')}</small><b>${rupees(c.excess)}</b></div><div><small>${t('field.percentage')}</small><b>${c.percentage === null ? t('hint.noPercentage') : c.percentage + '%'}</b></div><p>${t('hint.calculated')}</p></div>`;

/** The server checks everything again and returns the calculation, the warnings and possible duplicates. */
async function runCheck() {
  const mine = reg;
  let result;
  try {
    result = await api('/registration/check', {method: 'POST', body: JSON.stringify({data: reg.data, originCaseId: reg.origin?.id, caseId: reg.edit?.caseId})});
  } catch (e) {
    if (reg === mine && $('#reviewResult')) $('#reviewResult').innerHTML = `<p class="reg-note bad">${esc(e.message)}</p>`;
    return;
  }
  if (reg !== mine || !$('#reviewResult')) return;
  reg.errors = result.errors;
  const problems = Object.entries(result.errors), dup = result.duplicates;
  const warnings = [...result.warnings.map(w => t('warning.' + w)), ...(dup.inOtherUnits ? [t('review.otherUnits')] : [])];
  reg.needsTick = !problems.length && (warnings.length > 0 || dup.cases.length > 0);
  const handOver = !reg.edit && reg.data.type === 'DISCREET_ENQUIRY' && reg.data.officerId !== me.id;
  $('#reviewResult').innerHTML = (result.calculation ? calculation(result.calculation) : '')
    + (problems.length ? `<div class="reg-note bad"><b>${t('review.problems')}</b><ul>${problems.map(([path, code]) => `<li><button type="button" class="text-link" data-do="fix" data-path="${esc(path)}">${esc(labelOf(path))}</button>: ${t('error.' + code)}</li>`).join('')}</ul></div>` : '')
    + (reg.needsTick ? `<div class="reg-note"><b>${t('review.warnings')}</b><ul>${warnings.map(w => `<li>${esc(w)}</li>`).join('')}${dup.cases.length ? `<li>${t('review.duplicates')}: ${dup.cases.map(c => `${esc(c.caseNo)} (${esc(named(c.category))}, ${t('review.duplicate.' + c.reason)})`).join('; ')}</li>` : ''}</ul>
        <label class="tick"><input type="checkbox" id="acknowledge"><span>${t('review.acknowledge')}</span></label></div>` : '')
    + (handOver ? `<p class="reg-note">${t('hint.discreetHandOver')}</p>` : '')
    + (!problems.length && !reg.needsTick ? `<p class="reg-note good">${t('review.ready')}</p>` : '');
  $('#submitButton').disabled = problems.length > 0;
}

function labelOf(path) {
  const person = path.match(/^accused\.(\d+)\.(\w+)$/);
  if (person) return t('field.accused.n', {n: +person[1] + 1}) + ', ' + t('field.accused.' + person[2]);
  return t('field.' + path.replace('details.', ''));
}

const stepOf = path => path.startsWith('details.') ? 2 : 1;

/* ---------- Checks in the browser ---------- */

function checkStep(step) {
  const errors = {}, d = reg.data, type = typeOf(d.type);
  const need = (path, value) => { if (!String(value ?? '').trim()) { errors[path] = 'required'; return false; } return true; };
  const past = (path, value, limit = today()) => { if (value && value.slice(0, 4) < '1950') errors[path] = 'date_out_of_range'; else if (value && value > limit) errors[path] = 'future_date'; };
  if (step === 1) {
    for (const path of ['source', 'district', 'summary', 'officerId']) need(path, d[path]);
    if (type.code === 'DISCREET_ENQUIRY') need('sourceDetails', d.sourceDetails);
    if (type.incidentRequired) { need('incidentDate', d.incidentDate); need('incidentPlace', d.incidentPlace); }
    past('incidentDate', d.incidentDate);
    if (!reg.edit) {
      const c = d.complaint;
      if (c.mode === 'none' && type.complaintRequired && !reg.origin) errors.complaint = 'complaint_needed';
      if (c.mode === 'link') need('complaint.id', c.id);
      if (c.mode === 'create') { need('complaint.receivedOn', c.receivedOn); need('complaint.allegation', c.allegation); past('complaint.receivedOn', c.receivedOn); }
    }
    if (type.sectionsRequired && !d.legalSections.length) errors.legalSections = 'choose_one';
    if (type.accusedRequired && !d.accused.length) errors.accused = 'add_one';
    d.accused.forEach((a, i) => ['name', 'designation', 'departmentId'].forEach(k => need(`accused.${i}.${k}`, a[k])));
  }
  if (step === 2) {
    const v = d.details;
    for (const f of type.fields) {
      const path = 'details.' + f.name, value = String(v[f.name] ?? '').trim();
      if (!value) { if (f.required) errors[path] = 'required'; continue; }
      if (f.kind === 'MONEY') {
        if (!/^-?\d+(\.\d+)?$/.test(value)) errors[path] = 'not_a_number';
        else if (value.startsWith('-') && +value !== 0) errors[path] = 'negative';
        else if (/\.\d*[1-9]\d*$/.test(value) && value.replace(/0+$/, '').split('.')[1].length > 2) errors[path] = 'too_many_decimals';
        else if (+value > 9999999999999.99) errors[path] = 'too_large';
        else if (f.name === 'amountDemanded' && +value === 0) errors[path] = 'not_zero';
      }
      if (f.kind === 'PAST_DATE') past(path, value);
      if (f.kind === 'PAST_DATE_TIME') past(path, value, today() + 'T23:59');
    }
    if (v.periodStart && v.periodEnd && !errors['details.periodEnd'] && v.periodEnd <= v.periodStart) errors['details.periodEnd'] = 'end_before_start';
    if (v.orderDate && v.dueDate && v.dueDate < v.orderDate) errors['details.dueDate'] = 'due_before_order';
    if (v.trapAt && v.trapAt.slice(0, 10) > today() && String(v.amountRecovered ?? '').trim()) errors['details.trapAt'] = 'trap_not_yet_done';
  }
  return errors;
}

function nextStep() {
  if (!reg.data.type) return;
  reg.errors = checkStep(reg.step);
  if (Object.keys(reg.errors).length) { drawForm(); return focusFirstError(); }
  goTo(reg.step + 1);
}

function goTo(step) {
  reg.step = step;
  reg.reached = Math.max(reg.reached, step);
  drawForm();
  window.scrollTo(0, 0);
}

function focusFirstError() {
  const box = [...document.querySelectorAll('#regForm .field-error')].find(x => !x.hidden);
  if (!box) return;
  (document.getElementById(box.id.replace('e-', 'f-')) || box).focus?.();
  box.scrollIntoView({block: 'center'});
}

/* ---------- Reacting to the user ---------- */

function changed(e) {
  const x = e.target;
  if (x.id === 'complaintQuery' || x.id === 'acknowledge') return;
  reg.dirty = true;
  if (x.name === 'type') {
    const before = reg.data.type;
    reg.data.type = x.value;
    if (before !== x.value) { reg.data.details = {}; reg.errors = {}; reg.reached = 0; }
    const type = typeOf(x.value);
    if (type.accusedRequired && !reg.data.accused.length) reg.data.accused.push({});
    if (type.complaintRequired && !reg.origin && reg.data.complaint.mode === 'none') reg.data.complaint = {mode: 'link'};
    drawForm();
    return document.querySelector(`[name=type][value=${x.value}]`).focus();
  }
  if (x.name === 'complaintMode') {
    reg.data.complaint = {mode: x.value};
    delete reg.errors.complaint;
    delete reg.errors['complaint.id'];
    drawForm();
    return document.querySelector(`[name=complaintMode][value=${x.value}]`).focus();
  }
  if (x.name === 'legal') reg.data.legalSections = [...document.querySelectorAll('[name=legal]:checked')].map(c => c.value);
  const path = x.name === 'legal' ? 'legalSections' : x.dataset.path;
  if (!path) return;
  if (x.dataset.path) {
    const keys = path.split('.'), last = keys.pop();
    keys.reduce((o, k) => o[k] ??= {}, reg.data)[last] = x.value;
  }
  delete reg.errors[path];
  x.removeAttribute('aria-invalid');
  const box = document.getElementById('e-' + path);
  if (box) box.hidden = true;
}

async function clicked(e) {
  const x = e.target.closest('[data-do]');
  if (!x || !reg) return;
  const n = +x.dataset.n;
  const actions = {
    close: () => reg.edit ? showCase(reg.edit.caseId) : setView('cases'),
    back: () => goTo(reg.step - 1),
    step: () => {
      if (n > reg.step && reg.step > 0 && reg.step < 3) { reg.errors = checkStep(reg.step); if (Object.keys(reg.errors).length) { drawForm(); return focusFirstError(); } }
      goTo(n);
    },
    fix: () => { reg.step = stepOf(x.dataset.path); drawForm(); focusFirstError(); },
    draft: saveDraft,
    submit: submitForm,
    addAccused: () => { reg.data.accused.push({}); reg.dirty = true; delete reg.errors.accused; drawForm(); document.getElementById(`f-accused.${reg.data.accused.length - 1}.name`).focus(); },
    removeAccused: () => { reg.data.accused.splice(n, 1); reg.dirty = true; for (const key of Object.keys(reg.errors)) if (key.startsWith('accused')) delete reg.errors[key]; drawForm(); },
    clearComplaint: () => { reg.data.complaint = {mode: 'link'}; reg.dirty = true; drawForm(); },
    findComplaint,
    chooseComplaint: () => { reg.data.complaint = {mode: 'link', ...reg.found[n]}; reg.dirty = true; delete reg.errors['complaint.id']; drawForm(); },
  };
  await actions[x.dataset.do]?.();
}

async function findComplaint() {
  const box = $('#complaintResults');
  try {
    reg.found = await api('/registration/complaints?' + new URLSearchParams({q: $('#complaintQuery').value}));
    box.innerHTML = reg.found.map((c, i) => `<div class="chosen"><div><b>${esc(c.complaintNo)}</b> ${esc(c.receiptNo)} · ${esc(c.receivedOn)}<small>${esc(c.summary)}</small>${c.linked ? `<small class="warn-text">${t('complaint.linked')}</small>` : ''}</div><button type="button" class="btn" data-do="chooseComplaint" data-n="${i}">${t('complaint.choose')}</button></div>`).join('') || `<p class="field-hint">${t('complaint.empty')}</p>`;
  } catch (e) { box.innerHTML = `<p class="field-error">${esc(e.message)}</p>`; }
}

/* ---------- Saving ---------- */

async function storeDraft() {
  const body = {data: reg.data, version: reg.version, originCaseId: reg.origin?.id};
  const saved = reg.draftId ? await api('/registration/drafts/' + reg.draftId, {method: 'PUT', body: JSON.stringify(body)}) : await api('/registration/drafts', {method: 'POST', body: JSON.stringify(body)});
  reg.draftId = saved.id;
  reg.version = saved.version;
  reg.dirty = false;
}

async function saveDraft() {
  if (reg.busy) return;
  reg.busy = true;
  try { await storeDraft(); toast(t('draft.saved')); } catch (e) { toast(e.message); } finally { if (reg) reg.busy = false; }
}

async function submitForm() {
  if (reg.busy) return;
  const acknowledged = !!$('#acknowledge')?.checked;
  if (reg.needsTick && !acknowledged) return toast(t('warning.unacknowledged'));
  const mine = reg, submit = $('#submitButton');
  reg.busy = submit.disabled = true;
  try {
    if (reg.edit) {
      const done = await api('/cases/' + reg.edit.caseId + '/registration', {method: 'PUT', body: JSON.stringify({data: reg.data, version: reg.edit.version, acknowledged})});
      const id = reg.edit.caseId;
      reg = null;
      if (done.canOpen) showCase(id); else setView('cases');
      toast(t('done.saved'));
      return;
    }
    if (reg.dirty || !reg.draftId) await storeDraft();
    const done = await api(`/registration/drafts/${reg.draftId}/submit`, {method: 'POST', body: JSON.stringify({version: reg.version, acknowledged})});
    reg = null;
    $('#content').onclick = null;
    $('#content').innerHTML = head(t('done.title'), '') + `<div class="panel reg-done"><div class="done-mark">${icon('check')}</div><p>${t('done.sub')}</p><h2 id="newCaseNo">${esc(done.caseNo)}</h2>${done.canOpen ? '' : `<p class="reg-note">${t('done.closed')}</p>`}<div class="head-actions">${done.canOpen ? button(t('done.open'), `showCase('${esc(done.caseId)}')`, 'btn primary') : ''}${button(t('done.list'), "setView('cases')")}</div></div>`;
    window.scrollTo(0, 0);
  } catch (e) {
    if (reg !== mine) return;
    toast(e.message);
    reg.busy = false;
    if (e.status === 422 || e.status === 409) runCheck(); else submit.disabled = false;
  } finally { if (reg) reg.busy = false; }
}

/* ---------- Drafts on the case register ---------- */

async function draftsPanel() {
  if (!me.canRegister) return '';
  const drafts = await api('/registration/drafts');
  if (!drafts.length) return '';
  return `<div class="panel drafts"><div class="panel-head"><div><h2>${t('draft.title')}</h2><p>${t('draft.sub')}</p></div></div>${drafts.map(d => `<div class="settings-row"><div><b>${esc(d.type)}</b><small>${esc(d.summary) || t('draft.empty')} · ${esc(d.updated)}</small></div><div class="head-actions">${button(t('action.resume'), `openDraft('${esc(d.id)}')`, 'btn soft')}${button(t('action.discard'), `discardDraft('${esc(d.id)}')`)}</div></div>`).join('')}</div>`;
}

async function discardDraft(id) {
  if (!confirm(t('draft.discard'))) return;
  try { await api('/registration/drafts/' + id, {method: 'DELETE'}); } catch (e) { toast(e.message); }
  render();
}

/* ---------- One case ---------- */

let casePage = null;

/** What was recorded about the case, and the details of its type, as rows for lines(). */
function caseRows(c) {
  const r = c.registration;
  const extra = [[t('field.source'), named(r.sourceName)], [t('field.sourceDetails'), r.sourceDetails], [t('field.district'), named(r.districtName)], [t('field.incidentDate'), r.incidentDate], [t('field.incidentPlace'), r.incidentPlace, true],
    [t('field.accused'), r.accused.map(a => [a.name, a.designation, named(a.department)].filter(Boolean).join(' · ')).join('\n'), true], [t('field.legalSections'), r.legalSections.map(s => s.label).join('\n'), true]];
  const details = c.fields.map(f => [t('field.' + f.name), f.kind === 'OFFICER' ? r.details?.enquiryOfficerName : f.kind === 'CONFIDENTIALITY' ? named(r.details?.confidentialityName) : shown(f.kind, r.details?.[f.name]), f.kind === 'LONG_TEXT']);
  return {extra, details};
}

/** The case as a page. It remembers where the user came from, for the way back. */
async function showCase(id) {
  const returnTo = titleMap[view] ? {view, q: $('#caseQ')?.value, cat: $('#caseCat')?.value} : casePage?.returnTo || {view: 'cases'};
  if (!leaveForm()) return;
  if ($('#modal').open) closeDialog();
  const mine = casePage = {id, returnTo};
  setPage('case', 'cases/' + id);
  $('#crumbName').textContent = t('case.title');
  const back = button(t(returnTo.view === 'cases' ? 'case.back' : 'case.back.page', {page: titleMap[returnTo.view]}), 'leaveCase()');
  $('#content').innerHTML = head(t('case.title'), '', back);
  let c;
  try { c = await api('/cases/' + encodeURIComponent(id)); } catch (e) {
    if (casePage === mine) $('#content').innerHTML = head(t('case.title'), '', back) + `<div class="panel">${esc(e.message)}</div>`;
    return;
  }
  if (casePage !== mine || view !== 'case') return;
  mine.data = c;
  const r = c.registration, item = (title, sub, label, action) => `<div class="settings-row"><div><b>${esc(title)}</b><small>${esc(sub)}</small></div><button class="text-link" onclick="${action}">${label}</button></div>`;
  const part = (title, body) => `<div class="panel page-part"><h2>${title}</h2>${body}</div>`;
  const rows = [...(c.oldNumber ? [[t('case.oldNumber'), c.oldNumber]] : []), [t('field.type'), named(c.category)], [t('field.unit'), named(c.unit)], [t('field.priority'), named(c.priority)], [t('case.status'), named(c.status)], [t('field.summary'), c.description, true]];
  const {extra, details} = caseRows(c);
  const actions = back + (can('document:read') ? button(t('summary.button'), `showSummary('${esc(c.caseId)}')`) : '') + (c.canRegisterLinked ? button(t('action.linked'), `openCreate({id:'${esc(c.caseId)}',no:'${esc(c.caseNo)}'})`) : '') + (c.canEdit ? button(t('action.edit'), `openEdit('${esc(c.caseId)}')`, 'btn primary') : '');
  $('#content').innerHTML = head(t('case.title') + ' ' + esc(c.caseNo), t('case.sub'), actions) + `<div class="panel">${lines(rows)}</div>` + workflowPart(c) + closurePart(c) + courtPart(c) + workPart(c) + evidencePart(c) + documentsPart(c)
    + part(t('field.complaint'), c.complaints.map(x => item(x.complaintNo, x.receiptNo, t('complaint.open'), `openComplaint('${esc(x.id)}','${esc(c.caseId)}')`)).join('') || `<p class="field-hint">${t('record.none')}</p>`)
    + (r.recorded ? part(t('record.details'), lines(extra) + `<p class="field-hint">${t('field.legalSections')}: ${t('hint.legal')}</p>`) + part(t('step.details'), lines(details) + (r.type === 'DA' && r.details ? calculation(r.details) : ''))
      : part(t('record.details'), `<p class="field-hint">${t('record.old')}</p>`))
    + (c.linkedCases.length ? part(t('record.links'), c.linkedCases.map(l => item(l.caseNo, t(l.cameFromThis ? 'record.ledTo' : 'record.cameFrom') + ' · ' + named(l.category), t('action.open'), `showCase('${esc(l.caseId)}')`)).join('')) : '');
  showSearchStates();
}

/** Back to the page the case was opened from. The case register keeps its search. */
function leaveCase() {
  cache.caseFilter = casePage.returnTo;
  setView(casePage.returnTo.view);
}

/* ---------- Administrator: legal sections. Audit: old and new values ---------- */

async function legalSectionsPanel() {
  if (!me.canIndex) return '';
  cache.sections = await api('/legal-sections');
  return `<div class="panel" style="margin-bottom:13px"><div class="panel-head"><div><h2>${t('legal.title')}</h2><p>${t('hint.legal')}</p></div></div>${cache.sections.map((s, i) => `<div class="settings-row"><div><b class="${s.active ? '' : 'off'}">${esc(s.label)}</b></div><div class="head-actions"><button class="text-link" onclick="renameSection(${i})">${t('legal.rename')}</button><button class="text-link" onclick="changeSection(${i},{active:${!s.active}})">${t(s.active ? 'legal.hide' : 'legal.show')}</button></div></div>`).join('')}
    <form class="search-row" onsubmit="event.preventDefault();addSection()"><input class="input" id="newSection" maxlength="200" aria-label="${t('legal.new')}" placeholder="${t('legal.new')}"><button class="btn">${t('legal.add')}</button></form></div>`;
}

async function saveSection(path, method, body) {
  try { await api('/legal-sections' + path, {method, body: JSON.stringify(body)}); render(); } catch (e) { toast(e.message); }
}
const addSection = () => saveSection('', 'POST', {label: $('#newSection').value});
const changeSection = (i, body) => saveSection('/' + cache.sections[i].id, 'PATCH', body);
function renameSection(i) {
  const label = prompt(t('legal.rename'), cache.sections[i].label);
  if (label !== null) changeSection(i, {label});
}

function showChanges(i) {
  const a = cache.audit[i], pretty = x => x ? esc(JSON.stringify(JSON.parse(x), null, 1).replace(/^{\n|\n}$/g, '')) : `<i>${t('record.none')}</i>`;
  dialog(`${esc(named(a.action))} · ${esc(named(a.detail))}`, `<p class="field-hint">${esc(named(a.actor))} · ${esc(String(a.time).replace('T', ' ').slice(0, 19))}</p>${a.reason ? `<p class="reg-note plain"><b>${t('move.reason')}:</b> ${esc(a.reason)}</p>` : ''}<div class="changes"><div><h3 class="record-title">${t('audit.before')}</h3><pre>${pretty(a.before)}</pre></div><div><h3 class="record-title">${t('audit.after')}</h3><pre>${pretty(a.after)}</pre></div></div>`, button(t('action.close'), 'closeDialog()'));
}
