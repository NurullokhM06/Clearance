package com.nurullokh.clearance;

import com.nurullokh.clearance.api.ApiServer;
import com.nurullokh.clearance.data.CsvDocumentReader;
import com.nurullokh.clearance.data.DocumentGenerator;
import com.nurullokh.clearance.ingest.IngestStats;
import com.nurullokh.clearance.ingest.Ingester;
import com.nurullokh.clearance.query.QueryService;
import com.nurullokh.clearance.security.DemoUsers;
import com.nurullokh.clearance.security.LabelPolicy;
import com.nurullokh.clearance.store.ClusterSetup;
import com.nurullokh.clearance.store.Tables;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.accumulo.core.client.Accumulo;
import org.apache.accumulo.core.client.AccumuloClient;
import org.apache.accumulo.minicluster.MiniAccumuloCluster;
import org.apache.accumulo.minicluster.MemoryUnit;
import org.apache.accumulo.minicluster.MiniAccumuloConfig;
import org.apache.accumulo.minicluster.ServerType;

/** Command-line entry point. Run with no arguments for usage. */
public final class App {

  static final String ROOT_PASSWORD = "clearance-root";
  static final String DEMO_USER_PASSWORD = "clearance-user";
  static final long SEED = 42L;

  private static final String USAGE =
      String.join(
          "\n",
          "Usage: clearance <command> [options]",
          "",
          "Commands:",
          "  dev        Start an embedded single-node Accumulo cluster (ZooKeeper, manager,",
          "             tablet server), load demo data, and serve the API.",
          "             --records N (100000)  --threads T (4)  --port P (8080)  [--csv FILE]",
          "  benchmark  Measure ingest throughput at several thread counts on an embedded cluster.",
          "             --records N (200000)  --threads 1,2,4,8,16  --out benchmark.csv",
          "  ingest     Load data into an existing cluster.",
          "             --client-props FILE  [--records N | --csv FILE]  --threads T (4)",
          "  serve      Serve the API against an existing cluster.",
          "             --client-props FILE  --port P (8080)");

  private App() {}

  public static void main(String[] args) throws Exception {
    if (args.length == 0 || args[0].equals("-h") || args[0].equals("--help")) {
      System.out.println(USAGE);
      return;
    }
    Map<String, String> opts = parseOptions(args);
    switch (args[0]) {
      case "dev" -> dev(opts);
      case "benchmark" -> benchmark(opts);
      case "ingest" -> ingest(opts);
      case "serve" -> serve(opts);
      default -> {
        System.err.println("Unknown command: " + args[0] + "\n\n" + USAGE);
        System.exit(2);
      }
    }
  }

  private static void dev(Map<String, String> opts) throws Exception {
    long records = longOpt(opts, "records", 100_000);
    int threads = intOpt(opts, "threads", 4);
    int port = intOpt(opts, "port", 8080);

    MiniAccumuloCluster cluster = startEmbeddedCluster();
    AccumuloClient client = Accumulo.newClient().from(cluster.getClientProperties()).build();
    ClusterSetup.run(client, DemoUsers.all(), DEMO_USER_PASSWORD);

    System.out.printf("Loading %,d generated documents with %d threads...%n", records, threads);
    IngestStats stats =
        new Ingester(client, new LabelPolicy()).ingest(new DocumentGenerator(records, SEED), threads);
    System.out.println(stats);

    if (opts.containsKey("csv")) {
      try (CsvDocumentReader reader = new CsvDocumentReader(Path.of(opts.get("csv")))) {
        System.out.println("Loaded CSV: " + new Ingester(client, new LabelPolicy()).ingest(reader, threads));
      }
    }

    serveForever(client, port);
  }

  private static void benchmark(Map<String, String> opts) throws Exception {
    long records = longOpt(opts, "records", 200_000);
    List<Integer> threadCounts = new ArrayList<>();
    for (String t : opts.getOrDefault("threads", "1,2,4,8,16").split(",")) {
      threadCounts.add(Integer.parseInt(t.trim()));
    }
    Path out = Path.of(opts.getOrDefault("out", "benchmark.csv"));

    MiniAccumuloCluster cluster = startEmbeddedCluster();
    try (AccumuloClient client = Accumulo.newClient().from(cluster.getClientProperties()).build()) {
      Ingester ingester = new Ingester(client, new LabelPolicy());

      // Warm-up so JIT compilation and connection setup don't count against the first run.
      Tables.drop(client);
      ClusterSetup.run(client, DemoUsers.all(), DEMO_USER_PASSWORD);
      ingester.ingest(new DocumentGenerator(Math.min(records, 20_000), SEED), 2);

      List<IngestStats> results = new ArrayList<>();
      for (int threads : threadCounts) {
        Tables.drop(client);
        ClusterSetup.run(client, DemoUsers.all(), DEMO_USER_PASSWORD);
        IngestStats stats = ingester.ingest(new DocumentGenerator(records, SEED), threads);
        System.out.println(stats);
        results.add(stats);
      }

      try (PrintWriter csv = new PrintWriter(Files.newBufferedWriter(out, StandardCharsets.UTF_8))) {
        csv.println("threads,documents,entries,seconds,docs_per_sec,entries_per_sec");
        for (IngestStats s : results) {
          csv.printf(
              "%d,%d,%d,%.3f,%.0f,%.0f%n",
              s.threads(),
              s.documents(),
              s.entries(),
              s.elapsed().toMillis() / 1000.0,
              s.documentsPerSecond(),
              s.entriesPerSecond());
        }
      }
      System.out.println("Wrote " + out.toAbsolutePath());
    } finally {
      cluster.stop();
    }
  }

