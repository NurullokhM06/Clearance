package com.nurullokh.clearance.query;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.nurullokh.clearance.iterators.PhraseRowFilter;
import com.nurullokh.clearance.store.DocumentMutations;
import com.nurullokh.clearance.store.Tables;
import com.nurullokh.clearance.text.Tokenizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import org.apache.accumulo.core.client.AccumuloClient;
import org.apache.accumulo.core.client.AccumuloException;
import org.apache.accumulo.core.client.AccumuloSecurityException;
import org.apache.accumulo.core.client.BatchScanner;
import org.apache.accumulo.core.client.Scanner;
import org.apache.accumulo.core.client.TableNotFoundException;
import org.apache.accumulo.core.data.Key;
import org.apache.accumulo.core.data.Range;
import org.apache.accumulo.core.data.Value;
import org.apache.accumulo.core.security.Authorizations;
import org.apache.hadoop.io.Text;

/**
 * Answers queries on behalf of a named user. Every scan uses that user's own authorizations, so
 * Accumulo itself enforces what each user can see; nothing here filters results by hand.
 */
public final class QueryService {

  public static final int MAX_LIMIT = 100;
  private static final int MAX_CANDIDATES_PER_TERM = 10_000;
  private static final int PHRASE_FILTER_PRIORITY = 30;
  private static final int FETCH_THREADS = 4;

  private final AccumuloClient client;

  public QueryService(AccumuloClient client) {
    this.client = client;
  }

  /** Users that may query through the API (everyone except the service account itself). */
  public Map<String, List<String>> users() throws AccumuloException, AccumuloSecurityException {
    Map<String, List<String>> users = new TreeMap<>();
    for (String user : client.securityOperations().listLocalUsers()) {
      if (!user.equals(client.whoami())) {
        users.put(user, toList(client.securityOperations().getUserAuthorizations(user)));
      }
    }
    return users;
  }

  /** Documents containing every term in {@code query}. */
  public List<SearchResult> search(String user, String query, int limit)
      throws AccumuloException, AccumuloSecurityException, TableNotFoundException {
    Authorizations auths = authorizationsFor(user);
    Set<String> terms = Tokenizer.terms(query);
    if (terms.isEmpty()) {
      throw new IllegalArgumentException(
          "Query has no searchable terms (min 3 letters, no stop words)");
    }

    Set<String> matches = null;
    for (String term : terms) {
      Set<String> ids = new LinkedHashSet<>();
      try (Scanner scanner = client.createScanner(Tables.INDEX, auths)) {
        scanner.setRange(Range.exact(term));
        for (Map.Entry<Key, Value> entry : scanner) {
          ids.add(entry.getKey().getColumnQualifier().toString());
          if (ids.size() >= MAX_CANDIDATES_PER_TERM) {
            break;
          }
        }
      }
      if (matches == null) {
        matches = ids;
      } else {
        matches.retainAll(ids);
      }
      if (matches.isEmpty()) {
        return List.of();
      }
    }

    List<String> sorted = new ArrayList<>(new TreeSet<>(matches));
    List<String> page = sorted.subList(0, Math.min(clamp(limit), sorted.size()));
    return fetch(page, auths);
  }

  /** Documents whose title or text contains {@code phrase}, filtered on the tablet servers. */
  public List<SearchResult> phrase(String user, String phrase, int limit)
      throws AccumuloException, AccumuloSecurityException, TableNotFoundException {
    Authorizations auths = authorizationsFor(user);
    if (phrase == null || phrase.isBlank()) {
      throw new IllegalArgumentException("Phrase must not be empty");
    }
    int max = clamp(limit);
    Map<String, SearchResult> results = new LinkedHashMap<>();
    try (Scanner scanner = client.createScanner(Tables.RECORDS, auths)) {
      scanner.addScanIterator(PhraseRowFilter.setting(PHRASE_FILTER_PRIORITY, phrase.trim()));
      for (Map.Entry<Key, Value> entry : scanner) {
        String row = entry.getKey().getRow().toString();
        if (!results.containsKey(row) && results.size() == max) {
          break;
        }
        add(results, entry);
      }
    }
    return new ArrayList<>(results.values());
  }

  /**
   * Visible document counts per hour between two instants (inclusive), optionally for one
   * department.
   */
  public TimeSeries timeSeries(String user, Instant from, Instant to, String department)
      throws AccumuloException, AccumuloSecurityException, TableNotFoundException {
    Authorizations auths = authorizationsFor(user);
    if (to.isBefore(from)) {
      throw new IllegalArgumentException("'to' must not be before 'from'");
    }
    String start = DocumentMutations.hourBucket(from);
    String end = DocumentMutations.hourBucket(to);
    SortedMap<String, Long> hourly = new TreeMap<>();
    long total = 0;
    try (Scanner scanner = client.createScanner(Tables.TIMESERIES, auths)) {
      scanner.setRange(new Range(start, true, end, true));
      if (department != null && !department.isBlank()) {
        String dept = department.trim().toUpperCase(Locale.ROOT);
        scanner.fetchColumn(new Text(Tables.COUNT_FAMILY), new Text(dept));
      }
      for (Map.Entry<Key, Value> entry : scanner) {
        long count = Long.parseLong(entry.getValue().toString());
        hourly.merge(entry.getKey().getRow().toString(), count, Long::sum);
        total += count;
      }
    }
    return new TimeSeries(user, start, end, total, hourly);
  }

  private List<SearchResult> fetch(List<String> ids, Authorizations auths)
      throws TableNotFoundException {
    if (ids.isEmpty()) {
      return List.of();
    }
    Map<String, SearchResult> byId = new LinkedHashMap<>();
    try (BatchScanner scanner = client.createBatchScanner(Tables.RECORDS, auths, FETCH_THREADS)) {
      List<Range> ranges = new ArrayList<>();
      for (String id : ids) {
        ranges.add(Range.exact(id));
      }
      scanner.setRanges(ranges);
      for (Map.Entry<Key, Value> entry : scanner) {
        add(byId, entry);
      }
    }
    List<SearchResult> ordered = new ArrayList<>();
    for (String id : ids) {
      SearchResult result = byId.get(id);
      if (result != null) {
        ordered.add(result);
      }
    }
    return ordered;
  }

  private static void add(Map<String, SearchResult> results, Map.Entry<Key, Value> entry) {
    Key key = entry.getKey();
    String row = key.getRow().toString();
    SearchResult result =
        results.computeIfAbsent(
            row,
            id -> new SearchResult(id, key.getColumnVisibility().toString(), new LinkedHashMap<>()));
    result
        .fields()
        .put(key.getColumnQualifier().toString(), new String(entry.getValue().get(), UTF_8));
  }

  private Authorizations authorizationsFor(String user)
      throws AccumuloException, AccumuloSecurityException {
    if (user == null
        || user.isBlank()
        || user.equals(client.whoami())
        || !client.securityOperations().listLocalUsers().contains(user)) {
      throw new UnknownUserException(user);
    }
    return client.securityOperations().getUserAuthorizations(user);
  }

  private static int clamp(int limit) {
    return Math.max(1, Math.min(limit, MAX_LIMIT));
  }

  private static List<String> toList(Authorizations auths) {
    List<String> list = new ArrayList<>();
    for (byte[] auth : auths.getAuthorizations()) {
      list.add(new String(auth, UTF_8));
    }
    list.sort(null);
    return list;
  }
}
