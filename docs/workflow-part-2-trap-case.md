# Audit trail of one Trap case

`ACB/2026/00112`, a fictional case, taken from assignment to closure through the real screens on 29 December 2026. This was done on a
throwaway copy of the demo database, so the case is not in the running app. The Inspector is Demo Investigating Officer 1 and the SP is
Demo Range Officer A.

The log holds 66 entries for this case. 35 of them say that one of the two officers opened the case page, and are left out below. File
checksums and record numbers are left out too, but the log has them. Entries cannot be changed or deleted, not even by the app.

One date was set by hand: a task was made two days overdue in the database, because the test could not wait. That is why its due date
goes from 4 January to 27 December without an entry.

| Time | Who | Action | Before | After | Reason or note |
|---|---|---|---|---|---|
| 15:15:10 | Investigating Officer 1 | Case registered |  | ACB/2026/00112: FICTIONAL: a clerk asked for 5,000 rupees to renew a licence | Case registered |
| 15:15:14 | Range Officer A | Officer confirmed |  | due on: 2027-01-28; instructions: Fictional: record both statements and send the phone to the laboratory | Investigating officer |
| 15:15:17 | Investigating Officer 1 | Stage changed | stage: Case Registration | date: 2026-12-29; stage: Press Note / Release | Fictional: this stage is finished |
| 15:15:18 | Investigating Officer 1 | Stage changed | stage: Press Note / Release | date: 2026-12-29; stage: Government Action | Fictional: this stage is finished |
| 15:15:19 | Investigating Officer 1 | Stage changed | stage: Government Action | date: 2026-12-29; stage: Investigation | Fictional: this stage is finished |
| 15:15:21 | Investigating Officer 1 | Task created |  | due on: 2027-01-05; owner: Demo Investigating Officer 1; title: Record the statement of the complainant; status: open; priority: normal | Task created |
| 15:15:22 | Investigating Officer 1 | Task created |  | due on: 2027-01-04; owner: Demo Investigating Officer 1; title: Collect the licence file from the office; status: open; priority: normal | Task created |
| 15:15:23 | Investigating Officer 1 | Note added |  | on: 2026-12-29; text: Fictional: visited the office at 10 am | Progress note added |
| 15:15:24 | Investigating Officer 1 | Note corrected | text: Fictional: visited the office at 10 am | text: Fictional: visited the office at 11 am, with two witnesses | Progress note corrected by a new note |
| 15:15:26 | Investigating Officer 1 | Task changed | status: open | status: completed | Task status changed |
| 15:15:27 | Investigating Officer 1 | Evidence added |  | file: photo.png; evidence: ACB-EV-00104; location: Safe 1; collected on: 2026-12-22; description: Fictional phone of the accused | Evidence added |
| 15:15:28 | Investigating Officer 1 | Evidence added |  | file: register.pdf; evidence: ACB-EV-00105; location: Safe 1; collected on: 2026-12-22; description: Fictional licence register | Evidence added |
| 15:15:30 | Investigating Officer 1 | Evidence sent outside |  | kind: laboratory; person: Fictional Clerk, Intake desk; sent on: 2026-12-28; receipt: signed-receipt.png; evidence: ACB-EV-00104; reference: LAB/2026/77; organisation: Sample State Forensic Laboratory | Read the messages of 20 December |
| 15:15:31 | Investigating Officer 1 | Evidence came back |  | report: laboratory-report.pdf; evidence: ACB-EV-00104; location: Safe 2; returned on: 2026-12-29; organisation: Sample State Forensic Laboratory | Fictional: seal intact |
| 15:15:32 | Investigating Officer 1 | Evidence opened |  |  | Opened ACB-EV-00104 |
| 15:15:33 | Investigating Officer 1 | File downloaded |  | file: ACB-EV-00104 · Fictional phone of the accused | Evidence file |
| 15:15:33 | Investigating Officer 1 | File downloaded |  | file: ACB-EV-00104 · Receipt from Sample State Forensic Laboratory | Case file |
| 15:15:33 | Investigating Officer 1 | File downloaded |  | file: ACB-EV-00104 · Report from Sample State Forensic Laboratory | Case file |
| 15:15:33 | Investigating Officer 1 | Evidence sent to an officer |  | to: Demo Range Officer A; evidence: ACB-EV-00105 | Fictional check |
| 15:15:34 | Investigating Officer 1 | Sent to the supervisor |  | to: Demo Range Officer A | Fictional: the office refuses to give the licence file |
| 15:15:37 | System | Sent to the supervisor |  | to: Demo Range Officer A; due on: 2026-12-27; deadline: task | Overdue: sent once to the supervisor |
| 15:15:41 | Range Officer A | Task changed | due on: 2026-12-27 | due on: 2027-01-06 | Fictional: the office was closed |
| 15:15:43 | Range Officer A | Instructions sent |  | instructions: Fictional: go with a second officer and give a written request | Answer to an escalation |
| 15:15:44 | Range Officer A | Evidence received | holder: Demo Investigating Officer 1; location: Safe 1 | holder: Demo Range Officer A; evidence: ACB-EV-00105; location: Range office locker | Arrival confirmed by the receiver |
| 15:15:47 | Investigating Officer 1 | Task changed | status: open | status: completed | Task status changed |
| 15:15:48 | Investigating Officer 1 | Evidence step finished |  | step: evidence; state: done | Fictional: both items are here |
| 15:15:49 | Investigating Officer 1 | Closure requested |  | outcome: chargesheet; summary: Fictional: the demand and the receipt of the money are supported by two statements and the marked notes.; evidence: accounted for; open tasks: 0 | Closure requested |
| 15:15:53 | Range Officer A | Closure returned | closure: pending | closure: returned; outcome: chargesheet | Fictional: add the date of the second statement |
| 15:15:57 | Investigating Officer 1 | Closure requested |  | outcome: chargesheet; summary: Fictional: the demand and the receipt of the money are supported by two statements and the marked notes.; evidence: accounted for; open tasks: 0 | Closure requested |
| 15:16:01 | Range Officer A | Closure approved | closure: pending | closure: approved; outcome: chargesheet | Fictional: agreed |
| 15:16:01 | Range Officer A | Stage changed | stage: Investigation | date: 2026-12-29; stage: Chargesheet Filing | Fictional: agreed |
