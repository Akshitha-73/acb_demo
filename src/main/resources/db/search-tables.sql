-- Tables for AI document search. Runs at every start and changes nothing if they already exist.
-- There is no approximate vector index on purpose: combined with access filters it can miss results, and the data is small.
CREATE TABLE IF NOT EXISTS docs.search_passages (
    passage_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id uuid NOT NULL REFERENCES docs.documents ON DELETE CASCADE,
    document_version_id uuid NOT NULL REFERENCES docs.document_versions ON DELETE CASCADE,
    case_id uuid NOT NULL REFERENCES casework.cases ON DELETE CASCADE,
    title text NOT NULL,
    passage_no integer NOT NULL,
    page_from integer,
    page_to integer,
    char_start integer NOT NULL,
    char_end integer NOT NULL,
    content text NOT NULL,
    similar_key text NOT NULL,
    embedding_model text NOT NULL,
    embedding vector(1024) NOT NULL,
    -- 'english' also keeps Telugu words whole. The two invisible joiners used in Telugu typing are removed.
    keywords tsvector GENERATED ALWAYS AS (to_tsvector('english'::regconfig, translate(title || ' ' || content, chr(8204) || chr(8205), ''))) STORED,
    UNIQUE (document_id, passage_no)
);
COMMENT ON COLUMN docs.search_passages.case_id IS 'For reference only. Access checks use docs.documents and the live case tables.';
COMMENT ON COLUMN docs.search_passages.similar_key IS 'Same value for passages that differ only in numbers and punctuation, so near-duplicates can be grouped.';
CREATE INDEX IF NOT EXISTS ix_search_passages_keywords ON docs.search_passages USING gin (keywords);

CREATE TABLE IF NOT EXISTS docs.search_index_state (
    document_id uuid PRIMARY KEY REFERENCES docs.documents ON DELETE CASCADE,
    fingerprint text,
    status text NOT NULL CHECK (status IN ('indexed', 'failed')),
    passage_count integer NOT NULL DEFAULT 0,
    error text,
    attempted_at timestamptz NOT NULL DEFAULT now(),
    indexed_at timestamptz
);

-- While the AI is off, a new document is kept with its words only, so that a search by words finds it. The meaning is added later.
ALTER TABLE docs.search_passages ALTER COLUMN embedding DROP NOT NULL;
