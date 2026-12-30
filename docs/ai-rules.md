# AI workflow rules

A rule says: **when** something happens, **if** the case fits, **then** do up to three things. It can tell the officer or the supervisor, add a task for the officer, or run an AI agent for everyone, never an officer's own one. It has no way to assign an officer, change a stage, approve or close.

1. **Describe.** An administrator types the rule in English or Telugu. Fixed rules read the usual words, and the AI reads the text too. The page shows the text beside When, If and Then, and marks what was guessed, missing, not possible or not used.
2. **Check and save.** The administrator corrects the form and ticks that it was checked. The rule is off and waits for the DG.
3. **Decide.** The DG sees the rule and the cases it would have fitted in the last 30 days, then approves it or sends it back with a reason. Every change of a rule needs a new approval.
4. **Work.** ACMS looks for new events every minute.

| Question | Answer |
|---|---|
| What can start a rule? | A case is registered, its stage changes, it is overdue by so many days, evidence is added, a document is approved, or closure is requested |
| Can old cases cause many messages at once? | No. A rule works only for what happens after it was switched on. A case that was already late is skipped |
| Can a rule run twice for one event? | No. The database allows one run for each rule and event, also after a restart |
| Can rules start each other? | No. Messages, tasks and agent runs are not events that start a rule. A task that is late does not count as an overdue case |
| What if ACMS has already sent the same news? | The rule skips it, and the history says so. "Overdue by 3 days" is a new reminder, so it is sent |
| What if the officer is not confirmed yet? | A task waits until they are. If the rule is switched off or changed before that, the task is not made |
| Who sees what in the history? | The administrator sees the time and whether it worked. The DG also sees the cases, the people and the reasons |
| Discreet Enquiry? | The bell says only that there is an update, and only to people who can open the case |
| Who can switch a rule off? | The administrator or the DG, at any time |
| Ollama is off? | The fixed rules fill in what they can and the page says so, or the form is filled in by hand. Approved rules go on working |

**Demo assumptions, to be confirmed by ACB:** a rule that fits more than 20 cases in one hour stops itself before it does anything, and only the DG can switch it on again. An agent runs at most once an hour for the same person because of rules. A task has 3 days if the description gives no number.

For overdue cases, the list of the last 30 days comes from the due dates as they are now, because earlier due dates are not all kept.

The code is in `agents/Rule*.java` and `static/rules.js`, the tables are in `db/rules.sql`. The timer can be switched off with `acms.rules.scheduled=false`.
