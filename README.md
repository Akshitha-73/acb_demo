# ACMS proof of concept

Browser screens and Spring Boot REST APIs for a synthetic Anti-Corruption Bureau case-management demonstration. The
implementation follows the 14 modules in the RFP and uses the user's request for Spring Boot in place of the FastAPI
backend suggested by the roadmap.

## Run locally

Requires Docker Desktop.

1. Copy `.env.example` to `.env` and set its three passwords.
2. Run `docker compose up -d --build`.
3. Set a password for each demo user: see [Sign in](#sign-in). Until then nobody can sign in.
4. Open `http://localhost:8080`.

A new, empty database loads the schema and demo data from `db/init`. AI features need Ollama running on the host with
`qwen3:1.7b` and `qwen3-embedding:0.6b`.

To move the app and its data to another computer, see `docs/run-on-another-laptop.md`.

Stop with `docker compose down`. Do not add `-v`: it deletes the database and the evidence files.

### Run the tests

```powershell
docker compose -f docker-compose.test.yml run --build --rm test
docker compose -f docker-compose.test.yml down
```

This runs everything, also `DemoSetupTest`. That test archives every other user, so it needs a database of its own. The full run does this by
itself: first all other tests, then `DemoSetupTest` on a second temporary database. Never run it together with other tests on one database.
To run only `DemoSetupTest`, keep the single quotes:

```powershell
docker compose -f docker-compose.test.yml run --build --rm test sh -c 'cp -r /src /work && cd /work && TEST_DB_URL=$TEST_DEMO_DB_URL mvn -B -ntp test -Dtest=DemoSetupTest'
docker compose -f docker-compose.test.yml down
```

The tests use their own temporary database, never the real one. To check that every case opens in the running app:

```powershell
powershell -ExecutionPolicy Bypass -File scripts/check-cases.ps1
```

### Database users

| User | Used for | Password in `.env` |
|---|---|---|
| `acms_app` | The running app. Owns nothing. Can only add and read audit entries | `DB_APP_PASSWORD` |
| `acms_owner` | Owns the tables. Used only by the `migrate` step, which runs before the app starts | `DB_OWNER_PASSWORD` |
| `postgres` | Setup and rescue | `DB_PASSWORD` |

A new database creates them by itself. For a database made before they existed, back it up, set the two new passwords in `.env`, then:

```powershell
docker compose up -d --build db
docker compose exec db psql -U postgres -d acms_db -f /docker-entrypoint-initdb.d/05-roles.sql
docker compose up -d --build
```

The volume and the data stay. The same commands apply new passwords for `acms_app` and `acms_owner` after you change them in `.env`.

To change the `postgres` password, run `docker exec -it acms-db psql -U postgres -c "\password postgres"`, then put the same password in `.env`.

Schema changes go in `src/main/resources/db`, in the order listed in `SchemaUpdate.java`. A new table that the app writes to must also be
added to `permissions.sql`.

### Back up and restore

The database and the evidence files belong together. Copy the database first: files are never deleted, so the later copy of the files
always has everything the database mentions.

```powershell
docker compose exec db pg_dump -U postgres -Fc acms_db -f /tmp/acms.dump
docker compose cp db:/tmp/acms.dump db/backup/acms.dump
docker compose cp app:/data/evidence db/backup/evidence
```

Try a restore on a separate, empty PostgreSQL 17 with pgvector, never on the real one: run `db/init/05-roles.sql` first, then
`pg_restore --exit-on-error`, then copy the files to `/data/evidence`. **Verify** on an evidence item shows whether its file is unchanged.
`db/backup/` is not in Git. A backup holds case content, so store it as safely as the system itself.

## AI document search: known limitations

- **English questions and Telugu documents:** the right Telugu document can rank low or be missed. Telugu questions on
  Telugu documents work better.
- **The source check follows word and figure rules; it does not understand meaning.** Each sentence is checked before it is
  shown: dates, amounts, names, numbered people and case numbers must be in the cited passage. A sentence can still pass
  with the right words and the wrong meaning. Officers must read the cited passage.
- **A correct answer can be refused** when its wording is far from the document's. The matching passages are still shown.
- **An answer can be true but miss the question.** "Who is Witness 5?" gave "Witness 5 is listed in the witness list" instead
  of "owner of a shop near the permit office". See `docs/ai-search-unseen-questions.md`: 7 of 8 unseen questions were right.

- **"What is this document about?" and "Summarise this"** work after choosing one document with **Ask**. They read the whole document,
  part by part, up to 30 parts of about 2,500 characters. The answer says so if parts were left out or gave no reliable sentence. A summary is
  always in the document's own language, because a translation cannot be checked against it.

## Hidden until they work

These did nothing, or showed the same sample figures, so they are not on the screens. Bring each one back when it works.

| Hidden | Where it was | What it needs first |
|---|---|---|
| "Add document" | AI search | Upload of documents that are not evidence. Evidence files are added on the case page |
| Classification filter | AI search | A filter in `GET /api/documents` |
| Chart period | Overview | A period in `GET /api/dashboard` |
| Rule cards | My work | Replaced by **AI workflow rules**: see `docs/ai-rules.md` |
| "Open training plan" | Training & handover | The training plan |
| 100 reports, "Run report" | Reports | The page counts real cases now. The 100 old rows in `reporting.report_definitions` are not used |

## Sign in

Users sign in with a username and password. The demo has four fictional people:

| Demo user | Name | Rank |
|---|---|---|
| `vikram.varma` | Vikram Chandra Varma | Director General, whole state |
| `lakshmi.devi` | Lakshmi Prasanna Devi | DSP, Demo Range A |
| `arjun.naidu` | Arjun Kiran Naidu | Inspector, Demo Range A, supervisor Lakshmi |
| `meera.joshi` | Meera Joshi | System Administrator, sees no case content |

"Prepare the demo" below sets one password for all four. To set the password of one user, run this. You type it twice, and it is not
shown on the screen:

```powershell
docker exec -it acms-app java -jar app.jar set-password meera.joshi
```

The same command rescues an administrator who is locked out, disabled or has forgotten the password. Nobody else can sign in until an
administrator issues a temporary password under Users. It works for 24 hours and must be changed at the first sign-in.

- **Passwords:** at least 12 characters, stored only as bcrypt hashes. Never put one in code, Git or this file. `PASSWORD_MIN_LENGTH=6` in
  `.env` allows shorter ones for the demo.
- **Required before real use:** 12 characters or more. Remove `PASSWORD_MIN_LENGTH` and `DEMO_MODE` from `.env`, and give every user a new
  password of their own. The four demo users share one, so whoever knows it can sign in as any of them.
- **Wrong attempts:** 5 lock the name for 15 minutes, whether or not the user exists. Somebody who knows a username can therefore lock
  that person out for a short time.
- **Inactivity:** signed out after 30 minutes, with a warning 2 minutes before. Anything not saved is lost.
- **Changes apply at once:** the account and its rank are read from the database on every request.
- **HTTPS:** cookies are marked Secure when the request is HTTPS. The app has no HTTPS of its own and opens only on this computer. Behind
  an HTTPS proxy, set `SERVER_FORWARD_HEADERS_STRATEGY=native`.
- **Passwordless picker:** for development and automated tests only, and off by default. `DEMO_LOGIN=true` in `.env` switches it on, and
  every page then shows a red banner.
- **Not built yet:** one-time codes (OTP), single sign-on (SSO) and Aadhaar. Another way to sign in is another class like
  `PasswordLogin.java`. The access rules do not depend on how a user signed in.

- **Adding a user:** an administrator does it under Users. The app shows a temporary password once.
- **Your own menu,** at the top right: profile, photo, contact details, text size, light or dark theme, notifications and password.

### Prepare the demo

These commands work only with `DEMO_MODE=true` in `.env`. Each one changes everything it should, or nothing. Make a backup first.

```powershell
docker exec acms-app java -jar app.jar demo create-users
docker exec -it acms-app java -jar app.jar demo set-passwords
# Now sign in once as meera.joshi. The next command refuses until she has.
docker exec acms-app java -jar app.jar demo archive-others
docker exec acms-app java -jar app.jar demo move-cases
```

Before each demo, set the dates for the demo day. Overdue and due soon are worked out every day, so the picture is right on that day only:

```powershell
docker exec acms-app java -jar app.jar demo reset-dates 2027-01-15
```

After practising closure on DEMO-013, put it back to its starting state. No other case can be put back:

```powershell
docker exec acms-app java -jar app.jar demo restart DEMO-013 2027-01-15
```

The 100 oldest sample cases (ACB/2026/00001 to 00100) can be made to look like the work of a real office. No other case is changed:

```powershell
docker exec acms-app java -jar app.jar demo clean-up
docker exec acms-app java -jar app.jar demo undo-clean-up   # puts them back
```

The 12 sample chargesheets and enquiry reports, 4 of them in Telugu, are added to DEMO cases and two old sample cases:

```powershell
docker exec acms-app java -jar app.jar demo add-documents
docker exec acms-app java -jar app.jar demo remove-documents   # withdraws them
```

The clean-up: 55 are closed with outcomes that fit their type and stage, and 35 go to five fictional officers who have no password. Six of those are overdue. Missing districts are added.
Undo leaves the districts, and a case that somebody has worked on since. To get back exactly the old database, restore the backup.

- **Audit:** the commands pass the same checks as the screens, but every entry names "System (demo setup)" and says "Approved by: project
  owner". Nothing is recorded under the name of a demo user.
- **Nothing is deleted.** Archived users keep their names in old cases, reports and the audit log. What a closure practice added is set
  aside: the case page leaves it out, and the case history and the audit log keep every entry.
- **Not put back:** a new case that was registered from DEMO-013 after closing it with "Register a case".

## Who can do what

`docs/route-access.md` lists every route against every rank. The tests are generated from it. These are **demo assumptions**, not
confirmed by ACB.

- **Blocked by default:** `SecurityConfig.java` lists the few addresses that open without signing in. Every other route needs
  `@Needs` with a permission. A route without it is refused for everybody, and a test fails.
- **Which cases:** `CaseAccess.java` is the only case rule. Lists, counts, charts, reports, search, drafting and analytics all use it.
- **Administrators** manage users and settings and see no case content. They see only user, agent and settings entries in the audit log.
- **Audit log:** DG and ADG see entries for cases they can open. Each opened case, complaint and document is recorded. If that fails, it
  does not open. Lists are not recorded. Entries that came with the demo data are marked "Demo data".
- **Audit protection:** the app's database user can only add and read entries, and the database sets the time. Someone with the
  `acms_owner` or `postgres` password could still remove the protection. The app has neither.
- **Supervisors:** an administrator sets one per officer under Users. That person can then open the officer's Discreet
  Enquiries, so every change is audited for DG and ADG to see.
- **AI workflow rules:** an administrator sets them up, and nothing runs until the DG approves. The Inspector, DSP and DG can also
  make private rules that act only for themselves: `docs/ai-rules.md`.
- **AI agents:** administrators create the ones for everyone. An Inspector, DSP or DG can also create private ones: `docs/ai-agents.md`.
  The AI that reads a description is given no case data.

## Case registration

These access rules are **demo assumptions**, not confirmed by ACB. They are set in `CaseAccess.java`:

- **Who can register:** Inspector, DSP, Additional SP and SP, for their own home unit only.
- **Who can edit:** the assigned officer, and DSP to SP for cases they can open. Drafts are private to their creator.
- **Complaints:** a complaint linked to a case opens only for those who can open one of its cases. Other linked cases are not mentioned.
  Whoever can edit one of its cases can correct it, with a reason. An unlinked complaint can be corrected by the person who entered it or
  a registering officer of the receiving unit. This rule is in `ComplaintService.java`.
- **Discreet Enquiries:** only DG, ADG, the assigned officer and that officer's recorded supervisors can see them, in any list,
  count, report, audit entry or AI search. Supervisors are kept in `iam.user_supervisors`.

How it works:

- **Case IDs:** `ACB/YYYY/NNNNN`, given at submission and restarting each January. Discreet Enquiries use the same series, so a gap
  in someone's list can hint that one exists.
- **Every route** except health and sign-in needs a signed-in user.
- **Stage and status** of a registered case change only in `WorkflowService.java`. `PATCH /api/cases/{caseId}` refuses them.
- **Messages:** use `Problem` for a new server message and add its code to `labels.js`. A test fails if a code has no wording.
- **To be confirmed by ACB:** the legal sections, the district list and which fields are required.
- **Code:** field definitions are in `CaseForm.java`, all wording is in `labels.js`, and tables are in `db/case-registration.sql`.

## Investigation workflow

The rules are **demo assumptions**, written down in `docs/decisions.md`.

- **Stages:** one at a time, in `WorkflowService.java`. The stages a case type skips are in `workflow.stages_not_used`.
- **Investigating officer:** suggested at registration, confirmed or changed by a senior officer, in `AssignmentService.java`. The officer
  needs a recorded supervisor. An administrator records it under Users.
- **Evidence:** in `EvidenceService.java`. Files are in the Docker volume `evidence_files`, outside the web folder. The app's database user
  cannot delete an item or change a stored fingerprint. Transfers to offices without an account are in `OutsideTransferService.java`.
- **Tasks and progress notes:** in `TaskService.java`.
- **Due dates:** `DeadlineService.java` reminds the officer, and tells the supervisor once when a date is missed. `OverdueCheck.java` runs
  it every hour. To show it without waiting, set `OVERDUE_CHECK_BUTTON=true` in `.env`: DSP and above then see "Run overdue check now" on the
  workflow page. It is off by default.
- **The bell:** `NotificationService.java`. It keeps no case details, and makes the wording when somebody reads it.
- **Closure and reopening:** in `ClosureService.java`. A closed case is read-only: `CaseAccess.requireOpen`.
- **Time limits:** an administrator changes them under Time limits. They are in `workflow.time_limits` for the steps and `workflow.definition_steps` for the stages.

**Required before real use: virus scanning.** Uploaded files are not checked for viruses. The app checks what kind of file it is, never
opens it in the browser except plain images, and refuses Word files with macros. A PDF or Word file can still carry an attack on
the computer of whoever downloads it.

Not built yet:

- **Encryption of the evidence files** on disk, and a copy of the fingerprints outside the database.
- **Text in scanned pages and images** (OCR). The app says when a file has no readable text.
- **Proof from outside offices.** The officer records the receipt of a laboratory or court. Nobody there confirms it in the app.
- **Changing the workflow with AI.** The stages and time limits are in tables, so this can be added.

Known faults of the AI summaries are in `docs/backlog.md`.

## The menu

| Menu | What is there | Where it was |
|---|---|---|
| Overview | Figures of the cases you can open | Overview |
| Cases | Case register, new case, case page | Case registration |
| My work | Stages, work waiting for a supervisor, cases in progress | Investigation workflow |
| Audit log | Who did what (DG, ADG, administrator) | Access & audit |
| AI search | A chat with questions about documents and about the recorded details of a case, earlier chats, document list. See `docs/ai-chat.md`. "Ask AI" at the top opens the same page | AI search |
| AI document creation | Documents written with AI | Creation AI |
| AI analytics | Charts, questions about figures | Analytics |
| Users, Time limits, Legal sections, Search index | Administration | Access & audit |
| Your name, at the bottom | Profile, settings, password, sign out | Top right |

**User manual** is for everybody, and **API documentation** for administrators. Training & handover is hidden until it is built: `docs/backlog.md`.

## Manual and API documentation

- The manual is one English text for all four users: `static/manual/manual.html`. `data-for` says who a part is for. After a change, make the PDF files again: open the page as each user and print it.
- The API page reads routes, values and ranks from the running app. Only the descriptions are written by hand, in `api-routes.txt`. A test fails if a route is missing.

## Old cases from a file

An administrator opens **Data migration** and uploads an Excel or CSV file with up to 1,000 cases. Each column is matched with a detail of ACMS.
The page lists every mistake with its row. Rows with mistakes are left out, and nothing is guessed. The import is written at once or not at all,
and it can be undone with a reason. Cases that an officer has worked on since then stay. "Download a sample file" gives a fictional file to try it with.

## Documents written in the app

"Create document" on the case page starts a press note, witness notice, enquiry report, letter to Government, chargesheet draft or other document.
The **AI document creation** menu does the same after you choose a case, and lists the documents you may open and those waiting for your review.

- **Case details** come from the database. The AI writes only the paragraphs, one section at a time, and each AI sentence shows its source.
- **Word templates:** six default layouts (format to be confirmed by ACB), and private ones that an officer uploads. Fields such as
  `{{case_number}}` are filled in. The page lists all fields. The administrator manages the default ones under **Word templates**.
- **Missing details** appear as `[To be completed: ...]`. Without Ollama everything works except the AI paragraphs.
- **Signatory:** chosen from the officers who may sign. Name and rank only, not a digital signature.
- **Review:** Every blank must be filled first. Draft, Sent for review, Returned, Approved. After approval the document is locked and gets a number and SHA-256 fingerprints.
- **Real AI results:** the texts, mistakes and times are in `docs/ai-drafting-real-ai.md`.
- **PDF files** are made by LibreOffice inside the app image, which makes the image about 600 MB larger. `PDF_PROGRAM` names another program.

The rules are in `docs/decisions.md`.

## Still missing in general

Most important first:

- **Telugu:** no translations yet. Older screens have wording outside `labels.js`, 20 older server messages have no code, the lists have
  only English labels, and the language selector is hidden until there are translations.
- **HTTPS and field devices:** the app opens only on this computer.
- **ACB decisions:** access rules, legal sections, confidentiality levels and the district list, whose 13 names come from sample data.
- **Complaints after registration:** a complaint cannot be added to a case, or linked to another one, once the case is registered.
- **Duplicate warning:** it says that a possible match exists in another unit, without naming the case. ACB should confirm this. A hidden
  Discreet Enquiry is never hinted at.
- **OpenAPI** documentation, and sign-in for other systems.
- **Automated tests** for the phone layout and for languages.
- **Audit storage** outside the database, so that a database administrator cannot alter it unnoticed.

## Screens and API coverage

| RFP module                             | Screen                                                          | Main API routes                                    |
|----------------------------------------|-----------------------------------------------------------------|----------------------------------------------------|
| 1 Case registration                    | Case register, four-step form for six case types, drafts, record detail, complaint page | `/api/registration/*`, `GET /api/cases`, `GET/PATCH /api/cases/{caseId}`, `PUT /api/cases/{caseId}/registration`, `GET/PUT /api/complaints/{id}` |
| 2 Investigation workflow               | Stages, officer, tasks, notes, evidence, escalation and closure on the case page; bell; escalations and case counts by stage | `GET /api/workflow`, `/api/cases/{caseId}/*`, `/api/tasks/{id}`, `/api/evidence/{id}/*`, `/api/escalations/{id}/answer`, `/api/notifications` |
| 3 Real-time MIS                        | Overview and the Reports page                                    | `GET /api/dashboard`, `/api/reports`                |
| 4 Decision dashboards                  | Case trends, categories, unit distribution                      | `GET /api/dashboard`                               |
| 5 AI document search                   | Document repository and search answer with source references    | `GET /api/documents`, `POST /api/ai/search`        |
| 6 AI data analytics                    | Question and database-derived demo metrics                      | `POST /api/ai/analytics`                           |
| 7 Unique and periodical reporting      | Reports: six kinds, saved ones, schedules, Excel and PDF        | `/api/reports`                                     |
| 8 Data migration                       | Data migration: upload, match columns, check, import, undo      | `/api/migration`                                   |
| 9 Crime, SB, Reporting, RPC sections   | Case categories, discreet enquiry, reports and RPC template     | `GET /api/cases`, `GET /api/reports`               |
| 10 Procedural digitization             | Full complaint-to-judgement stage path                          | `GET /api/workflow`, `POST /api/cases/{caseId}/stage`  |
| 11 Cross-cutting capabilities          | Sign-in, responsive screens, access view   | `POST /api/auth/login`, `/api/admin/users`     |
| 12 Deployment, security and compliance | Security-control status and audit view                          | `GET /api/audit`, `GET /api/health`                |
| 13 Training and support                | None yet: hidden from the menu                                  | `GET /api/training`                                |
| 14 Deliverables                        | Source project                                                  | `GET /api/training`                                |

## Demo boundaries

This is a reviewable functional POC, not a production ACMS. It demonstrates navigation, synthetic data, case
registration and updates, lifecycle transitions, basic dashboard aggregation, report previews, agent configuration,
import of old cases from a file, evidence files and activity logging. Virus scanning, PDF/XLSX exports,
cryptographic audit immutability, encryption, OTP, SSO, Aadhaar, Telugu translations, geospatial
maps, OCR, scheduled jobs and live government integrations need production services and deployment work. AI routes are
deterministic demo responses; connect the approved self-hosted LLM, embeddings/vector index and document permissions
before describing them as semantic or generative AI.

Use synthetic data only. The RFP's hardware, CERT-In security audit, GIGW compliance, support and go-live requirements
are deployment and acceptance work; this POC does not claim those certifications or services.
