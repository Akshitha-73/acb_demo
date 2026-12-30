-- What an old sample case was like before "demo clean-up", so that "demo undo-clean-up" can put it back. Only the demo commands use this.
CREATE TABLE IF NOT EXISTS casework.demo_cleanup (
    cleanup_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id uuid NOT NULL REFERENCES casework.cases(case_id),
    kind text NOT NULL CHECK (kind IN ('closed', 'assigned')),
    before jsonb NOT NULL,
    after jsonb NOT NULL,
    done_at timestamptz NOT NULL DEFAULT now(),
    undone_at timestamptz
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_demo_cleanup_open ON casework.demo_cleanup (case_id) WHERE undone_at IS NULL;
