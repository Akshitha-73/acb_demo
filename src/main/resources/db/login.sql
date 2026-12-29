-- Username and password sign-in. Runs at every start and only adds. The bcrypt hash itself is in iam.users.password_hash.

CREATE TABLE IF NOT EXISTS iam.login_state (
    user_id uuid PRIMARY KEY REFERENCES iam.users,
    must_change boolean NOT NULL DEFAULT false,
    temporary_until timestamptz,
    session_version integer NOT NULL DEFAULT 1,
    changed_at timestamptz NOT NULL DEFAULT now()
);
COMMENT ON COLUMN iam.login_state.session_version IS 'Goes up when the password changes or the account is switched on or off. Older sessions stop working';

CREATE TABLE IF NOT EXISTS iam.login_attempts (
    name_key text PRIMARY KEY,
    failures integer NOT NULL,
    locked_until timestamptz
);
COMMENT ON COLUMN iam.login_attempts.name_key IS 'The login name. For an unknown name, one of 65536 groups: people sometimes type a password there, so it is never stored';
