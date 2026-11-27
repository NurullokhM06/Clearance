package com.nurullokh.clearance.store;

import java.util.List;
import org.apache.accumulo.core.client.AccumuloClient;
import org.apache.accumulo.core.client.AccumuloException;
import org.apache.accumulo.core.client.AccumuloSecurityException;
import org.apache.accumulo.core.client.IteratorSetting;
import org.apache.accumulo.core.client.TableExistsException;
import org.apache.accumulo.core.client.TableNotFoundException;
import org.apache.accumulo.core.client.admin.TableOperations;
import org.apache.accumulo.core.iterators.Combiner;
import org.apache.accumulo.core.iterators.LongCombiner;
import org.apache.accumulo.core.iterators.user.SummingCombiner;

/**
 * Table layout.
 *
 * <pre>
 * clearance_records     row=docId   cf=f      cq=field name   vis=label  value=field value
 * clearance_index       row=term    cf=r      cq=docId        vis=label  value=(empty)
 * clearance_timeseries  row=hour    cf=count  cq=department   vis=label  value=count (summed)
 * </pre>
 *
 * Every entry for a document carries that document's label, including its index and count entries,
 * so search results and counts never leak the existence of data a user cannot see.
 */
public final class Tables {

  public static final String RECORDS = "clearance_records";
  public static final String INDEX = "clearance_index";
  public static final String TIMESERIES = "clearance_timeseries";

  public static final String FIELD_FAMILY = "f";
  public static final String INDEX_FAMILY = "r";
  public static final String COUNT_FAMILY = "count";

  private static final int SUM_PRIORITY = 10; // must run before the VersioningIterator (20)

  private Tables() {}

  public static List<String> all() {
    return List.of(RECORDS, INDEX, TIMESERIES);
  }

  public static void create(AccumuloClient client)
      throws AccumuloException, AccumuloSecurityException, TableNotFoundException {
    TableOperations ops = client.tableOperations();
    createIfMissing(ops, RECORDS);
    createIfMissing(ops, INDEX);
    if (createIfMissing(ops, TIMESERIES)) {
      // Each ingested document writes a count of 1; the combiner adds them up during scans and
      // compactions, so counts stay correct without a read-modify-write on the client.
      IteratorSetting sum = new IteratorSetting(SUM_PRIORITY, "sum", SummingCombiner.class);
      LongCombiner.setEncodingType(sum, LongCombiner.Type.STRING);
      Combiner.setCombineAllColumns(sum, true);
      ops.attachIterator(TIMESERIES, sum);
    }
  }

  public static void drop(AccumuloClient client)
      throws AccumuloException, AccumuloSecurityException, TableNotFoundException {
    TableOperations ops = client.tableOperations();
    for (String table : all()) {
      if (ops.exists(table)) {
        ops.delete(table);
      }
    }
  }

  private static boolean createIfMissing(TableOperations ops, String table)
      throws AccumuloException, AccumuloSecurityException {
    if (ops.exists(table)) {
      return false;
    }
    try {
      ops.create(table);
      return true;
    } catch (TableExistsException e) {
      return false; // created concurrently by someone else
    }
  }
}
