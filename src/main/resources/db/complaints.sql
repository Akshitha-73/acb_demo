-- Goes up with each correction, so an old copy of the page cannot overwrite a newer one.
ALTER TABLE casework.complaints ADD COLUMN IF NOT EXISTS version integer NOT NULL DEFAULT 1;
