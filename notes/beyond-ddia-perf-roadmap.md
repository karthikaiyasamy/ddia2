# Beyond DDIA: Real-World Performance Roadmap

DDIA teaches the **architecture layer** (pull vs push, indexes, replication, p95).
Once the architecture and SQL queries are fixed, this is the next layer down: where real-world slowdowns hide, and what tools find them.

## The Latency Ladder (fix in this order)

1. **Architecture & data model** (DDIA territory): pull vs push, caching, batching, avoiding N+1 queries.
2. **Database**: missing indexes, slow joins, lock contention, connection pool exhaustion (HikariCP vs Postgres).
3. **App code & concurrency**: thread pool starvation, blocking calls, huge temporary objects in hot loops.
4. **JVM & Garbage Collection**: stop-the-world GC pauses spiking p99 / max latency.
5. **OS, Network & Hardware**: CPU throttling (Docker/Kubernetes), memory swapping, disk IOPS, noisy neighbors.

Always fix 1 and 2 first (10x to 100x wins), then profile 3 and 4 when p95 / p99 still hurts.

---

## Quick Reference: G1GC vs ZGC

| | **G1GC** (Java default) | **ZGC** (Generational ZGC in Java 21+) |
| --- | --- | --- |
| **How it feels** | Great average speed, occasional short freezes ("stop-the-world") | Almost zero freezes (usually < 1 ms pauses) |
| **Best for** | Most apps, max req/s, smaller heaps | Huge heaps, strict p99 / p99.9 latency targets |
| **Tradeoff** | Can spike p99/max under heavy allocation | Uses slightly more CPU and memory overhead |

## Profiling Toolkit

- **JFR (Java Flight Recorder)**: built into Java 21, ~1% CPU overhead, safe in production. Records CPU hotspots, allocations, GC pauses, lock contention, and thread waits.
- **JMC (JDK Mission Control)**: desktop GUI to open `.jfr` files and inspect automated analysis, timelines, and hotspots.
- **async-profiler**: great for CPU and allocation flame graphs (including native/OS time).

---

## Next-Level Topics Checklist (DDIA skips these)

- [x] **JFR + JMC hands-on**: recorded a 20s `broadcast-push.jfr` while k6 hammered `push` mode on this repo, then inspected GC pauses, CPU samples, and socket reads.
- [ ] **G1GC vs ZGC experiment**: run the same k6 test with `-XX:+UseG1GC` vs `-XX:+UseZGC -XX:+ZGenerational` and compare p95 / p99 / max.
- [ ] **Connection pool tuning**: HikariCP pool size vs Postgres `max_connections` (and what happens when the pool is too small or too big).
- [ ] **HTTP server threads / virtual threads**: Java 21 virtual threads vs the default Tomcat thread pool.
- [ ] **Allocation rate & object churn**: reducing temporary garbage so GC barely has to run.
- [ ] **JIT warmup**: why the first few seconds of a load test are always slower.
- [ ] **OpenTelemetry / distributed tracing**: seeing *which* microservice or DB call ate the time.
- [ ] **Linux / container limits**: CPU throttling in Docker/Kubernetes causing weird p99 spikes.

## Phase 2: Security & Auth Checklist (add after DDIA + perf experiments)

Do this later (ideally on its own branch) so login overhead does not muddy baseline DB/JVM benchmarks.

- [ ] **Authentication (Spring Security)**: username/password login with **BCrypt** or **Argon2** hashing (and measure its CPU cost in JFR under load).
- [ ] **Authorization**: enforce that a clinician can only read their own feed (prevent changing `/clinicians/1/feed` to `/clinicians/2/feed`), and restrict `CODE_BLUE` broadcasts to authorized roles.
- [ ] **Sessions vs JWT / OIDC**: compare HttpOnly session cookies vs Bearer JWTs (or try Keycloak / OIDC, common in BC government and health apps).
- [ ] **Angular integration**: login page, route guard, and HTTP interceptor.
- [ ] **Authenticated load tests**: update `k6/feed-load.js` to log in or attach tokens and compare overhead.

## Notes & Findings Log

### JFR Hands-On Cheat Sheet (Mac Homebrew OpenJDK)

For the full event decoder table, JMC tab walkthrough, and decision tree, see [notes/jfr-jmc-cheatsheet.md](jfr-jmc-cheatsheet.md).

`jfr` is not always on your default `PATH`; use `/opt/homebrew/opt/openjdk/bin/jfr` (or `openjdk@21`).

1. **Find your Java PID**
   ```sh
   jps -l
   ```
2. **Record 20s with profile settings**
   ```sh
   jcmd <PID> JFR.start name=broadcast duration=20s settings=profile filename=/Users/karthik/dev/ddia2/broadcast-push.jfr
   ```
3. **Run the quick summary**
   ```sh
   /opt/homebrew/opt/openjdk/bin/jfr summary broadcast-push.jfr
   ```
4. **Inspect the 4 events that matter most (in this order)**
   ```sh
   # 1. Waiting on DB / network?
   /opt/homebrew/opt/openjdk/bin/jfr print --events jdk.SocketRead broadcast-push.jfr | head -n 40

   # 2. GC pauses spiking p99/max?
   /opt/homebrew/opt/openjdk/bin/jfr print --events jdk.GCPhasePause broadcast-push.jfr | head -n 60

   # 3. Java CPU hot methods?
   /opt/homebrew/opt/openjdk/bin/jfr print --events jdk.ExecutionSample broadcast-push.jfr | head -n 60

   # 4. Heavy lock contention?
   /opt/homebrew/opt/openjdk/bin/jfr print --events jdk.JavaMonitorEnter broadcast-push.jfr | head -n 40
   ```

Optional GUI: `brew install --cask jdk-mission-control` to open `.jfr` files visually in JMC.

### Finding 1: Broadcast Push Storm (`broadcast-push.jfr`)

**Expected:**
- Slowness (`16 ms` avg, `510 ms` max) could be GC pauses, Java CPU, or Postgres waiting.

**Happened:**
- `jdk.SocketRead`: **`4,384` events** (#1 event in the file), Tomcat threads (`http-nio-8080-exec-*`) parked on `localhost:5432` inside `org.postgresql.core.PGStream.receiveChar()`.
- `jdk.GCPhasePause`: tiny **`1.1 ms` to `4.6 ms`** pauses (G1GC was completely healthy).
- `jdk.ExecutionSample`: only **`158` events** in 20s (Java CPU was barely working).

**Why:**
- The bottleneck is **Postgres write fan-out** (`500` inserts + index updates per broadcast alert), NOT GC or slow Java code. Switching G1GC to ZGC here would not fix the problem. The real fix is hybrid fan-out (pull for `is_broadcast = true` units).
