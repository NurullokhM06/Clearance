package com.nurullokh.clearance.iterators;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import org.apache.accumulo.core.client.IteratorSetting;
import org.apache.accumulo.core.data.Key;
import org.apache.accumulo.core.data.Value;
import org.apache.accumulo.core.iterators.IteratorEnvironment;
import org.apache.accumulo.core.iterators.SortedKeyValueIterator;
import org.apache.accumulo.core.iterators.user.RowFilter;

/**
 * Server-side phrase search over the records table.
 *
 * <p>Runs inside the tablet server and keeps a whole row (one document) only if its title or text
 * contains the phrase, case-insensitively. Non-matching documents are dropped before they cross the
 * network. Accumulo applies visibility filtering before user iterators, so this filter only ever
 * sees cells the scanning user is cleared for.
 */
public class PhraseRowFilter extends RowFilter {

  public static final String PHRASE_OPTION = "phrase";

  private String phrase = "";

  public static IteratorSetting setting(int priority, String phrase) {
    IteratorSetting setting = new IteratorSetting(priority, "phrase", PhraseRowFilter.class);
    setting.addOption(PHRASE_OPTION, phrase);
    return setting;
  }

  @Override
  public void init(
      SortedKeyValueIterator<Key, Value> source,
      Map<String, String> options,
      IteratorEnvironment env)
      throws IOException {
    super.init(source, options, env);
    String value = options.get(PHRASE_OPTION);
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("Option '" + PHRASE_OPTION + "' is required");
    }
    phrase = value.toLowerCase(Locale.ROOT);
  }

  @Override
  public boolean acceptRow(SortedKeyValueIterator<Key, Value> row) throws IOException {
    while (row.hasTop()) {
      String field = row.getTopKey().getColumnQualifier().toString();
      if (("title".equals(field) || "text".equals(field))
          && row.getTopValue().toString().toLowerCase(Locale.ROOT).contains(phrase)) {
        return true;
      }
      row.next();
    }
    return false;
  }

  @Override
  public SortedKeyValueIterator<Key, Value> deepCopy(IteratorEnvironment env) {
    PhraseRowFilter copy = (PhraseRowFilter) super.deepCopy(env);
    copy.phrase = phrase;
    return copy;
  }
}
