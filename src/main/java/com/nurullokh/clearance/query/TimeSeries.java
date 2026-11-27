package com.nurullokh.clearance.query;

import java.util.SortedMap;

/** Document counts per hour that a user is allowed to see. */
public record TimeSeries(String user, String from, String to, long total, SortedMap<String, Long> hourly) {}
