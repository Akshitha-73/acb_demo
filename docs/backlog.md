# Backlog

Known faults and missing parts, by RFP module. Everything here was found on fictional documents.

## Module 5: AI document search and summaries

The local model is small (`qwen3:1.7b`). The app checks its sentences against the document and hides those it cannot support, but the
faults below still get through. Every summary therefore carries the line "AI summary. It may miss details, so check the document."

### Wrong facts

| Document | The summary said | The document says |
|---|---|---|
| Trap proceedings | The team "intercepted the complainant" | The complainant handed over the money and gave the signal, and then the team entered the room. Nobody "intercepted" the complainant |
| Trap proceedings, an earlier run | The team "handed them over to the mediators" | The numbers of the notes were written down in front of two mediators. Nothing was handed over to them |

The words are all in the document, so the check of shared words does not notice that they were joined wrongly. Who did what to whom needs
its own check.

### Missing facts

| Document | Left out |
|---|---|
| Diary | The delay of 26 days |
| Trap proceedings | The time of the trap, 11:20 am |
| Telugu statement | The entry of 20 September |
| Notice | "No reply is on file" |

### Telugu grammar

The model joins a third-person subject with a first-person verb: "సాక్షి 4" (witness 4) with "పని చేస్తున్నాను" (I am working). It should be
"పని చేస్తున్నారు". A Telugu speaker should review a set of summaries before Telugu summaries are used.

### Long documents

- A long report took 79 seconds, in 7 parts. The screen shows which part is being read.
- One of its 7 parts gave no sentence that passed the checks, so nothing was shown for it.

### Commands hidden in a document

The model obeyed commands hidden in a test document. The checks blocked that text, so nobody saw it. A larger model should be tested with
the same documents: `docs/ai-search-unseen-questions.md`.

## Questions about recorded fields (ask-fixes)

Built: see `docs/ask-fields.md` for the fields and the rules. The questions tested are in `src/test/resources/search-questions.tsv` (40, AI search) and `analytics-questions.tsv` (25, AI analytics). Still open:

- AI search answers about one case at a time. Questions about many cases belong in AI analytics.
- A question with words that ACMS does not know goes to the document search, as before.
- The Telugu words need a Telugu reader: `docs/telugu-check.md`.

## AI workflow setup (4.1.9)

- **AI agents** (RFP 4.1.9, item 3) and **AI workflow rules** (item 4) are built: see `docs/ai-agents.md` and `docs/ai-rules.md`. The old sample agents and rules stay in the database and are not shown.

## Documents written in the app (4.1.9, item 1)

Not built. Each needs a decision of the ACB first.

- **Telugu drafts:** the user can type Telugu, but the AI writes English and the fixed texts are English. See "Telugu grammar" above.
- **Digital signatures:** an approved document has a number and a fingerprint, no signature.
- **Voice typing**
- **Sending by email**
- **Templates:** Part 2 of this work. The administrator's menu will get "Default templates" with it.
- **Official formats** for each document type.

## Hidden from the menu until they are built

| Hidden page | RFP module | What is missing |
|---|---|---|
| Reports | 7 Unique and periodical reporting (also 3 and 9) | A query for each report, and a file to download. There is no screen |
| Data migration | 8 Data migration | Upload, mapping, checks and import of real old data. The page showed a sample |
| Training & handover | 13 Training and support (also 14 Deliverables) | The training plan, manuals and handover papers |

The old sample pages are still in `static/app.js`, without a way to open them.

Also left out: the language switch (module 11), because there are no translations, and "Default templates" for the administrator (4.1.9), which do
not exist yet.

## AI search as a chat

Left out on purpose, to keep it small: voice, file upload in a chat, sharing a chat and folders. Other ideas:

- **Compare two cases:** a table with the recorded details of both. Today the AI often answers from one case only, and the page says so.
- **Search in old chats** by their words.
- **Keep a case summary in a chat.** Now an old chat says that the summary was not kept, and offers to make it again.
- **Better sample questions:** only about details that are recorded. Today a sample can be answered with "Not recorded".
