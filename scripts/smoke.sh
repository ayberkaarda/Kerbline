#!/usr/bin/env bash
# Sends an order through the running stack, from the shop to the recipient. Needs curl.
set -euo pipefail
api=${API:-http://localhost:${KERBLINE_PORT:-8080}}
key=${KERBLINE_ADMIN_KEY:-demo-admin-key-change-me-0123456789}
run=smoke-$(date +%s)

call() { # method path [body]
  curl -fsS --max-time 20 -X "$1" "$api$2" -H "Authorization: Bearer $key" -H 'Content-Type: application/json' ${3:+-d "$3"}
}
at() { date -u -d "$1" +%Y-%m-%dT%H:%M:%SZ; }
eventually() { # what command
  for _ in $(seq 60); do
    if eval "$2"; then echo "ok: $1"; return; fi
    sleep 0.5
  done
  echo "failed: $1" >&2
  exit 1
}

call POST /v1/couriers "{\"id\":\"$run\",\"vehicle\":\"SCOOTER\",\"capacity\":6}" > /dev/null
call POST "/v1/couriers/$run/start-shift" "{\"endsAt\":\"$(at '+2 hours')\"}" > /dev/null
here="{\"positions\":[{\"courierId\":\"$run\",\"at\":\"$(at now)\",\"latitude\":46.0480,\"longitude\":14.5000}]}"
call POST /v1/positions "$here" > /dev/null
eventually "the courier is seen" \
  "call GET /v1/couriers/$run | grep -q '\"fresh\":true'"

order=$(call POST /v1/orders "{\"reference\":\"$run\",\"size\":2,
  \"pickup\":{\"name\":\"Copper Ladle\",\"latitude\":46.0500,\"longitude\":14.5000},
  \"dropoff\":{\"name\":\"9 Cinder Row\",\"latitude\":46.0600,\"longitude\":14.5000},
  \"readyAt\":\"$(at now)\",\"dueFrom\":\"$(at now)\",\"dueUntil\":\"$(at '+40 minutes')\"}" | grep -o '^{"id":[0-9]*' | cut -d: -f2)
eventually "a planning round finds the courier" \
  "call GET /v1/orders/$order | grep -q '\"state\":\"OFFERED\".*\"courierId\":\"$run\"'"
offer=$(call GET "/v1/couriers/$run" | grep -o '"offer":{"id":[0-9]*' | grep -o '[0-9]*$')
call POST "/v1/offers/$offer/accept" "{\"courierId\":\"$run\"}" | grep -q '"answer":"ACCEPTED"'
call GET "/v1/orders/$order/history" | grep -q '"candidates":\[{"courierId":"'"$run"'"'
echo "ok: the courier takes it, and everybody can see why"
call GET "/v1/orders/$order/estimate" | grep -q '"deliveryAt":"2'
call GET "/v1/couriers/$run/path" | grep -q 'OpenStreetMap.*"isOnRoads":true'
echo "ok: the arrival is known"
token=$(call GET "/v1/orders/$order/tracking" | grep -o '"token":"[^"]*' | cut -d'"' -f4)
call POST "/v1/orders/$order/picked-up" "{\"courierId\":\"$run\"}" | grep -q '"state":"PICKED_UP"'
# Where the courier was before the pickup is nobody's business.
call POST /v1/positions "{\"positions\":[{\"courierId\":\"$run\",\"at\":\"$(at '+1 second')\",\"latitude\":46.0500,\"longitude\":14.5000}]}" > /dev/null
# The recipient has no key. curl ends with 28, because the stream does not.
(curl -sN --max-time 5 "$api/v1/tracking/$token/live" || true) | grep -q '"state":"PICKED_UP".*"courier":{"latitude"'
echo "ok: the recipient sees the courier"
call POST "/v1/orders/$order/delivered" "{\"courierId\":\"$run\"}" | grep -q '"state":"DELIVERED"'
call POST "/v1/couriers/$run/end-shift" | grep -q '"onDuty":false.*"stops":\[\]'
echo "ok: delivered"
