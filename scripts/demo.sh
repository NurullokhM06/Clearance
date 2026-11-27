#!/usr/bin/env bash
# Runs the same queries as four different users to show label-based access control.
# Start the server first (./run.sh or docker compose up), then run this script.
set -euo pipefail
BASE="${BASE:-http://localhost:8080}"

echo "== Users and their authorizations =="
curl -s "$BASE/users"

echo
echo "== HR documents in January each user can see =="
for user in alice dave bob carol; do
  printf '%-6s ' "$user"
  curl -s "$BASE/timeseries?user=$user&department=HR" | grep '"total"'
done

echo
echo "== bob: search 'salary adjustment' (note the label on each result) =="
curl -s "$BASE/search?user=bob&q=salary+adjustment&limit=3"

echo
echo "== Server-side phrase filter (custom iterator), as bob =="
curl -s "$BASE/phrase?user=bob&q=salary+adjustment&limit=2"

for user in alice carol; do
  echo
  echo "== $user: documents per hour on Jan 5 (time series) =="
  curl -s "$BASE/timeseries?user=$user&from=2026-01-05T00:00:00Z&to=2026-01-05T05:59:59Z"
done
