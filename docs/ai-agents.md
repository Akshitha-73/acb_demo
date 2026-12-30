# AI agents

An agent looks for cases and lists them. It only reads: it has no way to change a case.

There are two kinds:

| | Agents for everyone | An officer's own agent |
|---|---|---|
| Who makes it | The administrator | The Inspector, DSP or DG, for themselves |
| Who can see, run, edit, schedule or delete it | Officers run it, and each one switches its schedule on for themselves. The administrator edits it | Only its owner. For everybody else it looks like a missing one, on every address |
| Who sees the results | Only the person who ran it | Only its owner |
| How many | No limit | 10 for each person. The administrator can change this |
| Can a workflow rule run it? | Yes | Only an own rule of the same person |

1. **Describe.** The administrator or the officer types a job in English or Telugu. Fixed rules read the usual words, and the AI reads the text too. The page shows the text beside the form, and marks what was guessed, missing, not possible or not used.
2. **Check and save.** They correct the form and tick that it was checked. The server accepts only codes from its own lists.
3. **Run.** Officers run an agent by hand or by its schedule. Each run uses the access of that person.
4. **Result.** The database finds and counts the cases. The AI puts the numbers into a sentence. If a number or a word does not match the facts, a fixed sentence is shown.

| Question | Answer |
|---|---|
| Who sees a result? | Only the person who ran it. Access to every case is checked again whenever the result is opened. A case that is no longer allowed is gone from the list, the count and the note |
| What does the administrator see? | The setup, who ran it and whether it worked. No cases and no counts, also not in the audit log |
| What does the administrator see of own agents? | How many each person has. Never the text, the name or the results. The audit log records that an own agent was made, changed or deleted, without its text |
| A user is disabled? | Their agents stop. If the user is enabled again, the schedule goes on from the next time, and nothing is made up |
| An own agent is deleted? | It never runs again. The owner keeps the old results |
| The laptop was off? | A missed run is made up once, soon after the app starts |
| Ollama is off? | The fixed rules fill in what they can and the page says so, or the form is filled in by hand. Runs work, with the fixed sentence |

**Demo assumptions, to be confirmed by ACB:** ACMS has no official list of the documents each stage needs, so the person who makes the agent chooses the document and the stage. Only the Inspector, the DSP and the DG make own agents; the other ranks use the agents for everyone. The three ready-made agents and their times are examples, and they start switched off.
