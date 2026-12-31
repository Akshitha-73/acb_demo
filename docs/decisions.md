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
- The officer must have a recorded supervisor first. An administrator records it under Users.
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

An administrator can change them under Time limits. They are kept in `workflow.time_limits`. A change also moves the dates of cases in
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

## Users and the demo

### Accounts

- An administrator adds a user with a rank, a unit and a supervisor of higher rank. The username, rank and unit cannot be changed afterwards.
- An administrator may give any rank, also DG. Every new user is in the audit log, which DG and ADG can read.
- IG, DIG, SP, Additional SP and DSP see the cases of their unit and the units below it. The DG and administrators have no supervisor.
- An archived user cannot sign in and is in no list or menu. The name stays in old cases, reports and the audit log. Only the local
  `set-password` command can bring the account back.
- A case whose officer is not active shows "Officer no longer active - needs reassignment".
- Users change only their own photo and contact details. The photo is drawn again as a small picture, which removes hidden details such as the
  place where it was taken. The audit log says that contact details were changed, but not to what.
- Users can switch off reminders before a due date, and updates (date moved, closure approved, case reopened). Assignments, overdue alerts,
  supervisor alerts and closure requests always arrive.

### Demo setup

- Demo Range A has a DSP and no SP. The DSP assigns officers, and closure goes to the DG.
- Setup actions are recorded as "System (demo setup)", approved by the project owner, and never as one of the demo users.
- Closure is practised on DEMO-013, which has no evidence. The three evidence items of DEMO-014 have no recorded holder, so that case cannot be
  closed. The page says "Holder not recorded".
- Dates of the ten listed cases, in days from the demo day: DEMO-013 −10, DEMO-011 −5, ACB/2026/00103 −2, ACB/2026/00102 +1, DEMO-014 +2,
  ACB/2026/00108 +3, ACB/2026/00105 +10, ACB/2026/00107 +17, ACB/2026/00104 +30, ACB/2026/00106 +45. The other time limits of these cases end
  90 days after the demo day.

## Documents written in the app

These are demo assumptions. The formats are not the official formats of the ACB.

### Who

- Whoever can change a case can write a document for it. The DG can too.
- A draft is seen by its author, by the reviewer once it was sent, and by the new officer after a reassignment. An approved document is seen by
  everyone who can open the case.
- An Inspector's document goes to a DSP who can open the case, or to the DG if there is none. Everybody else's goes to the DG. The DG's goes to an
  ADG. Without an active ADG the DG can write and download a document, but it stays "DRAFT - NOT APPROVED".
- Nobody approves a document they wrote or changed.

### Which documents

| Document             | Offered when                                                                                  |
| -------------------- | --------------------------------------------------------------------------------------------- |
| Press note           | The case type has a Press Note stage and the case is registered. Never for a Discreet Enquiry |
| Witness notice       | From Case Registration to Investigation. Never for a Discreet Enquiry                         |
| Enquiry report       | During Investigation                                                                          |
| Letter to Government | From Government Action onwards                                                                |
| Chargesheet draft    | In Investigation or Chargesheet Filing, if the case type has a chargesheet                    |
| Other                | Any open case                                                                                 |

### Writing

- The app fills in names, dates, amounts, case numbers, legal sections and evidence lists. The AI writes only the paragraphs, from the case
  record and the documents the user chose. A sentence without a source is left out, and the screen says how many were.
- Every part of an AI sentence must match one line of a source: its date, its people, "no" and "not", and who did it. When in doubt the
  sentence is left out, so a part can stay "[To be completed]" although the papers say something about it.
- A date in a sentence must be right for every part of the sentence. What one section already says is not repeated in the next.
- Each blank "[To be completed: ...]" also has a box beside the text. The officer types there, or clicks a suggestion with its source. A suggestion
  is always copied from the case record or a chosen paper, never made up, but it can be the wrong line. For the date of an appearance, papers to
  bring, legal provision, opinion, recommendation and request there is no suggestion, because an officer must decide them.
- When Ollama refuses a request, the app tries up to four times within about ten seconds. On Windows this happens when other programs use up the
  network ports ("Only one usage of each socket address").
- The AI does not use Telugu papers for a paragraph, because their sentences cannot be compared line by line with English ones.
- If a document says something else than the case, the case wins and the final check lists the difference.
- An AI sentence that the user changes becomes the user's own text. The user confirms having compared the AI sentences before sending.
- Differences are a warning. These stop a document at sending and at approval, and nobody can override them: a part that still says
  "[To be completed]" (the page lists every one), private details in a press note, details of the case in a witness notice, and a name at the end
  of the text in place of a chosen signatory.
- Amounts are written with ₹ and Indian commas, such as ₹1,50,000, also in AI sentences. The original papers and documents that were approved
  earlier stay as they are.

