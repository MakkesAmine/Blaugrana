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
`scripts/load_season.py` replaces the synthetic matches of a local database by the home fixtures of the 2026-27 season (`scripts/season-2026-27.json`, with its source; kick-off times are indicative). It deletes the orders of that database: use it on demonstration data only. `scripts/seed_supporters.py` then writes 60,000 synthetic supporters in set-based SQL (`--fans` and `--passes` change the numbers): about 443,000 tickets and 2,000 season passes in 49 seconds on the laptop below. With `BLAUGRANA_KUBERNETES=true`, both scripts and `loadtest/invariants.py` work on the database of the Kubernetes cluster instead of the Docker Compose one. No club crest or photograph is part of this repository; where a picture is missing, initials are shown.

## Measured results
One laptop (i5-13450HX, 16 GB, integrated Intel GPU), Docker Desktop; not production figures. The database held the 2026-27 fixtures, 60,000 synthetic supporters and about 443,000 tickets.

| What | Result |
|---|---|
| 500 buyers for 20 seats, repeated 50 times | exactly 20 winners every time |
| Random scenarios compared with a model (property tests) | 10,000, no difference |
| Expired hold freed | 30 ms after its expiry |
| 5,000 live watchers, one seat change | received by all in 162 to 186 ms (three runs), about 210 MB of extra heap |
| Map snapshot | 26 kB raw, 3.5 to 3.7 kB gzipped with 10,000 to 15,500 seats taken |
| Finding the seat under the pointer | 0.05 to 0.08 ms (6 to 11 ms by ray casting, about 2 ms by GPU colour picking) |
| Drawing the whole stadium | 8 to 9 ms per frame, 60 frames per second, 93 draw calls, 443,000 triangles (687×434 window) |
| API, 95th percentile | 4 to 7 ms for most requests; 39 ms to log in (Argon2); 123 ms for the administrator's totals over every match |
| Start-up | booking-api 6.9 s, payment-sim 3.4 s, ticket-worker 3.9 s; the Docker stack in 23 s |
| Memory, idle | booking-api 306 MB, ticket-worker 206 MB, payment-sim 119 MB; PostgreSQL 549 MiB, Kafka 418 MiB, Grafana 261 MiB, Redis 31 MiB |

## Code quality

| What | Result |
|---|---|
| Java tests | 102, all passing (the 5,000 watchers one runs on demand); 89 % of lines and 70 % of branches covered |
| Web tests | 46, all passing; 84 % of lines and 77 % of branches covered |
| Accessibility (axe, 15 pages, desktop and phone) | no violation |
| Lighthouse, without the local pictures | performance 100 except the 3D match page (84 desktop, 62 phone); accessibility 100, best practices 96, SEO 100 |
| Known vulnerabilities | none (npm audit; OSV for the 139 shipped Java libraries and the test ones) |
| Web bundle, gzipped | 96 kB for the shop, 250 kB more for the 3D view, loaded when opened |

## Under load and failures
k6 2.4 and the three services on the same laptop, so the load generator competes with the server. Each scenario was run several times; after every run the invariant script checked the data. **26 runs, no violation, no 500 error** (the 503 "try again" answers are counted below). Figures are medians, with the range between runs. "QR" is the time from a paid order to its signed ticket (95th percentile).

| Scenario | Runs | Traffic | Result |
|---|---|---|---|
| Rush on 200 free seats, 30 s | 5 | 193 requests/s, 600 accounts | 200 seats sold once each in every run; hold p95 3.7 ms (3.5 to 13.6, the first on a cold server), order p95 18 ms (15 to 631); QR 0.2 s |
| Sale on a whole stadium, 60 s | 5 | 173 requests/s, 2,000 accounts | 4,518 tickets per run (4,250 to 4,612); hold p95 4.3 ms, order p95 15 ms; QR 0.2 s |
| 300 season passes bought in one area, 100 buyers at a time | 5 | 114 requests/s | nobody refused for lack of a seat: over the five runs 1,347 paid and the simulated bank refused 153 (one in ten); request p95 1.1 s; QR 2.0 s |
| Sale while Redis stops 10 s, Kafka 20 s and the ticket worker 20 s | 3 | 173 requests/s | about 1,740 "try again" answers per run while Redis was down; about 1,220 paid tickets waited for the worker and all got their QR within 10 s of the end; no seat sold twice |
| Waiting room, 1,000 people, 50 let in every 2 s | 3 | about 300 requests/s | all 1,000 let in every time, the last 57 to 69 s after the doors opened; arriving early gave no advantage (rank correlation 0.00 to 0.02); no reservation without a pass |
| One ticket read by 50 gates at the same instant | 5 | 50 simultaneous scans | one admitted, 49 "already used", every time; p95 35 to 53 ms (123 ms on the first, cold run) |

