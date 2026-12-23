# JFR, JMC & Profiling Cheat Sheet

Your quick field guide for finding out **where time actually goes** inside a Java app before guessing or optimizing.

---

## 1. Quick Record Commands

On Mac with Homebrew OpenJDK, `jfr` may not be on your default `PATH`:
- Binary path: `/opt/homebrew/opt/openjdk/bin/jfr` (or `/opt/homebrew/opt/openjdk@21/bin/jfr`)

```sh
# 1. Find your Java app's PID
jps -l

# 2. Record for 20s (profile = extra detail for load tests / debugging)
jcmd <PID> JFR.start name=test duration=20s settings=profile filename=/Users/karthik/dev/ddia2/run.jfr

# 3. Check if a recording is still running
jcmd <PID> JFR.check

# 4. Stop early and dump immediately (if you didn't set duration)
jcmd <PID> JFR.stop name=test

# 5. Quick table of contents
/opt/homebrew/opt/openjdk/bin/jfr summary run.jfr
```

### `settings=default` vs `settings=profile`

| Setting | Overhead | Best for |
| --- | --- | --- |
| `settings=default` | ~1% CPU | Always-on or safe production capture |
| `settings=profile` | Slightly higher | Local load tests and short incident captures (richer allocation, lock, and I/O detail) |

*(Tip: `*.jfr` is in `.gitignore`, so recordings will not pollute Git.)*

---

## 2. The JFR Event Decoder Table

You do **not** need to read all 100+ event types. Start with these:

| Category | Event name | Plain-English question | What to look at / red flag |
| --- | --- | --- | --- |
| **DB / Network** | `jdk.SocketRead` | "Are threads waiting on Postgres or another API?" | Check `port` (`5432` = Postgres, `443` = HTTPS) and `duration`. Many long waits = downstream bottleneck. |
| **DB / Network** | `jdk.SocketWrite` | "Are we stuck sending huge payloads?" | Large `bytesWritten` or long `duration`. |
| **GC** | `jdk.GCPhasePause` | "Is GC freezing the app (stop-the-world)?" | Check `duration`. A few ms = healthy. Frequent pauses > `50 ms` = hurts p99/max. |
| **GC** | `jdk.G1HeapSummary` | "Is the heap filling up or nearly full?" | Heap `used` staying close to `max` after GC = memory pressure or leak. |
| **CPU** | `jdk.ExecutionSample` | "Is my Java code burning CPU?" | Top of `stackTrace`. Same method over and over = hot loop. |
| **CPU (Native)** | `jdk.NativeMethodSample` | "Is native / OS / C code burning CPU?" | Often points to compression, TLS, regex, or syscalls. |
| **Memory** | `jdk.ObjectAllocationSample` | "What code is creating tons of garbage?" | High allocation rate forces GC to run constantly. Look at `stackTrace` and `objectClass`. |
| **Locks** | `jdk.JavaMonitorEnter` | "Are threads fighting over a `synchronized` lock?" | Long `duration` or high count = requests lining up single-file behind a lock. |
| **Locks / Pools** | `jdk.ThreadPark` | "Are threads waiting for a pool/queue/semaphore?" | Common for HikariCP waiting for a DB connection or thread pools waiting for work. |
| **Exceptions** | `jdk.JavaExceptionThrow` | "Are we throwing exceptions in hot paths?" | Stack traces are expensive. Thousands/sec = big hidden CPU cost. |
| **JIT Warmup** | `jdk.Compilation` | "Was the app still warming up?" | Heavy JIT activity early in a run explains slow first few seconds. |
| **System** | `jdk.CPULoad` | "Is the JVM or the whole machine maxed out?" | Compare `jvmUser` vs `machineTotal`. High `machineTotal` with low `jvmUser` = another process (like Postgres!) is eating CPU. |

---

## 3. 4-Step Recipe to Read Any `.jfr` File

1. **Table of contents first**
   ```sh
   /opt/homebrew/opt/openjdk/bin/jfr summary run.jfr
   ```
   Look at the **top 3 events by Count**. That instantly points to the problem category.

2. **Check waiting / I/O**
   ```sh
   /opt/homebrew/opt/openjdk/bin/jfr print --events jdk.SocketRead run.jfr | head -n 40
   ```
   Read 4 fields: `duration`, `port`, `eventThread`, `stackTrace`.

3. **Check GC pauses (rule out memory freezes)**
   ```sh
   /opt/homebrew/opt/openjdk/bin/jfr print --events jdk.GCPhasePause run.jfr | head -n 60
   ```
   `PT0.004S` means `4 ms` (ISO-8601 duration format). If pauses are tiny, **do not waste time tuning GC**.

4. **Check CPU & Locks (if I/O and GC look fine)**
   ```sh
   /opt/homebrew/opt/openjdk/bin/jfr print --events jdk.ExecutionSample run.jfr | head -n 60
   /opt/homebrew/opt/openjdk/bin/jfr print --events jdk.JavaMonitorEnter run.jfr | head -n 40
   ```

*(Bonus: add `--json` to any `jfr print` command if you want structured output for scripts.)*

---

## 4. Reading `.jfr` Visually in JMC (JDK Mission Control)

Install once:
```sh
brew install --cask jdk-mission-control
```

Open your `.jfr` file in JMC and check these tabs **in order**:

1. **Automated Analysis Results** (top-left): color-coded scorecard (red/yellow/green) with plain-English hints.
2. **Garbage Collections**: pause timeline and max pause duration.
3. **Method Profiling**: hottest Java methods by CPU sample count.
4. **Memory / TLAB Allocations**: which classes create the most garbage.
5. **Lock Instances**: which locks threads waited on the longest.
6. **Socket I/O**: which hosts/ports (`5432`, etc.) caused the longest waits.

---

## 5. Quick Decision Tree ("I saw X, so what next?")

- Lots of long **`jdk.SocketRead` on port `5432`** -> Fix **SQL / indexes / fan-out / connection pool** first (like our `broadcast-push.jfr`!).
- Huge **`jdk.GCPhasePause` (> 50 ms)** -> Reduce **allocation rate** first, then evaluate **G1GC vs ZGC** or heap sizing.
- High **`jdk.ExecutionSample`** in your code -> Optimize the hot algorithm / loop / regex / JSON serialization.
- High **`jdk.JavaMonitorEnter`** -> Shrink the `synchronized` block or replace with a lock-free / concurrent data structure.
- High **`jdk.ThreadPark`** in HikariCP -> Check if DB queries are slow or pool size is too small for concurrency.
- Low `jvmUser`, high `machineTotal` in **`jdk.CPULoad`** -> Another process (Postgres, sidecar, noisy neighbor) is eating the CPU.

---

## 6. Bonus Tool: `async-profiler`

When you want crisp **interactive HTML flame graphs** (CPU or allocation, including native/OS frames JFR can miss), `async-profiler` is the classic companion to JFR:
- Shows wide bars = where the most time or memory went.
- Pairs great with JFR for deep dives.
