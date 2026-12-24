# DDIA2 Companion: Clinical Alert Feed

A hands-on Java 21 + Spring Boot (`JdbcTemplate`) + Postgres + Angular lab for *Designing Data-Intensive Applications (2nd Edition)*.

Instead of building a throwaway demo per chapter, this repo keeps **one evolving application** and adds code only when a chapter benefits from real benchmarks. Chapters that are mostly conceptual stay as short, focused notes under [`notes/`](notes/README.md).

## Current Highlight: Chapter 2 Results

We modeled a hospital alert feed (`500` clinicians, `2,000` patients, `12,500` care assignments, plus `1` broadcast unit followed by all clinicians) and measured fan-out strategies with `k6`, `EXPLAIN ANALYZE`, and JFR/JMC:

| Mode | Mixed Feed (95% read / 5% write) | Broadcast Storm (100% writes to celebrity) | Takeaway |
| --- | --- | --- | --- |
| **Pull** | `2,404 req/s` (`4.09 ms` avg) | `12,005 req/s` (`0.79 ms` avg) | Fast writes, slower reads |
| **Push** | `12,969 req/s` (`0.73 ms` avg) | `619 req/s` (`16.06 ms` avg, `510 ms` max) | Fast reads, blows up `clinician_feed` on broadcasts (~5M rows) |
| **Hybrid (naive)** | `42.6 req/s` (`245.84 ms` reads) | `10,437 req/s` (`0.92 ms` avg) | Caught by tagged `op:read` threshold + `EXPLAIN ANALYZE` |
| **Hybrid (`LATERAL`)** | **`8,384 req/s` (`1.14 ms` reads, `1.37 ms` writes)** | **`10,437 req/s` (`0.92 ms` avg)** | **Best balance for mixed traffic + broadcasts** |

Full experiment logs, JFR diagnosis (`92%` of socket wait inside `createAlertPush`), and the composite index leftmost prefix lesson live in [notes/ch02.md](notes/ch02.md).

## Repository Layout

```text
ddia2/
  backend/             Spring Boot API (JdbcTemplate, Postgres)
  frontend/            Angular 17 UI (BC health-authority inspired)
  k6/                  Load tests (feed-load.js, broadcast-load.js)
  notes/               DDIA2 chapter map, experiment logs, JFR guide, perf roadmap
  docker-compose.yml   Postgres 17 container (reads DB_PASSWORD from .env)
  .env.example         Safe template for local DB credentials
```

## Quick Start

1. **Create `.env`** (gitignored; do not commit real passwords)
   ```sh
   cp .env.example .env
   ```

2. **Start Postgres**
   ```sh
   docker compose up -d
   ```

3. **Select Java 21** (if another JDK is default on your machine)
   ```sh
   export JAVA_HOME=/opt/homebrew/opt/openjdk@21
   export PATH="$JAVA_HOME/bin:$PATH"
   ```

4. **Seed data and start the backend**
   ```sh
   cd backend
   mvn spring-boot:run -Dspring-boot.run.arguments="--seed"
   ```
   Later restarts without wiping data: `mvn spring-boot:run`.
   Check status and table counts: `curl http://localhost:8080/api/health`.

5. **Run the Angular UI** (optional, proxies `/api` to `localhost:8080`)
   ```sh
   cd frontend
   npm start
   ```
   Open `http://localhost:4200`.

## Load Tests (`k6`)

```sh
# Mixed 95% read / 5% write workload (reports op:read and op:write separately)
k6 run -e MODE=pull k6/feed-load.js
k6 run -e MODE=push k6/feed-load.js
k6 run -e MODE=hybrid k6/feed-load.js

# Broadcast / "celebrity" write storm (100% writes to 1 broadcast patient)
k6 run -e MODE=pull -e PATIENT_ID=2001 k6/broadcast-load.js
k6 run -e MODE=push -e PATIENT_ID=2001 k6/broadcast-load.js
k6 run -e MODE=hybrid -e PATIENT_ID=2001 k6/broadcast-load.js
```

Export an interactive HTML report with k6's built-in dashboard:
```sh
K6_WEB_DASHBOARD=true K6_WEB_DASHBOARD_EXPORT=k6-pull-report.html k6 run -e MODE=pull k6/feed-load.js
```

## API Endpoints

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/health` | Health check and current row counts for all 5 tables |
| `GET` | `/api/clinicians/{id}/feed/pull?limit=50` | Fan-out on read (joins `alerts` and `care_assignments`) |
| `GET` | `/api/clinicians/{id}/feed/push?limit=50` | Fan-out on write (reads precomputed `clinician_feed`) |
| `GET` | `/api/clinicians/{id}/feed/hybrid?limit=50` | Merges `clinician_feed` with broadcast alerts via `CROSS JOIN LATERAL` |
| `POST` | `/api/alerts?mode=pull\|push\|hybrid` | Creates an alert using the chosen write strategy |

## Where to Read Next

- [notes/README.md](notes/README.md): DDIA 2nd Edition 14-chapter plan (which chapters evolve code vs stay notes-only)
- [notes/ch02.md](notes/ch02.md): Chapter 2 experiments, `EXPLAIN ANALYZE` wins, and screenshots
- [notes/jfr-jmc-cheatsheet.md](notes/jfr-jmc-cheatsheet.md): How to record and read JFR files and inspect them in JMC
- [notes/beyond-ddia-perf-roadmap.md](notes/beyond-ddia-perf-roadmap.md): JVM, HikariCP, virtual threads, tracing, container limits, and future Phase 2 security
