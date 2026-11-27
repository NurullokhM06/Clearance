package com.nurullokh.clearance.store;

import com.nurullokh.clearance.security.LabelPolicy;
import java.util.Map;
import java.util.Set;
import org.apache.accumulo.core.client.AccumuloClient;
import org.apache.accumulo.core.client.AccumuloException;
import org.apache.accumulo.core.client.AccumuloSecurityException;
import org.apache.accumulo.core.client.TableNotFoundException;
import org.apache.accumulo.core.client.admin.SecurityOperations;
import org.apache.accumulo.core.client.security.tokens.PasswordToken;
import org.apache.accumulo.core.security.Authorizations;

/** Creates tables and users, and grants authorizations. Safe to run more than once. */
public final class ClusterSetup {

  private ClusterSetup() {}

  public static void run(AccumuloClient client, Map<String, Set<String>> users, String userPassword)
      throws AccumuloException, AccumuloSecurityException, TableNotFoundException {
    Tables.create(client);

    SecurityOperations security = client.securityOperations();

    // The API scans on behalf of end users (the same trusted-service pattern DataWave uses), so the
    // service account must hold every authorization. Each scan is then narrowed to the end user's own
    // authorizations, never the service account's.
    security.changeUserAuthorizations(client.whoami(), toAuths(LabelPolicy.allAuthorizations()));

    Set<String> existing = security.listLocalUsers();
    for (Map.Entry<String, Set<String>> user : users.entrySet()) {
      if (!existing.contains(user.getKey())) {
        security.createLocalUser(user.getKey(), new PasswordToken(userPassword));
      }
      security.changeUserAuthorizations(user.getKey(), toAuths(user.getValue()));
    }
  }

  static Authorizations toAuths(Set<String> auths) {
    return new Authorizations(auths.toArray(new String[0]));
  }
}
