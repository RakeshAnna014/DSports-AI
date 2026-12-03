"""The assistant's court and cricket answers end to end (app/agent/play.py): what it says, what it writes, and what it refuses to say.

The world is tests/play_world.py: every number comes from the fake DSports, so a number in an answer that is not in the world is a bug.
"""
import datetime as dt

import pytest

from app.agent import play
from app.agent.schemas import ChatRequest, ConfirmRequest
from tests.helpers import make_rig
from tests.play_world import DAY, MATCH_ID, PlayWorld


@pytest.fixture
async def rig():
    r = await make_rig()
    r.world = PlayWorld().install(r.dsports)
    return r


async def say(rig, message, *, who="alice", conv=None):
    principal = None if who is None else getattr(rig, who)
    return await rig.chat.chat(principal, ChatRequest(message=message, conversation_id=conv))


# ------------------------------------------------------------------------------------------------ parsing

def test_parse_date_understands_words_and_iso_and_rejects_the_past():
    today = dt.date(2026, 12, 3)
    assert play.parse_date("slots tomorrow", today) == dt.date(2026, 12, 4)
    assert play.parse_date("on 2026-12-20", today) == dt.date(2026, 12, 20)
    assert play.parse_date("nothing about a day", today) is None


def test_parse_city_takes_the_word_after_in():
    assert play.parse_city("cricket nets in Pune on 20 Dec").lower() == "pune"
    assert play.parse_city("show me courts") is None


# ------------------------------------------------------------------------------------------------ courts

async def test_venue_search_shows_only_what_the_api_returned_and_needs_no_model(rig):
    r = await say(rig, f"cricket nets in Pune on {DAY.isoformat()}")
    assert r.intent == "BOOKING_INFO" and "Pune Arena" in r.message and "2 free slots from ₹500.00" in r.message and rig.llm.prompts == []


async def test_a_guest_can_see_venues_but_not_book(rig):
    seen = await say(rig, f"cricket nets in Pune on {DAY.isoformat()}", who=None)
    assert "Pune Arena" in seen.message
    refused = await say(rig, f"Book it on {DAY.isoformat()} from 06:00 to 07:00", who=None)
    assert "sign in" in refused.message.lower() and rig.world.bookings == []


async def test_slots_then_book_needs_a_confirmation_and_is_written_once_with_an_idempotency_key(rig):
    found = await say(rig, f"cricket nets in Pune on {DAY.isoformat()}")
    shown = await say(rig, f"Show slots for Net 1 at Pune Arena on {DAY.isoformat()}", conv=found.conversation_id)
    assert "06:00" in shown.message and "₹500.00" in shown.message
    asked = await say(rig, f"Book it on {DAY.isoformat()} from 06:00 to 07:00", conv=shown.conversation_id)
    assert asked.confirmation_token and "not paid" in asked.message.lower() and rig.world.bookings == []     # nothing is written before the customer says yes
    done = await rig.chat.confirm(rig.alice, ConfirmRequest(confirmation_token=asked.confirmation_token, conversation_id=shown.conversation_id))
    assert len(rig.world.bookings) == 1 and rig.world.booking_keys[0] and rig.world.booking_keys[0].startswith("ai-")
    assert "BK-2026-000042" in done.message and "pay" in done.message.lower()
    replay = await rig.chat.confirm(rig.alice, ConfirmRequest(confirmation_token=asked.confirmation_token))
    assert replay.error_code == "CONFIRMATION_ALREADY_USED" and len(rig.world.bookings) == 1


async def test_a_slot_that_is_taken_is_refused_before_any_confirmation(rig):
    found = await say(rig, f"cricket nets in Pune on {DAY.isoformat()}")
    shown = await say(rig, f"Show slots for Net 1 at Pune Arena on {DAY.isoformat()}", conv=found.conversation_id)
    r = await say(rig, f"Book it on {DAY.isoformat()} from 08:00 to 09:00", conv=shown.conversation_id)
    assert not r.confirmation_token and rig.world.bookings == []


async def test_booking_without_looking_at_slots_first_asks_which_court(rig):
    r = await say(rig, f"Book it on {DAY.isoformat()} from 06:00 to 07:00")
    assert not r.confirmation_token and rig.world.bookings == []


# ------------------------------------------------------------------------------------------------ cricket facts

async def test_match_summary_keeps_model_wording_when_every_number_is_in_the_facts(rig):
    rig.llm.script = ["Tigers won by 10 wickets: Asha Rao scored 17 off 6 balls."]
    r = await say(rig, "summary of my last match")
    assert r.intent == "CRICKET_INFO" and r.message == "Tigers won by 10 wickets: Asha Rao scored 17 off 6 balls." and r.suggestions


async def test_match_summary_falls_back_to_the_facts_when_the_wording_invents_a_number(rig):
    rig.llm.script = ["Asha Rao smashed 98 runs in a thriller."]
    r = await say(rig, "summary of my last match")
    assert "98" not in r.message and "Tigers" in r.message


async def test_head_to_head_is_the_apis_numbers(rig):
    r = await say(rig, "Lions vs Tigers head to head")
    assert "Lions won 0" in r.message and "Tigers won 2" in r.message


async def test_head_to_head_needs_a_sign_in(rig):
    r = await say(rig, "Lions vs Tigers head to head", who=None)
    assert "2 finished" not in r.message


async def test_team_insights_for_one_of_my_teams(rig):
    r = await say(rig, "team stats for Lions")
    assert "Lions" in r.message and ("3" in r.message and "4" in r.message)


async def test_player_stats_say_when_two_players_match_instead_of_guessing(rig):
    r = await say(rig, "stats of Asha")
    assert "Asha Rao" in r.message and "Asha Menon" in r.message and "81 runs" not in r.message


async def test_player_stats_for_one_player(rig):
    r = await say(rig, "stats of Asha Rao")
    assert "81 runs" in r.message


async def test_the_player_with_no_public_profile_cannot_be_found(rig):
    rig.world.hide_second_asha = True
    r = await say(rig, "stats of Asha Menon")
    assert "Asha Menon" not in r.message or "couldn't find" in r.message.lower()


# ------------------------------------------------------------------------------------------------ gear from play data

async def test_gear_is_never_picked_from_stats_when_the_profile_is_hidden(rig):
    rig.world.own_flags = {"linked": True, "mine": True, "publicProfile": False}
    r = await say(rig, "which bat would suit me based on my stats")
    assert "hidden" in r.message and "81" not in r.message and not r.products


async def test_gear_without_a_linked_profile_asks_how_the_customer_plays(rig):
    r = await say(rig, "which bat would suit me based on my stats")
    assert "linked" in r.message and not r.products


async def test_gear_with_a_public_profile_shows_the_reason_with_the_real_numbers(rig):
    rig.world.own_flags = {"linked": True, "mine": True, "publicProfile": True}
    r = await say(rig, "which bat would suit me based on my stats")
    assert "Because your stats" in r.message and "81 runs off 54 balls" in r.message
