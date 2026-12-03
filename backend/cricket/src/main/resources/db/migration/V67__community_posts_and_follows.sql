-- Community (Part D): "Looking for" posts (players, opponents, umpires, scorers), a short response from an interested person, reports, and follows for the feed.
-- Forward-only; no existing table is altered. There is NO message table on purpose: a response is one short note per person, visible only to the post's author and to the responder.

CREATE TABLE community_posts (
    id            UUID PRIMARY KEY,
    author_id     UUID         NOT NULL,
    author_name   VARCHAR(40)  NOT NULL,
    kind          VARCHAR(10)  NOT NULL,
    sport         VARCHAR(30)  NOT NULL,
    city          VARCHAR(60)  NOT NULL,
    play_date     DATE         NOT NULL,
    note          VARCHAR(300),
    status        VARCHAR(8)   NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    closed_at     TIMESTAMP WITH TIME ZONE,
    hidden_by     UUID,
    hidden_at     TIMESTAMP WITH TIME ZONE,
    hidden_reason VARCHAR(200),
    CONSTRAINT ck_community_posts_kind CHECK (kind IN ('PLAYER', 'OPPONENT', 'UMPIRE', 'SCORER')),
    CONSTRAINT ck_community_posts_status CHECK (status IN ('ACTIVE', 'CLOSED', 'HIDDEN')),
    CONSTRAINT ck_community_posts_expiry CHECK (expires_at > created_at)
);
CREATE INDEX ix_community_posts_open ON community_posts (status, expires_at DESC, created_at DESC);
CREATE INDEX ix_community_posts_author ON community_posts (author_id, created_at DESC);

CREATE TABLE community_responses (
    post_id       UUID         NOT NULL REFERENCES community_posts (id),
    responder_id  UUID         NOT NULL,
    responder_name VARCHAR(40) NOT NULL,
    message       VARCHAR(140),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (post_id, responder_id)
);

CREATE TABLE community_reports (
    post_id       UUID         NOT NULL REFERENCES community_posts (id),
    reporter_id   UUID         NOT NULL,
    reason        VARCHAR(12)  NOT NULL,
    detail        VARCHAR(200),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (post_id, reporter_id),
    CONSTRAINT ck_community_reports_reason CHECK (reason IN ('SPAM', 'ABUSE', 'PERSONAL', 'OTHER'))
);

CREATE TABLE follows (
    follower_id   UUID         NOT NULL,
    target_type   VARCHAR(6)   NOT NULL,
    target_id     UUID         NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (follower_id, target_type, target_id),
    CONSTRAINT ck_follows_type CHECK (target_type IN ('TEAM', 'PLAYER'))
);
CREATE INDEX ix_follows_target ON follows (target_type, target_id);
