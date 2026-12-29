-- Investigation workflow, part 1. Adds to the schema only. DEMO ASSUMPTIONS, to be confirmed by ACB: see docs/decisions.md.
-- The current stage stays in casework.cases. Nothing here repeats it.

-- Stages a case type skips. Every other stage applies.
CREATE TABLE IF NOT EXISTS workflow.stages_not_used (
    case_type text NOT NULL REFERENCES ref.case_types (code),
    stage_code text NOT NULL REFERENCES ref.lifecycle_stages (code),
    PRIMARY KEY (case_type, stage_code)
);
INSERT INTO workflow.stages_not_used
SELECT t.code, s.code FROM ref.case_types t CROSS JOIN ref.lifecycle_stages s
WHERE NOT EXISTS (SELECT 1 FROM workflow.stages_not_used)
  AND ((s.code = 'TRAP_CASE_INITIATION' AND t.code IN ('DA', 'CRIMINAL_MISCONDUCT', 'SURPRISE_CHECK', 'DISCREET_ENQUIRY', 'REGULAR_ENQUIRY'))
    OR (s.code IN ('PRESS_NOTE_RELEASE', 'CHARGESHEET_FILING', 'COURT_FILING', 'JUDGEMENT') AND t.code IN ('SURPRISE_CHECK', 'DISCREET_ENQUIRY', 'REGULAR_ENQUIRY')));

-- A case has one open stage at a time.
CREATE UNIQUE INDEX IF NOT EXISTS ux_case_stages_one_open ON workflow.case_stages (case_id) WHERE status = 'in_progress';

-- Time limits of the investigation steps, in days. The time limits of the stages are in workflow.definition_steps.
CREATE TABLE IF NOT EXISTS workflow.time_limits (
    step_code text PRIMARY KEY CHECK (step_code IN ('assignment', 'evidence', 'enquiry', 'closure')),
    days integer NOT NULL CHECK (days > 0)
);
INSERT INTO workflow.time_limits VALUES ('assignment', 2), ('evidence', 30), ('enquiry', 60), ('closure', 7) ON CONFLICT DO NOTHING;

-- An officer chosen at registration is a suggestion until a senior officer confirms it. Every change adds a row, so the history stays.
ALTER TABLE casework.case_assignments ADD COLUMN IF NOT EXISTS is_suggestion boolean NOT NULL DEFAULT false;
ALTER TABLE casework.case_assignments ADD COLUMN IF NOT EXISTS due_on date;
ALTER TABLE casework.case_assignments ADD COLUMN IF NOT EXISTS instructions text;
CREATE UNIQUE INDEX IF NOT EXISTS ux_case_assignments_one_officer ON casework.case_assignments (case_id)
    WHERE assignment_role = 'investigating_officer' AND status = 'active' AND effective_to IS NULL;

-- What the old officer handed over. Rows are only added.
CREATE TABLE IF NOT EXISTS casework.case_handovers (
    handover_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id uuid NOT NULL REFERENCES casework.cases (case_id),
    from_user_id uuid NOT NULL REFERENCES iam.users (user_id),
    to_user_id uuid NOT NULL REFERENCES iam.users (user_id),
    reason text NOT NULL,
    notes text NOT NULL,
    open_tasks jsonb NOT NULL DEFAULT '[]',
    evidence_held jsonb NOT NULL DEFAULT '[]',
    recorded_by uuid NOT NULL REFERENCES iam.users (user_id),
    recorded_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_case_handovers_case ON casework.case_handovers (case_id);
