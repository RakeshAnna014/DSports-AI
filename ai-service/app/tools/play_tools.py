"""READ tools for play: court and venue search, court slots, and cricket facts (a match summary, a player's stats, two teams head to head, a team's record).

Every number and name these tools return comes from the Java REST API (price, availability, scores and records are Java's to decide, never ours and never the model's).
The caller's own token is forwarded, so a team or match the caller may not see is simply "not found". Venue search, slots, a started match's facts and a public player's
stats work for guests; a team's record and head to head need a sign-in. The tools never invent a missing value: it is absent.
"""
from __future__ import annotations

import datetime as dt
import re
import uuid
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import Field

from app.tools.dsports_client import ToolError
from app.tools.registry import Kind, StrictArgs, Tool, ToolContext

MAX_SLOTS = 24


class SearchVenuesArgs(StrictArgs):
    sport: str | None = Field(None, max_length=40, description="Sport name, for example cricket or badminton")
    city: str | None = Field(None, max_length=80)
    date: dt.date | None = Field(None, description="Show only venues with a free slot on this day")
    limit: int = Field(5, ge=1, le=10)


class CourtSlotsArgs(StrictArgs):
    venue_id: uuid.UUID
    court_id: uuid.UUID
    date: dt.date


class MatchSummaryArgs(StrictArgs):
    match_id: uuid.UUID | None = Field(None, description="A match id; omit to use the customer's latest finished match (needs a sign-in)")


class PlayerStatsArgs(StrictArgs):
    name: str | None = Field(None, min_length=3, max_length=40)
    player_id: uuid.UUID | None = None


class HeadToHeadArgs(StrictArgs):
    team_a: str = Field(min_length=1, max_length=60)
    team_b: str = Field(min_length=1, max_length=60)


class TeamInsightsArgs(StrictArgs):
    team: str | None = Field(None, max_length=60, description="One of the customer's own teams; omit if they have only one")


def _zone(name: str | None) -> ZoneInfo:
    try:
        return ZoneInfo(name or "UTC")
    except (ZoneInfoNotFoundError, ValueError):
        return ZoneInfo("UTC")


def local_time(value: str, zone: ZoneInfo) -> str:
    return dt.datetime.fromisoformat(value.replace("Z", "+00:00")).astimezone(zone).strftime("%H:%M")


def _norm(text: str) -> str:
    return re.sub(r"\s+", " ", text.strip().lower())


async def sport_id_for(ctx: ToolContext, name: str) -> tuple[str, str]:
    """The catalogue sport a name refers to ('cricket', 'Cricket ' ...). Unknown names are an error, never a guess."""
    taxonomy = await ctx.services.catalog.taxonomy()
    wanted = _norm(name)
    for sid, sport in taxonomy.sports.items():
        if _norm(sport) == wanted:
            return sid, sport
    raise ToolError("UNKNOWN_SPORT", f"I don't know a sport called \"{name.strip()}\". Courts are listed for: " + ", ".join(sorted(taxonomy.sports.values())) + ".")


# ------------------------------------------------------------------------------------------------ courts and venues

async def search_venues(ctx: ToolContext, a: SearchVenuesArgs):
    params: dict[str, str] = {}
    sport_name = None
    if a.sport:
        sid, sport_name = await sport_id_for(ctx, a.sport)
        params["sport"] = sid
    if a.city:
        params["city"] = a.city
    if a.date:
        params["date"] = a.date.isoformat()
    rows = await ctx.dsports.get("/api/v1/venues", token=ctx.token, params=params) or []
    venues = []
    for row in rows[: a.limit]:
        v = row["venue"]
        venues.append({
            "venue_id": v["id"], "name": v["name"], "city": v.get("city"), "address": v.get("address"), "facilities": (v.get("facilities") or [])[:8],
            "opens_at": v.get("opensAt"), "closes_at": v.get("closesAt"), "currency": v.get("currency"),
            "free_slots": row.get("availableSlots"), "lowest_price": row.get("lowestAvailablePrice"),
            "courts": [{"court_id": c["courtId"], "name": c["name"], "free_slots": c.get("availableSlots"), "lowest_price": c.get("lowestAvailablePrice")} for c in row.get("courts", [])],
        })
    return {"sport": sport_name, "city": a.city, "date": a.date.isoformat() if a.date else None, "total": len(rows), "venues": venues}


