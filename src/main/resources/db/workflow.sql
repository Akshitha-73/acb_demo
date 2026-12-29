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

-- Evidence. An item is never deleted. It can be withdrawn, and stays in the history.
ALTER TABLE docs.evidence_items ADD COLUMN IF NOT EXISTS collected_place text;
ALTER TABLE docs.evidence_items ADD COLUMN IF NOT EXISTS created_by uuid REFERENCES iam.users (user_id);
ALTER TABLE docs.evidence_items ADD COLUMN IF NOT EXISTS withdrawn_at timestamptz;
ALTER TABLE docs.evidence_items ADD COLUMN IF NOT EXISTS withdrawn_by uuid REFERENCES iam.users (user_id);
ALTER TABLE docs.evidence_items ADD COLUMN IF NOT EXISTS withdrawal_reason text;
CREATE UNIQUE INDEX IF NOT EXISTS ux_evidence_items_no ON docs.evidence_items (evidence_no);
CREATE INDEX IF NOT EXISTS ix_evidence_items_case ON docs.evidence_items (case_id);
CREATE INDEX IF NOT EXISTS ix_evidence_custody_events_item ON docs.evidence_custody_events (evidence_id);

-- The holder changes only when the receiver confirms. An item is on its way to one person at a time.
CREATE TABLE IF NOT EXISTS docs.evidence_transfers (
    transfer_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    evidence_id uuid NOT NULL REFERENCES docs.evidence_items (evidence_id),
    from_user_id uuid REFERENCES iam.users (user_id),
    to_user_id uuid NOT NULL REFERENCES iam.users (user_id),
    purpose text,
    is_handover boolean NOT NULL DEFAULT false,
    status text NOT NULL DEFAULT 'sent' CHECK (status IN ('sent', 'confirmed', 'cancelled')),
    sent_by uuid NOT NULL REFERENCES iam.users (user_id),
    sent_at timestamptz NOT NULL DEFAULT now(),
    ended_at timestamptz,
    CHECK (is_handover OR purpose IS NOT NULL)
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_evidence_transfers_one_open ON docs.evidence_transfers (evidence_id) WHERE status = 'sent';

-- Labels for the types on older items. New items use the evidence types that were already in the list, so these are not offered.
INSERT INTO ref.lookup_values (lookup_type, code, label, sort_order, is_active) VALUES
    ('evidence_type', 'documentary', 'Document', 1, false), ('evidence_type', 'physical_record', 'Physical record', 2, false),
    ('evidence_type', 'electronic_record', 'Electronic record', 3, false), ('evidence_type', 'statement', 'Statement', 4, false)
ON CONFLICT DO NOTHING;
-- The first version of this script offered its own types as well.
UPDATE ref.lookup_values SET is_active = false WHERE lookup_type = 'evidence_type' AND is_active
    AND code IN ('documentary', 'physical_record', 'electronic_record', 'statement', 'photograph', 'audio', 'video', 'cash', 'other');
