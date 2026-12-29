-- Archived accounts, personal settings and photos, and what a practice run of the demo leaves behind. Adds to the schema only.

-- An archived user cannot sign in and is in no list. The row stays, because old cases, reports and the audit log need the name.
ALTER TABLE iam.users ADD COLUMN IF NOT EXISTS archived_at timestamptz;

-- muted: the kinds of notification that this user has switched off. Which ones may be switched off is decided in NotificationService.java.
CREATE TABLE IF NOT EXISTS iam.user_settings (
    user_id uuid PRIMARY KEY REFERENCES iam.users (user_id),
    text_size text NOT NULL DEFAULT 'normal' CHECK (text_size IN ('normal', 'large', 'larger')),
    theme text NOT NULL DEFAULT 'light' CHECK (theme IN ('light', 'dark')),
    muted text[] NOT NULL DEFAULT '{}'
);

-- A small JPEG that the app has drawn again itself, so nothing hidden in the uploaded file is kept. NULL: the photo was removed.
CREATE TABLE IF NOT EXISTS iam.user_photos (
    user_id uuid PRIMARY KEY REFERENCES iam.users (user_id),
    content bytea,
    changed_at timestamptz NOT NULL DEFAULT now()
);

-- Set by the command that restarts the closure practice. The rows stay, but the case page leaves them out. Always NULL outside the demo.
ALTER TABLE workflow.tasks ADD COLUMN IF NOT EXISTS set_aside_at timestamptz;
ALTER TABLE workflow.progress_notes ADD COLUMN IF NOT EXISTS set_aside_at timestamptz;
ALTER TABLE workflow.closure_requests ADD COLUMN IF NOT EXISTS set_aside_at timestamptz;
ALTER TABLE docs.evidence_items ADD COLUMN IF NOT EXISTS set_aside_at timestamptz;
