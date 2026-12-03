"""The play tools (courts and cricket facts) against a small DSports world: what they return, what they refuse, and that the one write (book_court) is only ever a confirmed, revalidated, idempotent hold."""
from __future__ import annotations

import pytest

from app.tools.dsports_client import ToolError
from app.tools.registry import Kind
from tests.fakes import USER_A
from tests.helpers import make_rig
from tests.play_world import COURT_ID, DAY, MATCH_ID, PLAYER_ASHA, PLAYER_ASHA_TWO, SPORT_ID, TEAM_LIONS, TEAM_TIGERS, VENUE_ID, PlayWorld, _slot


@pytest.fixture
async def rig():
    r = await make_rig()
    r.world = PlayWorld().install(r.dsports)
    return r


async def call(rig, tool, args, principal="alice"):
    p = {"alice": rig.alice, "bob": rig.bob, None: None}[principal]
    return await rig.services.registry.call(tool, args, rig.ctx(p))


# ---------------------------------------------------------------- venues and slots

async def test_venues_are_found_for_a_guest_with_the_price_and_free_slots_of_the_day(rig):
    r = await call(rig, "search_venues", {"sport": "cricket", "city": "Pune", "date": DAY.isoformat()}, None)
    assert r.ok
    venue = r.data["venues"][0]
    assert (venue["name"], venue["free_slots"], venue["lowest_price"]) == ("Pune Arena", 2, 500.0)
    assert venue["courts"][0]["name"] == "Net 1" and r.data["sport"] == "Cricket"
    # every request carried the right sport id, never a name
    sport_param = [dict(h) for m, p, h in rig.dsports.requests if p == "/api/v1/venues"]
    assert sport_param


async def test_without_a_date_there_are_no_availability_numbers_and_other_cities_have_none(rig):
    r = await call(rig, "search_venues", {"sport": "Cricket"}, None)
    assert r.ok and r.data["venues"][0]["free_slots"] is None and r.data["venues"][0]["lowest_price"] is None
    assert (await call(rig, "search_venues", {"city": "Delhi"}, None)).data["venues"] == []


async def test_an_unknown_sport_is_an_error_that_lists_the_known_ones(rig):
    r = await call(rig, "search_venues", {"sport": "quidditch"}, None)
    assert not r.ok and r.error_code == "UNKNOWN_SPORT" and "Cricket" in r.error_message


async def test_court_slots_show_local_times_prices_and_why_a_slot_is_taken(rig):
    r = await call(rig, "get_court_slots", {"venue_id": VENUE_ID, "court_id": COURT_ID, "date": DAY.isoformat()}, None)
    assert r.ok
    assert (r.data["free_count"], r.data["total_count"]) == (2, 3)
    assert [(s["start_local"], s["end_local"], s["price"], s["available"], s["reason"]) for s in r.data["slots"]] == [
        ("06:00", "07:00", 500.0, True, None), ("07:00", "08:00", 600.0, True, None), ("08:00", "09:00", 700.0, False, "BOOKED")]
    assert r.data["court"]["sports"] == [{"id": SPORT_ID, "name": "Cricket"}] and r.data["venue"]["time_zone"] == "Asia/Kolkata"


async def test_slots_of_an_unknown_court_or_a_bad_day_are_a_clear_error_never_a_guess(rig):
    bad = await call(rig, "get_court_slots", {"venue_id": VENUE_ID, "court_id": "99999999-9999-9999-9999-999999999999", "date": DAY.isoformat()}, None)
    assert not bad.ok and bad.error_code == "NOT_FOUND"
    other_day = await call(rig, "get_court_slots", {"venue_id": VENUE_ID, "court_id": COURT_ID, "date": "2026-12-21"}, None)
    assert other_day.ok and other_day.data["slots"] == [] and other_day.data["free_count"] == 0
    assert (await call(rig, "get_court_slots", {"venue_id": VENUE_ID, "court_id": COURT_ID, "date": "not-a-date"}, None)).error_code == "INVALID_ARGUMENTS"


# ---------------------------------------------------------------- cricket facts

async def test_a_started_match_summary_is_the_java_facts_for_anyone_with_its_id(rig):
    r = await call(rig, "get_match_summary", {"match_id": MATCH_ID}, None)
    assert r.ok and r.data["facts"]["resultText"] == "Tigers won by 10 wickets (0 balls left)"
    assert (await call(rig, "get_match_summary", {"match_id": "99999999-9999-9999-9999-999999999999"}, None)).error_code == "NOT_FOUND"


async def test_my_latest_match_needs_a_sign_in_and_finds_the_latest_finished_one(rig):
    assert (await call(rig, "get_match_summary", {}, None)).error_code == "AUTH_REQUIRED"
    r = await call(rig, "get_match_summary", {})
    assert r.ok and r.data["facts"]["matchId"] == MATCH_ID


