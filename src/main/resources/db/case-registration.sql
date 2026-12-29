-- Tables for case registration (RFP Module 1). Runs at every start and changes nothing if everything already exists.
-- It only adds: no existing row is changed or removed. Keep each statement free of inner semicolons, Spring splits on them.

-- DEMO ASSUMPTION, not confirmed by ACB: who supervises whom. Used only for Discreet Enquiries. To end a supervision set valid_to.
CREATE TABLE IF NOT EXISTS iam.user_supervisors (
    user_id uuid NOT NULL REFERENCES iam.users,
    supervisor_id uuid NOT NULL REFERENCES iam.users,
    valid_from timestamptz NOT NULL DEFAULT now(),
    valid_to timestamptz,
    PRIMARY KEY (user_id, supervisor_id),
    CHECK (user_id <> supervisor_id)
);

-- The last number used per series and year. The row is locked until the registration is saved, so a number is never given twice.
CREATE TABLE IF NOT EXISTS casework.number_counters (
    series text NOT NULL,
    year integer NOT NULL,
    last_number integer NOT NULL CHECK (last_number > 0),
    PRIMARY KEY (series, year)
);

-- Unfinished forms. Kept apart from cases, so a draft is never listed, counted or numbered as a case.
CREATE TABLE IF NOT EXISTS casework.registration_drafts (
    draft_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    created_by uuid NOT NULL REFERENCES iam.users,
    case_type text NOT NULL REFERENCES ref.case_types (code),
    data jsonb NOT NULL,
    origin_case_id uuid REFERENCES casework.cases,
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    submitted_case_id uuid REFERENCES casework.cases,
    discarded_at timestamptz
);
CREATE INDEX IF NOT EXISTS ix_registration_drafts_owner ON casework.registration_drafts (created_by, updated_at);

-- Common details. Cases from before this module have no row here.
CREATE TABLE IF NOT EXISTS casework.case_registrations (
    case_id uuid PRIMARY KEY REFERENCES casework.cases,
    source text NOT NULL,
    source_details text,
    district text NOT NULL,
    incident_date date,
    incident_place text
);
COMMENT ON COLUMN casework.case_registrations.source IS 'ref.lookup_values code, type complaint_source';
COMMENT ON COLUMN casework.case_registrations.district IS 'ref.lookup_values code, type district';

ALTER TABLE casework.case_parties ADD COLUMN IF NOT EXISTS designation text;

CREATE TABLE IF NOT EXISTS casework.case_legal_sections (
    case_id uuid NOT NULL REFERENCES casework.cases,
    section_code text NOT NULL,
    section_label text NOT NULL,
    PRIMARY KEY (case_id, section_code)
);
COMMENT ON COLUMN casework.case_legal_sections.section_label IS 'The wording when it was chosen, so later edits to the list do not change old cases';

-- An enquiry or surprise check that led to a new case. Both records stay.
CREATE TABLE IF NOT EXISTS casework.case_links (
    from_case_id uuid NOT NULL REFERENCES casework.cases,
    to_case_id uuid NOT NULL REFERENCES casework.cases,
    linked_at timestamptz NOT NULL DEFAULT now(),
    linked_by uuid REFERENCES iam.users,
    PRIMARY KEY (from_case_id, to_case_id),
    CHECK (from_case_id <> to_case_id)
);

