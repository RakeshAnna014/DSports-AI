"""The assistant's answers about courts and cricket, built from the play tools (Java's numbers) instead of fixed pointers.

Everything here is decided in code on the verified principal and on what the tools returned:
  * a message is parsed with rules (sport, city, day, team and player names, "book 06:00 to 07:00"): no model decides which tool runs or with what;
  * every number and name in an answer comes from a tool result of this turn; a missing value is said to be missing, never filled in;
  * the only model use is to re-word a MATCH SUMMARY, and its text is kept only if every number in it is one of the facts (otherwise the plain text is used);
  * the only write is a court HOLD through `book_court`: a proposal worked out from live slots, a single-use confirmation, an idempotency key. Payment stays with the customer;
  * gear suggestions use a player's stats only when that player's public profile is ON, and always show the reason.
When nothing here applies, the caller falls back to the fixed reply, exactly as before.
"""
from __future__ import annotations

import datetime as dt
import logging
import re
from typing import Any
from zoneinfo import ZoneInfo

from app.agent import templates
from app.agent.orders import _propose
from app.agent.runtime import Runtime
from app.guard.topic_templates import Chip
from app.llm.base import LLMError
from app.tools.play_tools import local_time

log = logging.getLogger(__name__)

# "Today" and "tomorrow" are the customer's own calendar days: India, where DSports operates, until the business sets another zone.
PLAY_ZONE = ZoneInfo("Asia/Kolkata")
_MAX_CHIPS = 6

_MONTHS = {m: i for i, m in enumerate(["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"], 1)}
_WEEKDAYS = {d: i for i, d in enumerate(["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"])}


# ------------------------------------------------------------------------------------------------ parsing

def parse_date(message: str, today: dt.date) -> dt.date | None:
    low = message.lower()
    if m := re.search(r"\b(20\d{2})-(\d{2})-(\d{2})\b", low):
        try:
            return dt.date(int(m[1]), int(m[2]), int(m[3]))
        except ValueError:
            return None
    if "day after tomorrow" in low:
        return today + dt.timedelta(days=2)
    if re.search(r"\btomorrow\b|\bkal\b", low):
        return today + dt.timedelta(days=1)
    if re.search(r"\btoday\b|\baaj\b|\btonight\b", low):
        return today
    if m := re.search(r"\b(\d{1,2})(?:st|nd|rd|th)?\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\b", low):
        return _next_occurrence(int(m[1]), _MONTHS[m[2]], today)
    if m := re.search(r"\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\s+(\d{1,2})(?:st|nd|rd|th)?\b", low):
        return _next_occurrence(int(m[2]), _MONTHS[m[1]], today)
    for name, index in _WEEKDAYS.items():
        if re.search(rf"\b{name}\b", low):
            ahead = (index - today.weekday()) % 7
            return today + dt.timedelta(days=ahead or 7)
    return None


def _next_occurrence(day: int, month: int, today: dt.date) -> dt.date | None:
    for year in (today.year, today.year + 1):
        try:
            candidate = dt.date(year, month, day)
        except ValueError:
            return None
        if candidate >= today:
            return candidate
    return None


_CITY = re.compile(r"\b(?:in|at|near|around)\s+([A-Z][A-Za-z]+(?:\s[A-Z][A-Za-z]+)?)")


def parse_city(message: str) -> str | None:
    m = _CITY.search(message)
    if not m:
        return None
    city = m.group(1).strip()
    return None if city.lower() in {"my", "the", "india"} else city


def parse_sport(message: str, sports: dict[str, str]) -> str | None:
    low = message.lower()
    for name in sorted(sports.values(), key=len, reverse=True):
        if re.search(rf"\b{re.escape(name.lower())}\b", low):
            return name
    return None


_BOOK = re.compile(r"\bbook\b.*?\bon\s+(\d{4}-\d{2}-\d{2})\s+from\s+(\d{1,2}):(\d{2})\s+to\s+(\d{1,2}):(\d{2})", re.I)
_SHOW_SLOTS = re.compile(r"\bslots?\b.*?\b(?:for|of)\s+(.+?)\s+(?:at|in)\s+(.+?)\s+on\s+(\d{4}-\d{2}-\d{2})\b", re.I)
_OWN_BOOKINGS = re.compile(r"\b(my|mere|meri)\s+(bookings?|reservations?)\b|\bcancel\b.*\bbooking\b|\bpay\b.*\bbooking\b", re.I)
_PAYMENT = re.compile(r"\b(pay|payment|refund|cancel)\b", re.I)


