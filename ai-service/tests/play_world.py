"""A small DSports world for the play tools and the assistant's court and cricket answers: one venue with one court and a day's slots, bookings, matches, teams, players.
Added to a FakeDSports as extra routes; it records every booking it is asked to make (with its idempotency key) so a test can see exactly what was written."""
from __future__ import annotations

import datetime as dt
import re
import uuid

import httpx

from tests.fakes import USER_A

VENUE_ID = "11111111-1111-1111-1111-111111111111"
COURT_ID = "22222222-2222-2222-2222-222222222222"
SPORT_ID = "sp-Cricket"
MATCH_ID = "33333333-3333-3333-3333-333333333333"
TEAM_LIONS = "44444444-4444-4444-4444-444444444444"
TEAM_TIGERS = "55555555-5555-5555-5555-555555555555"
PLAYER_ASHA = "66666666-6666-6666-6666-666666666666"
PLAYER_ASHA_TWO = "77777777-7777-7777-7777-777777777777"
DAY = dt.date(2026, 12, 20)
IST = dt.timezone(dt.timedelta(hours=5, minutes=30))


def _slot(hour: int, price: float, available: bool = True, reason: str | None = None) -> dict:
    start = dt.datetime.combine(DAY, dt.time(hour), IST).astimezone(dt.timezone.utc)
    end = start + dt.timedelta(hours=1)
    return {"start": start.isoformat().replace("+00:00", "Z"), "end": end.isoformat().replace("+00:00", "Z"), "price": price, "available": available, "unavailableReason": reason}


FACTS = {
    "matchId": MATCH_ID, "status": "COMPLETED", "teamA": "Lions", "teamB": "Tigers", "overs": 2, "city": "Pune", "venue": None,
    "resultText": "Tigers won by 10 wickets (0 balls left)", "winner": "Tigers",
    "innings": [{"number": 1, "battingTeam": "Lions", "runs": 22, "wickets": 2, "overs": "2.0", "runRate": 11.0}, {"number": 2, "battingTeam": "Tigers", "runs": 23, "wickets": 0, "overs": "2.0", "runRate": 11.5}],
    "topBatters": [{"name": "Asha Rao", "team": "Tigers", "runs": 17, "balls": 6, "fours": 1, "sixes": 2, "notOut": True}],
    "topBowlers": [{"name": "Ben Roy", "team": "Lions", "overs": "1.0", "wickets": 0, "runs": 12, "maidens": 0}],
    "bestPartnership": {"innings": 2, "batterA": "Asha Rao", "batterB": "Dev Nair", "runs": 23, "balls": 12, "unbroken": True},
    "turningPoint": {"innings": 2, "over": 1, "runs": 16, "wickets": 0, "bowler": "Ben Roy"},
}


