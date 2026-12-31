-- What the court decided, and the municipality of a case. One row for each case. Earlier values are in the audit log.
CREATE TABLE IF NOT EXISTS casework.court_results (
    case_id uuid PRIMARY KEY REFERENCES casework.cases(case_id),
    result text NOT NULL CHECK (result IN ('convicted', 'acquitted', 'other')),
    court text,
    note text,
    recorded_by uuid NOT NULL REFERENCES iam.users(user_id),
    recorded_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS casework.case_municipalities (
    case_id uuid PRIMARY KEY REFERENCES casework.cases(case_id),
    municipality text NOT NULL,
    recorded_by uuid NOT NULL REFERENCES iam.users(user_id),
    recorded_at timestamptz NOT NULL DEFAULT now()
);
COMMENT ON COLUMN casework.case_municipalities.municipality IS 'ref.lookup_values code, type municipality';
CREATE INDEX IF NOT EXISTS ix_case_municipalities ON casework.case_municipalities (municipality);

-- A starting list. TO BE CONFIRMED BY ACB: the municipal corporations, and one entry for every other place.
INSERT INTO ref.lookup_values (lookup_type, code, label, sort_order)
SELECT 'municipality', upper(replace(label, '-', '_')), label, 10
FROM unnest(ARRAY['Anantapur', 'Chittoor', 'Eluru', 'Guntur', 'Kadapa', 'Kakinada', 'Kurnool', 'Machilipatnam', 'Mangalagiri-Tadepalli', 'Nellore', 'Ongole',
                  'Rajamahendravaram', 'Srikakulam', 'Tirupati', 'Vijayawada', 'Visakhapatnam', 'Vizianagaram']) label
ON CONFLICT DO NOTHING;
INSERT INTO ref.lookup_values (lookup_type, code, label, sort_order) VALUES ('municipality', 'OTHER', 'Another town or village', 20) ON CONFLICT DO NOTHING;
