-- Documents written in the app: drafts, their versions, sources, comments and approval. Adds to the schema only.

-- content is a list of blocks (heading, paragraph, list, table): see Blocks.java. case_seen holds the case details the text was written from.
CREATE TABLE IF NOT EXISTS docs.drafts (
    draft_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id uuid NOT NULL REFERENCES casework.cases (case_id),
    draft_type text NOT NULL CHECK (draft_type IN ('press_note', 'witness_notice', 'enquiry_report', 'government_letter', 'chargesheet_draft', 'other_document')),
    title text NOT NULL,
    request text,
    status text NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'in_review', 'returned', 'approved')),
    content jsonb NOT NULL,
    revision integer NOT NULL DEFAULT 1,
    case_seen jsonb NOT NULL DEFAULT '{}',
    author_id uuid NOT NULL REFERENCES iam.users (user_id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    sent_by uuid REFERENCES iam.users (user_id),
    sent_at timestamptz,
    reviewer_id uuid REFERENCES iam.users (user_id),
    decided_by uuid REFERENCES iam.users (user_id),
    decided_at timestamptz,
    decision_comments text,
    document_no text UNIQUE,
    document_id uuid REFERENCES docs.documents (document_id),
    -- Only for the demo command that restarts the closure practice.
    set_aside_at timestamptz,
    CHECK (decided_by <> author_id AND decided_by <> sent_by),
    CHECK (status <> 'in_review' OR (sent_by IS NOT NULL AND reviewer_id IS NOT NULL)),
    CHECK ((status = 'approved') = (document_id IS NOT NULL) AND (document_id IS NULL) = (document_no IS NULL)),
    CHECK (status <> 'approved' OR decided_by IS NOT NULL)
);
CREATE INDEX IF NOT EXISTS ix_drafts_case ON docs.drafts (case_id, created_at);

-- Whose name and rank are printed. signatory_officer_id: the officer of the case at that time, to notice a reassignment. signatory_line: what was printed at approval.
ALTER TABLE docs.drafts ADD COLUMN IF NOT EXISTS signatory_id uuid REFERENCES iam.users (user_id), ADD COLUMN IF NOT EXISTS signatory_officer_id uuid REFERENCES iam.users (user_id),
    ADD COLUMN IF NOT EXISTS signatory_confirmed_at timestamptz, ADD COLUMN IF NOT EXISTS signatory_line text;

-- What the AI may read for this draft, chosen by the user.
CREATE TABLE IF NOT EXISTS docs.draft_documents (
    draft_id uuid NOT NULL REFERENCES docs.drafts (draft_id),
    document_id uuid NOT NULL REFERENCES docs.documents (document_id),
    PRIMARY KEY (draft_id, document_id)
);
CREATE TABLE IF NOT EXISTS docs.draft_evidence (
    draft_id uuid NOT NULL REFERENCES docs.drafts (draft_id),
    evidence_id uuid NOT NULL REFERENCES docs.evidence_items (evidence_id),
    PRIMARY KEY (draft_id, evidence_id)
);

-- Every AI sentence that passed the check, with its sources. The text in the draft counts as this sentence only while it is unchanged.
CREATE TABLE IF NOT EXISTS docs.draft_sentences (
    sentence_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    draft_id uuid NOT NULL REFERENCES docs.drafts (draft_id),
    text text NOT NULL,
    sources jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_draft_sentences_draft ON docs.draft_sentences (draft_id);

CREATE TABLE IF NOT EXISTS docs.draft_versions (
    draft_id uuid NOT NULL REFERENCES docs.drafts (draft_id),
    version_no integer NOT NULL,
    reason text NOT NULL,
    title text NOT NULL,
    content jsonb NOT NULL,
    created_by uuid NOT NULL REFERENCES iam.users (user_id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (draft_id, version_no)
);

CREATE TABLE IF NOT EXISTS docs.draft_comments (
    comment_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    draft_id uuid NOT NULL REFERENCES docs.drafts (draft_id),
    block_id text NOT NULL,
    quote text NOT NULL,
    body text NOT NULL,
    written_by uuid NOT NULL REFERENCES iam.users (user_id),
    written_at timestamptz NOT NULL DEFAULT now(),
    resolved_at timestamptz,
    resolved_by uuid REFERENCES iam.users (user_id)
);
CREATE INDEX IF NOT EXISTS ix_draft_comments_draft ON docs.draft_comments (draft_id);

-- An approved document is locked, whoever asks. Only the demo restart may set it aside.
CREATE OR REPLACE FUNCTION docs.keep_approved_draft() RETURNS trigger LANGUAGE plpgsql AS
'begin
  if to_jsonb(new) - ''set_aside_at'' is distinct from to_jsonb(old) - ''set_aside_at'' then raise exception ''An approved document cannot be changed''; end if;
  return new;
end';
CREATE OR REPLACE TRIGGER keep_approved BEFORE UPDATE ON docs.drafts FOR EACH ROW WHEN (old.status = 'approved') EXECUTE FUNCTION docs.keep_approved_draft();
