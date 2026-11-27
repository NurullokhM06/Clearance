package com.nurullokh.clearance.query;

import java.util.Map;

/** One document as a user is allowed to see it, plus the label it is stored under. */
public record SearchResult(String id, String label, Map<String, String> fields) {}