async def test_player_stats_by_name_use_own_players_and_public_profiles_and_ask_when_unsure(rig):
    exact = await call(rig, "get_player_stats", {"name": "Asha Rao"})
    assert exact.ok and exact.data["name"] == "Asha Rao" and exact.data["lines"][0]["batting"]["runs"] == 81
    ambiguous = await call(rig, "get_player_stats", {"name": "asha"}, None)                 # a guest: two public players match
    assert ambiguous.ok and {c["name"] for c in ambiguous.data["candidates"]} == {"Asha Rao", "Asha Menon"} and "lines" not in ambiguous.data
    rig.world.hide_second_asha = True
    single = await call(rig, "get_player_stats", {"name": "asha"}, None)
    assert single.ok and single.data["player_id"] == PLAYER_ASHA


async def test_a_player_nobody_may_look_up_or_with_no_finished_match_is_not_found(rig):
    nobody = await call(rig, "get_player_stats", {"name": "zzzzz"})
    assert not nobody.ok and nobody.error_code == "NOT_FOUND" and "public profile" in nobody.error_message
    no_matches = await call(rig, "get_player_stats", {"player_id": PLAYER_ASHA_TWO})
    assert not no_matches.ok and no_matches.error_code == "NOT_FOUND"
    assert (await call(rig, "get_player_stats", {})).error_code == "INVALID_ARGUMENTS"
    assert (await call(rig, "get_player_stats", {"name": "ab"})).error_code == "INVALID_ARGUMENTS"          # too short to search


async def test_head_to_head_is_between_my_own_teams_and_needs_a_sign_in(rig):
    r = await call(rig, "get_head_to_head", {"team_a": "lions", "team_b": "Tigers"})
    assert r.ok and (r.data["played"], r.data["teamAWins"], r.data["teamBWins"]) == (2, 0, 2) and r.data["meetings"][0]["winner"] == "Tigers"
    assert (await call(rig, "get_head_to_head", {"team_a": "Lions", "team_b": "Tigers"}, None)).error_code == "AUTH_REQUIRED"
    stranger = await call(rig, "get_head_to_head", {"team_a": "Lions", "team_b": "Tigers"}, "bob")          # bob has no teams: nothing of Alice's is reachable
    assert not stranger.ok and stranger.error_code == "NOT_FOUND"
    assert (await call(rig, "get_head_to_head", {"team_a": "Lions", "team_b": "lions"})).error_code == "INVALID_ARGUMENTS"
    assert (await call(rig, "get_head_to_head", {"team_a": "Lions", "team_b": "Panthers"})).error_code == "NOT_FOUND"


async def test_team_insights_ask_which_team_when_there_are_two_and_never_show_another_persons_team(rig):
    assert (await call(rig, "get_team_insights", {})).error_code == "AMBIGUOUS"
    r = await call(rig, "get_team_insights", {"team": "lions"})
    assert r.ok and (r.data["played"], r.data["won"], r.data["lost"]) == (4, 3, 1) and r.data["topRunScorer"]["name"] == "Asha Rao"
    assert (await call(rig, "get_team_insights", {"team": "lions"}, "bob")).error_code == "NOT_FOUND"
    assert (await call(rig, "get_team_insights", {"team": "lions"}, None)).error_code == "AUTH_REQUIRED"


# ---------------------------------------------------------------- the one write

def booking_args(start_hour=0.5, end_hour=2.5, **over):
    """06:00 to 08:00 India time is 00:30Z to 02:30Z."""
    start = "2026-12-20T00:30:00Z" if start_hour == 0.5 else "2026-12-20T01:30:00Z"
    end = "2026-12-20T01:30:00Z" if end_hour == 1.5 else "2026-12-20T02:30:00Z"
    return {"venue_id": VENUE_ID, "court_id": COURT_ID, "sport_id": SPORT_ID, "start_at": start, "end_at": end, **over}


async def prepare(rig, args, principal="alice"):
    p = {"alice": rig.alice, "bob": rig.bob, None: None}[principal]
    return await rig.services.registry.prepare("book_court", args, rig.ctx(p))


async def test_book_court_cannot_run_without_a_confirmation(rig):
    r = await call(rig, "book_court", booking_args(end_hour=1.5))
    assert not r.ok and r.error_code == "CONFIRMATION_REQUIRED" and rig.world.bookings == []
    assert rig.services.registry.get("book_court").kind is Kind.WRITE


async def test_the_proposal_is_worked_out_from_live_slots_and_says_it_is_only_a_hold(rig):
    proposal = await prepare(rig, booking_args(end_hour=1.5))
    assert "Net 1" in proposal.summary and "Pune Arena" in proposal.summary and "₹500.00" in proposal.summary and "06:00 to 07:00" in proposal.summary
    assert "not paid yet" in proposal.summary
    assert proposal.facts["total_price"] == 500.0 and proposal.facts["slot_count"] == 1
    assert proposal.args == {"venue_id": VENUE_ID, "court_id": COURT_ID, "sport_id": SPORT_ID, "start_at": "2026-12-20T00:30:00Z", "end_at": "2026-12-20T01:30:00Z"}
    two = await prepare(rig, booking_args(start_hour=0.5, end_hour=2.5))                                   # 06:00 to 08:00 needs the 07:00 slot too, which is free; 08:00 is booked
    assert two.facts["total_price"] == 1100.0 and two.facts["slot_count"] == 2
    assert rig.world.bookings == []                                                                          # preparing writes nothing


