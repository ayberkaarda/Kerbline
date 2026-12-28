#!/usr/bin/env bash
# Stops Redis, Kafka and PostgreSQL one after the other and checks that the server says so, goes on with what it can, and
# finds its way back without help. Needs curl and docker, and the stack: docker compose up -d --wait server
set -euo pipefail
api=${API:-http://localhost:${KERBLINE_PORT:-8080}}
key=${KERBLINE_ADMIN_KEY:-demo-admin-key-change-me-0123456789}
run=dependencies-$(date +%s)
trap 'docker compose start redis kafka postgres > /dev/null 2>&1' EXIT

status() { # method path [body]
  curl -s -o /dev/null -w '%{http_code}' --max-time 20 -X "$1" "$api$2" -H "Authorization: Bearer $key" \
    -H 'Content-Type: application/json' ${3:+-d "$3"} || true
}
call() { curl -fsS --max-time 20 -X "$1" "$api$2" -H "Authorization: Bearer $key" -H 'Content-Type: application/json' ${3:+-d "$3"}; }
at() { date -u -d "$1" +%Y-%m-%dT%H:%M:%SZ; }
eventually() { # seconds what command
  local start=$SECONDS
  until eval "$3" 2> /dev/null; do
    [ $((SECONDS - start)) -lt "$1" ] || { echo "failed: $2" >&2; exit 1; }
    sleep 0.5
  done
  echo "ok: $2 ($((SECONDS - start)) s)"
}
place() { echo "{\"positions\":[{\"courierId\":\"$run\",\"at\":\"${1:-$(at now)}\",\"latitude\":46.0480,\"longitude\":14.5000}]}"; }
order() { # reference
  call POST /v1/orders "{\"reference\":\"$run-$1\",\"size\":1,
    \"pickup\":{\"name\":\"Copper Ladle\",\"latitude\":46.0500,\"longitude\":14.5000},
    \"dropoff\":{\"name\":\"9 Cinder Row\",\"latitude\":46.0600,\"longitude\":14.5000},
    \"readyAt\":\"$(at now)\",\"dueFrom\":\"$(at now)\",\"dueUntil\":\"$(at '+90 minutes')\"}" | grep -o '^{"id":[0-9]*' | cut -d: -f2
}
answers() { # status what method path [body]
  local got
  got=$(status "${@:3}")
  [ "$got" = "$1" ] || { echo "failed: $2 (the answer was $got and not $1)" >&2; exit 1; }
  echo "ok: $2"
}
has_courier() { call GET "/v1/orders/$1" | grep -q '"state":"OFFERED"\|"state":"ASSIGNED"'; }
# A place from before would still be fresh for a minute. So this one has to be seen, and no other.
fresh() {
  local now
  now=$(at now)
  call POST /v1/positions "$(place "$now")" > /dev/null || return 1
  sleep 0.3
  call GET "/v1/couriers/$run" | grep -q "\"at\":\"$now"
}

call POST /v1/couriers "{\"id\":\"$run\",\"vehicle\":\"CAR\",\"capacity\":12}" > /dev/null
call POST "/v1/couriers/$run/start-shift" "{\"endsAt\":\"$(at '+3 hours')\"}" > /dev/null
eventually 30 "the courier is seen" fresh

docker compose stop -t 2 redis > /dev/null 2>&1
first=$(order redis)
eventually 20 "without Redis, orders still get a courier" "has_courier $first"
answers 202 "without Redis, positions are taken and wait in Kafka" POST /v1/positions "$(place)"
docker compose start redis > /dev/null 2>&1
eventually 60 "Redis is back, and places arrive again" fresh
call POST "/v1/orders/$first/cancel" > /dev/null

docker compose stop -t 2 kafka > /dev/null 2>&1
answers 503 "without Kafka, the phones are told to try again" POST /v1/positions "$(place)"
second=$(order kafka)
eventually 20 "without Kafka, orders still get a courier" "has_courier $second"
docker compose start kafka > /dev/null 2>&1
eventually 90 "Kafka is back, and places arrive again" fresh
call POST "/v1/orders/$second/cancel" > /dev/null

docker compose stop -t 2 postgres > /dev/null 2>&1
answers 503 "without PostgreSQL, the API says so" GET /v1/board
docker compose start postgres > /dev/null 2>&1
eventually 60 "PostgreSQL is back, and so is the API" "[ \"\$(status GET /v1/board)\" = 200 ]"
eventually 30 "places arrive" fresh
third=$(order postgres)
eventually 30 "orders get a courier" "has_courier $third"
call POST "/v1/orders/$third/cancel" > /dev/null
call POST "/v1/couriers/$run/end-shift" > /dev/null