# ------------------------------------------------------------------------------------------------ courts

def _state(rt: Runtime) -> dict[str, Any]:
    return rt.conv.slots.setdefault("play", {})


def _money(value: float | None, currency: str | None = "INR") -> str:
    return "price not shown" if value is None else templates.inr(float(value))


def _nice_day(day: dt.date) -> str:
    return day.strftime("%a %d %b %Y")


async def handle_booking(rt: Runtime, message: str) -> bool:
    """Court and venue questions. Returns False to keep the fixed pointer (the customer's own bookings, payments and cancellations stay on their page)."""
    if _OWN_BOOKINGS.search(message) and not _BOOK.search(message):
        return False
    today = dt.datetime.now(PLAY_ZONE).date()
    if m := _BOOK.search(message):
        return await _book(rt, m)
    if m := _SHOW_SLOTS.search(message):
        return await _slots_from_message(rt, m)
    sports = (await rt.services.catalog.taxonomy()).sports
    sport, city, day = parse_sport(message, sports), parse_city(message), parse_date(message, today)
    if _PAYMENT.search(message) and not (sport or city or day):
        return False
    args: dict[str, Any] = {"limit": 5}
    if sport:
        args["sport"] = sport
    if city:
        args["city"] = city
    if day:
        args["date"] = day.isoformat()
    result = await rt.call("search_venues", args)
    if not result.ok:
        rt.turn.text = rt.turn.fallback_text = f"I couldn't search venues: {result.error_message}."
        rt.turn.error_code = result.error_code
        return True
    data = result.data
    venues = data["venues"]
    where = " in " + data["city"] if data.get("city") else ""
    what = (data["sport"] or "court") + " venues"
    if not venues:
        rt.turn.text = rt.turn.fallback_text = f"I couldn't find any {what}{where}" + (f" with a free slot on {_nice_day(day)}" if day else "") + ". Try another day or city."
        rt.turn.suggestions = [Chip("All venues", href="/venues").as_suggestion()]
        rt.turn.play = {"kind": "venues", "venues": [], "sport": data["sport"], "date": data["date"]}
        return True
    lines = []
    for i, v in enumerate(venues, 1):
        extra = ""
        if v["free_slots"] is not None:
            extra = f": {v['free_slots']} free slot{'' if v['free_slots'] == 1 else 's'}" + (f" from {_money(v['lowest_price'])}" if v["lowest_price"] is not None else "")
        lines.append(f"{i}. {v['name']}" + (f" ({v['city']})" if v.get("city") else "") + extra)
    intro = f"I found {len(venues)} {what}{where}" + (f" for {_nice_day(day)}" if day else "") + ":"
    outro = "" if day else "\nWhich day do you want to play? I can then show the free slots."
    rt.turn.text = rt.turn.fallback_text = intro + "\n" + "\n".join(lines) + outro
    rt.turn.play = {"kind": "venues", "sport": data["sport"], "date": data["date"], "venues": venues}
    state = _state(rt)
    state.update({"venues": [{"venue_id": v["venue_id"], "name": v["name"], "courts": v["courts"]} for v in venues], "date": data["date"], "sport": data["sport"]})
    chips: list[dict[str, Any]] = []
    if day:
        for v in venues:
            for c in v["courts"]:
                if (c["free_slots"] or 0) > 0 and len(chips) < _MAX_CHIPS:
                    chips.append(Chip(f"Slots: {c['name']} at {v['name']}", message=f"Show slots for {c['name']} at {v['name']} on {day.isoformat()}").as_suggestion())
    else:
        chips = [Chip("Today", message=f"{(data['sport'] or 'Court')} slots today{where}").as_suggestion(), Chip("Tomorrow", message=f"{(data['sport'] or 'Court')} slots tomorrow{where}").as_suggestion()]
    chips.append(Chip("All venues", href="/venues").as_suggestion())
    rt.turn.suggestions = chips
    return True


