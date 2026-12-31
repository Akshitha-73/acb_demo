-- Old cases from an Excel or CSV file (RFP Module 8). The rows of a file are kept only until it is imported or discarded.
CREATE TABLE IF NOT EXISTS integration.case_imports (
    import_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    file_name text NOT NULL,
    headings jsonb NOT NULL,
    lines jsonb NOT NULL,
    columns jsonb NOT NULL DEFAULT '{}',
    status text NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'imported', 'undone', 'discarded')),
    rows_read integer NOT NULL,
    rows_imported integer NOT NULL DEFAULT 0,
    created_by uuid NOT NULL REFERENCES iam.users(user_id),
    created_at timestamptz NOT NULL DEFAULT now(),
    imported_at timestamptz,
    undone_at timestamptz,
    undone_by uuid REFERENCES iam.users(user_id),
    undo_reason text
);
CREATE TABLE IF NOT EXISTS integration.imported_cases (
    import_id uuid NOT NULL REFERENCES integration.case_imports(import_id),
    case_id uuid NOT NULL REFERENCES casework.cases(case_id),
    line_no integer NOT NULL,
    PRIMARY KEY (import_id, case_id)
);

-- A case whose import was undone. Nobody can open it, nothing counts it, and it is not deleted.
ALTER TABLE casework.cases ADD COLUMN IF NOT EXISTS import_undone_at timestamptz;
CREATE UNIQUE INDEX IF NOT EXISTS ux_cases_imported_number ON casework.cases (lower(legacy_key)) WHERE legacy_source = 'import' AND import_undone_at IS NULL;

-- Where an imported case came from. Not active, so the registration form does not offer it.
INSERT INTO ref.lookup_values (lookup_type, code, label, sort_order, is_active) VALUES ('complaint_source', 'OLD_SYSTEM', 'Old system', 900, false) ON CONFLICT DO NOTHING;