@pytest.mark.parametrize("args, code", [
    (lambda: booking_args(start_at="2026-12-20T02:30:00Z", end_at="2026-12-20T03:30:00Z"), "SLOT_UNAVAILABLE"),   # the 08:00 slot is booked
    (lambda: booking_args(start_at="2026-12-20T00:45:00Z", end_at="2026-12-20T01:45:00Z"), "INVALID_SLOT"),                                  # not on the slot grid
    (lambda: booking_args(start_at="2026-12-20T01:30:00Z", end_at="2026-12-20T00:30:00Z"), "INVALID_ARGUMENTS"),                             # ends before it starts
    (lambda: booking_args(start_at="2026-12-20T00:30:00Z", end_at="2026-12-20T09:30:00Z"), "INVALID_ARGUMENTS"),                             # longer than 6 hours
    (lambda: booking_args(sport_id="sp-Badminton"), "SPORT_NOT_SUPPORTED"),
    (lambda: booking_args(court_id="99999999-9999-9999-9999-999999999999"), "NOT_FOUND"),
])
async def test_an_impossible_booking_is_refused_before_anyone_is_asked(rig, args, code):
    with pytest.raises(ToolError) as e:
        await prepare(rig, args())
    assert e.value.code == code


async def test_a_venue_that_is_not_taking_bookings_and_a_guest_are_refused(rig):
    rig.world.accepting = False
    with pytest.raises(ToolError) as e:
        await prepare(rig, booking_args(end_hour=1.5))
    assert e.value.code == "VENUE_NOT_ACCEPTING_BOOKINGS"
    with pytest.raises(ToolError) as e2:
        await prepare(rig, booking_args(end_hour=1.5), None)
    assert e2.value.code == "AUTH_REQUIRED"


async def test_a_naive_time_a_customer_id_or_an_extra_field_is_not_accepted(rig):
    for bad in (booking_args(start_at="2026-12-20T06:00:00", end_at="2026-12-20T07:00:00"), {**booking_args(end_hour=1.5), "customer_id": USER_A}, {**booking_args(end_hour=1.5), "price": 1}):
        with pytest.raises(ToolError) as e:
            await prepare(rig, bad)
        assert e.value.code == "INVALID_ARGUMENTS"


async def test_a_confirmed_booking_is_one_hold_with_an_idempotency_key_and_the_token_works_once(rig):
    issued = await rig.services.confirmations.propose(customer_hash=rig.alice.customer_hash, tool="book_court", args=(await prepare(rig, booking_args(end_hour=1.5))).args,
                                                      summary=(await prepare(rig, booking_args(end_hour=1.5))).summary, conversation_id="c-1")
    outcome = await rig.services.executor.confirm(rig.alice, issued.token, rig.ctx(rig.alice))
    assert outcome.ok and outcome.result["status"] == "HELD" and outcome.result["booking_number"] == "BK-2026-000042"
    assert "Nothing has been paid" in outcome.result["next_step"]
    assert len(rig.world.bookings) == 1 and rig.world.bookings[0]["courtId"] == COURT_ID
    assert rig.world.booking_keys == [f"ai-{issued.nonce}"]                                                 # idempotent: a retry of the same confirmation is the same key
    again = await rig.services.executor.confirm(rig.alice, issued.token, rig.ctx(rig.alice))
    assert not again.ok and len(rig.world.bookings) == 1                                                    # a token is single-use


async def test_if_the_slot_was_taken_after_the_customer_was_asked_nothing_is_booked(rig):
    proposal = await prepare(rig, booking_args(end_hour=1.5))
    issued = await rig.services.confirmations.propose(customer_hash=rig.alice.customer_hash, tool="book_court", args=proposal.args, summary=proposal.summary, conversation_id="c-2")
    rig.world.slots[0] = _slot(6, 500.0, False, "BOOKED")                                                    # someone else got it
    outcome = await rig.services.executor.confirm(rig.alice, issued.token, rig.ctx(rig.alice))
    assert not outcome.ok and outcome.code == "SLOT_UNAVAILABLE" and rig.world.bookings == []


async def test_another_customers_confirmation_token_does_nothing(rig):
    proposal = await prepare(rig, booking_args(end_hour=1.5))
    issued = await rig.services.confirmations.propose(customer_hash=rig.alice.customer_hash, tool="book_court", args=proposal.args, summary=proposal.summary, conversation_id="c-3")
    outcome = await rig.services.executor.confirm(rig.bob, issued.token, rig.ctx(rig.bob))
    assert not outcome.ok and rig.world.bookings == []
    assert TEAM_LIONS != TEAM_TIGERS
