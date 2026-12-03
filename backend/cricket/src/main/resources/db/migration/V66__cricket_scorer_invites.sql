-- Scorer invite links (Part B 4d): a match's creator (a tournament organiser for a fixture) shares a link; whoever opens it while signed in becomes a scorer of that match.
-- Single use, expiring, revocable. The link's secret is shown once and only its SHA-256 hash is stored, so a database copy cannot be used to score.
-- Forward-only; no existing table is altered. Every step is written to the audit table, which is insert-only by design (no update or delete code exists).

CREATE TABLE scorer_invites (
    id          UUID PRIMARY KEY,
    match_id    UUID         NOT NULL REFERENCES matches (id),
    token_hash  CHAR(64)     NOT NULL,
    created_by  UUID         NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    expires_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    status      VARCHAR(8)   NOT NULL DEFAULT 'ACTIVE',
    used_by     UUID,
    used_at     TIMESTAMP WITH TIME ZONE,
    revoked_at  TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uq_scorer_invites_hash UNIQUE (token_hash),
    CONSTRAINT ck_scorer_invites_status CHECK (status IN ('ACTIVE', 'USED', 'REVOKED')),
    CONSTRAINT ck_scorer_invites_used CHECK ((status = 'USED') = (used_by IS NOT NULL AND used_at IS NOT NULL)),
    CONSTRAINT ck_scorer_invites_expiry CHECK (expires_at > created_at)
);
CREATE INDEX ix_scorer_invites_match ON scorer_invites (match_id, created_at DESC);

CREATE TABLE scorer_invite_audit (
    id           BIGSERIAL PRIMARY KEY,
    invite_id    UUID         NOT NULL REFERENCES scorer_invites (id),
    match_id     UUID         NOT NULL,
    action       VARCHAR(20)  NOT NULL,
    actor_id     UUID,
    occurred_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    detail       VARCHAR(200),
    CONSTRAINT ck_scorer_invite_audit_action CHECK (action IN ('CREATED', 'REDEEMED', 'REVOKED', 'REFUSED'))
);
CREATE INDEX ix_scorer_invite_audit_match ON scorer_invite_audit (match_id, occurred_at DESC);
