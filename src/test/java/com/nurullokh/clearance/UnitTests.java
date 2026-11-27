package com.nurullokh.clearance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.nurullokh.clearance.data.CsvDocumentReader;
import com.nurullokh.clearance.data.DocumentGenerator;
import com.nurullokh.clearance.model.Document;
import com.nurullokh.clearance.model.Sensitivity;
import com.nurullokh.clearance.security.LabelPolicy;
import com.nurullokh.clearance.text.Tokenizer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Fast tests that need no cluster. */
class UnitTests {

  @Nested
  class TokenizerTest {
    @Test
    void lowercasesSplitsAndDropsShortAndStopWords() {
      assertEquals(
          Set.of("latency", "spike", "checkout", "deploy", "v220"),
          Set.copyOf(Tokenizer.terms("Latency SPIKE in the checkout, after deploy-v220!")));
    }

    @Test
    void deduplicatesAcrossFields() {
      assertEquals(List.of("salary", "adjustment"),
          List.copyOf(Tokenizer.terms("Salary adjustment", "salary ADJUSTMENT")));
    }

    @Test
    void handlesNullAndEmpty() {
      assertTrue(Tokenizer.terms(null, "", "a an").isEmpty());
    }
  }

  @Nested
  class LabelPolicyTest {
    private final LabelPolicy policy = new LabelPolicy();

    @Test
    void labelsFollowSensitivity() {
      assertEquals("PUBLIC", policy.labelFor(doc("HR", Sensitivity.PUBLIC)));
      assertEquals("INTERNAL", policy.labelFor(doc("FINANCE", Sensitivity.INTERNAL)));
      assertEquals("RESTRICTED&HR", policy.labelFor(doc("hr", Sensitivity.RESTRICTED)));
    }

    @Test
    void rejectsUnknownDepartments() {
      assertThrows(IllegalArgumentException.class,
          () -> policy.labelFor(doc("MARKETING", Sensitivity.RESTRICTED)));
    }

    @Test
    void allAuthorizationsCoverEveryLabelPart() {
      assertEquals(
          Set.of("PUBLIC", "INTERNAL", "RESTRICTED", "HR", "FINANCE", "ENGINEERING", "SALES"),
          LabelPolicy.allAuthorizations());
    }

    private Document doc(String department, Sensitivity sensitivity) {
      return new Document("x", Instant.EPOCH, department, sensitivity, "t", "body");
    }
  }

  @Nested
  class DocumentGeneratorTest {
    @Test
    void sameSeedGivesSameDocuments() {
      assertEquals(drain(new DocumentGenerator(50, 9)), drain(new DocumentGenerator(50, 9)));
    }

    @Test
    void producesExactlyTheRequestedCountWithUniqueIds() {
      List<Document> docs = drain(new DocumentGenerator(1_000, 1));
      assertEquals(1_000, docs.size());
      assertEquals(1_000, docs.stream().map(Document::id).distinct().count());
      assertTrue(docs.stream().allMatch(d -> LabelPolicy.DEPARTMENTS.contains(d.department())));
    }

    @Test
    void mixesSensitivityLevels() {
      List<Document> docs = drain(new DocumentGenerator(2_000, 3));
      for (Sensitivity s : Sensitivity.values()) {
        assertTrue(docs.stream().anyMatch(d -> d.sensitivity() == s), "missing " + s);
      }
    }
  }

  @Nested
  class CsvDocumentReaderTest {
    @Test
    void readsQuotedFieldsInAnyColumnOrder() throws IOException {
      String csv =
          String.join(
              "\n",
              "title,id,department,sensitivity,timestamp,text",
              "\"Budget, Q3\",a1,finance,internal,2026-01-05T13:45:00Z,\"He said \"\"approved\"\"\"",
              "",
              "Patch,a2,ENGINEERING,RESTRICTED,2026-01-06T00:00:00Z,plain text");
      List<Document> docs = new ArrayList<>();
      try (CsvDocumentReader reader = new CsvDocumentReader(new BufferedReader(new StringReader(csv)))) {
        reader.forEachRemaining(docs::add);
      }
      assertEquals(2, docs.size());
      assertEquals("Budget, Q3", docs.get(0).title());
      assertEquals("He said \"approved\"", docs.get(0).text());
      assertEquals("FINANCE", docs.get(0).department());
      assertEquals(Sensitivity.INTERNAL, docs.get(0).sensitivity());
      assertEquals(Sensitivity.RESTRICTED, docs.get(1).sensitivity());
    }

    @Test
    void rejectsMissingColumns() {
      assertThrows(IOException.class,
          () -> new CsvDocumentReader(new BufferedReader(new StringReader("id,title\n1,x"))));
    }

    @Test
    void reportsTheBadLine() {
      String csv = "id,timestamp,department,sensitivity,title,text\nx,not-a-date,HR,PUBLIC,t,b";
      IllegalArgumentException e =
          assertThrows(IllegalArgumentException.class,
              () -> new CsvDocumentReader(new BufferedReader(new StringReader(csv))));
      assertTrue(e.getMessage().contains("line 2"), e.getMessage());
      assertFalse(e.getMessage().isBlank());
    }
  }

  private static List<Document> drain(DocumentGenerator generator) {
    List<Document> docs = new ArrayList<>();
    generator.forEachRemaining(docs::add);
    return docs;
  }
}
