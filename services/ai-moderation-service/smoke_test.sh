#!/usr/bin/env bash
# Reproducible end-to-end check for AI-004 scoring (run after `uvicorn app:app ... --port 8000`).
#
#  Part A — model-backed scoring works   : the service answers /score with the agreed contract.
#  Part B — rule-based fallback works    : with the service DOWN, the Java adapter falls back
#                                          (proven by ModelAiModerationAdapterTest
#                                           #scoreContent_fallsBackToRuleBased_onConnectionRefused,
#                                           which points at a closed port — see the comment below).
#
# Usage: BASE_URL=http://localhost:8000 ./smoke_test.sh
set -euo pipefail
BASE_URL="${BASE_URL:-http://localhost:8000}"

echo "== Part A: model-backed scoring (service UP at ${BASE_URL}) =="
curl -fsS "${BASE_URL}/health"; echo
# A contact-sharing message must come back FLAG/HIGH_RISK with a regex hit.
curl -fsS -X POST "${BASE_URL}/score" \
  -H 'Content-Type: application/json' \
  --data '{"text":"call me at 0771234567 pay cash outside the platform","contentType":"MESSAGE"}'
echo
echo "Expect: score>=0.60, riskLevel FLAG|HIGH_RISK, signals.regexHits includes phone/off_platform, model cnn-v1+regex."

echo
echo "== Part B: rule-based fallback (service DOWN) =="
echo "Stop this service, then with app.ai.moderation.model.enabled=true the backend scores every"
echo "case through RuleBasedAiModerationAdapter instead of HTTP: path=rule-based-fallback,"
echo "fallbackUsed=true, no case creation is ever blocked. To prove it locally without the backend:"
echo '    curl -fsS -X POST "http://localhost:8000/score" ... ; # connection refused once stopped'
echo "The Java side asserts this automatically in ModelAiModerationAdapterTest."
