# TurboIngest (Event System)

A small Spring Boot service that ingests manufacturing-style events in batches, performs server-side validation, deduplicates/upserts by `eventId`, and exposes simple stats endpoints.

This repo is intentionally minimal: the “storage layer” is an in-memory `ConcurrentHashMap` and the controller performs the core ingestion logic.

---

## 1) Architecture

**High-level flow**

1. **Client** sends a `POST /events/batch` request with a JSON array of events.
2. **Controller (`EventController`)**:
   - Sets `receivedTime` on the server for each event.
   - Validates required fields and business rules.
   - Performs an atomic upsert into an in-memory store keyed by `eventId`.
   - Returns counts (`accepted`, `deduped`, `updated`, `rejected`) plus rejection reasons.
3. **In-memory store (`InMemoryStore`)** holds the latest “winning” event per `eventId`.
4. **Stats endpoints** scan the in-memory store to compute aggregates for a time window.

**Core components**

- `EventsystemApplication`: Spring Boot entry point.
- `EventController`: REST API for ingestion and stats.
- `Event`: data model (POJO via Lombok).
- `InMemoryStore`: shared concurrent map storage.
- `PerformanceBenchmark`: a small console benchmark that generates synthetic events and calls the controller directly.

**Why an in-memory store?**

It keeps the focus on ingestion rules, dedupe/update semantics, and concurrency behavior without introducing database configuration or operational dependencies.

---

## 2) Dedupe/update logic

### Key idea: “one record per `eventId`”

All events are logically grouped by `eventId`. The store is keyed as:

- **Key**: `eventId` (String)
- **Value**: full `Event` payload (see data model below)

### How payloads are compared

Deduplication is based on **payload equality**.

- The `Event` class uses Lombok’s `@EqualsAndHashCode(exclude = {"receivedTime"})`.
- This means **two events are considered equal if all fields match except `receivedTime`**.

So the comparison is effectively:

- Equal when: `eventId`, `eventTime`, `machineId`, `durationMs`, `defectCount` match.
- Ignored in equality: `receivedTime`.

This choice matters because `receivedTime` is set by the server at ingest time, so it would otherwise prevent meaningful dedupe.

### How the “winning” record is chosen

For a given `eventId`:

1. **New event (no existing record)** → store it and mark `ACCEPTED`.
2. **Exact duplicate payload** (existing equals new, ignoring receivedTime) → keep existing and mark `DEDUPED`.
3. **Different payload** → compare server `receivedTime` values:
   - If new `receivedTime` is after existing `receivedTime` → replace existing and mark `UPDATED`.
   - Otherwise → keep existing and mark `DEDUPED`.

If parsing `receivedTime` fails for any reason, the code defaults to updating with the new event.

### Why `receivedTime` (server time) instead of `eventTime` (device time)?

- `eventTime` is client-provided and may be skewed or malformed.
- `receivedTime` is server-assigned and monotonic enough for a deterministic “last write wins” rule within a single server process.

Tradeoff: in a distributed system, server `receivedTime` is only meaningful per node unless you enforce consistent clocks or move ordering to a shared store.

---

## 3) Thread-safety

### What needs to be thread-safe?

- Multiple requests can ingest events concurrently.
- Multiple threads might attempt to upsert the **same `eventId`** at the same time.

### What makes it thread-safe here?

**Storage structure**

- The store is a `ConcurrentHashMap<String, Event>`.

**Atomic per-key update**

- Updates use `ConcurrentHashMap.compute(eventId, (id, existing) -> ...)`.
- `compute` provides an **atomic read-modify-write** for that key.

Practical implications:

- For the same `eventId`, the function passed to `compute` is applied atomically, preventing lost updates.
- For different `eventId`s, updates can proceed concurrently.

**No explicit locks**

- There are no `synchronized` blocks or explicit locks.
- Concurrency control is provided by `ConcurrentHashMap`’s internal synchronization and per-key atomicity.

### What this does NOT guarantee

- There is no database constraint because there is no database.
- There is no transaction boundary across the entire batch; each event is processed independently.
- Stats endpoints iterate over the map while ingestion may mutate it. With `ConcurrentHashMap`, iteration is weakly consistent (safe, but not a snapshot). This is acceptable for simple “near-real-time” stats.

---

## 4) Data model

### Event fields

`Event` has the following fields:

- `eventId` (String): unique identifier for dedupe/upsert.
- `eventTime` (String): ISO-8601 timestamp from the client/device.
- `receivedTime` (String): ISO-8601 timestamp assigned by the server at ingest.
- `machineId` (String): machine identifier used for stats queries.
- `durationMs` (Long): duration; validated with bounds.
- `defectCount` (Integer): defects count; `-1` is treated as “unknown” in stats.

### In-memory “schema”

The store is effectively:

- `DB: ConcurrentHashMap<String, Event>`

Where the single row for a given `eventId` is the currently “winning” record.

If you were to model this as a table, conceptually it’s:

