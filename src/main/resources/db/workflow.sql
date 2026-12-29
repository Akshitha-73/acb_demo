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
