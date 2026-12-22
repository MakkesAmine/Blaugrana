# Blaugrana: stadium ticketing with a 3D seat map

https://github.com/user-attachments/assets/8adc1568-d54b-48cc-ac65-64d5ed6efb4a

Choose a seat among 104,123 in a 3D reconstruction of a three-tier stadium, hold it, pay (simulated) and get a signed QR ticket that opens a gate once.

> Unofficial personal project, not affiliated with FC Barcelona, any club or any competition. Fixtures can be loaded from the public 2026-27 calendar; prices, supporters and sales are synthetic. The stadium is an estimated reconstruction, not an official plan. Payment is simulated and no real e-mail is sent.

| Match list | Seat map | View from a seat |
|---|---|---|
| ![Upcoming matches](docs/screenshots/matches.jpg) | ![3D seat map with a reservation](docs/screenshots/stadium.jpg) | ![The pitch seen from the chosen seat](docs/screenshots/seat-view.jpg) |

| Tickets | Loyalty |
|---|---|
| ![Tickets with signed QR codes](docs/screenshots/tickets.jpg) | ![Loyalty tier, gifts and purchases](docs/screenshots/loyalty.jpg) |

## The problem
When a big sale opens, thousands of people want the same seats at the same moment. The system must never sell a seat twice, keep the map current for everyone, survive the loss of a component and stay fair.

## Architecture

```mermaid
flowchart LR
  web[React + Three.js] -- REST, live events --> api[booking-api<br/>Spring WebFlux]
  api -- holds, queue, limits --> redis[(Redis)]
  api -- orders, tickets --> pg[(PostgreSQL)]
  api -- outbox --> kafka[[Kafka]]
  kafka --> worker[ticket-worker] --> pg
  api <-- payment, signed webhook --> sim[payment-sim]
```

## Choices and why
| Question | Choice |
|---|---|
| Who may buy a seat right now? | Redis Lua scripts: all seats of a request or none, holds that expire. |
| What makes a double sale impossible? | A unique index in PostgreSQL on live tickets per match and seat. If Redis is wrong, the database refuses, the order fails and the payment is refunded. |
| How are events never lost? | Transactional outbox, then Kafka, at least once; consumers ignore what they already handled. |
| Payments | Signed webhook (HMAC with a timestamp), processed once. |
| Live map | One Redis stream per match, server-sent events with resume; a compact snapshot (2 bits per seat). |
| Accounts | Argon2id, short access tokens, rotating refresh cookie, rate limits. |
| Entry | Ed25519 signature, then one conditional update: two gates reading the same code admit one person. |
| Big sales | Virtual waiting room: random order for those already there, admission in batches. |
| 3D | One instanced draw call for the seats; the seat under the pointer is found by arithmetic. |

## Features
- Seat map in 3D and as an accessible list, view from your seat, day and night
- Reservation, order, simulated payment, ticket with QR, order history, cancellation with refund
- Forgotten password, account closing with anonymisation
- Steward page (scanner, offline signature check), administration (matches, prices, sales, sectors), waiting room
- Loyalty programme: four tiers counted from the purchases of the last twelve months that can no longer be cancelled, a discount applied by the server, one gift per tier
- Season pass: the same seat for every remaining league match, reserved match by match (all or nothing) and paid once

## Demonstration data
`scripts/load_season.py` replaces the synthetic matches of a local database by the home fixtures of the 2026-27 season (`scripts/season-2026-27.json`, with its source; kick-off times are indicative). It deletes the orders of that database: use it on demonstration data only. `scripts/seed_supporters.py` then writes 60,000 synthetic supporters in set-based SQL: about 443,000 tickets and 2,000 season passes in under a minute on the laptop below. No club crest or photograph is part of this repository; where a picture is missing, initials are shown.

## Measured results
Measured on one laptop (16 GB RAM, integrated Intel GPU); they are not production figures.

| What | Result |
|---|---|
| 500 buyers for 20 seats, repeated 50 times | exactly 20 winners every time |
| Expired hold freed | 107 ms |
| 5,000 live watchers, one seat change (measured before the loyalty programme) | received by all in 127 to 143 ms |
| Map snapshot, gzip | 68 bytes when quiet, 26 kB at worst |
| Finding the seat under the pointer | 0.04 ms (7 ms by ray casting) |
| Drawing the whole stadium | about 6 ms per frame |

## Under load and failures
k6 2.4 and the three services on one laptop (i5-13450HX, 16 GB), so the load generator competes with the server. The database held the 2026-27 fixtures, 60,000 synthetic supporters and about 443,000 tickets. Each scenario was run several times; after every run the invariant script checked the data. **18 runs, no violation.** Figures are medians, with the range between runs.

