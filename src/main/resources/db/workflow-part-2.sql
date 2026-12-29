-- Investigation workflow, part 2: tasks, progress notes, reminders, escalation, outside transfers and closure. Adds to the schema only.
-- DEMO ASSUMPTIONS, to be confirmed by ACB: see docs/decisions.md.

-- Tasks. The rows that came with the demo data keep created_in_app = false, and never send a reminder.
ALTER TABLE workflow.tasks ADD COLUMN IF NOT EXISTS created_in_app boolean NOT NULL DEFAULT false;
CREATE INDEX IF NOT EXISTS ix_tasks_case ON workflow.tasks (case_id);

-- A note is never changed. A correction is a new note that names the wrong one. The app may only add rows.
CREATE TABLE IF NOT EXISTS workflow.progress_notes (
    note_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id uuid NOT NULL REFERENCES casework.cases (case_id),
    noted_on date NOT NULL,
    note_text text NOT NULL,
    corrects_note_id uuid UNIQUE REFERENCES workflow.progress_notes (note_id),
    written_by uuid NOT NULL REFERENCES iam.users (user_id),
    written_at timestamptz NOT NULL DEFAULT now(),
    CHECK (corrects_note_id <> note_id)
);
CREATE INDEX IF NOT EXISTS ix_progress_notes_case ON workflow.progress_notes (case_id);

-- How many days before the due date the officer is reminded.
ALTER TABLE workflow.time_limits ADD COLUMN IF NOT EXISTS remind_days integer CHECK (remind_days >= 0);
UPDATE workflow.time_limits SET remind_days = CASE step_code WHEN 'assignment' THEN 1 ELSE 3 END WHERE remind_days IS NULL;
ALTER TABLE workflow.time_limits ALTER COLUMN remind_days SET DEFAULT 3; -- the older script adds its rows without this column
ALTER TABLE workflow.time_limits ALTER COLUMN remind_days SET NOT NULL;

-- A later due date for one step of one case. The newest row counts. Rows are only added.
CREATE TABLE IF NOT EXISTS workflow.deadline_extensions (
    extension_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id uuid NOT NULL REFERENCES casework.cases (case_id),
    step_code text NOT NULL REFERENCES workflow.time_limits (step_code),
    due_on date NOT NULL,
    reason text NOT NULL,
    set_by uuid NOT NULL REFERENCES iam.users (user_id),
    set_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_deadline_extensions_case ON workflow.deadline_extensions (case_id);

-- Escalations. source_key names the missed date, so one date can escalate only once, even if two checks run together.
-- The rows that came with the demo data have no source_key and are not shown.
ALTER TABLE workflow.escalations ADD COLUMN IF NOT EXISTS source_key text;
ALTER TABLE workflow.escalations ADD COLUMN IF NOT EXISTS deadline text;
ALTER TABLE workflow.escalations ADD COLUMN IF NOT EXISTS due_on date;
ALTER TABLE workflow.escalations ADD COLUMN IF NOT EXISTS reason text;
ALTER TABLE workflow.escalations ADD COLUMN IF NOT EXISTS resolved_by uuid REFERENCES iam.users (user_id);
CREATE UNIQUE INDEX IF NOT EXISTS ux_escalations_source ON workflow.escalations (source_key);
CREATE UNIQUE INDEX IF NOT EXISTS ux_escalations_one_open ON workflow.escalations (case_id, deadline, coalesce(task_id, '00000000-0000-0000-0000-000000000000'))
    WHERE status = 'open' AND source_key IS NOT NULL;

-- Notifications. The row holds no case details: the wording is made when the user reads it, from what they may see at that moment.
-- The rows that came with the demo data have no source_key and are not counted.
ALTER TABLE iam.notifications ADD COLUMN IF NOT EXISTS source_key text;
ALTER TABLE iam.notifications ADD COLUMN IF NOT EXISTS deadline text;
ALTER TABLE iam.notifications ADD COLUMN IF NOT EXISTS due_on date;
CREATE UNIQUE INDEX IF NOT EXISTS ux_notifications_source ON iam.notifications (user_id, source_key);

-- Evidence sent to someone without an account. The officer records it and stays responsible for the item.
CREATE TABLE IF NOT EXISTS docs.outside_transfers (
    transfer_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    evidence_id uuid NOT NULL REFERENCES docs.evidence_items (evidence_id),
    organisation_type text NOT NULL CHECK (organisation_type IN ('laboratory', 'court', 'other')),
    organisation text NOT NULL,
    person text NOT NULL,
    purpose text NOT NULL,
    sent_on date NOT NULL,
    reference_no text NOT NULL,
    receipt_document_id uuid NOT NULL REFERENCES docs.documents (document_id),
    recorded_by uuid NOT NULL REFERENCES iam.users (user_id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    returned_on date CHECK (returned_on >= sent_on),
    return_note text,
    report_document_id uuid REFERENCES docs.documents (document_id),
    return_recorded_by uuid REFERENCES iam.users (user_id),
    return_recorded_at timestamptz
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_outside_transfers_one_open ON docs.outside_transfers (evidence_id) WHERE returned_on IS NULL;

-- Closure. The officer asks, a senior officer decides. The two are never the same person.
CREATE TABLE IF NOT EXISTS workflow.closure_requests (
    request_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id uuid NOT NULL REFERENCES casework.cases (case_id),
    outcome text NOT NULL CHECK (outcome IN ('chargesheet', 'no_action', 'register_case')),
    summary text NOT NULL,
    report_document_id uuid NOT NULL REFERENCES docs.documents (document_id),
    requested_by uuid NOT NULL REFERENCES iam.users (user_id),
    requested_at timestamptz NOT NULL DEFAULT now(),
    status text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'returned', 'approved')),
    decided_by uuid REFERENCES iam.users (user_id),
    decided_at timestamptz,
    comments text,
    reopened_by uuid REFERENCES iam.users (user_id),
    reopened_at timestamptz,
    reopen_reason text,
    CHECK (decided_by <> requested_by),
    CHECK ((status = 'pending') = (decided_by IS NULL)),
    CHECK (status <> 'returned' OR comments IS NOT NULL),
    CHECK (reopened_at IS NULL OR (status = 'approved' AND reopened_by IS NOT NULL AND reopen_reason IS NOT NULL))
);
-- A chargesheet may be recommended while evidence is still with an outside office. The list and the reason are kept as they were on that day.
ALTER TABLE workflow.closure_requests ADD COLUMN IF NOT EXISTS outside_items text[] NOT NULL DEFAULT '{}';
ALTER TABLE workflow.closure_requests ADD COLUMN IF NOT EXISTS outside_reason text;
CREATE UNIQUE INDEX IF NOT EXISTS ux_closure_requests_one_live ON workflow.closure_requests (case_id) WHERE status IN ('pending', 'approved') AND reopened_at IS NULL;