async def _slots_from_message(rt: Runtime, m: re.Match[str]) -> bool:
    court_name, venue_name, day = m.group(1).strip().lower(), m.group(2).strip().lower(), m.group(3)
    state = _state(rt)
    for v in state.get("venues", []):
        if v["name"].lower() != venue_name:
            continue
        court = next((c for c in v["courts"] if c["name"].lower() == court_name), None)
        if court:
            return await _show_slots(rt, v["venue_id"], court["court_id"], dt.date.fromisoformat(day))
    rt.turn.text = rt.turn.fallback_text = "I don't have that court in front of me any more. Tell me the sport, city and day and I'll search again."
    return True


async def _show_slots(rt: Runtime, venue_id: str, court_id: str, day: dt.date) -> bool:
    result = await rt.call("get_court_slots", {"venue_id": venue_id, "court_id": court_id, "date": day.isoformat()})
    if not result.ok:
        rt.turn.text = rt.turn.fallback_text = f"I couldn't read the slots: {result.error_message}."
        rt.turn.error_code = result.error_code
        return True
    d = result.data
    court, venue = d["court"], d["venue"]
    state = _state(rt)
    state["slots"] = {"venue_id": venue["venue_id"], "court_id": court["court_id"], "date": d["date"], "time_zone": venue["time_zone"], "court": court["name"], "venue": venue["name"],
                      "sports": court["sports"], "sport_name": state.get("sport")}
    free = [s for s in d["slots"] if s["available"]]
    head = f"{court['name']} at {venue['name']} on {_nice_day(day)}: {d['free_count']} of {d['total_count']} slots are free."
    if not d["accepting_bookings"]:
        head += " This venue is not taking bookings right now."
    lines = [f"- {s['start_local']} to {s['end_local']}: {_money(s['price'])}" + ("" if s["available"] else f" (taken{': ' + s['reason'].lower().replace('_', ' ') if s['reason'] else ''})") for s in d["slots"]]
    rt.turn.text = rt.turn.fallback_text = head + ("\n" + "\n".join(lines) if lines else "") + ("\nTell me which slot to hold." if free else "")
    rt.turn.play = {"kind": "slots", **d}
    rt.turn.suggestions = [Chip(f"Book {s['start_local']}-{s['end_local']}", message=f"Book {court['name']} on {d['date']} from {s['start_local']} to {s['end_local']}").as_suggestion()
                           for s in free[:_MAX_CHIPS]] + [Chip("All venues", href="/venues").as_suggestion()]
    return True


async def _book(rt: Runtime, m: re.Match[str]) -> bool:
    state = _state(rt).get("slots")
    if rt.principal is None:
        rt.turn.text = rt.turn.fallback_text = "Please sign in to book a court. I can still show you venues and free slots without an account."
        rt.turn.suggestions = [Chip("Courts and venues", href="/venues").as_suggestion()]
        return True
    if not state or state["date"] != m.group(1):
        rt.turn.text = rt.turn.fallback_text = "Which court and day do you mean? Ask me for the slots of a court first, then pick one."
        return True
    zone = ZoneInfo(state["time_zone"])
    day = dt.date.fromisoformat(m.group(1))
    try:
        start = dt.datetime.combine(day, dt.time(int(m.group(2)), int(m.group(3))), zone)
        end = dt.datetime.combine(day, dt.time(int(m.group(4)), int(m.group(5))), zone)
    except ValueError:
        rt.turn.text = rt.turn.fallback_text = "Those times don't look right. Pick one of the slots I listed."
        return True
    sport = next((s for s in state["sports"] if (state.get("sport_name") or "").lower() == s["name"].lower()), state["sports"][0] if len(state["sports"]) == 1 else None)
    if sport is None:
        names = ", ".join(s["name"] for s in state["sports"])
        rt.turn.text = rt.turn.fallback_text = f"Which sport is this booking for? This court offers: {names}."
        return True
    await _propose(rt, "book_court", {"venue_id": state["venue_id"], "court_id": state["court_id"], "sport_id": sport["id"],
                                     "start_at": start.isoformat(), "end_at": end.isoformat()})
    return True


def book_outcome_text(r: dict[str, Any]) -> str:
    until = f" The hold runs until {r['held_until']}." if r.get("held_until") else ""
    return (f"Your slot is held: {r.get('court_name')} at {r.get('venue_name')}, booking {r.get('booking_number')} ({r.get('status')}), {_money(r.get('price'), r.get('currency'))}.{until} "
            f"{r.get('next_step')}")


# ------------------------------------------------------------------------------------------------ cricket facts

