# Decisions

**Demo assumptions, to be confirmed by ACB.** Agreed for the demo on 2026-12-29. Nothing here is official ACB procedure.

## Investigation workflow

Every rule below is a demo assumption, to be confirmed by ACB.

### Stages

- The case's current stage is the only source of truth. The status follows it.
- A case moves one stage at a time. No jumping.
- Every forward move needs a date and a note. The assigned officer, or a DSP, Additional SP or SP who can edit the case, can do it.
- Only a DSP, Additional SP or SP can move a case back, one stage, with a reason.
- Stages that do not apply are skipped and shown as "not applicable":

| Case type | Skips |
|---|---|
| Trap | None |
| Disproportionate Assets, Criminal Misconduct | Trap |
| Surprise Check, Discreet Enquiry, Regular Enquiry | Trap, Press Note, Chargesheet, Court Filing, Judgement |
| Any case with no linked complaint | Complaint, Receipt |

- Existing cases already at a stage that does not apply stay there, with a note. They move on to the next stage that applies.
- Investigation can end only through approved closure. A senior officer cannot move a case back into Investigation: that is reopening.

### Assignment

- A DSP, Additional SP or SP assigns the investigating officer in their unit, with a due date and instructions.
- If no such officer can act on the case, the DG or ADG can. This includes a Discreet Enquiry that none of them can open, and a unit whose
  only senior officer is the investigating officer. Nobody assigns a case to themselves.
- An officer chosen at registration is a suggestion. It stays pending until a senior officer confirms it. The suggested officer can open the case.
- The workflow starts when the officer is confirmed. Before that the stage cannot move and no evidence can be added.
- The officer must have a recorded supervisor first. An administrator records it in Access & audit.
- Reassignment needs a reason and a handover note. The old officer loses access at once, unless another rule gives it.
  Evidence the old officer holds is sent to the new officer, who confirms each item. Unfinished tasks go to the new officer.

### Evidence

- Evidence is never deleted. It can be withdrawn with a reason and stays in the history.
- A transfer counts only when the receiver confirms it. The receiver must be able to open the case.
- Files: PDF, Word, images, audio and video, up to 200 MB. The content is checked, not only the name.
- **Outside offices:** a laboratory, court or other office without an account cannot confirm anything here. The officer records the
  organisation, person, purpose, date, reference number and signed receipt, and later the return and any report. It is shown as
  "Receipt recorded by officer", because the app has no proof from the other side. The officer who holds the item stays responsible for it.
- Only images are previewed. Everything else is downloaded, never opened in the browser.
- Text in uploaded files is data. Instructions in it are ignored.

### Tasks and progress notes

- A task has an owner, due date, priority and status. The investigating officer, or a DSP, Additional SP or SP who can open the case, can add one.
- Only a DSP, Additional SP or SP who does not own the task changes its owner, due date or priority, with a reason.
- A progress note is never changed. A correction is a new note, and the old one stays, marked as corrected.

### Time limits

| Step | Days | Reminder before | Counted from |
|---|---|---|---|
| Assignment | 2 | 1 day | Registration |
| Evidence | 30 | 3 days | Confirmation of the officer with a due date, until the officer marks the evidence as collected |
| Enquiry | 60 | 3 days | The start of the Investigation stage |
| Closure review | 7 | 3 days | The request |

An administrator can change them in Access & audit. They are kept in `workflow.time_limits`. A change also moves the dates of cases in
progress, except dates that a supervisor has set.

### Reminders and escalation

- The app checks every hour. Only due dates set in this workflow count, so the old demo cases stay silent.
- The person who has to act is reminded before the date. When the date has passed, the direct supervisor is told once. If the supervisor
  cannot open the case, it goes to a senior officer who can, and at last to the DG.
- The supervisor can extend the date with a reason, change the officer or send instructions. If an extended date is missed too, that is a new
  escalation.
- An officer can also ask the supervisor for help, with a reason. One such request can be open at a time.
- The officer's own due date, and the evidence and enquiry limits, stop when closure is asked for.
- A notification about a Discreet Enquiry says only "You have a case update". Someone who can no longer open a case no longer sees its
  notifications.
- After the Investigation stage the officer's due date is still shown, but it sends no reminders and no escalation.
- "Run overdue check now" is off by default. It is only for showing the check.

### Closure

- Only the investigating officer asks for closure, with an outcome, a summary and the final report.
- It is blocked while a task is open, or an item is on its way or has no holder. An item with an outside office must be back first.
- **Exception:** a chargesheet can be recommended while an item is still outside, because a court may keep it. The app then shows a warning and
  the officer must give a reason. The person who approves sees both, and both go into the audit log.
- The evidence limit of 30 days ends when the officer clicks "Evidence is collected".
- While it is being decided, tasks, evidence, the officer and the case details cannot be changed. Progress notes can still be added.
- An SP or above who can already open the case approves it, or returns it with comments. Never the investigating officer or the person who asked.
- **Chargesheet recommended:** the case moves to Chargesheet Filing and its evidence can no longer be added to or withdrawn.
  Only the investigation is closed: the case itself stays active.
- **No further action:** the case is closed.
- **Register a case** (Surprise Checks and Enquiries): the record is closed first. Then the officer registers the new case. The form is
  filled in from the enquiry, both records are linked, and the officer is reminded every 3 days until it is done.
- A closed case is read-only for everybody, including one that ended at Judgement. So the return of an item from a court after Judgement can be
  recorded only after reopening. ACB should confirm this.

### Reopening

- A DIG or above who can already open the case can reopen it, with a written reason.
- A case at Chargesheet returns to Investigation, and a closed one to the stage where it was. A case at Judgement returns to the stage before.
- The officer gets a new due date. Nothing is removed from the history.
