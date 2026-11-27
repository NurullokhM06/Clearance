package com.nurullokh.clearance.ingest;

import java.time.Duration;

/** Result of one ingest run. */
public record IngestStats(int threads, long documents, long entries, Duration elapsed) {

  public double documentsPerSecond() {
    double seconds = elapsed.toNanos() / 1_000_000_000.0;
    return seconds == 0 ? 0 : documents / seconds;
  }

  public double entriesPerSecond() {
    double seconds = elapsed.toNanos() / 1_000_000_000.0;
    return seconds == 0 ? 0 : entries / seconds;
  }

  @Override
  public String toString() {
    return String.format(
        "threads=%d documents=%,d entries=%,d time=%.2fs rate=%,.0f docs/s (%,.0f entries/s)",
        threads,
        documents,
        entries,
        elapsed.toMillis() / 1000.0,
        documentsPerSecond(),
        entriesPerSecond());
  }
}