### Witness notices

- The reason is always "Your statement is needed in this case." **Wording to be confirmed by ACB.** The AI writes nothing in a witness notice.
- The server refuses money, the trap or incident (words, date, place), evidence, the accused, the complainant and other witnesses, whoever typed
  it. The one witness named after "To:" may be named. The check knows these words in English and the main ones in Telugu, and the names in the
  case. It can miss other wording, so the reviewer must still read the notice.

### Who signs

Demo assumptions, to be confirmed by ACB.

| Document | May sign |
|---|---|
| Witness notice, enquiry report, chargesheet draft | The officer assigned to the case |
| Press note | A DSP who can open the case by rank, or the DG |
| Letter to Government | The DG |
| Other | The assigned officer, or a DSP who can open the case by rank |

- **It is not a digital signature.** The app prints a name and a rank, nothing more. It proves nothing outside the app.
- The signatory must be an active user who can open the case, and must be chosen before the document is sent.
- An author may sign their own document, and an approver may sign by approving. Anyone else gets a bell message and must confirm in the app first.
  Until then the document cannot be approved, and files say "Signatory: not confirmed yet".
- If the document is returned and sent again, that person confirms again, because the text may have changed.
- After a reassignment, or if the person may no longer sign, a signatory must be chosen again. The author or the reviewer can do it.
- The old rule stays: nobody approves a document they wrote.

### Press notes

- The accused may be named. Complainants, witnesses, their contact details, places where evidence is kept, phone numbers and anything about a
  Discreet Enquiry may not. For a Discreet Enquiry the warning does not say which one it found.
- The check knows only the names in the case record. A name that is only inside a case document can be missed, so the reviewer must read the note.

### After approval

- The database refuses any change to an approved document. The Word and PDF files are stored once, with their SHA-256 fingerprints.
- Numbers look like ACB/DOC/2026/00001 and are counted separately for each year.
- An approved enquiry report, chargesheet draft or other document can be the final report for closure.
- "Put DEMO-013 back" also puts the practice documents away. Nothing is deleted.

## AI agents

- **Changed on 2026-12-30.** Before, only the administrator created agents. Now the Inspector, the DSP and the DG can each create their own too.
- An own agent is private. Only its owner can see, run, edit, schedule or delete it, or see its results.
- It uses the same fixed checks and refusals as an agent for everyone. It only reads, and finds only cases its owner can open at that moment.
- Each person can have 10. The administrator can change this number, and sees only how many each person has.
- A workflow rule for everyone can run only an agent for everyone. An own rule can also run an own agent of the same person.
- If a user is disabled, their agents stop.
- Details: `docs/ai-agents.md`.

## AI workflow rules

- **Rules for everyone:** the administrator makes them, and the DG approves each one and each change. This did not change.
- **Changed on 2026-12-30: own rules.** The Inspector, the DSP and the DG can each make rules for themselves too.
- An own rule can only remind its owner, add a task for its owner, or run an agent for its owner. It can never tell or give work to anyone else.
- It needs no approval, because it affects only its owner. The owner checks the form and ticks the box, also after every change.
- It works only on cases its owner can open when it runs. A case that the owner gets later does not bring old events along.
- A task is added only while the case is assigned to the owner. A case is never assigned to the DG, so their form does not offer tasks.
- Only its owner sees the rule, its text and its history. The administrator sees only how many each person has. The audit log says that an own rule was made, changed or has run, without its text or the case.
- **A task is not private.** Everybody who can open the case sees it. The case history says "Own workflow rule", without the name of the rule.
- An own rule also reminds its owner of what they did themselves, because they asked for it.
- "The due date is near" counts from the due date of the present stage and from the date given to the officer. If the two dates differ, there is one reminder for each. If ACMS sends its own reminder for the same date on the same day, the rule does not repeat it.
- If the owner is disabled or gets another rank, their rules are switched off. The owner has to switch them on again.
- **DEMO ASSUMPTIONS, not confirmed by ACB:** each person can have 10 own rules, and the administrator can change this number. An own rule that fits more than 20 cases in one hour stops itself. Its owner is told and can switch it on again.
- Details: `docs/ai-rules.md`.

## Menu and look

- The design is `docs/design/acms-full-app-mockup.html`. All colours and fonts are in `static/theme.css` and all icons in `static/icons.js`. The
  fonts come from this app, so it also looks right without internet. The sign-in page needs them too, so `/theme.css` and `/fonts/*.woff2` open
  without signing in. They hold no data.
- The menu shows only what the user may open, and only what works. Hidden pages are listed in `docs/backlog.md`.
- The language switch of the design is left out until there are translations.

## AI search as a chat

