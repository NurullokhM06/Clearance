package com.nurullokh.clearance.store;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.nurullokh.clearance.model.Document;
import com.nurullokh.clearance.text.Tokenizer;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.apache.accumulo.core.data.Mutation;
import org.apache.accumulo.core.data.Value;
import org.apache.accumulo.core.security.ColumnVisibility;
import org.apache.hadoop.io.Text;

/** Turns one document into the mutations for all three tables. Pure CPU work, safe to parallelize. */
public final class DocumentMutations {

  /** Hour buckets sort lexicographically in time order, so a row range is a time range. */
  public static final DateTimeFormatter HOUR =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH").withZone(ZoneOffset.UTC);

  private static final Text FIELD_FAMILY = new Text(Tables.FIELD_FAMILY);
  private static final Text INDEX_FAMILY = new Text(Tables.INDEX_FAMILY);
  private static final Text COUNT_FAMILY = new Text(Tables.COUNT_FAMILY);
  private static final Value EMPTY = new Value(new byte[0]);
  private static final Value ONE = new Value("1".getBytes(UTF_8));

  public final Mutation record;
  public final List<Mutation> index;
  public final Mutation count;

  private DocumentMutations(Mutation record, List<Mutation> index, Mutation count) {
    this.record = record;
    this.index = index;
    this.count = count;
  }

  public static DocumentMutations of(Document doc, String label) {
    ColumnVisibility visibility = new ColumnVisibility(label);

    Mutation record = new Mutation(doc.id());
    putField(record, "timestamp", doc.timestamp().toString(), visibility);
    putField(record, "department", doc.department(), visibility);
    putField(record, "sensitivity", doc.sensitivity().name(), visibility);
    putField(record, "title", doc.title(), visibility);
    putField(record, "text", doc.text(), visibility);

    List<Mutation> index = new ArrayList<>();
    Text docId = new Text(doc.id());
    for (String term : Tokenizer.terms(doc.title(), doc.text())) {
      Mutation m = new Mutation(term);
      m.put(INDEX_FAMILY, docId, visibility, EMPTY);
      index.add(m);
    }

    Mutation count = new Mutation(hourBucket(doc.timestamp()));
    count.put(COUNT_FAMILY, new Text(doc.department()), visibility, ONE);

    return new DocumentMutations(record, index, count);
  }

  public static String hourBucket(Instant instant) {
    return HOUR.format(instant);
  }

  /** Number of key/value entries these mutations write. */
  public int entryCount() {
    return record.size() + index.size() + count.size();
  }

  private static void putField(Mutation m, String field, String value, ColumnVisibility vis) {
    m.put(FIELD_FAMILY, new Text(field), vis, new Value(value.getBytes(UTF_8)));
  }
}
