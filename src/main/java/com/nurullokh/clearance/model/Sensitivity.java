package com.nurullokh.clearance.model;

import java.util.Locale;

/** How sensitive a document is. Combined with its department to build the security label. */
public enum Sensitivity {
  PUBLIC,
  INTERNAL,
  RESTRICTED;

  public static Sensitivity parse(String value) {
    return valueOf(value.trim().toUpperCase(Locale.ROOT));
  }
}
