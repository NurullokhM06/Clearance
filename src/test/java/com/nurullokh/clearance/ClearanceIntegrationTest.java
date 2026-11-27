package com.nurullokh.clearance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.nurullokh.clearance.data.DocumentGenerator;
import com.nurullokh.clearance.ingest.IngestStats;
import com.nurullokh.clearance.ingest.Ingester;
import com.nurullokh.clearance.model.Document;
import com.nurullokh.clearance.model.Sensitivity;
import com.nurullokh.clearance.query.QueryService;
import com.nurullokh.clearance.query.SearchResult;
import com.nurullokh.clearance.query.TimeSeries;
import com.nurullokh.clearance.query.UnknownUserException;
import com.nurullokh.clearance.security.DemoUsers;
import com.nurullokh.clearance.security.LabelPolicy;
import com.nurullokh.clearance.store.ClusterSetup;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.apache.accumulo.core.client.Accumulo;
import org.apache.accumulo.core.client.AccumuloClient;
import org.apache.accumulo.minicluster.MiniAccumuloCluster;
import org.apache.accumulo.minicluster.MiniAccumuloConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * End-to-end tests against a real (embedded) Accumulo cluster: ZooKeeper, a manager and a tablet
 * server running in child processes. Checks that each user sees exactly what their clearance allows.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ClearanceIntegrationTest {

  private static final Instant HOUR = Instant.parse("2026-01-05T10:00:00Z");
  private static final Instant GENERATED_START = Instant.parse("2027-01-01T00:00:00Z");

  private static MiniAccumuloCluster cluster;
  private static AccumuloClient client;
  private static QueryService queries;

  @BeforeAll
  static void startCluster() throws Exception {
    // Kept under target/ (not a JUnit temp dir) so the cluster's logs survive a failed run and CI
    // can upload them.
    Files.createDirectories(Path.of("target"));
    File clusterDir = Files.createTempDirectory(Path.of("target"), "mac-").toFile();
    MiniAccumuloConfig config = new MiniAccumuloConfig(clusterDir, "test-root-password");
    config.setNumTservers(1);
    config.setZooKeeperStartupTime(90_000);
    cluster = new MiniAccumuloCluster(config);
    try {
      cluster.start();
    } catch (Exception e) {
      printLogs(clusterDir.toPath().resolve("logs"));
      throw e;
    }
    client = Accumulo.newClient().from(cluster.getClientProperties()).build();
    ClusterSetup.run(client, DemoUsers.all(), "test-user-password");
    queries = new QueryService(client);

    List<Document> docs =
        List.of(
            doc("d1", "ENGINEERING", Sensitivity.PUBLIC, 5,
                "Latency spike in checkout", "Checkout latency spike after the deploy."),
            doc("d2", "FINANCE", Sensitivity.INTERNAL, 15,
                "Quarterly budget review", "Budget latency in approvals slowed the quarterly close."),
            doc("d3", "HR", Sensitivity.RESTRICTED, 25,
                "Salary adjustment for Jordan", "Salary adjustment approved; latency in payroll noted."),
            doc("d4", "ENGINEERING", Sensitivity.RESTRICTED, 35,
                "Security patch for auth service", "Patch fixes a token latency issue."));
    IngestStats stats = new Ingester(client, new LabelPolicy()).ingest(docs.iterator(), 2);
    assertEquals(4, stats.documents());
  }

  @AfterAll
  static void stopCluster() throws Exception {
    if (client != null) {
      client.close();
    }
    if (cluster != null) {
      cluster.stop();
    }
  }

  @Test
  @Order(1)
  void eachUserSeesOnlyWhatTheirClearanceAllows() throws Exception {
    assertEquals(List.of("d1"), ids(queries.search("alice", "latency", 10)));
    assertEquals(List.of("d1", "d2"), ids(queries.search("dave", "latency", 10)));
    assertEquals(List.of("d1", "d2", "d3"), ids(queries.search("bob", "latency", 10)));
    assertEquals(List.of("d1", "d2", "d3", "d4"), ids(queries.search("carol", "latency", 10)));
  }

  @Test
  @Order(2)
  void multiTermSearchIntersectsTerms() throws Exception {
    assertEquals(List.of("d3"), ids(queries.search("bob", "salary adjustment", 10)));
    assertEquals(List.of(), ids(queries.search("alice", "salary adjustment", 10)));
    assertEquals(List.of("d1"), ids(queries.search("carol", "checkout latency", 10)));
  }

  @Test
  @Order(3)
  void resultsCarryTheirSecurityLabel() throws Exception {
    SearchResult result = queries.search("bob", "salary", 10).get(0);
    assertEquals("RESTRICTED&HR", result.label());
    assertEquals("HR", result.fields().get("department"));
    assertEquals("Salary adjustment for Jordan", result.fields().get("title"));
  }

  @Test
  @Order(4)
  void phraseFilterRunsServerSideAndRespectsLabels() throws Exception {
    assertEquals(List.of("d3"), ids(queries.phrase("bob", "salary adjustment", 10)));
    assertEquals(List.of(), ids(queries.phrase("alice", "salary adjustment", 10)));
    assertEquals(List.of("d1"), ids(queries.phrase("carol", "LATENCY SPIKE", 10)));
    assertEquals(5, queries.phrase("carol", "latency spike", 10).get(0).fields().size());
  }

  @Test
  @Order(5)
  void timeSeriesCountsAreSummedAndLabelAware() throws Exception {
    Instant from = HOUR;
    Instant to = HOUR.plusSeconds(3599);

    TimeSeries carol = queries.timeSeries("carol", from, to, null);
    assertEquals(4, carol.total());
    assertEquals(Map.of("2026-01-05T10", 4L), carol.hourly());

    assertEquals(1, queries.timeSeries("alice", from, to, null).total());
    assertEquals(3, queries.timeSeries("bob", from, to, null).total());
    assertEquals(1, queries.timeSeries("carol", from, to, "hr").total());
    assertEquals(0, queries.timeSeries("alice", from, to, "HR").total());
  }

  @Test
  @Order(6)
  void unknownUsersAndTheServiceAccountAreRejected() {
    assertThrows(UnknownUserException.class, () -> queries.search("mallory", "latency", 10));
    assertThrows(UnknownUserException.class, () -> queries.search(client.whoami(), "latency", 10));
    assertThrows(IllegalArgumentException.class, () -> queries.search("alice", "a an", 10));
  }

  @Test
  @Order(7)
  void usersEndpointListsAuthorizations() throws Exception {
    Map<String, List<String>> users = queries.users();
    assertEquals(List.of("PUBLIC"), users.get("alice"));
    assertTrue(users.get("bob").contains("HR"));
    assertTrue(!users.containsKey(client.whoami()));
  }

  @Test
  @Order(100)
  void multithreadedIngestLoadsEveryDocument() throws Exception {
    int total = 3_000;
    IngestStats stats =
        new Ingester(client, new LabelPolicy(), 100)
            .ingest(new DocumentGenerator(total, 7L, GENERATED_START), 4);
    assertEquals(total, stats.documents());
    assertTrue(stats.entries() > total * 7L, "expected record, index and count entries");

    long publicDocs = 0;
    long bobVisible = 0;
    DocumentGenerator expected = new DocumentGenerator(total, 7L, GENERATED_START);
    while (expected.hasNext()) {
      Document d = expected.next();
      if (d.sensitivity() == Sensitivity.PUBLIC) {
        publicDocs++;
      }
      if (d.sensitivity() != Sensitivity.RESTRICTED || d.department().equals("HR")) {
        bobVisible++;
      }
    }

    Instant end = GENERATED_START.plusSeconds(31L * 24 * 3600);
    assertEquals(total, queries.timeSeries("carol", GENERATED_START, end, null).total());
    assertEquals(publicDocs, queries.timeSeries("alice", GENERATED_START, end, null).total());
    assertEquals(bobVisible, queries.timeSeries("bob", GENERATED_START, end, null).total());
  }

  /** Prints the embedded cluster's process logs so a startup failure is visible in the CI output. */
  private static void printLogs(Path logDir) {
    System.err.println("==== Embedded cluster logs in " + logDir + " ====");
    try (var files = Files.list(logDir)) {
      for (Path file : files.sorted().toList()) {
        System.err.println("---- " + file.getFileName() + " ----");
        List<String> lines = Files.readAllLines(file);
        lines.subList(Math.max(0, lines.size() - 80), lines.size()).forEach(System.err::println);
      }
    } catch (IOException e) {
      System.err.println("Could not read logs: " + e);
    }
  }

  private static Document doc(
      String id, String department, Sensitivity sensitivity, int minute, String title, String text) {
    return new Document(id, HOUR.plusSeconds(minute * 60L), department, sensitivity, title, text);
  }

  private static List<String> ids(List<SearchResult> results) {
    return results.stream().map(SearchResult::id).toList();
  }
}
