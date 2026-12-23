# DDIA2 Companion: Clinical Alert Feed

One evolving Java 21 + Spring Boot (`JdbcTemplate`) + Postgres + Angular repo for *Designing Data-Intensive Applications (2nd Edition)*.

## Project Structure

- `backend/` : Spring Boot API (`pom.xml`, `src/`)
- `frontend/` : Angular UI (BC health-authority inspired look)
- `k6/` : Load test scripts
- `notes/` : Chapter experiment logs and performance roadmap
- `docker-compose.yml` : Local Postgres 17 setup

## Chapter 2 Mapping

| DDIA Concept | Here |
|---|---|
| `users` | `clinicians` |
| `posts` | `alerts` |
| `follows` | `care_assignments` |
| home timeline (push) | `clinician_feed` |
| celebrity | hospital-wide broadcast unit |

## Quick Start

1. **Create your local `.env`** (gitignored; never commit real passwords)
   ```sh
   cp .env.example .env
   ```
   Edit `DB_PASSWORD` in `.env` if needed.

2. **Start Postgres**
   ```sh
   docker compose up -d
   ```

3. **Use Java 21** (if not your default)
   ```sh
   export JAVA_HOME=/opt/homebrew/opt/openjdk@21
   export PATH="$JAVA_HOME/bin:$PATH"
   ```

4. **Seed deterministic data** (and start the backend)
   ```sh
   cd backend
   mvn spring-boot:run -Dspring-boot.run.arguments="--seed"
   ```
   (Next times without resetting data: `mvn spring-boot:run`)

5. **Check row counts**
   ```sh
   curl http://localhost:8080/api/health
   ```

6. **Run load tests**
   ```sh
   k6 run -e MODE=pull k6/feed-load.js
   k6 run -e MODE=push k6/feed-load.js
   ```

7. **Run the Angular UI** (optional, proxies `/api` to `http://localhost:8080`)
   ```sh
   cd frontend
   npm start
   ```
   Open `http://localhost:4200`.

Log results in `notes/ch02.md` using **Expected / Happened / Why**.

Beyond DDIA (JVM, G1GC vs ZGC, JFR/JMC, connection pools, virtual threads, tracing, container limits, and future Phase 2 security): see [notes/beyond-ddia-perf-roadmap.md](notes/beyond-ddia-perf-roadmap.md).