| column        | type        | notes |
|--------------|-------------|------|
| event_id     | VARCHAR PK  | dedupe key |
| event_time   | TIMESTAMP   | client time |
| received_time| TIMESTAMP   | server time |
| machine_id   | VARCHAR     | stats dimension |
| duration_ms  | BIGINT      | validated |
| defect_count | INT         | `-1` treated as unknown |

---

## 5) Performance strategy ("1000 events within 1 sec")

This implementation hits the “1000 events < 1 second” target primarily by staying simple and avoiding heavyweight work per event.

**What keeps it fast**

- **In-memory storage**: no network calls, no disk I/O, no ORM overhead.
- **O(1) per-event keying**: `eventId` maps directly to a record in `ConcurrentHashMap`.
- **Atomic compute per key**: a single atomic operation per event for the upsert decision.
- **Minimal allocation**: events are processed one-by-one; the response is a few counters plus a list of rejection reasons.

**Where time is spent**

- `Instant.parse(...)` for validation and update rules.
- JSON parsing (when called via HTTP) and Spring MVC plumbing.

**Benchmark harness**

- `PerformanceBenchmark` generates synthetic events and calls `EventController.ingestBatch(...)` directly.
- Direct invocation removes HTTP + JSON overhead, focusing on the ingestion logic itself.

If you want to benchmark the full HTTP path, you’d use an HTTP load test tool (e.g., `wrk`, `hey`, JMeter) against `POST /events/batch`.

---

## 6) Edge cases & assumptions

### Validation rules

- `durationMs` must be present.
- `durationMs` must be `>= 0` and `<= 6 hours`.
- `eventTime` must parse as ISO-8601.
- `eventTime` cannot be more than 15 minutes in the future.

### Dedupe/update assumptions

- “Same payload” means equality ignoring `receivedTime`.
- “Newer wins” uses server `receivedTime`.
- If `receivedTime` is unparsable, the code assumes the new record should win (fails open toward update).

### Stats assumptions

- The `/events/stats` endpoint computes:
  - `eventsCount` in `[start, end)` (start inclusive, end exclusive).
  - `defectsCount` sums only defect counts that are not `null` and not `-1`.
  - `avgDefectRate = defectsCount / windowHours`.
  - `status` is `Healthy` if rate < 2.0 else `Warning`.

- The `/events/stats/top-defect-lines` endpoint needs `factoryId` and `lineId`, but the ingested event payload only includes `machineId`.
  - To keep the example self-contained, the controller **mimics** this mapping via helper methods (`getFactoryForMachine`, `getLineForMachine`).
  - Tradeoff: results are deterministic-ish for a single run, but not a real representation of a factory/line dimension.

### Tradeoffs

- In-memory state resets on restart.
- No durability or replication.
- Stats are “eventually consistent” with ingestion under concurrency.

---

## 7) Setup & run instructions

### Prerequisites

- Java 21 (or compatible, depending on your environment)
- Maven (or use the included Maven wrapper)

### Run the Spring Boot app

From the `eventsystem/` directory:

- Windows (PowerShell):
  - `./mvnw.cmd spring-boot:run`
- macOS/Linux:
  - `./mvnw spring-boot:run`

The service will start on the default Spring Boot port (typically 8080).

### API usage

- Ingest a batch:
  - `POST http://localhost:8080/events/batch`
  - Body: JSON array of events

- Stats for a machine:
  - `GET http://localhost:8080/events/stats?machineId=M-1&start=...&end=...`

- Top defect lines:
  - `GET http://localhost:8080/events/stats/top-defect-lines?factoryId=F01&start=...&end=...&limit=10`

Sample payloads exist at the repo root:

- `test-events.json`
- `test-update.json`
- `test-with-received.json`

### Run tests

From the `eventsystem/` directory:

- Windows:
  - `./mvnw.cmd test`
- macOS/Linux:
  - `./mvnw test`

### Run the benchmark

Option A (recommended): run the `PerformanceBenchmark` main class from your IDE.

Option B: run via Maven exec plugin (if configured) or via your IDE run configuration.

The benchmark prompts for an event count, generates synthetic events, and prints throughput.

---

## 8) What I would improve with more time

If this moved beyond a toy/local prototype:

1. **Replace in-memory map with a real datastore**
   - Enforce `eventId` uniqueness via PK/unique index.
   - Implement update rules with DB-side semantics (e.g., optimistic locking, compare-and-set, or “last write wins” with a version).

2. **Clarify ordering semantics**
   - Use a dedicated monotonically increasing version or ingest sequence rather than server clock time.
   - Consider event-time vs ingest-time ordering depending on requirements.

3. **Make ingestion API more explicit**
   - Return per-event statuses (optional) or a compact error code model.
   - Validate required fields like `eventId`, `machineId`, and `eventTime` presence explicitly.

4. **Improve performance realism**
   - Benchmark via HTTP with realistic payload sizes.
   - Add metrics (Micrometer) and profiling guidance.

5. **Harden stats**
   - Replace `System.out.println` with structured logging.
   - Provide consistent snapshot semantics for stats if needed.

6. **Operational features**
   - Add retention/eviction strategy (in-memory map grows unbounded).
   - Add health checks and readiness endpoints.