_SUMMARY = re.compile(r"\b(summar(y|ise|ize)|recap|match report|how did (the|my|our|that|last)\b.*\b(match|game) go|(last|latest|recent) (match|game)|who won (my|the|our) (last|latest|recent))\b", re.I)
_H2H = re.compile(r"head[ -]?to[ -]?head|\bh2h\b|\brecord (of|between)\b.*\b(vs|against|and)\b|\b(.+?)\s+(?:vs\.?|versus|against)\s+(.+)", re.I)
_BETWEEN = re.compile(r"between\s+(.+?)\s+and\s+(.+?)(?:[?.!]|$)", re.I)
_VS = re.compile(r"(?:head[ -]?to[ -]?head(?: record)?(?: of| for)?\s*)?([A-Za-z][A-Za-z0-9' -]{0,40}?)\s+(?:vs\.?|versus|against)\s+([A-Za-z][A-Za-z0-9' -]{0,40}?)(?:[?.!]|$| head)", re.I)
_TEAM_INSIGHT = re.compile(r"\b(team (record|stats|statistics|form|insights?)|how (is|are|has|have|did)\b.*\bteam\b|my team'?s? (record|form|results?)|how('?s| is) (my|our) team)\b", re.I)
_PLAYER_STATS = re.compile(r"\b(stats|statistics|career|average|strike rate|runs|wickets|how many (runs|wickets|sixes))\b", re.I)
_PLAYER_NAME = re.compile(r"\b(?:of|for|by|did|has|is|about)\s+([A-Z][A-Za-z'.-]+(?:\s+[A-Z][A-Za-z'.-]+){0,2})")
_GEAR = re.compile(r"\b(what|which|suggest|recommend|pick)\b.*\b(gear|bat|equipment|kit)\b.*\b(for (my|me|my game|my style)|based on|suit)", re.I)
_MY = re.compile(r"\b(my|mera|meri|mere)\b", re.I)


def is_cricket_data_question(message: str) -> bool:
    return bool(_SUMMARY.search(message) or _H2H.search(message) or _TEAM_INSIGHT.search(message) or _GEAR.search(message)
                or (_PLAYER_STATS.search(message) and (_PLAYER_NAME.search(message) or _MY.search(message))))


async def handle_cricket(rt: Runtime, message: str) -> bool:
    if _GEAR.search(message):
        return await gear_suggestions(rt)
    if _SUMMARY.search(message):
        return await match_summary(rt, message)
    if m := (_BETWEEN.search(message) or _VS.search(message)):
        if re.search(r"head[ -]?to[ -]?head|\bh2h\b|record|vs\.?|versus|against", message, re.I):
            return await head_to_head(rt, m.group(1).strip(" ,"), m.group(2).strip(" ,"))
    if _TEAM_INSIGHT.search(message):
        return await team_insights(rt, message)
    if _PLAYER_STATS.search(message):
        return await player_stats(rt, message)
    return False


def _need_sign_in(rt: Runtime, what: str) -> bool:
    if rt.principal is not None:
        return False
    rt.turn.text = rt.turn.fallback_text = f"Please sign in to see {what}."
    rt.turn.suggestions = [Chip("Live matches", href="/live").as_suggestion(), Chip("Tournaments", href="/tournaments").as_suggestion()]
    return True


def _numbers(value: Any, out: set[str]) -> None:
    """Every number that appears in a facts structure, as the text a person would write it (22, 2.0, 11.5 ...)."""
    if isinstance(value, bool) or value is None:
        return
    if isinstance(value, (int, float)):
        out.add(_canon(str(value)))
    elif isinstance(value, str):
        out.update(_canon(n) for n in re.findall(r"\d+(?:\.\d+)?", value))
    elif isinstance(value, dict):
        for v in value.values():
            _numbers(v, out)
    elif isinstance(value, list):
        for v in value:
            _numbers(v, out)


def _canon(number: str) -> str:
    return str(float(number)).rstrip("0").rstrip(".") if "." in number else str(int(number))


def grounded(text: str, facts: Any) -> bool:
    """True when every number in the text is one of the facts (a rewording may reorder and shorten, never add a number)."""
    allowed: set[str] = set()
    _numbers(facts, allowed)
    return all(_canon(n) in allowed for n in re.findall(r"\d+(?:\.\d+)?", text))


