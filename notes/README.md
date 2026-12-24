# DDIA 2nd Edition Notes & Chapter Roadmap

How we run this repo: **one evolving Clinical Alert Feed app** for chapters that gain clarity from real Postgres, Java, and k6 numbers. **Notes only** for chapters where spinning up code would mostly be ceremony.

## Chapter Map (DDIA 2nd Edition, 14 chapters)

| Ch. | Topic | Status | Approach | Concrete idea for this repo |
| --- | --- | --- | --- | --- |
| 1 | Trade-Offs in Data Systems Architecture | Pending | Notes only | Summarize key tradeoffs (single-node vs distributed, cloud vs self-hosted) against this app. |
| 2 | Defining Nonfunctional Requirements | **Done** | **Code (`backend/`, `k6/`, `frontend/`)** | Pull vs Push vs Hybrid fan-out, broadcast ("celebrity") write storm, k6 percentiles, JFR profiling, `CROSS JOIN LATERAL` fix. See [ch02.md](ch02.md). |
| 3 | Data Models and Query Languages | Next | Evolve app | Compare normalized join tables (`care_assignments`), Postgres `jsonb` payloads, and recursive/graph-style unit hierarchies on the same data. |
| 4 | Storage and Retrieval | Planned | SQL + notes | Already started with our leftmost prefix discovery! Go deeper on B-tree vs LSM-tree, index-only scans, `VACUUM`, and table bloat after 5M inserts. |
| 5 | Encoding and Evolution | Planned | Notes (optional small test) | Forward/backward compatibility when adding fields to `AlertItem`; when JSON stops being enough (Protobuf/Avro). |
| 6 | Replication | Planned | Evolve (`docker-compose.yml`) | Add a Postgres read replica, route feed reads to it, and measure replication lag after posting a `CODE_BLUE` alert. |
| 7 | Sharding | Planned | Notes + small SQL test | Compare shard keys (`clinician_id` vs `patient_id`). Tie directly back to the hot-spot problem from `is_broadcast = true`. |
| 8 | Transactions | Planned | Evolve app | Reproduce a real concurrency bug (lost update or duplicate fan-out) with k6, compare `READ COMMITTED` vs `REPEATABLE READ` vs `SERIALIZABLE`. |
| 9 | The Trouble with Distributed Systems | Planned | Notes only | Partial failures, timeouts, clock skew, and GC stop-the-world pauses (tie back to `jdk.GCPhasePause`). |
| 10 | Consistency and Consensus | Planned | Notes only | Linearizability, total order broadcast, two-phase commit, and why Raft/consensus exists. |
| 11 | Batch Processing | Planned | Notes (optional small job) | Daily/hourly alert rollup reports without hurting live OLTP feed reads. |
| 12 | Stream Processing | Planned | Evolve app (optional broker) | Move `clinician_feed` fan-out off the synchronous HTTP request path using the outbox pattern or a log-based broker (like Kafka). |
| 13 | A Philosophy of Streaming Systems | Planned | Notes only | Change data capture (CDC), unbundling databases, and end-to-end idempotency. |
| 14 | Doing the Right Thing | Planned | Notes only | Patient privacy, audit logs, alert fatigue, bias, and governance in healthcare systems. |

## Supporting Notes in This Folder

- [ch02.md](ch02.md): All Chapter 2 experiments (`pull`, `push`, broadcast storm, `hybrid` before/after `LATERAL`), scoreboard, and composite index rule.
- [jfr-jmc-cheatsheet.md](jfr-jmc-cheatsheet.md): Recording JFR on macOS, reading the top events (`SocketRead`, `GCPhasePause`, `ExecutionSample`), and navigating JMC.
- [beyond-ddia-perf-roadmap.md](beyond-ddia-perf-roadmap.md): Real-world performance topics DDIA skips (G1GC vs ZGC, HikariCP, virtual threads, allocation rate, JIT warmup, OpenTelemetry, container limits, and Phase 2 security).

## Rule for Every New Chapter

1. Write a short **Expected** prediction before running a test.
2. Record what **Happened** with real numbers (`req/s`, p50/p95/max, row counts, `EXPLAIN ANALYZE`).
3. Explain **Why** in plain English, plus what tradeoff you accepted.
4. Only add code if the experiment needs it. Do not build boilerplate just to check a box.
