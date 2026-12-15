"""Unit tests for the deterministic contact-sharing layer (AI-004 DEF-003/DEF-004).

These import contact_rules directly, so they run without TensorFlow or the model
artifacts.
"""
import pytest

from contact_rules import regex_score


def hits(text):
    score, h = regex_score(text)
    return h


def is_flagged(text):
    score, h = regex_score(text)
    assert (score == 0.95) == bool(h)
    return bool(h)


# --- DEF-003: must NOT be flagged as phones ------------------------------------
@pytest.mark.parametrize("text", [
    "BK-20261209-3CKWF5",
    "2026-12-14",
    "LKR 2,800",
    "unit 12B",
    "45/2",
    "code 1045",
])
def test_no_phone_false_positive(text):
    assert "phone" not in hits(text)


def test_booking_reference_not_flagged():
    assert not is_flagged("Booking reference BK-20261209-3CKWF5, see you at 9.")


def test_iso_date_not_flagged():
    assert "phone" not in hits("The appointment is on 2026-12-14 as agreed")


# --- DEF-003: real phones must still match -------------------------------------
@pytest.mark.parametrize("phone", [
    "0771234567",
    "077 123 4567",
    "+94 77 123 4567",
    "0 7 7 1 2 3 4 5 6 7",
])
def test_real_phone_still_flagged(phone):
    assert "phone" in hits("Call me on " + phone)


def test_call_me_phrase_still_flagged():
    assert is_flagged("Call me on 0771234567")


# --- DEF-004: off-platform signals ---------------------------------------------
@pytest.mark.parametrize("email", [
    "kamal [at] gmail [dot] com",
    "kamal (at) gmail (dot) com",
    "kamal at gmail dot com",
])
def test_obfuscated_email_flagged(email):
    assert "email" in hits("Reach me at " + email)


def test_number_word_phone_flagged():
    assert "phone" in hits("seven seven one two three four five six seven")


@pytest.mark.parametrize("text", [
    "Telegram @kamalfix",
    "Add me on IG kamal.repairs",
    "find me on facebook",
    "message me on tiktok",
    "on facebook kamal.fix",
    "my telegram is kamalfix",
    "Let's talk on WhatsApp",
    "Add me on IG testuser123",
    "dm me on tiktok john_doe99",
    "Add me on IG: testuser123",
    "Add me on IG:testuser123",
    "message me on telegram - kamalfix",
])
def test_app_handles_flagged(text):
    assert "off_platform" in hits(text)


def test_app_handles_not_matched_inside_words():
    # "ig"/"fb" must not match inside words like "big"/"figure".
    assert not is_flagged("that is a big figure for the job")


# --- F1 (SEC-024): a bare app name, with no contact-sharing context, must stay SAFE -------------
@pytest.mark.parametrize("text", [
    "The Facebook app is not working",
    "The technician fixed my Instagram login",
    "I saw your reviews on TikTok",
    "WhatsApp keeps crashing on my phone",
])
def test_bare_app_name_not_flagged(text):
    assert not is_flagged(text)


@pytest.mark.parametrize("text", [
    "just transfer the money to my bank",
    "transfer it to my account",
    "don't use the app, text me",
    "do not pay through the app",
    "you can pay me directly",
    "give me the money after the job",
])
def test_payment_phrases_flagged(text):
    assert "off_platform" in hits(text)


# --- redaction tokens still carry the signal -----------------------------------
def test_redaction_tokens_still_flagged():
    assert "phone" in hits("contact [phone] please")
    assert "email" in hits("my [email] is here")
    assert "off_platform" in hits("use [app] instead")


def test_clean_text_not_flagged():
    assert not is_flagged("Thank you, the service was excellent and on time")
