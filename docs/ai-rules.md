# AI workflow rules

A rule says: **when** something happens, **if** the case fits, **then** do up to three things. It can tell the officer or the supervisor, add a task for the officer, or run an AI agent for everyone, never an officer's own one. It has no way to assign an officer, change a stage, approve or close.

This page first describes rules for everyone. Own rules are at the end.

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

## Own rules

The Inspector, the DSP and the DG can make rules for themselves under "My rules". No approval is needed, because an own rule acts only for its owner.

| | Rules for everyone | Own rules |
|---|---|---|
| Who makes them | The administrator, and the DG approves | The Inspector, DSP or DG, for themselves |
| What they can do | Tell the officer or supervisor, add a task for the officer, run an agent for everyone | Remind the owner, add a task for the owner, run an own agent or one for everyone |
| When | The six events above | The same six, and "the due date is near": 1 to 365 days before |
| Which cases | All that fit | Only those the owner can open when the rule runs |
| Who sees them | The administrator and the DG | Only the owner. For everybody else, the rule does not exist |
| How many | No limit | 10 for each person. The administrator can change this |

| Question | Answer |
|---|---|
| The text names somebody else, such as "tell the supervisor"? | It is refused with the reason. The server also refuses it when the form is saved |
| When is a task added? | Only while the case is assigned to the owner. It waits until the officer is confirmed. The DG has no such action, because a case is never assigned to the DG |
| Is the task private? | No. Everybody who can open the case sees it. The name of the rule is not shown |
| A case is given to somebody else? | The rule does nothing more there, and the case is gone from the history |
| A case is given to the owner later? | What happened there before is no news. A due date that is near counts from the day the officer is confirmed |
| The due date is moved? | The new date is a new event. A date that has passed is not "near" |
| The rule fits more than 20 cases in one hour? | It stops before it does anything. Only the owner is told, and can switch it on again |
| The owner is disabled or gets another rank? | Their rules are switched off. They have to switch them on again themselves, for new events only |
| What does the administrator see? | How many each person has. The audit log has no text, no name and no case of an own rule |

The code is in `agents/Rule*.java` and `static/rules.js`, the tables are in `db/rules.sql`. The timer can be switched off with `acms.rules.scheduled=false`.