  private static void ingest(Map<String, String> opts) throws Exception {
    int threads = intOpt(opts, "threads", 4);
    try (AccumuloClient client = externalClient(opts)) {
      ClusterSetup.run(client, DemoUsers.all(), DEMO_USER_PASSWORD);
      Ingester ingester = new Ingester(client, new LabelPolicy());
      IngestStats stats;
      if (opts.containsKey("csv")) {
        try (CsvDocumentReader reader = new CsvDocumentReader(Path.of(opts.get("csv")))) {
          stats = ingester.ingest(reader, threads);
        }
      } else {
        stats = ingester.ingest(new DocumentGenerator(longOpt(opts, "records", 100_000), SEED), threads);
      }
      System.out.println(stats);
    }
  }

  private static void serve(Map<String, String> opts) throws Exception {
    serveForever(externalClient(opts), intOpt(opts, "port", 8080));
  }

  private static void serveForever(AccumuloClient client, int port) throws InterruptedException {
    ApiServer api;
    try {
      api = new ApiServer(new QueryService(client), port);
    } catch (java.io.IOException e) {
      throw new IllegalStateException("Could not bind port " + port, e);
    }
    api.start();
    System.out.println();
    System.out.println("Clearance API listening on http://localhost:" + port);
    System.out.println("Try:");
    System.out.println("  curl 'http://localhost:" + port + "/users'");
    System.out.println("  curl 'http://localhost:" + port + "/search?user=alice&q=salary+adjustment'");
    System.out.println("  curl 'http://localhost:" + port + "/search?user=bob&q=salary+adjustment'");
    System.out.println("Press Ctrl+C to stop.");
    Thread.currentThread().join();
  }

  private static MiniAccumuloCluster startEmbeddedCluster() throws Exception {
    Path dir = Files.createTempDirectory("clearance-cluster");
    MiniAccumuloConfig config = new MiniAccumuloConfig(dir.toFile(), ROOT_PASSWORD);
    config.setNumTservers(1);
    config.setZooKeeperStartupTime(90_000);
    // The defaults are sized for small tests; give the tablet server room to buffer large ingests.
    config.setMemory(ServerType.TABLET_SERVER, 2, MemoryUnit.GIGABYTE);
    config.setSiteConfig(Map.of("tserver.memory.maps.max", "512M"));
    MiniAccumuloCluster cluster = new MiniAccumuloCluster(config);
    System.out.println("Starting embedded Accumulo cluster in " + dir + " ...");
    cluster.start();
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  try {
                    cluster.stop();
                  } catch (Exception ignored) {
                    // already stopped or shutting down
                  }
                }));
    return cluster;
  }

  private static AccumuloClient externalClient(Map<String, String> opts) {
    String props = opts.get("client-props");
    if (props == null) {
      throw new IllegalArgumentException("--client-props FILE is required (accumulo-client.properties)");
    }
    return Accumulo.newClient().from(Path.of(props)).build();
  }

  static Map<String, String> parseOptions(String[] args) {
    Map<String, String> opts = new HashMap<>();
    for (int i = 1; i < args.length; i++) {
      if (!args[i].startsWith("--") || i + 1 >= args.length) {
        throw new IllegalArgumentException("Expected '--name value' but got: " + args[i]);
      }
      opts.put(args[i].substring(2), args[++i]);
    }
    return opts;
  }

  private static int intOpt(Map<String, String> opts, String name, int fallback) {
    return opts.containsKey(name) ? Integer.parseInt(opts.get(name)) : fallback;
  }

  private static long longOpt(Map<String, String> opts, String name, long fallback) {
    return opts.containsKey(name) ? Long.parseLong(opts.get(name)) : fallback;
  }
}
