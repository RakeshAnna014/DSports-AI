-- Cricket tournaments (Part B, ADR-023): a tournament groups teams and fixtures; each fixture is an ordinary match.
-- Forward-only. Plain CREATE TABLE: no existing table is altered, so the append-only triggers on ball_events are untouched.
-- Nothing here is ever deleted by the application: a fixture is not removed once it exists (a fixture's match may already have a scoring log).
-- Entry fees are deliberately NOT modelled (owner decision); the extension point is described in ADR-023.

CREATE TABLE tournaments (
    id                UUID PRIMARY KEY,
    name              VARCHAR(120) NOT NULL,
    organiser_id      UUID         NOT NULL,
    city              VARCHAR(80),
    starts_on         DATE,
    ends_on           DATE,
    format            VARCHAR(10)  NOT NULL,
    overs             INTEGER      NOT NULL,
    ball_type         VARCHAR(10)  NOT NULL,
    balls_per_over    INTEGER      NOT NULL DEFAULT 6,
    players_per_side  INTEGER      NOT NULL DEFAULT 11,
    points_win        INTEGER      NOT NULL DEFAULT 2,
    points_tie        INTEGER      NOT NULL DEFAULT 1,
    points_no_result  INTEGER      NOT NULL DEFAULT 1,
    status            VARCHAR(10)  NOT NULL DEFAULT 'DRAFT',
    version           INTEGER      NOT NULL DEFAULT 0,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),

    CONSTRAINT ck_tournaments_format CHECK (format IN ('LEAGUE', 'KNOCKOUT')),
    CONSTRAINT ck_tournaments_status CHECK (status IN ('DRAFT', 'ONGOING', 'COMPLETED')),
    CONSTRAINT ck_tournaments_overs CHECK (overs BETWEEN 1 AND 100),
    CONSTRAINT ck_tournaments_ball_type CHECK (ball_type IN ('LEATHER', 'TENNIS')),
    CONSTRAINT ck_tournaments_balls_per_over CHECK (balls_per_over BETWEEN 4 AND 10),
    CONSTRAINT ck_tournaments_players CHECK (players_per_side BETWEEN 2 AND 11),
    CONSTRAINT ck_tournaments_points CHECK (points_win BETWEEN 0 AND 10 AND points_tie BETWEEN 0 AND 10 AND points_no_result BETWEEN 0 AND 10),
    CONSTRAINT ck_tournaments_dates CHECK (starts_on IS NULL OR ends_on IS NULL OR ends_on >= starts_on)
);
CREATE INDEX ix_tournaments_organiser ON tournaments (organiser_id, created_at DESC);
CREATE INDEX ix_tournaments_public ON tournaments (status, lower(city));

-- A team is in a tournament at most once (the primary key); seeds are distinct and decide the knockout bracket and the order of a league's rounds.
CREATE TABLE tournament_teams (
    tournament_id  UUID    NOT NULL REFERENCES tournaments (id),
    team_id        UUID    NOT NULL REFERENCES teams (id),
    seed           INTEGER NOT NULL,
    PRIMARY KEY (tournament_id, team_id),
    CONSTRAINT uq_tournament_teams_seed UNIQUE (tournament_id, seed),
    CONSTRAINT ck_tournament_teams_seed CHECK (seed >= 1)
);

-- One fixture is one pairing of a round. team_b_id is null only for a knockout bye. match_id is the ordinary match played for it (null for a bye).
-- A knockout fixture whose match ended tied or with no result can be decided by the organiser: who, and why, are kept.
CREATE TABLE tournament_fixtures (
    id                 UUID PRIMARY KEY,
    tournament_id      UUID        NOT NULL REFERENCES tournaments (id),
    round              INTEGER     NOT NULL,
    position           INTEGER     NOT NULL,
    team_a_id          UUID        NOT NULL REFERENCES teams (id),
    team_b_id          UUID        REFERENCES teams (id),
    match_id           UUID        REFERENCES matches (id),
    decided_winner_id  UUID        REFERENCES teams (id),
    decided_reason     VARCHAR(200),
    decided_by         UUID,
    decided_at         TIMESTAMP WITH TIME ZONE,
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_tournament_fixtures_slot UNIQUE (tournament_id, round, position),
    CONSTRAINT uq_tournament_fixtures_match UNIQUE (match_id),
    CONSTRAINT ck_tournament_fixtures_teams CHECK (team_b_id IS NULL OR team_a_id <> team_b_id),
    CONSTRAINT ck_tournament_fixtures_bye CHECK ((team_b_id IS NULL) = (match_id IS NULL)),
    CONSTRAINT ck_tournament_fixtures_round CHECK (round >= 1 AND position >= 0),
    CONSTRAINT ck_tournament_fixtures_decided CHECK (decided_winner_id IS NULL OR decided_winner_id IN (team_a_id, team_b_id))
);
CREATE INDEX ix_tournament_fixtures_tournament ON tournament_fixtures (tournament_id, round, position);
