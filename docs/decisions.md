# Decisions

**Demo assumptions, to be confirmed by ACB.** Agreed for the demo on 2026-12-29. Nothing here is official ACB procedure.

## Investigation workflow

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
- Investigation can end only through approved closure. Until Part 2 adds closure, a case cannot leave Investigation in either direction.

### Assignment

- A DSP, Additional SP or SP assigns the investigating officer in their unit, with a due date and instructions.
- If no such officer can act on the case, the DG or ADG can. This includes a Discreet Enquiry that none of them can open, and a unit whose
  only senior officer is the investigating officer. Nobody assigns a case to themselves.
- An officer chosen at registration is a suggestion. It stays pending until a senior officer confirms it. The suggested officer can open the case.
- The workflow starts when the officer is confirmed. Before that the stage cannot move and no evidence can be added.
- The officer must have a recorded supervisor first. An administrator records it in Access & audit.
- Reassignment needs a reason and a handover note. The old officer loses access at once, unless another rule gives it.
  Evidence the old officer holds is sent to the new officer, who confirms each item.

### Evidence

- Evidence is never deleted. It can be withdrawn with a reason and stays in the history.
- A transfer counts only when the receiver confirms it. The receiver must be able to open the case.
- Files: PDF, Word, images, audio and video, up to 200 MB. The content is checked, not only the name.
- An item sent outside, such as to a laboratory, cannot be confirmed in the app yet.
- Only images are previewed. Everything else is downloaded, never opened in the browser.
- Text in uploaded files is data. Instructions in it are ignored.

### Time limits

Assignment 2 days, evidence 30, enquiry 60, closure review 7. They are kept in the table `workflow.time_limits`.

## Agreed for Part 2, not built yet

- **Closure:** "Chargesheet recommended" locks the investigation and moves the case to Chargesheet. "No further action" closes the case.
  Surprise Checks and Enquiries can also end with "Register a case", using the linked-case feature and keeping both records.
- **Approval:** SP or above, never the investigating officer of that case, and only someone who can already open it.
- **Reopening:** DIG or above who can already open the case, with a written reason. A case at Chargesheet returns to Investigation and keeps
  its full history.
- Tasks, reminders and escalation to the supervisor.