class PlayWorld:
    def __init__(self) -> None:
        self.bookings: list[dict] = []          # what POST /api/v1/bookings was asked to write
        self.booking_keys: list[str | None] = []
        self.slots = [_slot(6, 500.0), _slot(7, 600.0), _slot(8, 700.0, False, "BOOKED")]
        self.accepting = True
        self.facts = dict(FACTS)
        self.hide_second_asha = False
        self.own_flags: dict = {}                # e.g. {"linked": True, "mine": True, "publicProfile": True}

    def install(self, dsports) -> "PlayWorld":
        def add(method: str, pattern: str, handler) -> None:
            dsports.extra_routes.append((method, re.compile(pattern), handler))

        def venue_detail() -> dict:
            return {"venue": {"id": VENUE_ID, "name": "Pune Arena", "address": "1 Park Road", "city": "Pune", "facilities": ["Floodlights", "Parking"], "opensAt": "06:00:00",
                              "closesAt": "22:00:00", "timeZone": "Asia/Kolkata", "currency": "INR", "active": True},
                    "courts": [{"id": COURT_ID, "venueId": VENUE_ID, "name": "Net 1", "sports": [{"id": SPORT_ID, "name": "Cricket"}], "slotMinutes": 60, "basePrice": 500.0, "active": True}],
                    "acceptingBookings": self.accepting}

        def search(request, user, m):
            q = dict(request.url.params)
            if q.get("city") and q["city"].lower() != "pune":
                return httpx.Response(200, json=[])
            if q.get("sport") not in (None, SPORT_ID):
                return httpx.Response(200, json=[])
            free = [s for s in self.slots if s["available"]]
            with_date = "date" in q
            return httpx.Response(200, json=[{"venue": venue_detail()["venue"], "courts": [{"courtId": COURT_ID, "name": "Net 1", "availableSlots": len(free) if with_date else None,
                                                                                         "lowestAvailablePrice": min(s["price"] for s in free) if with_date else None}],
                                              "availableSlots": len(free) if with_date else None, "lowestAvailablePrice": min(s["price"] for s in free) if with_date else None}])

        add("GET", r"/api/v1/venues", search)
        add("GET", rf"/api/v1/venues/{VENUE_ID}", lambda r, u, m: httpx.Response(200, json=venue_detail()))
        add("GET", rf"/api/v1/venues/{VENUE_ID}/courts/{COURT_ID}/slots", lambda r, u, m: httpx.Response(200, json=self.slots if r.url.params.get("date") == DAY.isoformat() else []))

        def book(request, user, m):
            if user is None:
                return httpx.Response(401, json={"status": 401, "code": "UNAUTHORIZED", "message": "x"})
            body = __import__("json").loads(request.content)
            key = request.headers.get("idempotency-key")
            self.booking_keys.append(key)
            self.bookings.append(body)
            return httpx.Response(201, json={"id": str(uuid.uuid4()), "bookingNumber": "BK-2026-000042", "status": "HELD", "heldUntil": "2026-12-19T10:10:00Z", "price": 500.0, "currency": "INR",
                                             "venueName": "Pune Arena", "courtName": "Net 1", "sportName": "Cricket", "startAt": body["startAt"], "endAt": body["endAt"]})

        add("POST", r"/api/v1/bookings", book)

        # ---- cricket
        def need_user(handler):
            return lambda r, u, m: handler(r, u, m) if u else httpx.Response(401, json={"status": 401, "code": "UNAUTHORIZED", "message": "x"})

        add("GET", r"/api/v1/matches", need_user(lambda r, u, m: httpx.Response(200, json=[{"id": MATCH_ID, "status": "COMPLETED"}])))
        add("GET", rf"/api/v1/matches/({MATCH_ID})/summary-facts", lambda r, u, m: httpx.Response(200, json=self.facts))
        add("GET", r"/api/v1/matches/[0-9a-f-]{36}/summary-facts", lambda r, u, m: httpx.Response(404, json={"status": 404, "code": "MATCH_NOT_FOUND", "message": "x"}))
        add("GET", r"/api/v1/players", need_user(lambda r, u, m: httpx.Response(200, json=[{"id": PLAYER_ASHA, "name": "Asha Rao", **self.own_flags}])))

        def public_players(request, user, m):
            name = (request.url.params.get("name") or "").lower()
            rows = [{"id": PLAYER_ASHA, "name": "Asha Rao"}]
            if not self.hide_second_asha:
                rows.append({"id": PLAYER_ASHA_TWO, "name": "Asha Menon"})
            return httpx.Response(200, json=[r for r in rows if name in r["name"].lower()])

        add("GET", r"/api/v1/public/players", public_players)
        stats = {"name": "Asha Rao", "lines": [{"ballType": "TENNIS", "matches": 3, "batting": {"innings": 3, "runs": 81, "balls": 54, "notOuts": 1, "highest": 40, "highestNotOut": False, "fours": 6, "sixes": 4}, "bowling": None, "fielding": {"catches": 1}}]}
        add("GET", rf"/api/v1/players/({PLAYER_ASHA})/stats", lambda r, u, m: httpx.Response(200, json=stats))
        add("GET", r"/api/v1/players/[0-9a-f-]{36}/stats", lambda r, u, m: httpx.Response(404, json={"status": 404, "code": "PLAYER_NOT_FOUND", "message": "x"}))
        add("GET", r"/api/v1/teams", need_user(lambda r, u, m: httpx.Response(200, json=[{"id": TEAM_LIONS, "name": "Lions"}, {"id": TEAM_TIGERS, "name": "Tigers"}] if u == USER_A else [])))
        add("GET", rf"/api/v1/teams/({TEAM_LIONS}|{TEAM_TIGERS})/head-to-head/({TEAM_LIONS}|{TEAM_TIGERS})", need_user(lambda r, u, m: httpx.Response(200, json={
            "teamA": {"id": m.group(1), "name": "Lions" if m.group(1) == TEAM_LIONS else "Tigers"}, "teamB": {"id": m.group(2), "name": "Tigers" if m.group(2) == TEAM_TIGERS else "Lions"},
            "played": 2, "teamAWins": 0 if m.group(1) == TEAM_LIONS else 2, "teamBWins": 2 if m.group(1) == TEAM_LIONS else 0, "ties": 0, "noResults": 0,
            "meetings": [{"matchId": MATCH_ID, "winner": "Tigers", "text": "Tigers won by 10 wickets", "at": "2026-12-03T10:00:00Z"}]})))
        add("GET", rf"/api/v1/teams/({TEAM_LIONS}|{TEAM_TIGERS})/insights", need_user(lambda r, u, m: httpx.Response(200, json={
            "team": {"id": m.group(1), "name": "Lions" if m.group(1) == TEAM_LIONS else "Tigers"}, "played": 4, "won": 3, "lost": 1, "tied": 0, "noResult": 0,
            "recent": [{"matchId": MATCH_ID, "opponent": "Tigers", "outcome": "WON", "text": "Lions won by 5 runs", "at": "2026-12-03T10:00:00Z"}],
            "topRunScorer": {"playerId": PLAYER_ASHA, "name": "Asha Rao", "value": 81}, "topWicketTaker": {"playerId": PLAYER_ASHA_TWO, "name": "Ben Roy", "value": 5}})))
        return self
