package com.nurullokh.clearance.security;

import com.nurullokh.clearance.model.Document;
import com.nurullokh.clearance.model.Sensitivity;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Decides the Accumulo visibility expression each document is stored under.
 *
 * <ul>
 *   <li>{@code PUBLIC} documents are labeled {@code PUBLIC}.
 *   <li>{@code INTERNAL} documents are labeled {@code INTERNAL}.
 *   <li>{@code RESTRICTED} documents are labeled {@code RESTRICTED&<DEPARTMENT>}, so a reader needs
 *       both the RESTRICTED clearance and membership in that department.
 * </ul>
 *
 * <p>Accumulo evaluates these expressions on the tablet server for every key it returns, so a user
 * can never read a cell their authorizations do not satisfy.
 */
public final class LabelPolicy {

  public static final List<String> DEPARTMENTS = List.of("HR", "FINANCE", "ENGINEERING", "SALES");

  public String labelFor(Document document) {
    String department = normalizeDepartment(document.department());
    return switch (document.sensitivity()) {
      case PUBLIC -> "PUBLIC";
      case INTERNAL -> "INTERNAL";
      case RESTRICTED -> "RESTRICTED&" + department;
    };
  }

  /** Every authorization any label can require. The service account is granted all of them. */
  public static Set<String> allAuthorizations() {
    Set<String> auths = new LinkedHashSet<>();
    for (Sensitivity s : Sensitivity.values()) {
      auths.add(s.name());
    }
    auths.addAll(DEPARTMENTS);
    return auths;
  }

  static String normalizeDepartment(String department) {
    String d = department.trim().toUpperCase(Locale.ROOT);
    if (!DEPARTMENTS.contains(d)) {
      throw new IllegalArgumentException("Unknown department: " + department);
    }
    return d;
  }
}
