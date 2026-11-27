package com.nurullokh.clearance.query;

/** Thrown when a query names a user who does not exist (or who may not query through the API). */
public class UnknownUserException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public UnknownUserException(String user) {
    super("Unknown user: " + user);
  }
}
