package com.nurullokh.clearance.text;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Splits text into lowercase search terms for the inverted index. */
public final class Tokenizer {

  private static final Pattern SPLIT = Pattern.compile("[^a-z0-9]+");
  private static final int MIN_LENGTH = 3;
  private static final Set<String> STOP_WORDS =
      Set.of(
          "the", "and", "for", "with", "was", "are", "this", "that", "from", "have", "has", "not",
          "but", "all", "any", "our", "its", "into", "been", "were", "will", "per", "after", "before",
          "about", "over", "under", "who", "what", "when", "which");

  private Tokenizer() {}

  /** Distinct terms across all given texts, in first-seen order. */
  public static Set<String> terms(String... texts) {
    Set<String> terms = new LinkedHashSet<>();
    for (String text : texts) {
      if (text == null || text.isEmpty()) {
        continue;
      }
      for (String token : SPLIT.split(text.toLowerCase(Locale.ROOT))) {
        if (token.length() >= MIN_LENGTH && !STOP_WORDS.contains(token)) {
          terms.add(token);
        }
      }
    }
    return terms;
  }
}
