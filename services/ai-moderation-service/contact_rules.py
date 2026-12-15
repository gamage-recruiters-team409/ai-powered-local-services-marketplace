"""Deterministic contact-sharing detection (AI-004 "+regex" layer).

Extracted from app.py so it can be unit-tested without loading TensorFlow or the
model artifacts. app.py imports regex_score from here; behaviour is unchanged
(same hit names, same 0.95 score on a hit) apart from the AI-004 defect fixes:

- DEF-003: the platform's own booking references ("BK-20261209-3CKWF5") and ISO
  dates ("2026-12-14") are no longer mistaken for phone numbers, and a digit run
  only counts as a phone when it holds at least 9 actual digits.
- DEF-004: obfuscated emails, number-word phones, social/app handles and
  off-platform payment phrases are now detected.
"""
import re

# Raw contact patterns. The Java PiiRedactor masks contact data to tokens
# ([phone]/[email]/[app]) BEFORE sending, so we also match those tokens; the raw
# patterns are defence in depth for when redaction is off.
PHONE = re.compile(r'\b\d[\d\s.\-]{6,}\d\b')
EMAIL = re.compile(r'\S+@\S+')
# Off-platform phrases. NOTE: a bare app name (whatsapp/facebook/...) is deliberately NOT here — F1 (SEC-024): an app
# name alone is not a contact signal. App names are handled by APP_CONTEXT below, only with contact-sharing context.
OFFPLATFORM = re.compile(
    r'(outside the platform|off platform|pay cash|cash outside|'
    r'bank transfer|call me|my number|contact me directly|direct discount)', re.I)

# DEF-003: platform booking references and ISO dates look like long digit runs and
# must be removed from the text used for phone matching before it runs.
BOOKING_REF = re.compile(r'\bBK-\d{8}-[A-Z0-9]{6}\b', re.I)
ISO_DATE = re.compile(r'\b\d{4}-\d{2}-\d{2}\b')
MIN_PHONE_DIGITS = 9

# DEF-004 off-platform signals.
# Obfuscated email: "kamal [at] gmail [dot] com", "kamal (at) gmail (dot) com",
# "kamal at gmail dot com" -> local word, at-token, domain word, dot-token, TLD.
OBFUSCATED_EMAIL = re.compile(
    r'\b[A-Za-z0-9._%+\-]+\s+[\[(]?\s*(?:at|@)\s*[\])]?\s+'
    r'[A-Za-z0-9.\-]+\s+[\[(]?\s*(?:dot|\.)\s*[\])]?\s+[A-Za-z]{2,}\b', re.I)
# Phone as number words: 7+ consecutive digit words separated by spaces/commas/hyphens.
NUMBER_WORD_PHONE = re.compile(
    r'\b(?:(?:zero|oh|one|two|three|four|five|six|seven|eight|nine)[\s,\-]+){6,}'
    r'(?:zero|oh|one|two|three|four|five|six|seven|eight|nine)\b', re.I)
# F1/F2 (SEC-024): an app/social name is a contact signal ONLY in a contact-sharing context. Mirrors the Java
# PiiRedactor.APP_CONTEXT patterns exactly, so Java and Python agree on what flags. A bare app name does NOT match.
_APP = (r'(?:whats\s?app|w\.?a\.?p|telegram|viber|imo|'
        r'facebook|fb|instagram|insta|ig|tiktok)')
# A handle/identifier: @-prefixed, or containing a dot/underscore, so a plain following word is not a handle.
_HANDLE = r'(?:@[A-Za-z0-9._]+|[A-Za-z0-9]+[._][A-Za-z0-9._]+)'
_VERB = r'(?:add|message|msg|dm|text|call|chat|contact|reach|find|follow|ping|talk)'
# After an explicit contact verb, a plain alphanumeric username counts as an identifier too (mirrors Java HANDLE_CTX),
# except for common trailing words so neutral closings are not treated as identifiers.
_ID_STOPWORDS = (r'(?:please|now|today|tonight|tomorrow|asap|thanks|thx|ok|okay|soon|later|directly|instead|quickly|'
                 r'again|here|there|me|us|you|app|too|also|first|then|anytime|whenever)')
_HANDLE_CTX = r'(?:@[A-Za-z0-9._]+|[A-Za-z0-9]+[._][A-Za-z0-9._]+|(?!' + _ID_STOPWORDS + r'\b)[A-Za-z0-9]{2,})'
APP_CONTEXT = [
    # contact verb [me/us] [on/at/via/over/through] <app> [sep] [handle or plain username]
    re.compile(r'\b' + _VERB + r'\s+(?:me\s+|us\s+)?'
               r'(?:on\s+|at\s+|via\s+|over\s+|through\s+)?' + _APP + r'\b(?:[\s:\-]*' + _HANDLE_CTX + r')?', re.I),
    # <app> <handle>, e.g. "Telegram @kamalfix", "facebook kamal.fix"
    re.compile(r'\b' + _APP + r'\s+' + _HANDLE + r'\b', re.I),
    # my <app> is/number/id/handle/username/account <identifier>
    re.compile(r'\bmy\s+' + _APP + r'\s+(?:is|number|id|handle|username|account)\s*:?\s*@?[A-Za-z0-9._]+\b', re.I),
]
# Payment-off-platform phrases (flagged, not masked).
PHRASES = re.compile(
    r"(transfer (it |the money )?to my (bank|account)|"
    r"(don't|do not) (use|pay through) the app|"
    r"pay me directly|"
    r"give me the money (when|after|directly))", re.I)


def _has_phone(text):
    """True if the text holds a digit-run phone number with at least MIN_PHONE_DIGITS
    actual digits, after removing platform booking references and ISO dates (DEF-003)."""
    cleaned = ISO_DATE.sub(' ', BOOKING_REF.sub(' ', text))
    for m in PHONE.finditer(cleaned):
        if sum(c.isdigit() for c in m.group()) >= MIN_PHONE_DIGITS:
            return True
    return False


def regex_score(text):
    # Match both raw patterns and the redaction tokens [phone]/[email]/[app] so a
    # redacted contact message still keeps its deterministic contact signal.
    hits = []
    if _has_phone(text) or NUMBER_WORD_PHONE.search(text) or '[phone]' in text:
        hits.append('phone')
    if EMAIL.search(text) or OBFUSCATED_EMAIL.search(text) or '[email]' in text:
        hits.append('email')
    if (OFFPLATFORM.search(text) or any(p.search(text) for p in APP_CONTEXT)
            or PHRASES.search(text) or '[app]' in text):
        hits.append('off_platform')
    if hits:
        return 0.95, hits
    return 0.0, hits
