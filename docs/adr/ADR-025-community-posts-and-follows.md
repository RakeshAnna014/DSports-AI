# ADR-025: Community "Looking for" posts, follows and the feed

Status: accepted (2026-12-03). Lives in the cricket module (`community_*` tables, V67).

## Context

Players need to find an opponent, an umpire, a scorer or a few more players. The product must not become a chat or a place to publish phone numbers, and it must stay safe to browse for a stranger.

## Decision

- **Posts.** `community_posts`: kind (PLAYER, OPPONENT, UMPIRE, SCORER), sport, city, play day, optional 300-character note, a name chosen for the post. Open until the end of the play day (at most 60 days ahead) or until the author closes it. Browsing is public and returns no author id, no response text and no contact detail.
- **No messaging.** A response is one row per person per post: a name and an optional 140-character note, visible only to the author (`GET /community/posts/mine`) and never to anyone else. There is no reply, thread or message table.
- **No contact details in free text.** Links, e-mail addresses and runs of six or more digits (even with spaces or dashes) are refused on the server in every free-text field, so a phone number cannot be posted or sent.
- **Limits.** 5 open posts per person, 50 responses per post, 100 follows per person (409/429 with a plain sentence), and per-minute request limits for posting (5) and responding/reporting (20) in `RateLimitWebFilter`.
- **Reports and moderation.** One report per person per post with a reason. Three different reporters hide the post automatically ("waiting for a person to review it"). An admin sees the reported posts (reporters are not identified), and can hide (with a reason) or restore any post. The server returns "not found" for non-admins on the admin routes' data and 403 on the routes.
- **Follows and feed.** A person may follow a team that has played a match (already public through the scorecard) or one of their own, and a player with a public profile (linked, not hidden). The feed is the latest finished matches of followed teams (and the teams of followed players), worded by the same code as team insights, plus open posts of followed players. Nothing is private in it.

## Alternatives

1. Direct messages (rejected: moderation, safety and data-protection cost far beyond this scope; the brief excludes them).
2. A public phone/e-mail field on a post (rejected: scraping and harassment; a response through DSports is enough).
3. Hide only by admin (rejected: a spam post would stay visible until someone looks; the three-reporter threshold is a cheap, reversible guard).
4. Moderation by a model (rejected: decisions about people's posts are made by people; the rules above are deterministic).

## Trade-offs

A determined person can still hide a phone number in a note ("nine eight seven...") or abuse the threshold with three accounts; the limits, reports and admin queue bound the damage, and nothing here is verified identity. The author name on a post is typed by the author, not taken from their account. Rate limits are per instance (see `docs/SECURITY.md`; shared limits are Part E work).

## Consequences

New routes are classified in `SecurityPolicyTest` (browse is public; everything else needs a sign-in; admin routes need ADMIN). Tests: `CommunityHttpIntegrationTest` (5), `RateLimitWebFilterTest`, `Community.test.tsx` (12) and the real-browser journey `e2e/community-ui.mjs`.