| Scenario | Runs | Traffic | Result |
|---|---|---|---|
| Rush on 200 free seats, 30 s | 5 | 193 requests/s (191 to 195), 600 accounts | 200 seats sold once each in every run; hold p95 3.7 ms (3.7 to 6.4), order p95 20 ms (16 to 292, the first run on a cold server) |
| Sale on a whole stadium, 60 s | 5 | 173 requests/s (170 to 175), 2,000 accounts | 4,474 tickets per run (4,316 to 4,572); hold p95 4.3 ms, order p95 15 ms; no unexpected answer |
| 300 season passes asked at once in one area | 5 | 115 requests/s (106 to 123) | none of the 1,500 buyers was refused for lack of a seat: 1,351 paid and the simulated bank refused 149 (it refuses one in ten); request p95 956 ms (838 to 1,371) |
| Sale while Redis stops 10 s, Kafka 20 s and the ticket worker 20 s | 3 | 174 requests/s (170 to 175) | about 1,760 "try again" answers per run while Redis was down, no server error; hold p95 4.6 ms, order p95 16 to 17 ms; no seat sold twice, no refund needed |

`python loadtest/invariants.py` was also checked against faults injected on purpose (a cancelled ticket on a paid order, a seat marked sold in Redis only): it reported both.

Load tests found three defects, all fixed:
- the seat map answered 500 instead of 503 while Redis was down;
- choosing other seats while a payment was pending freed the seats being paid (the database refused the double sale and the buyer was refunded);
- 247 of 300 simultaneous season pass buyers were told no seat was left: they all tried the same eight seats. Buyers now pick at random among the best free seats.

## Run it locally
You need Docker, JDK 25 and Node 24.

```bash
cp .env.example .env          # fill in your own secrets, the file explains how
docker compose up --wait      # PostgreSQL, Redis, Kafka, Prometheus, Grafana
./mvnw verify                 # build and test (starts its own containers)
set -a; . ./.env; set +a
BLAUGRANA_SEED=true java -jar booking-api/target/booking-api-0.1.0-SNAPSHOT.jar   # first terminal
java -jar payment-sim/target/payment-sim-0.1.0-SNAPSHOT.jar                        # second terminal
java -jar ticket-worker/target/ticket-worker-0.1.0-SNAPSHOT.jar                    # third terminal
cd web && npm ci && npm run dev                                                    # http://localhost:5173
```

To try the steward and administrator pages with sample data, start `booking-api` with `BLAUGRANA_ADMINS=admin.demo@example.com BLAUGRANA_STEWARDS=steward.demo@example.com BLAUGRANA_DEMO_SCENARIOS=true` and run `DEMO_PASSWORD=<choose one> python scripts/seed_demo.py`.

Grafana (http://localhost:3001) comes with a "Blaugrana: sales and health" dashboard.

## Load and failure tests
The k6 scenarios are `loadtest/rush.js` (a rush on 200 seats; `SEATS` picks them), `loadtest/sale.js` (the whole stadium) and `loadtest/pass.js` (season passes asked at the same moment). After a run, `python loadtest/invariants.py` checks that no seat was sold twice, that tickets match paid orders and that Redis agrees with the database. Use a throw-away compose project, never your own data.

## Kubernetes
`deploy/helm/blaugrana` is a demonstration chart: the services, the web front and single-instance PostgreSQL, Redis and Kafka. Images are built with the files in `deploy/docker`.

```bash
kind create cluster --name blaugrana
kind load docker-image blaugrana/booking-api:0.1.0 blaugrana/payment-sim:0.1.0 blaugrana/ticket-worker:0.1.0 blaugrana/web:0.1.0 --name blaugrana
helm install blaugrana deploy/helm/blaugrana -f my-values.yaml      # credentials: see values.yaml
kubectl port-forward svc/web 8080:8080
```

Measured on kind 0.33 with two `booking-api` replicas, three fresh installs on the same cluster:

| What | Result |
|---|---|
| All eight pods ready | 41 s; 399 s the first time, when the node had to download PostgreSQL, Redis and Kafka |
| Signed QR code after a purchase | within 0.6 s in six purchases (polled every 0.5 s) |
| One `booking-api` pod deleted under 10 requests/s | replaced; 0, 0 and 1 failed request out of 207, 207 and 159 |

`booking-api` restarts a few times on a first install, until PostgreSQL is up. An earlier trial showed the worker taking five minutes to see partitions added after its start; its metadata refresh is now 30 seconds. One request can still fail while a pod leaves: the chart has no `preStop` delay.

## Limits
- The simulated payment is not a payment integration.
- The offline gate check verifies signatures only: it cannot know about a cancellation made meanwhile.
- The demonstration chart has no persistence or high availability for Redis and Kafka, and was only tried on a single-node kind cluster.
- The view from a seat does not compute obstructed sight lines.

## Reusing it
The stadium is data: change `stadium/spec/camp-nou.json` (tiers, rows, sectors) and regenerate the test vectors with `scripts/gen_stadium_vectors.py`; the Java and TypeScript generators follow. Licensed under the terms of `LICENSE`.
