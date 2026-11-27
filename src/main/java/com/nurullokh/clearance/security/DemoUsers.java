package com.nurullokh.clearance.security;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** The demo users and the authorizations each one holds. */
public final class DemoUsers {

  private DemoUsers() {}

  public static Map<String, Set<String>> all() {
    Map<String, Set<String>> users = new LinkedHashMap<>();
    // Contractor: public data only.
    users.put("alice", Set.of("PUBLIC"));
    // Engineer: internal data, but no RESTRICTED clearance.
    users.put("dave", Set.of("PUBLIC", "INTERNAL", "ENGINEERING"));
    // HR analyst: may read restricted HR records, nothing restricted elsewhere.
    users.put("bob", Set.of("PUBLIC", "INTERNAL", "RESTRICTED", "HR"));
    // Auditor: everything.
    users.put("carol", LabelPolicy.allAuthorizations());
    return users;
  }
}
