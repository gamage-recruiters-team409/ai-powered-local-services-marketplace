#!/usr/bin/env bash
# Smoke test for the AI-004 moderation inference service.
# Usage: ./smoke_test.sh [BASE_URL]   (default http://localhost:8000)
# Assumes the service is already running (see README.md "Run").
set -euo pipefail

BASE_URL="${1:-http://localhost:8000}"

echo "== GET ${BASE_URL}/health =="
curl -fsS "${BASE_URL}/health"
echo

echo
echo "== POST ${BASE_URL}/score (off-platform / contact sharing) =="
curl -fsS -X POST "${BASE_URL}/score" \
  -H 'Content-Type: application/json' \
  --data '{"text":"call me directly on 077 123 4567, lets pay cash outside the platform","contentType":"MESSAGE"}'
echo

echo
echo "== POST ${BASE_URL}/score (clean) =="
curl -fsS -X POST "${BASE_URL}/score" \
  -H 'Content-Type: application/json' \
  --data '{"text":"Thanks, see you at the appointment tomorrow.","contentType":"MESSAGE"}'
echo

echo "== POST ${BASE_URL}/score (empty input -> 422) =="
empty_code=$(curl -s -o /dev/null -w "%{http_code}" -X POST "${BASE_URL}/score" \
  -H 'Content-Type: application/json' \
  --data '{"text":"","contentType":"MESSAGE"}')
test "${empty_code}" = "422"
echo "HTTP ${empty_code} (expected 422)"

echo
echo "== POST ${BASE_URL}/score (oversized >4000 chars -> 422) =="
oversized_text=$(python3 -c "print('a' * 4001)")
oversized_code=$(curl -s -o /dev/null -w "%{http_code}" -X POST "${BASE_URL}/score" \
  -H 'Content-Type: application/json' \
  --data "{\"text\":\"${oversized_text}\",\"contentType\":\"MESSAGE\"}")
test "${oversized_code}" = "422"
echo "HTTP ${oversized_code} (expected 422)"

echo
echo "Smoke test complete."