async def get_court_slots(ctx: ToolContext, a: CourtSlotsArgs):
    detail = await ctx.dsports.get(f"/api/v1/venues/{a.venue_id}", token=ctx.token)
    court = next((c for c in detail.get("courts", []) if c["id"] == str(a.court_id)), None)
    if court is None:
        raise ToolError("NOT_FOUND", "That court could not be found at that venue")
    slots = await ctx.dsports.get(f"/api/v1/venues/{a.venue_id}/courts/{a.court_id}/slots", token=ctx.token, params={"date": a.date.isoformat()}) or []
    zone = _zone(detail["venue"].get("timeZone"))
    free = [s for s in slots if s.get("available")]
    shown = [{"start": s["start"], "end": s["end"], "start_local": local_time(s["start"], zone), "end_local": local_time(s["end"], zone), "price": s.get("price"),
              "available": bool(s.get("available")), "reason": s.get("unavailableReason")} for s in slots][:MAX_SLOTS]
    return {"venue": {"venue_id": detail["venue"]["id"], "name": detail["venue"]["name"], "city": detail["venue"].get("city"), "time_zone": zone.key, "currency": detail["venue"].get("currency")},
            "court": {"court_id": court["id"], "name": court["name"], "slot_minutes": court.get("slotMinutes"), "sports": [{"id": s["id"], "name": s["name"]} for s in court.get("sports", [])]},
            "accepting_bookings": detail.get("acceptingBookings", True), "date": a.date.isoformat(), "free_count": len(free), "total_count": len(slots), "slots": shown}


# ------------------------------------------------------------------------------------------------ cricket facts

async def get_match_summary(ctx: ToolContext, a: MatchSummaryArgs):
    match_id = str(a.match_id) if a.match_id else None
    if match_id is None:
        if ctx.principal is None:
            raise ToolError("AUTH_REQUIRED", "Please sign in so I can find your latest match")
        mine = await ctx.dsports.get("/api/v1/matches", token=ctx.token) or []
        done = [m for m in mine if m.get("status") == "COMPLETED"]
        if not done:
            raise ToolError("NOT_FOUND", "You have no finished match yet")
        match_id = done[0]["id"]
    facts = await ctx.dsports.get(f"/api/v1/matches/{match_id}/summary-facts", token=ctx.token, allow_404=True)
    if facts is None:
        raise ToolError("NOT_FOUND", "That match has not started yet, or it does not exist")
    return {"facts": facts}


async def _own_players(ctx: ToolContext) -> list[dict]:
    if ctx.principal is None:
        return []
    return await ctx.dsports.get("/api/v1/players", token=ctx.token) or []


async def get_player_stats(ctx: ToolContext, a: PlayerStatsArgs):
    if a.player_id is None and not a.name:
        raise ToolError("INVALID_ARGUMENTS", "Tell me the player's name")
    player_id, player_name = (str(a.player_id), None) if a.player_id else (None, None)
    if player_id is None:
        wanted = _norm(a.name or "")
        found: dict[str, str] = {}
        for p in await _own_players(ctx):
            if wanted in _norm(p["name"]):
                found[p["id"]] = p["name"]
        for p in await ctx.dsports.get("/api/v1/public/players", token=ctx.token, params={"name": a.name}) or []:
            found.setdefault(p["id"], p["name"])
        if not found:
            raise ToolError("NOT_FOUND", "I couldn't find a player with that name. Only players of your own teams and players with a public profile can be looked up.")
        exact = [pid for pid, n in found.items() if _norm(n) == wanted]
        if len(found) > 1 and len(exact) != 1:
            return {"candidates": [{"player_id": pid, "name": n} for pid, n in list(found.items())[:5]]}
        player_id = exact[0] if len(exact) == 1 else next(iter(found))
        player_name = found[player_id]
    stats = await ctx.dsports.get(f"/api/v1/players/{player_id}/stats", token=ctx.token, allow_404=True)
    if stats is None:
        raise ToolError("NOT_FOUND", "That player has no finished match yet, so there are no stats to show")
    return {"player_id": player_id, "name": stats.get("name") or player_name, "lines": stats.get("lines", [])}


