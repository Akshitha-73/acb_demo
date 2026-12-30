# AI agents

An agent looks for cases and lists them. It only reads: it has no way to change a case.

1. **Describe.** An administrator types a job in English or Telugu. Fixed rules read the usual words, and the AI reads the text too. The page shows the text beside the form, and marks what was guessed, missing, not possible or not used.
2. **Check and save.** The administrator corrects the form and ticks that it was checked. The server accepts only codes from its own lists.
3. **Run.** Officers run an agent by hand, or switch on its schedule for themselves. Each run uses the access of that person.
4. **Result.** The database finds and counts the cases. The AI puts the numbers into a sentence. If a number or a word does not match the facts, a fixed sentence is shown.

| Question | Answer |
|---|---|
| Who sees a result? | Only the person who ran it. Access to every case is checked again whenever the result is opened. A case that is no longer allowed is gone from the list, the count and the note |
| What does the administrator see? | The setup, who ran it and whether it worked. No cases and no counts, also not in the audit log |
| The laptop was off? | A missed run is made up once, soon after the app starts |
| Ollama is off? | The fixed rules fill in what they can and the page says so, or the form is filled in by hand. Runs work, with the fixed sentence |

**Demo assumptions, to be confirmed by ACB:** ACMS has no official list of the documents each stage needs, so the administrator chooses the document and the stage. The three ready-made agents and their times are examples, and they start switched off.