- **DEMO ASSUMPTION, not confirmed by ACB:** a chat is deleted 90 days after its last question. The administrator can set 1 to 365 days under
  "Time limits". Each change is in the audit log. The audit log keeps the questions themselves, also after a chat is deleted.
- Only its owner can open a chat. The DG and the administrator cannot.
- An earlier AI answer is never used as evidence. Only earlier questions are used, by fixed rules without AI.
- One question about a case that the user can no longer open also hides the title of the chat, because the title can name the case.
- Details: `docs/ai-chat.md`.

## Sample documents (piece 1)

- 6 chargesheets and 6 enquiry reports for the DEMO cases and two old sample cases, 4 of them in Telugu. Each says "Fictional sample".
- The command `demo add-documents` adds them and `demo remove-documents` withdraws them. Nothing is loaded by itself. Running it twice adds nothing twice.
- They belong to a case, so the usual access rule decides who can find them.

## Reports (piece 2)

- Every number comes from `StatsService`, the same code as the dashboard, and the cases behind a number come from the same query.
- A saved report keeps only what to show, never numbers or cases. It is counted again, with the access of its owner, when it is opened. So a lost access also hides old reports.
- Pending and overdue are always as of today, also in a report about last month. The page and the files say so.
- A saved report belongs to one person. The DG and the administrator cannot see it. Up to 20 for each person.
- Schedules run at 08:00 Indian time: Monday, the 1st, or the first day of January, April, July or October. If the app was off, there is one report and not several. The bell tells the owner. No email.
- Names of complainants and witnesses are not a column. A Discreet Enquiry is counted only for people who can open it.
- The page is in English and Telugu. The Excel and PDF files are in English, like the other downloads. Excel lists up to 5,000 cases, the page and the PDF 500.
- The layout of official ACB reports is not known: format to be confirmed by ACB.

## Word templates (piece 3)

- Six default templates, one for each kind of document. **Format to be confirmed by ACB.** An administrator adds, changes and deletes them. Each change is a new version. Older versions stay, because documents were made from them.
- A template that an officer uploads is private. The DG and the administrator cannot see it.
- A file is taken only if it really is a .docx of up to 5 MB. Macros, embedded files and links to outside content are refused. The uploaded file is never changed.
- The app does not guess. It shows where case details could go, and only the places that a person ticks are used.
- The page changes text only. To change the layout, download the Word file, change it in Word and upload it. The final check then reads the new file again, with its header, footer and notes.
- Text in a template is data. It is never an instruction to the AI.
- The final check of press notes and witness notices also reads the fixed text of the template, and approval stays blocked until it is right.
- Without the AI the case details are still filled in, and the AI parts stay "[To be completed]".
- The witness notice check compares dates as dates. Before, "31 December" was taken for "1 December".
- The draft mark across the page is now pale and diagonal in all Word files. Before, it was black in the plain layout.

## Court results and municipalities (piece 4)

- A court result is convicted, acquitted or other. It can be recorded only when the case is at Judgement, by the people who may edit the case. The day of the judgement is the day the case entered that stage.
- A change of a recorded result needs a reason. The audit log keeps the old value.
- **Conviction rate:** convicted cases out of convicted and acquitted ones. Other results, and cases without a recorded result, are left out. **DEMO ASSUMPTION, not confirmed by ACB.**
- Officers are not compared by convictions. What a court decides is not a measure of an officer.
- A reopened case has no result until its next judgement.
- The municipality comes from a list of 17 municipal corporations and "Another town or village". **The list is to be confirmed by ACB.** It can be recorded while the case is open.
- The real cases have no court result and no municipality yet, so both reports start empty. Fictional values exist only in the test copy.

## Import of old cases (piece 5)

- For administrators only. The person who uploaded a file sees its rows, and only until it is imported or discarded. Then the rows are removed from the import.
- An administrator still cannot open the new cases. The officers of the range see them under the usual rules.
- A Discreet Enquiry is refused, because an administrator may not see one.
- Nothing is guessed. A name that is not on a list of ACMS is a mistake, and the row is left out. Column headings are only suggested, and a person can change them.
- A case gets a new case number of this year and keeps its old number, which can be searched.
- The file does not say when the present stage began. So an open case is in its stage since the day of the import, and has no due date.
- The officer comes in as a suggestion that a supervisor can change.
- Undo needs a reason. The cases are set aside, not deleted: nobody sees them and nothing counts them. A case that somebody worked on since the import stays.
- The format of the old ACMS data is not known: **to be confirmed by ACB**.

## API documentation and user manual (piece 6)

- Only an administrator sees the API page. The list comes from the running app. A test compares it with `docs/route-access.md`.
- There are four manuals: Inspector, DSP and other supervising officers, DG, and administrator. An administrator can read all four.
- The manuals are in English only. They use pictures with fictional data.
