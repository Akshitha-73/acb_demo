# AI search as a chat

One page with three parts: the user's chats, the conversation, and the source beside it. On a phone, one part at a time.

## What it remembers

- **The case.** The page always shows it: "Talking about: DEMO-014". The × clears it. A question with another case number switches, and the
  conversation says "Now talking about: ...".
- **The earlier questions**, to complete a new one. "What about DEMO-012?" repeats the last question for that case. "And when?" repeats it with
  another question word. "His designation" is about the person asked about last. If words were added, the page shows "Understood as: ...".
- These are fixed rules in `FollowUp.java`, without AI.
- **Never an earlier answer.** Every question is searched and checked again. The AI gets the question and the passages found now, nothing else.
- If "it" or "that case" could mean several cases, or none, the chat asks "Which case do you mean?".
- After a question that names two cases, no case is chosen.

## Old chats

- Each answer shows when it was given. If anything in the case has changed since, it says "This case has changed. Ask again".
- Access is checked again each time a chat is opened, and when the user comes back to the window. If the user can no longer open a case, the
  question, the answer and the chat's title are hidden. The server does not send them.
- Only the owner can open, rename or delete a chat. For everyone else it does not exist.
- **Demo assumption:** a chat is deleted 90 days after its last question. The administrator can change the number under "Time limits".
- A case summary is not kept in an old chat. It is made again when asked.
- The page is cleared when the user signs out, and in every other window when another user signs in.

## Tables

`ai.chats`, `ai.chat_turns` (question, answer, time) and `ai.chat_turn_cases` (the cases of a question, and how each case was at that time).
The app may delete chats. It may not delete the audit log, which records every question.

## Tests

`FollowUpTest` (reading a question) and `ChatTest` (access, memory, changed cases, deleting).
