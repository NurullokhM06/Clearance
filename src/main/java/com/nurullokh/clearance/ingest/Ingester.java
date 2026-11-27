package com.nurullokh.clearance.ingest;

import com.nurullokh.clearance.model.Document;
import com.nurullokh.clearance.security.LabelPolicy;
import com.nurullokh.clearance.store.DocumentMutations;
import com.nurullokh.clearance.store.Tables;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import org.apache.accumulo.core.client.AccumuloClient;
import org.apache.accumulo.core.client.BatchWriter;
import org.apache.accumulo.core.client.BatchWriterConfig;
import org.apache.accumulo.core.client.MultiTableBatchWriter;
import org.apache.accumulo.core.data.Mutation;

/**
 * Multithreaded ingest.
 *
 * <p>The calling thread reads documents and hands them to workers in batches through a bounded
 * queue. The bound gives back-pressure: if workers (or Accumulo) fall behind, the reader blocks
 * instead of buffering the whole dataset in memory. Each worker labels and tokenizes its documents
 * and writes the mutations through one shared, thread-safe {@link MultiTableBatchWriter}, which
 * batches them per tablet server.
 */
public final class Ingester {

  private static final List<Document> END_OF_INPUT = List.of();

  private final AccumuloClient client;
  private final LabelPolicy policy;
  private final int batchSize;

  public Ingester(AccumuloClient client, LabelPolicy policy) {
    this(client, policy, 500);
  }

  public Ingester(AccumuloClient client, LabelPolicy policy, int batchSize) {
    if (batchSize < 1) {
      throw new IllegalArgumentException("batchSize must be >= 1");
    }
    this.client = client;
    this.policy = policy;
    this.batchSize = batchSize;
  }

  public IngestStats ingest(Iterator<Document> source, int threads) throws Exception {
    if (threads < 1) {
      throw new IllegalArgumentException("threads must be >= 1");
    }
    BlockingQueue<List<Document>> queue = new ArrayBlockingQueue<>(threads * 4);
    LongAdder documents = new LongAdder();
    LongAdder entries = new LongAdder();
    AtomicReference<Exception> failure = new AtomicReference<>();

    BatchWriterConfig config =
        new BatchWriterConfig()
            .setMaxMemory(64L * 1024 * 1024)
            .setMaxLatency(2, TimeUnit.SECONDS)
            .setMaxWriteThreads(Math.max(2, threads));

    ExecutorService pool = Executors.newFixedThreadPool(threads, namedThreads());
    long start = System.nanoTime();
    try (MultiTableBatchWriter writer = client.createMultiTableBatchWriter(config)) {
      BatchWriter records = writer.getBatchWriter(Tables.RECORDS);
      BatchWriter index = writer.getBatchWriter(Tables.INDEX);
      BatchWriter counts = writer.getBatchWriter(Tables.TIMESERIES);

      List<Future<?>> workers = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        workers.add(
            pool.submit(
                () -> {
                  while (true) {
                    List<Document> batch = queue.take();
                    if (batch == END_OF_INPUT) {
                      return null;
                    }
                    if (failure.get() != null) {
                      continue; // keep draining so the reader never blocks forever
                    }
                    try {
                      for (Document doc : batch) {
                        DocumentMutations m = DocumentMutations.of(doc, policy.labelFor(doc));
                        records.addMutation(m.record);
                        for (Mutation term : m.index) {
                          index.addMutation(term);
                        }
                        counts.addMutation(m.count);
                        documents.increment();
                        entries.add(m.entryCount());
                      }
                    } catch (Exception e) {
                      failure.compareAndSet(null, e);
                    }
                  }
                }));
      }

      try {
        List<Document> batch = new ArrayList<>(batchSize);
        while (source.hasNext() && failure.get() == null) {
          batch.add(source.next());
          if (batch.size() == batchSize) {
            queue.put(batch);
            batch = new ArrayList<>(batchSize);
          }
        }
        if (!batch.isEmpty()) {
          queue.put(batch);
        }
      } finally {
        for (int i = 0; i < threads; i++) {
          queue.put(END_OF_INPUT);
        }
      }

      for (Future<?> worker : workers) {
        try {
          worker.get();
        } catch (ExecutionException e) {
          Throwable cause = e.getCause();
          failure.compareAndSet(
              null, cause instanceof Exception ex ? ex : new RuntimeException(cause));
        }
      }
      if (failure.get() != null) {
        throw failure.get();
      }
      writer.flush();
    } finally {
      pool.shutdownNow();
    }
    Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
    return new IngestStats(threads, documents.sum(), entries.sum(), elapsed);
  }

  private static ThreadFactory namedThreads() {
    AtomicInteger counter = new AtomicInteger();
    return runnable -> {
      Thread t = new Thread(runnable, "ingest-worker-" + counter.incrementAndGet());
      t.setDaemon(true);
      return t;
    };
  }
}
