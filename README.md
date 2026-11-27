# Clearance

**A multithreaded Java ingest and search service on Apache Accumulo where every user sees only the data they are cleared to see.**

Clearance loads documents into [Apache Accumulo](https://accumulo.apache.org/), labels every cell with a security expression such as `RESTRICTED&HR`, and serves keyword, phrase and time series queries over a small REST API. The same query run by two users returns two different answers. Accumulo, not the application, enforces the difference.

[![CI](https://github.com/NurullokhM06/clearance/actions/workflows/ci.yml/badge.svg)](https://github.com/NurullokhM06/clearance/actions/workflows/ci.yml)

```bash
# Same question, different users: how many HR documents are there in January?
curl 'localhost:8080/timeseries?user=alice&department=HR'   # counts PUBLIC documents only
curl 'localhost:8080/timeseries?user=bob&department=HR'     # also INTERNAL and RESTRICTED&HR
curl 'localhost:8080/search?user=bob&q=salary+adjustment'   # each result shows its label
```

## Why

Accumulo's defining feature is **cell level security**: every key/value pair carries a visibility expression, and the tablet server checks it against the reader's authorizations before anything leaves the server. That is what makes it the storage layer for multi level data platforms such as [DataWave](https://github.com/NationalSecurityAgency/datawave) and [Timely](https://github.com/NationalSecurityAgency/timely). I built Clearance to learn that model from the inside: ingest at scale, index design, server side iterators, and the "trusted service queries on behalf of a user" pattern.

## Architecture

```mermaid
flowchart LR
    SRC[Generator or CSV] --> R[Reader thread]
    R -->|batches, bounded queue| W1[Worker 1]
    R --> W2[Worker 2]
    R --> WN[Worker N]
    W1 & W2 & WN -->|label + tokenize| MTBW[MultiTableBatchWriter]
    MTBW --> REC[(clearance_records)]
    MTBW --> IDX[(clearance_index)]
    MTBW --> TS[(clearance_timeseries<br/>SummingCombiner)]
    API[REST API] -->|scan with the user's own authorizations| REC & IDX & TS
    API -.->|PhraseRowFilter runs on the tablet server| REC
    U[alice / dave / bob / carol] --> API
```

### Data model

| Table | Row | Column family | Column qualifier | Visibility | Value |
| --- | --- | --- | --- | --- | --- |
| `clearance_records` | document id | `f` | field name | document label | field value |
| `clearance_index` | search term | `r` | document id | document label | empty |
| `clearance_timeseries` | hour (`2026-01-05T13`) | `count` | department | document label | count, summed |

Index and count entries carry the **same label as the document**. Otherwise a user could learn that a restricted document exists from a search hit or a count, even without being able to read it.

### Security labels

| Sensitivity | Label | Who can read |
| --- | --- | --- |
| PUBLIC | `PUBLIC` | anyone with `PUBLIC` |
| INTERNAL | `INTERNAL` | anyone with `INTERNAL` |
| RESTRICTED | `RESTRICTED&<DEPT>` | needs `RESTRICTED` **and** the department |

| Demo user | Authorizations | Role |
| --- | --- | --- |
| alice | PUBLIC | contractor |
| dave | PUBLIC, INTERNAL, ENGINEERING | engineer without restricted clearance |
| bob | PUBLIC, INTERNAL, RESTRICTED, HR | HR analyst |
| carol | all | auditor |

## Design decisions

- **Multithreaded ingest with back pressure.** One reader thread fills a bounded `ArrayBlockingQueue` with batches; N worker threads label, tokenize and build mutations. If workers or Accumulo fall behind, the reader blocks instead of buffering the dataset in memory. Workers share one thread safe `MultiTableBatchWriter`, which groups mutations by tablet server. A failing worker records the error and keeps draining the queue, so the reader can never deadlock.
- **Inverted index for search.** Multi word queries scan one index row per term and intersect the document ids, then fetch the documents in parallel with a `BatchScanner`.
- **Server side filtering with a custom iterator.** `PhraseRowFilter` extends Accumulo's `RowFilter` and runs inside the tablet server, dropping non matching documents before they cross the network. Visibility filtering runs before user iterators, so the filter never sees cells the user can't read.
- **Counts without read modify write.** Each document writes a count of `1`. A `SummingCombiner` adds them up during scans and compactions, the same approach Timely uses for metrics. Hourly row keys sort lexicographically, so a time range is a row range.
- **Trusted service pattern.** The API connects as a service account holding every authorization, then scans with *the requesting user's* authorizations only. DataWave's query layer works the same way.
- **No web framework.** The API uses the JDK's built in HTTP server, which keeps Jetty version conflicts with Hadoop off the classpath.

## Run it

**Docker (no Java needed):**

```bash
docker compose up --build
./scripts/demo.sh            # same queries as all four users
```

**Locally (Java 17+ and Maven):**

```bash
./run.sh                     # embedded cluster + 100k demo documents + API on :8080
./run.sh dev --records 500000 --threads 8 --csv data/sample.csv
```

`dev` mode starts a real single node Accumulo cluster in child processes (ZooKeeper, manager and tablet server, with Hadoop libraries on the local filesystem) using `MiniAccumuloCluster`. To use an existing cluster instead:

```bash
./run.sh ingest --client-props accumulo-client.properties --records 1000000 --threads 8
./run.sh serve  --client-props accumulo-client.properties --port 8080
```

When running against an external cluster, copy `target/clearance.jar` into Accumulo's `lib/` directory so tablet servers can load `PhraseRowFilter`.

## API

| Endpoint | Example |
| --- | --- |
| `GET /users` | users and their authorizations |
| `GET /search` | `?user=bob&q=salary+adjustment&limit=10` (all terms must match) |
| `GET /phrase` | `?user=bob&q=salary adjustment` (substring match, filtered server-side) |
| `GET /timeseries` | `?user=carol&from=2026-01-05T00:00:00Z&to=2026-01-05T23:59:59Z&department=HR` |
| `GET /health` | liveness check |

Unknown users get `403`; bad parameters get `400`.

## Benchmark

**On GitHub (no setup):** Actions tab → **Benchmark** → **Run workflow**. The results table appears on the run's summary page, and `benchmark.csv` is attached as an artifact.

**Locally:**

```bash
./run.sh benchmark --records 1000000 --threads 1,2,4,8,16
```

Each thread count runs on freshly created tables with the same seeded data, after a warm up run. Results are written to `benchmark.csv`.

Results for 1,000,000 documents (about 21 million key/value entries across the three tables) on a GitHub Actions runner: 4 vCPUs, 15 GB RAM, AMD EPYC 9V74, one embedded tablet server.

| Threads | Seconds | Docs/sec | Entries/sec |
| --- | --- | --- | --- |
| 1 | 50.4 | 19,851 | 420,538 |
| **2** | **47.9** | **20,882** | **442,367** |
| 4 | 51.6 | 19,363 | 410,195 |
| 8 | 53.0 | 18,864 | 399,617 |
| 16 | 53.5 | 18,709 | 396,339 |

**What it shows:** throughput peaks at 2 threads and then slowly drops. Client-side work (labeling, tokenizing, building mutations) is not the bottleneck. With one tablet server and tables that are not pre-split, each table lives in a single tablet, so every write funnels through the same place, and extra client threads only add contention. The next experiment is to pre-split the index and records tables and spread rows across tablets (see "What I'd add next").

## Tests

```bash
mvn verify
```

- **Unit tests:** tokenizer, label policy, data generator, CSV parsing.
- **Integration tests:** run against an embedded Accumulo cluster. They check that each user sees exactly the right documents for search, phrase and time series queries, that labels are returned, that counts are summed by the combiner, and that multithreaded ingest loads every document.

GitHub Actions runs the full suite on every push.

## Project layout

```
src/main/java/com/nurullokh/clearance/
  App.java                    CLI: dev, benchmark, ingest, serve
  ingest/Ingester.java        thread pool, bounded queue, batch writer
  store/                      table layout, mutations, users and authorizations
  security/LabelPolicy.java   document -> visibility expression
  iterators/PhraseRowFilter   server-side custom iterator
  query/QueryService.java     search, phrase, time series
  api/ApiServer.java          JSON HTTP API
  data/                       seeded generator, CSV reader
```

## What I'd add next

- Shard the records table by day and hash (as DataWave does) so ingest spreads across tablet servers instead of landing on one tablet.
- Pre split tables and compare throughput.
- Run against a multi node cluster with HDFS.
- Pass the end user's identity through a signed token instead of a query parameter.

## License

MIT