async def _my_teams(ctx: ToolContext) -> list[dict]:
    return await ctx.dsports.get("/api/v1/teams", token=ctx.token) or []


def _pick_team(teams: list[dict], name: str) -> dict:
    wanted = _norm(name)
    exact = [t for t in teams if _norm(t["name"]) == wanted]
    if len(exact) == 1:
        return exact[0]
    loose = [t for t in teams if wanted in _norm(t["name"])]
    if len(exact) > 1 or len(loose) > 1:
        raise ToolError("AMBIGUOUS", "More than one of your teams matches \"" + name.strip() + "\": " + ", ".join(t["name"] for t in (exact or loose)[:4]) + ". Which one?")
    if not loose:
        inside = sorted((t for t in teams if _norm(t["name"]) in wanted), key=lambda t: len(t["name"]), reverse=True)
        if inside and (len(inside) == 1 or len(inside[0]["name"]) > len(inside[1]["name"])):
            return inside[0]
        raise ToolError("NOT_FOUND", f"I couldn't find a team called \"{name.strip()}\" among your teams")
    return loose[0]


async def get_head_to_head(ctx: ToolContext, a: HeadToHeadArgs):
    teams = await _my_teams(ctx)
    first, second = _pick_team(teams, a.team_a), _pick_team(teams, a.team_b)
    if first["id"] == second["id"]:
        raise ToolError("INVALID_ARGUMENTS", "Choose two different teams")
    return await ctx.dsports.get(f"/api/v1/teams/{first['id']}/head-to-head/{second['id']}", token=ctx.token)


async def get_team_insights(ctx: ToolContext, a: TeamInsightsArgs):
    teams = await _my_teams(ctx)
    if not teams:
        raise ToolError("NOT_FOUND", "You don't have a team yet")
    if a.team:
        team = _pick_team(teams, a.team)
    elif len(teams) == 1:
        team = teams[0]
    else:
        raise ToolError("AMBIGUOUS", "Which team? " + ", ".join(t["name"] for t in teams[:5]))
    return await ctx.dsports.get(f"/api/v1/teams/{team['id']}/insights", token=ctx.token)


def tools() -> list[Tool]:
    return [
        Tool("search_venues", "Find courts and venues, optionally for a sport, a city and a day. Public.", Kind.READ, SearchVenuesArgs, search_venues, requires_auth=False),
        Tool("get_court_slots", "The slots of one court on one day with their price and whether each is free. Public.", Kind.READ, CourtSlotsArgs, get_court_slots, requires_auth=False),
        Tool("get_match_summary", "The verified facts of a started match (result, top performers, best partnership, turning-point over); omit the id for the customer's latest finished match.",
             Kind.READ, MatchSummaryArgs, get_match_summary, requires_auth=False),
        Tool("get_player_stats", "A player's career stats by name (the customer's own players and players with a public profile).", Kind.READ, PlayerStatsArgs, get_player_stats, requires_auth=False),
        Tool("get_head_to_head", "Two of the customer's own teams against each other: finished matches and who won each.", Kind.READ, HeadToHeadArgs, get_head_to_head),
        Tool("get_team_insights", "One of the customer's own teams: record, latest results, top run scorer and wicket taker.", Kind.READ, TeamInsightsArgs, get_team_insights),
    ]
