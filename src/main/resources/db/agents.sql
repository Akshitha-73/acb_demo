-- AI agents: jobs that look for cases and never change one. The old sample rows in ai.agents stay as they are and are not shown.
CREATE TABLE IF NOT EXISTS ai.case_agents (
    case_agent_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text UNIQUE,
    name text NOT NULL CHECK (length(name) BETWEEN 1 AND 100),
    description text,
    job jsonb NOT NULL,
    timing jsonb NOT NULL,
    is_active boolean NOT NULL DEFAULT false,
    created_by uuid REFERENCES iam.users(user_id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- An officer's own agent has an owner and is private to that person. An agent for everyone has none. A deleted agent is only put away.
ALTER TABLE ai.case_agents ADD COLUMN IF NOT EXISTS owner_id uuid REFERENCES iam.users(user_id);
ALTER TABLE ai.case_agents ADD COLUMN IF NOT EXISTS deleted_at timestamptz;
CREATE INDEX IF NOT EXISTS ix_case_agents_owner ON ai.case_agents (owner_id) WHERE owner_id IS NOT NULL;

-- Who switched on the scheduled runs of an agent. Each person has their own run, with their own access.
CREATE TABLE IF NOT EXISTS ai.agent_users (
    case_agent_id uuid NOT NULL REFERENCES ai.case_agents(case_agent_id),
    user_id uuid NOT NULL REFERENCES iam.users(user_id),
    is_on boolean NOT NULL,
    next_run_at timestamptz,
    PRIMARY KEY (case_agent_id, user_id)
);

-- What was found, for the person who ran it only. The access to every case is checked again whenever a run is opened.
CREATE TABLE IF NOT EXISTS ai.agent_runs (
    run_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    case_agent_id uuid NOT NULL REFERENCES ai.case_agents(case_agent_id),
    user_id uuid NOT NULL REFERENCES iam.users(user_id),
    name text NOT NULL,
    job jsonb NOT NULL,
    scheduled boolean NOT NULL,
    status text NOT NULL DEFAULT 'running' CHECK (status IN ('running', 'done', 'failed')),
    started_at timestamptz NOT NULL,
    finished_at timestamptz,
    average_days numeric,
    note text
);
CREATE INDEX IF NOT EXISTS ix_agent_runs_user ON ai.agent_runs (user_id, started_at DESC);
CREATE TABLE IF NOT EXISTS ai.agent_run_cases (
    run_id uuid NOT NULL REFERENCES ai.agent_runs(run_id),
    case_id uuid NOT NULL REFERENCES casework.cases(case_id),
    place integer NOT NULL,
    days integer,
    PRIMARY KEY (run_id, case_id)
);

-- The bell can say that a scheduled run is ready. Such a row has no case, and names only the agent.
ALTER TABLE iam.notifications ADD COLUMN IF NOT EXISTS agent_run_id uuid REFERENCES ai.agent_runs(run_id);

-- Three ready-made agents. They start switched off.
INSERT INTO ai.case_agents(code, name, job, timing) VALUES
    ('overdue', 'Overdue cases', '{"check": "overdue"}', '{"every": "daily", "hour": 8}'),
    ('no_evidence', 'Investigation cases with no evidence', '{"check": "no_evidence", "stage": "INVESTIGATION"}', '{"every": "weekly", "day": 1, "hour": 8}'),
    ('quiet', 'Cases with no recent activity', '{"check": "quiet"}', '{"every": "weekly", "day": 1, "hour": 8}')
ON CONFLICT (code) DO NOTHING;
