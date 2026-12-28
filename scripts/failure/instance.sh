#!/usr/bin/env bash
# Kills an instance with its zones and measures how long the orders in them wait for the other one. Needs curl and
# docker, and the stack: docker compose --profile two up -d --wait server server-2
set -euo pipefail
rounds=${1:-5}
api=${API:-http://localhost:${KERBLINE_PORT:-8080}}
key=${KERBLINE_ADMIN_KEY:-demo-admin-key-change-me-0123456789}
run=failure-$(date +%s)

call() { # method path [body]
  curl -fsS --max-time 20 -X "$1" "$api$2" -H "Authorization: Bearer $key" -H 'Content-Type: application/json' ${3:+-d "$3"}
}
at() { date -u -d "$1" +%Y-%m-%dT%H:%M:%SZ; }
millis() { date +%s%3N; }
order() { # reference latitude longitude
  call POST /v1/orders "{\"reference\":\"$1\",\"size\":1,
    \"pickup\":{\"name\":\"Copper Ladle\",\"latitude\":$2,\"longitude\":$3},
    \"dropoff\":{\"name\":\"9 Cinder Row\",\"latitude\":46.0600,\"longitude\":14.5000},
    \"readyAt\":\"$(at now)\",\"dueFrom\":\"$(at now)\",\"dueUntil\":\"$(at '+90 minutes')\"}" | grep -o '^{"id":[0-9]*' | cut -d: -f2
}
seen() { # courier latitude longitude
  call POST /v1/positions "{\"positions\":[{\"courierId\":\"$1\",\"at\":\"$(at now)\",\"latitude\":$2,\"longitude\":$3}]}" > /dev/null
}
# The zone, its south and west, and its instance, one in each line. An instance is named after its container.
zones() {
  call GET /v1/zones | grep -o '"id":"[^"]*"[^}]*"instance":"[^"]*"' |
    sed 's/"id":"\([^"]*\)","south":\([^,]*\),"west":\([^,]*\),.*"instance":"\([^"]*\)"/\1 \2 \3 \4/'
}

# Two shops, so that there are two zones. The orders must not wait, or they would ask the courier first.
for latitude in 46.0500 46.0700; do
  call POST "/v1/orders/$(order "$run-$latitude" "$latitude" 14.5000)/cancel" > /dev/null
done
id=
trap '[ -z "$id" ] || call POST "/v1/orders/$id/cancel" > /dev/null' EXIT
for round in $(seq "$rounds"); do
  docker compose --profile two up -d --wait server-2 > /dev/null 2>&1
  victim=$(docker compose --profile two ps -q server-2 | cut -c1-12)
  for _ in $(seq 120); do zones | grep -q " $victim" && break; sleep 0.5; done
  read -r zone south west _ < <(zones | grep " $victim") || true
  [ -n "$zone" ] || { echo "server-2 has no zone" >&2; exit 1; }
  latitude=$(awk "BEGIN { print $south + 0.012 }")
  longitude=$(awk "BEGIN { print $west + 0.012 }")
  courier=$run-$round
  call POST /v1/couriers "{\"id\":\"$courier\",\"vehicle\":\"SCOOTER\",\"capacity\":6}" > /dev/null
  call POST "/v1/couriers/$courier/start-shift" "{\"endsAt\":\"$(at '+3 hours')\"}" > /dev/null
  seen "$courier" "$latitude" "$longitude"

  # Before the command, so the time that Docker needs for it counts too.
  killed=$(millis)
  docker kill "$victim" > /dev/null
  id=$(order "$courier" "$latitude" "$longitude")
  until call GET "/v1/orders/$id" | grep -q '"state":"OFFERED"'; do
    [ $(($(millis) - killed)) -lt 60000 ] || { echo "order $id is stuck" >&2; exit 1; }
    seen "$courier" "$latitude" "$longitude"
    sleep 0.2
  done
  echo "round $round: zone $zone was planned again $(($(millis) - killed)) ms after its instance was killed"
  call POST "/v1/orders/$id/cancel" > /dev/null
  id=
  call POST "/v1/couriers/$courier/end-shift" > /dev/null
done
echo "ok: no order was stuck"