def summary_text(f: dict[str, Any]) -> str:
    parts = [f"{f['teamA']} v {f['teamB']}" + (f" in {f['city']}" if f.get("city") else "") + f" ({f['overs']} overs a side)."]
    if f.get("resultText"):
        parts.append(f["resultText"] + ".")
    for i in f.get("innings", []):
        parts.append(f"{i['battingTeam']}: {i['runs']}/{i['wickets']} in {i['overs']} overs.")
    if f.get("topBatters"):
        b = f["topBatters"][0]
        parts.append(f"Top scorer: {b['name']} ({b['team']}) with {b['runs']} off {b['balls']} balls" + (f", {b['sixes']} sixes" if b.get("sixes") else "") + ".")
    if f.get("topBowlers"):
        w = f["topBowlers"][0]
        parts.append(f"Best bowling: {w['name']} ({w['team']}), {w['wickets']} for {w['runs']}.")
    if f.get("bestPartnership"):
        p = f["bestPartnership"]
        parts.append(f"Biggest partnership: {p['batterA']} and {p['batterB']} added {p['runs']} runs off {p['balls']} balls" + (" and were not out" if p.get("unbroken") else "") + ".")
    if f.get("turningPoint"):
        t = f["turningPoint"]
        parts.append(f"Turning point: over {t['over']} of innings {t['innings']} went for {t['runs']} runs" + (f" and {t['wickets']} wicket{'' if t['wickets'] == 1 else 's'}" if t["wickets"] else "") + (f", bowled by {t['bowler']}" if t.get("bowler") else "") + ".")
    return " ".join(parts)


async def match_summary(rt: Runtime, message: str) -> bool:
    if _need_sign_in(rt, "your latest match") :
        return True
    result = await rt.call("get_match_summary", {})
    if not result.ok:
        rt.turn.text = rt.turn.fallback_text = f"I couldn't summarise a match: {result.error_message}."
        rt.turn.error_code = result.error_code
        return True
    facts = result.data["facts"]
    _state(rt)["last_match_id"] = facts["matchId"]
    plain = summary_text(facts)
    rt.turn.text = rt.turn.fallback_text = plain
    rt.turn.play = {"kind": "match_summary", "facts": facts}
    rt.turn.extra_facts.append(facts)
    rt.turn.suggestions = [Chip("Open the scorecard", href=f"/m/{facts['matchId']}").as_suggestion(), Chip("My matches", href="/matches").as_suggestion()]
    if rt.llm_available:
        import json
        prompt = ("Re-word these verified cricket match facts as a short, friendly match report of at most 5 sentences. Use ONLY the facts. Do not add any number, name, player or event that is not in them, "
                  "do not guess, and do not give opinions about the future. Facts (JSON):\n" + json.dumps(facts, ensure_ascii=False))
        try:
            reply = await rt.ask(prompt, tier="reasoning", intent="match_summary", max_tokens=300)
            text = (reply.text or "").strip()
        except LLMError:
            text = ""
        if text and grounded(text, facts):
            rt.turn.text, rt.turn.message_source = text, "ai"
            rt.turn.disclaimers.append("Written by AI from the verified match facts shown in the scorecard.")
        elif text:
            rt.turn.grounding = {"match_summary": "model text dropped: it contained a number that is not in the facts"}
    return True


async def head_to_head(rt: Runtime, a: str, b: str) -> bool:
    if _need_sign_in(rt, "head to head records"):
        return True
    result = await rt.call("get_head_to_head", {"team_a": a, "team_b": b})
    if not result.ok:
        rt.turn.text = rt.turn.fallback_text = f"I couldn't work that out: {result.error_message}."
        rt.turn.error_code = result.error_code
        return True
    d = result.data
    if d["played"] == 0:
        text = f"{d['teamA']['name']} and {d['teamB']['name']} have not finished a match against each other yet."
    else:
        text = (f"{d['teamA']['name']} v {d['teamB']['name']}: {d['played']} finished match{'' if d['played'] == 1 else 'es'}. {d['teamA']['name']} won {d['teamAWins']}, "
                f"{d['teamB']['name']} won {d['teamBWins']}" + (f", {d['ties']} tied" if d["ties"] else "") + (f", {d['noResults']} with no result" if d["noResults"] else "") + ".")
        if d["meetings"]:
            m = d["meetings"][0]
            text += f" Latest: {m['text']}."
    rt.turn.text = rt.turn.fallback_text = text
    rt.turn.play = {"kind": "head_to_head", **d}
    rt.turn.extra_facts.append(d)
    return True


