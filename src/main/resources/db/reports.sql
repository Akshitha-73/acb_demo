-- Reports that a person saved for themselves, with an optional schedule. The figures are not stored: they are counted again, with the access of that person, whenever a report is opened.
CREATE TABLE IF NOT EXISTS reporting.saved_reports (
    report_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id uuid NOT NULL REFERENCES iam.users(user_id),
    name text NOT NULL,
    spec jsonb NOT NULL,
    every text NOT NULL DEFAULT 'manual' CHECK (every IN ('manual', 'weekly', 'monthly', 'quarterly')),
    next_run_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz
);
CREATE INDEX IF NOT EXISTS ix_saved_reports_owner ON reporting.saved_reports (owner_id) WHERE deleted_at IS NULL;

-- One scheduled report that is ready. spec has the finished period, such as the week from 2026-12-21.
CREATE TABLE IF NOT EXISTS reporting.saved_report_runs (
    run_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    report_id uuid NOT NULL REFERENCES reporting.saved_reports(report_id),
    owner_id uuid NOT NULL REFERENCES iam.users(user_id),
    name text NOT NULL,
    spec jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_saved_report_runs_owner ON reporting.saved_report_runs (owner_id, created_at DESC);

ALTER TABLE iam.notifications ADD COLUMN IF NOT EXISTS report_run_id uuid REFERENCES reporting.saved_report_runs(run_id);
