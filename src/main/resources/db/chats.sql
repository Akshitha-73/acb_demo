-- The chats of the AI search. Each belongs to one person, and nobody else can read it. A chat that is deleted takes its questions and answers with it.
CREATE TABLE IF NOT EXISTS ai.chats (
    chat_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES iam.users(user_id),
    title text NOT NULL,
    -- The case that the chat is talking about now.
    case_id uuid REFERENCES casework.cases(case_id),
    created_at timestamptz NOT NULL DEFAULT now(),
    last_used_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_chats_user ON ai.chats (user_id, last_used_at DESC);
CREATE TABLE IF NOT EXISTS ai.chat_turns (
    turn_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    chat_id uuid NOT NULL REFERENCES ai.chats(chat_id) ON DELETE CASCADE,
    place integer NOT NULL,
    question text NOT NULL,
    -- The question as it was understood, with the words of an earlier question.
    asked text NOT NULL,
    scope jsonb NOT NULL DEFAULT '{}',
    outcome text NOT NULL DEFAULT 'stopped',
    -- The lines that the browser got.
    events jsonb NOT NULL DEFAULT '[]',
    asked_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (chat_id, place)
);
-- The cases that a question or its answer could reveal. If one of them can no longer be opened, both are hidden.
CREATE TABLE IF NOT EXISTS ai.chat_turn_cases (
    turn_id uuid NOT NULL REFERENCES ai.chat_turns(turn_id) ON DELETE CASCADE,
    case_id uuid NOT NULL REFERENCES casework.cases(case_id),
    -- The chat talked about this case. Others only came back in a search.
    named boolean NOT NULL,
    -- Of the cases that the answer rests on, to see later whether they have changed.
    version text,
    PRIMARY KEY (turn_id, case_id)
);