async def team_insights(rt: Runtime, message: str) -> bool:
    if _need_sign_in(rt, "your team's record"):
        return True
    name = None
    if m := re.search(r"\b(?:of|for)\s+(?:team\s+)?([A-Z][A-Za-z0-9' -]{1,40})", message):
        name = m.group(1).strip(" ?.")
    result = await rt.call("get_team_insights", {"team": name} if name else {})
    if not result.ok:
        rt.turn.text = rt.turn.fallback_text = f"I couldn't read your team's record: {result.error_message}."
        rt.turn.error_code = result.error_code
        return True
    d = result.data
    parts = [f"{d['team']['name']}: played {d['played']}, won {d['won']}, lost {d['lost']}" + (f", tied {d['tied']}" if d["tied"] else "") + (f", no result {d['noResult']}" if d["noResult"] else "") + "."]
    if d["recent"]:
        parts.append("Latest: " + d["recent"][0]["text"] + f" ({d['recent'][0]['outcome'].replace('_', ' ').lower()} against {d['recent'][0]['opponent']}).")
    if d.get("topRunScorer"):
        parts.append(f"Most runs: {d['topRunScorer']['name']} with {d['topRunScorer']['value']}.")
    if d.get("topWicketTaker"):
        parts.append(f"Most wickets: {d['topWicketTaker']['name']} with {d['topWicketTaker']['value']}.")
    rt.turn.text = rt.turn.fallback_text = " ".join(parts)
    rt.turn.play = {"kind": "team_insights", **d}
    rt.turn.extra_facts.append(d)
    return True


def _batting_line(line: dict[str, Any]) -> str | None:
    b = line.get("batting")
    if not b or not b.get("innings"):
        return None
    out = f"{b['runs']} runs in {b['innings']} innings (highest {b['highest']}{'*' if b.get('highestNotOut') else ''})"
    if b.get("average") is not None:
        out += f", average {b['average']}"
    if b.get("strikeRate") is not None:
        out += f", strike rate {b['strikeRate']}"
    return out + f", {b['fours']} fours, {b['sixes']} sixes"


def _bowling_line(line: dict[str, Any]) -> str | None:
    w = line.get("bowling")
    if not w or not w.get("innings"):
        return None
    out = f"{w['wickets']} wickets for {w['runs']} runs in {w['overs']} overs"
    if w.get("economy") is not None:
        out += f", economy {w['economy']}"
    return out


async def player_stats(rt: Runtime, message: str) -> bool:
    name = None
    if m := _PLAYER_NAME.search(message):
        name = m.group(1).strip()
    own = False
    if name is None and _MY.search(message):
        own = True
        if _need_sign_in(rt, "your stats"):
            return True
        players = await rt.services.dsports.get("/api/v1/players", token=rt.ctx.token) or []
        mine = [p for p in players if p.get("linked") and p.get("mine")]
        if len(mine) != 1:
            rt.turn.text = rt.turn.fallback_text = "Tell me the name of the player whose stats you want, as it is written in your team."
            return True
        name = mine[0]["name"]
    if name is None:
        rt.turn.text = rt.turn.fallback_text = "Whose stats would you like? Tell me the player's name."
        return True
    result = await rt.call("get_player_stats", {"name": name})
    if not result.ok:
        rt.turn.text = rt.turn.fallback_text = f"I couldn't find stats: {result.error_message}."
        rt.turn.error_code = result.error_code
        return True
    d = result.data
    if "candidates" in d:
        rt.turn.text = rt.turn.fallback_text = "Which player do you mean? " + ", ".join(c["name"] for c in d["candidates"]) + "."
        rt.turn.suggestions = [Chip(c["name"], message=f"Stats of {c['name']}").as_suggestion() for c in d["candidates"][:_MAX_CHIPS]]
        return True
    lines = []
    for line in d["lines"]:
        label = "tennis ball" if line.get("ballType") == "TENNIS" else "leather ball"
        bits = [x for x in (_batting_line(line), _bowling_line(line)) if x]
        lines.append(f"{d['name']} ({label}, {line['matches']} match{'' if line['matches'] == 1 else 'es'}): " + ("; ".join(bits) if bits else "no batting or bowling yet") + ".")
    rt.turn.text = rt.turn.fallback_text = "\n".join(lines) or f"{d['name']} has no stats yet."
    rt.turn.play = {"kind": "player_stats", **d, "own": own}
    rt.turn.extra_facts.append(d)
    rt.turn.suggestions = [Chip("Open the stats page", href=f"/p/{d['player_id']}").as_suggestion()]
    return True


