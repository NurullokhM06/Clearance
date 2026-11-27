package com.nurullokh.clearance.model;

import java.time.Instant;
import java.util.Objects;

/**
 * One record to be stored. Every document has a department and a sensitivity level, which together
 * decide the security label it is stored under (see {@link com.nurullokh.clearance.security.LabelPolicy}).
 */
public record Document(
    String id,
    Instant timestamp,
    String department,
    Sensitivity sensitivity,
    String title,
    String text) {

  public Document {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(timestamp, "timestamp");
    Objects.requireNonNull(department, "department");
    Objects.requireNonNull(sensitivity, "sensitivity");
    title = title == null ? "" : title;
    text = text == null ? "" : text;
    if (id.isBlank()) {
      throw new IllegalArgumentException("id must not be blank");
    }
  }
}