`python loadtest/invariants.py` was also checked against faults injected on purpose (a cancelled ticket on a paid order, a seat marked sold in Redis only): it reported both.

### What the measurements found, and fixed

| Found | Fix | Effect |
|---|---|---|
| The seat map answered 500 while Redis was down | answer 503, "try again" | no server error in the Docker Compose failure runs |
| Choosing other seats while a payment was pending freed the seats being paid | a hold being paid is detached from the user's selection | no refund in the Docker Compose failure runs |
| 247 of 300 simultaneous season pass buyers were told no seat was left: all tried the same eight | pick at random among the best free seats | nobody refused |
| QR codes came up to 17 s late in a big sale, 33 s during a season pass rush | the outbox relay sends a batch at once instead of waiting for each acknowledgement; one consumer per Kafka partition | 0.2 s and 2 s |
| Each gate scan read every ticket (a query compared the id as text) | compare as a UUID, so the index is used | p95 with 50 gates from 490-620 ms to 35-53 ms |
| Password hashing ran on the threads that serve requests | Argon2 on its own threads | covered by a test; its effect under load was not measured on its own |
| Pages jumped while loading (layout shift up to 0.95; 0.51 on "My tickets" once signed in) | keep the header and footer in place, show the order history after the tickets | at most 0.06 |
| The account link had no name on a phone screen | hidden from the eyes only | no axe violation |
| Three Java libraries had security advisories (snappy, lz4, SCRAM) | upgraded | none left |
| Filling a fresh database was still running after 9 minutes and was stopped (stale statistics, full scans) | refresh the statistics between the large inserts | 49 s |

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

To try the steward and administrator pages with sample data, start `booking-api` with `BLAUGRANA_ADMINS=admin.demo@example.com BLAUGRANA_STEWARDS=steward.demo@example.com BLAUGRANA_DEMO_SCENARIOS=true BLAUGRANA_RATE_LIMIT_REGISTER_PER_MINUTE=100 BLAUGRANA_RATE_LIMIT_LOGIN_PER_MINUTE=100` and run `DEMO_PASSWORD=<choose one> python scripts/seed_demo.py`. The two limits are raised because the script opens eight accounts at once.