# ------------------------------------------------------------------------------------------------ gear from play data

POWER_SIX_SHARE = 0.10          # sixes per ball faced at or above this: a power hitter
POWER_STRIKE_RATE = 130         # or a strike rate at or above this
MIN_BALLS = 30                  # fewer balls faced than this is not enough to say anything about a style


def batting_style(line: dict[str, Any]) -> dict[str, Any] | None:
    """The style the numbers show, with the numbers that show it, or None when there is too little to go on. Pure code: no model, no guess."""
    b = line.get("batting") or {}
    balls = b.get("balls") or 0
    if balls < MIN_BALLS:
        return None
    sr = b["runs"] * 100 / balls
    six_share = (b.get("sixes") or 0) / balls
    power = six_share >= POWER_SIX_SHARE or sr >= POWER_STRIKE_RATE
    return {"style": "power" if power else "steady", "balls": balls, "runs": b["runs"], "sixes": b.get("sixes") or 0, "strike_rate": round(sr, 1), "six_share_pct": round(six_share * 100, 1)}


async def gear_suggestions(rt: Runtime) -> bool:
    if _need_sign_in(rt, "gear picked for your game"):
        return True
    players = await rt.services.dsports.get("/api/v1/players", token=rt.ctx.token) or []
    mine = [p for p in players if p.get("linked") and p.get("mine")]
    if len(mine) != 1:
        rt.turn.text = rt.turn.fallback_text = ("I can pick gear from your own play stats once your player profile is linked to your account. Until then, tell me how you play "
                                                "(for example: a power hitter, tennis ball) and I'll search.")
        rt.turn.suggestions = [Chip("Find a cricket bat", message="Show me cricket bats").as_suggestion(), Chip("My players", href="/players").as_suggestion()]
        return True
    player = mine[0]
    if not player.get("publicProfile"):
        rt.turn.text = rt.turn.fallback_text = ("Your player profile is hidden, so I don't use your play stats for suggestions. You can turn your public profile on in your player settings, "
                                                "or tell me how you play and I'll search from that.")
        rt.turn.suggestions = [Chip("My players", href="/players").as_suggestion(), Chip("Find a cricket bat", message="Show me cricket bats").as_suggestion()]
        return True
    stats = await rt.call("get_player_stats", {"player_id": player["id"]})
    if not stats.ok:
        rt.turn.text = rt.turn.fallback_text = f"I can't pick gear from your stats yet: {stats.error_message}."
        return True
    lines = [l for l in stats.data["lines"] if batting_style(l)]
    if not lines:
        rt.turn.text = rt.turn.fallback_text = f"There isn't enough batting data yet (at least {MIN_BALLS} balls faced in one ball type) to say anything about your style. Tell me how you play and I'll search."
        return True
    line = max(lines, key=lambda l: l["batting"]["balls"])
    style = batting_style(line)
    ball = "tennis ball" if line["ballType"] == "TENNIS" else "leather ball"
    args = {"category": "Bat", "sport": "Cricket", "query": f"cricket bat for a {style['style']} batter, {ball}", "limit": 4, "in_stock_only": True}
    if style["style"] == "power":
        args["weight_pref"] = "heavy"
    search = await rt.call("search_products", args)
    reason = (f"Because your stats ({ball}) show a {'power' if style['style'] == 'power' else 'steady'} style: {style['runs']} runs off {style['balls']} balls, "
              f"a strike rate of {style['strike_rate']} and {style['sixes']} sixes ({style['six_share_pct']}% of the balls you faced).")
    rt.turn.play = {"kind": "gear", "reason": reason, "style": style, "ball_type": line["ballType"]}
    rt.turn.extra_facts.append(style)
    if search.ok and search.data["products"]:
        rt.turn.products = search.data["products"]
        rt.turn.text = rt.turn.fallback_text = f"{reason} Here are bats that suit it" + (", on the heavier side" if style["style"] == "power" else "") + ". Prices and stock are live from DSports."
    else:
        rt.turn.text = rt.turn.fallback_text = f"{reason} I couldn't find a matching bat in stock right now."
    return True
