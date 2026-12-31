-- Word templates for documents. A template without an owner is a default one, which only an administrator can change. All others are private to their owner.
CREATE TABLE IF NOT EXISTS docs.templates (
    template_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id uuid REFERENCES iam.users (user_id),
    draft_type text NOT NULL CHECK (draft_type IN ('press_note', 'witness_notice', 'enquiry_report', 'government_letter', 'chargesheet_draft', 'other_document')),
    name text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz
);
CREATE INDEX IF NOT EXISTS ix_templates_owner ON docs.templates (owner_id) WHERE deleted_at IS NULL;

-- file is the file exactly as it was uploaded. places: where case details go, confirmed by a person, for a file without fields: [{at: paragraph number, field}].
CREATE TABLE IF NOT EXISTS docs.template_versions (
    version_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    template_id uuid NOT NULL REFERENCES docs.templates (template_id),
    version_no integer NOT NULL,
    file bytea NOT NULL,
    file_name text NOT NULL,
    sha256 text NOT NULL,
    places jsonb NOT NULL DEFAULT '[]',
    created_by uuid REFERENCES iam.users (user_id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (template_id, version_no)
);

-- The Word files of a document that was started from a template: the filled template, and each one the writer uploaded after a change of the layout. The text of the page is written into the newest.
CREATE TABLE IF NOT EXISTS docs.draft_files (
    draft_id uuid NOT NULL REFERENCES docs.drafts (draft_id),
    file_no integer NOT NULL,
    file bytea NOT NULL,
    sha256 text NOT NULL,
    created_by uuid NOT NULL REFERENCES iam.users (user_id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (draft_id, file_no)
);
ALTER TABLE docs.drafts ADD COLUMN IF NOT EXISTS file_no integer, ADD COLUMN IF NOT EXISTS template_version_id uuid REFERENCES docs.template_versions (version_id);
ALTER TABLE docs.draft_versions ADD COLUMN IF NOT EXISTS file_no integer;