-- One table per case type.
CREATE TABLE IF NOT EXISTS casework.trap_details (
    case_id uuid PRIMARY KEY REFERENCES casework.cases,
    complainant text NOT NULL,
    amount_demanded numeric(15,2) NOT NULL CHECK (amount_demanded > 0),
    purpose text NOT NULL,
    trap_at timestamptz,
    trap_place text,
    amount_recovered numeric(15,2) CHECK (amount_recovered >= 0),
    witnesses text,
    chemical_test_result text
);
CREATE TABLE IF NOT EXISTS casework.da_details (
    case_id uuid PRIMARY KEY REFERENCES casework.cases,
    period_start date NOT NULL,
    period_end date NOT NULL,
    opening_assets numeric(15,2) NOT NULL CHECK (opening_assets >= 0),
    closing_assets numeric(15,2) NOT NULL CHECK (closing_assets >= 0),
    income numeric(15,2) NOT NULL CHECK (income >= 0),
    expenditure numeric(15,2) NOT NULL CHECK (expenditure >= 0),
    excess numeric GENERATED ALWAYS AS (closing_assets - opening_assets + expenditure - income) STORED,
    -- Empty when income is zero, because the percentage cannot be calculated.
    excess_percentage numeric GENERATED ALWAYS AS (round((closing_assets - opening_assets + expenditure - income) * 100 / nullif(income, 0), 2)) STORED,
    CHECK (period_end > period_start)
);
CREATE TABLE IF NOT EXISTS casework.misconduct_details (
    case_id uuid PRIMARY KEY REFERENCES casework.cases,
    nature text NOT NULL,
    period_start date NOT NULL,
    period_end date NOT NULL,
    estimated_loss numeric(15,2) CHECK (estimated_loss >= 0),
    records_involved text,
    CHECK (period_end > period_start)
);
CREATE TABLE IF NOT EXISTS casework.surprise_check_details (
    case_id uuid PRIMARY KEY REFERENCES casework.cases,
    office text NOT NULL,
    checked_at timestamptz NOT NULL,
    team text NOT NULL,
    irregularities text,
    unaccounted_cash numeric(15,2) CHECK (unaccounted_cash >= 0)
);
CREATE TABLE IF NOT EXISTS casework.discreet_enquiry_details (
    case_id uuid PRIMARY KEY REFERENCES casework.cases,
    subject text NOT NULL,
    allegation text NOT NULL,
    confidentiality text NOT NULL
);
COMMENT ON COLUMN casework.discreet_enquiry_details.confidentiality IS 'ref.lookup_values code, type confidentiality';
CREATE TABLE IF NOT EXISTS casework.regular_enquiry_details (
    case_id uuid PRIMARY KEY REFERENCES casework.cases,
    order_reference text NOT NULL,
    order_date date NOT NULL,
    allegations text NOT NULL,
    enquiry_officer_id uuid NOT NULL REFERENCES iam.users,
    due_date date,
    findings text,
    CHECK (due_date >= order_date)
);

-- Starting lists. TO BE CONFIRMED BY ACB: these are not verified law or an official list of districts.
INSERT INTO ref.lookup_values (lookup_type, code, label, sort_order)
SELECT 'legal_section', code, label, row_number() OVER () * 10
FROM (VALUES ('PCA_7', 'Prevention of Corruption Act 1988, section 7'),
             ('PCA_7A', 'Prevention of Corruption Act 1988, section 7A'),
             ('PCA_8', 'Prevention of Corruption Act 1988, section 8'),
             ('PCA_12', 'Prevention of Corruption Act 1988, section 12'),
             ('PCA_13_1_A', 'Prevention of Corruption Act 1988, section 13(1)(a)'),
             ('PCA_13_1_B', 'Prevention of Corruption Act 1988, section 13(1)(b)'),
             ('PCA_13_2', 'Prevention of Corruption Act 1988, section 13(2)')) s (code, label)
ON CONFLICT DO NOTHING;
INSERT INTO ref.lookup_values (lookup_type, code, label)
SELECT DISTINCT 'district', upper(municipality), municipality FROM org.locations WHERE municipality IS NOT NULL
ON CONFLICT DO NOTHING;

-- Demo only: Range Officer A supervises Investigating Officers 1 and 2. Skipped once the table has any row.
INSERT INTO iam.user_supervisors (user_id, supervisor_id)
SELECT officer.user_id, senior.user_id
FROM iam.users officer JOIN iam.users senior ON senior.login_name = 'demo.range.a'
WHERE officer.login_name IN ('demo.io1', 'demo.io2') AND NOT EXISTS (SELECT 1 FROM iam.user_supervisors);

-- "Public" makes no sense for a Discreet Enquiry. Switched off, so the form does not offer it and the server refuses it. No enquiry is changed.
UPDATE ref.lookup_values SET is_active = false
WHERE lookup_type = 'confidentiality' AND is_active
  AND code IN (SELECT code FROM ref.lookup_values WHERE lookup_type = 'confidentiality' AND locale = 'en' AND lower(label) = 'public');
