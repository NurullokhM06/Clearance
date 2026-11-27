package com.nurullokh.clearance.data;

import com.nurullokh.clearance.model.Document;
import com.nurullokh.clearance.model.Sensitivity;
import com.nurullokh.clearance.security.LabelPolicy;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;

/**
 * Generates realistic-looking internal company records (HR cases, finance reports, engineering
 * incidents, sales escalations). Seeded, so the same seed always yields the same data, which keeps
 * benchmarks comparable across runs.
 */
public final class DocumentGenerator implements Iterator<Document> {

  public static final Instant DEFAULT_START = Instant.parse("2026-01-01T00:00:00Z");
  private static final long WINDOW_MINUTES = Duration.ofDays(30).toMinutes();

  private static final Map<String, List<String>> TOPICS =
      Map.of(
          "HR",
          List.of(
              "benefits enrollment", "performance review", "salary adjustment", "hiring request",
              "onboarding checklist", "policy update", "relocation request", "training plan"),
          "FINANCE",
          List.of(
              "quarterly budget", "invoice dispute", "expense report", "audit finding",
              "vendor payment", "forecast revision", "travel reimbursement", "capital request"),
          "ENGINEERING",
          List.of(
              "deployment failure", "database migration", "security patch", "latency spike",
              "code review", "outage report", "dependency upgrade", "capacity planning"),
          "SALES",
          List.of(
              "contract renewal", "pricing exception", "pipeline review", "customer escalation",
              "discount approval", "territory plan", "partner agreement", "renewal forecast"));

  private static final List<String> PROJECTS =
      List.of(
          "atlas", "borealis", "cobalt", "delta", "ember", "falcon", "granite", "harbor", "ion",
          "juniper", "keystone", "lumen");

  private static final List<String> ACTIONS =
      List.of(
          "requires approval from the regional lead",
          "was escalated to the program office",
          "is blocked pending legal review",
          "was resolved by the on-call team",
          "needs updated documentation before release",
          "affects the weekly reporting dashboard",
          "was reopened after customer feedback",
          "is scheduled for the next planning cycle");

  private static final List<String> DETAILS =
      List.of(
          "Impact is limited to the staging environment.",
          "Owners should confirm the timeline by Friday.",
          "Numbers were cross checked against the ledger.",
          "A follow up meeting is on the shared calendar.",
          "The previous ticket contains the full history.",
          "Metrics show a steady trend over the last week.");

  private final Random random;
  private final long total;
  private final Instant start;
  private long produced;

  public DocumentGenerator(long total, long seed) {
    this(total, seed, DEFAULT_START);
  }

  public DocumentGenerator(long total, long seed, Instant start) {
    if (total < 0) {
      throw new IllegalArgumentException("total must be >= 0");
    }
    this.random = new Random(seed);
    this.total = total;
    this.start = start;
  }

  @Override
  public boolean hasNext() {
    return produced < total;
  }

  @Override
  public Document next() {
    if (!hasNext()) {
      throw new NoSuchElementException();
    }
    long n = produced++;
    String department = pick(LabelPolicy.DEPARTMENTS);
    Sensitivity sensitivity = pickSensitivity();
    String topic = pick(TOPICS.get(department));
    String project = pick(PROJECTS);
    Instant timestamp = start.plus(Duration.ofMinutes((long) (random.nextDouble() * WINDOW_MINUTES)));

    String title = capitalize(topic) + " for project " + project;
    String text =
        "The "
            + topic
            + " for project "
            + project
            + " "
            + pick(ACTIONS)
            + ". "
            + pick(DETAILS)
            + " Reference "
            + department.toLowerCase(Locale.ROOT)
            + "-"
            + (1000 + random.nextInt(9000))
            + ".";

    return new Document(
        String.format("doc-%09d", n), timestamp, department, sensitivity, title, text);
  }

  private Sensitivity pickSensitivity() {
    int roll = random.nextInt(100);
    if (roll < 50) {
      return Sensitivity.PUBLIC;
    }
    return roll < 85 ? Sensitivity.INTERNAL : Sensitivity.RESTRICTED;
  }

  private <T> T pick(List<T> options) {
    return options.get(random.nextInt(options.size()));
  }

  private static String capitalize(String s) {
    return Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }
}
