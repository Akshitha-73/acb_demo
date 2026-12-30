-- AI workflow rules: When, If and Then. The old sample rows in ai.workflow_rules stay as they are and are not shown.
-- A rule works only for events after active_from, and only while it is on. Every change makes a new version, which the DG approves again.
CREATE TABLE IF NOT EXISTS ai.case_rules (
    rule_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 100),
    description text,
    rule jsonb NOT NULL,
    version integer NOT NULL DEFAULT 1,
    status text NOT NULL DEFAULT 'waiting' CHECK (status IN ('waiting', 'approved', 'returned')),
    is_on boolean NOT NULL DEFAULT false,
    active_from timestamptz,
    paused_at timestamptz,
    created_by uuid REFERENCES iam.users(user_id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (NOT is_on OR (status = 'approved' AND active_from IS NOT NULL))
);

-- What was decided, with the rule as it was then. Never changed.
CREATE TABLE IF NOT EXISTS ai.rule_decisions (
    decision_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    rule_id uuid NOT NULL REFERENCES ai.case_rules(rule_id),
    version integer NOT NULL,
    rule jsonb NOT NULL,
    approved boolean NOT NULL,
    reason text,
    decided_by uuid NOT NULL REFERENCES iam.users(user_id),
    decided_at timestamptz NOT NULL DEFAULT now()
);

-- One row for each event a rule has handled. The unique pair is what stops a second run, also after a restart or a new version.
CREATE TABLE IF NOT EXISTS ai.rule_runs (
    rule_run_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    rule_id uuid NOT NULL REFERENCES ai.case_rules(rule_id),
    version integer NOT NULL,
    event_key text NOT NULL,
    case_id uuid NOT NULL REFERENCES casework.cases(case_id),
    event_at timestamptz NOT NULL,
    run_at timestamptz NOT NULL DEFAULT now(),
    status text NOT NULL DEFAULT 'running' CHECK (status IN ('running', 'waiting', 'done', 'failed')),
    results jsonb NOT NULL DEFAULT '[]',
    UNIQUE (rule_id, event_key)
);
CREATE INDEX IF NOT EXISTS ix_rule_runs_time ON ai.rule_runs (rule_id, run_at DESC);

-- An own rule has an owner and is private to that person. It needs no approval, because it can act only for its owner. A rule for everyone has no owner. A deleted rule is only put away.
-- looked_at: when an own rule last looked for events. What happened before that, on a case its owner could not open then, is no news.
ALTER TABLE ai.case_rules ADD COLUMN IF NOT EXISTS owner_id uuid REFERENCES iam.users(user_id);
ALTER TABLE ai.case_rules ADD COLUMN IF NOT EXISTS deleted_at timestamptz;
ALTER TABLE ai.case_rules ADD COLUMN IF NOT EXISTS looked_at timestamptz;
CREATE INDEX IF NOT EXISTS ix_case_rules_owner ON ai.case_rules (owner_id) WHERE owner_id IS NOT NULL;

-- For news about a rule. Without a case it is for the DG: a rule is waiting, or it stopped itself.
ALTER TABLE iam.notifications ADD COLUMN IF NOT EXISTS rule_id uuid REFERENCES ai.case_rules(rule_id);