Grafana (http://localhost:3001) comes with a "Blaugrana: sales and health" dashboard, fed by Prometheus (http://localhost:9090).

![Grafana dashboard during a sale](docs/screenshots/grafana.jpg)

A three-minute k6 sale on a whole stadium, with Redis stopped for about ten seconds halfway: the error curve rises, then falls back. Rates are averaged over one minute, so the outage looks longer than it was.

## Load and failure tests
The k6 scenarios are `loadtest/rush.js` (a rush on 200 seats; `SEATS` picks them), `loadtest/sale.js` (the whole stadium), `loadtest/pass.js` (season passes asked at the same moment) and `loadtest/queue.js` (the waiting room). They create their own accounts, so raise `BLAUGRANA_RATE_LIMIT_REGISTER_PER_MINUTE` on the test stack. After a run, `python loadtest/invariants.py` checks that no seat was sold twice, that tickets match paid orders and that Redis agrees with the database. Use a throw-away compose project or cluster, never your own data.

## Kubernetes
`deploy/helm/blaugrana` is a demonstration chart: the services, the web front, single-instance PostgreSQL, Redis and Kafka, and Prometheus with Grafana (`--set monitoring.enabled=false` to leave them out). Images are built with the files in `deploy/docker`.

```bash
kind create cluster --name blaugrana
kind load docker-image blaugrana/booking-api:0.1.0 blaugrana/payment-sim:0.1.0 blaugrana/ticket-worker:0.1.0 blaugrana/web:0.1.0 --name blaugrana
helm install blaugrana deploy/helm/blaugrana -f my-values.yaml --set-file monitoring.dashboard=deploy/grafana/dashboards/blaugrana.json   # credentials: see values.yaml
kubectl port-forward svc/web 8080:8080      # and svc/grafana 3000:3000
```

On a first install the cluster downloads the images of PostgreSQL, Redis, Kafka, Prometheus and Grafana. If `booking-api` is still in back-off once `postgres-0` is ready, `kubectl rollout restart deployment/booking-api` starts it at once.

Measured on kind 0.33 (Kubernetes 1.37), two `booking-api` replicas:

| What | Result |
|---|---|
| All ten pods ready, fresh install | 41 to 42 s (four installs), with three container restarts in all while the databases start |
| Fresh install where the cluster has to download the images | about 10 to 13 minutes until everything runs (two installs, on a home connection) |
| Signed QR after a purchase | 0.25 to 0.36 s just after install, then about 0.1 s |
| One `booking-api` pod deleted under 10 requests/s | 0 failed request out of about 236, three times |
| Rolling restart of `booking-api` under 10 requests/s | 0 failed request out of about 293, twice (16 to 17 s) |
| Third replica | ready in 6 s |
| Rush then 90 s sale through the cluster | 194 and 187 requests/s, no failed request; hold p95 8 and 3.7 ms; 7,820 tickets with their QR in 123 ms (p95); no seat sold twice |

Two sizing defects appeared on the cluster and are fixed in the chart. `booking-api` was killed for lack of memory under load, twice: both pods with the heap at 70 % of a 768 Mi limit, when 600 sign-ups arrived together; then one pod at 1 Gi with the heap at 60 %. That second time, after three sales and one rush, the next rush lost 35 of its 600 sign-ups and never started. Outside the heap the process needs several hundred Mi. The chart now gives 1280 Mi with the heap at 48 %, which is the same maximum heap: a sale and three rushes in a row then passed with a peak of 1,010 Mi and no restart (the highest seen afterwards was 1,067 Mi, during the Redis outage below). Grafana sometimes never started at 384 Mi (now 768 Mi).

### With 100,000 supporters
The same chart filled with the 2026-27 fixtures and 100,000 synthetic supporters (445,031 orders, 737,334 tickets, 3,000 season passes; 809 MB of database; seeding in 75 s), two `booking-api` replicas, k6 on the same laptop going through `kubectl port-forward`, which may add to the latencies. The invariant script found nothing after any group of runs. Memory on the laptop was tight during some runs, which may have raised some latencies. Figures are medians, with the range between runs. The sale, season pass and waiting room runs were made before the memory change above, the rushes (run again after it) and the failure runs after it.

| Scenario | Runs | Traffic | Result |
|---|---|---|---|
| Sale on a whole stadium, 90 s | 3 | 175 requests/s, 1,000 accounts | about 13,800 seats held and 3,400 orders per run; hold p95 4.5 ms (4.2 to 6.0), order p95 13 ms (11 to 18); in one run, 2 orders refused by the limit of 10 a minute per account |
| Rush on 200 free seats, 30 s | 3 | 194 requests/s, 600 accounts | 200 seats sold once each in every run; hold p95 4.0 ms (3.8 to 4.2), order p95 13 ms (13 to 18) |
| 300 season passes asked at once, 100 buyers at a time | 3 | 300 requests per run | of 900 requests, 817 passes sold and 83 refused by the simulated bank, none for lack of a seat; purchase p95 1.1 s (0.69 to 1.32) |
| Waiting room, 200 people | 3 | one arrival each | all 200 let in every time, median wait 6.8 s, p95 13 to 31 s; 1 to 10 "try again" answers per run; server p95 of the queue call up to 1.7 s |
| One `booking-api` pod deleted during a sale | 1 | 176 requests/s | 0 failed request out of 17,524; 2 of 3,455 orders answered with a conflict |
| Rolling restart of `booking-api` during a sale | 1 | 168 requests/s | 0 failed request out of 16,810 |
| Redis removed for 10 s during a sale, back empty | 1 | 161 requests/s | 1,332 reservations and 392 requests for the seat map answered "try again", 2 others for the seat map answered 500; 53 payments were for a seat already sold, taken again before Redis was rebuilt from the database: the database refused the second ticket each time and all 53 were refunded, no seat sold twice |

![Grafana during the Kubernetes session](docs/screenshots/grafana-kubernetes.jpg)

The whole session on one dashboard: the load runs, then the pod deletion, the rolling restart and, at the far right, the Redis outage with its 503 answers and the 53 double sales stopped by the database.

## Limits
- The simulated payment is not a payment integration.
- The offline gate check verifies signatures only: it cannot know about a cancellation made meanwhile.
- Under a burst of 1,000 people in the waiting room, some requests get "try again" (12 to 158 per run): Redis commands time out inside the service while Redis itself answers fast (p95 2 ms from the host). The cause is not found yet; the page asks again and everybody got in.
- The demonstration chart has no persistence or high availability for Redis and Kafka, and was only tried on a single-node kind cluster. A Redis restarted there comes back empty: until the next reconciliation (every 30 s) seats already sold can be held again, and those payments are refunded. The Docker Compose stack keeps Redis on disk.
- While Redis was removed on Kubernetes, 2 requests for the seat map answered 500 instead of "try again". The cause is not found: the service log shows nothing for them.
- The view from a seat does not compute obstructed sight lines.

## Reusing it
The stadium is data: change `stadium/spec/camp-nou.json` (tiers, rows, sectors) and regenerate the test vectors with `scripts/gen_stadium_vectors.py`; the Java and TypeScript generators follow. Licensed under the terms of `LICENSE`.
