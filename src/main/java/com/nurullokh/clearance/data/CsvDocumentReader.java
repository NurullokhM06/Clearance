package com.nurullokh.clearance.data;

import com.nurullokh.clearance.model.Document;
import com.nurullokh.clearance.model.Sensitivity;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Reads documents from a CSV file so you can load your own data instead of the generator's.
 *
 * <p>Required header columns (any order): {@code id,timestamp,department,sensitivity,title,text}.
 * Timestamps are ISO-8601 instants such as {@code 2026-01-05T13:45:00Z}. Fields may be quoted with
 * double quotes; a doubled quote inside a quoted field is a literal quote.
 */
public final class CsvDocumentReader implements Iterator<Document>, Closeable {

  static final List<String> REQUIRED =
      List.of("id", "timestamp", "department", "sensitivity", "title", "text");

  private final BufferedReader reader;
  private final Map<String, Integer> columns = new HashMap<>();
  private Document nextDocument;
  private long lineNumber = 1;

  public CsvDocumentReader(Path file) throws IOException {
    this(Files.newBufferedReader(file, StandardCharsets.UTF_8));
  }

  public CsvDocumentReader(BufferedReader reader) throws IOException {
    this.reader = reader;
    String header = reader.readLine();
    if (header == null) {
      throw new IOException("CSV file is empty");
    }
    List<String> names = parseLine(header);
    for (int i = 0; i < names.size(); i++) {
      columns.put(names.get(i).trim().toLowerCase(Locale.ROOT), i);
    }
    for (String required : REQUIRED) {
      if (!columns.containsKey(required)) {
        throw new IOException("CSV header is missing column: " + required);
      }
    }
    advance();
  }

  @Override
  public boolean hasNext() {
    return nextDocument != null;
  }

  @Override
  public Document next() {
    if (nextDocument == null) {
      throw new NoSuchElementException();
    }
    Document current = nextDocument;
    advance();
    return current;
  }

  private void advance() {
    try {
      String line;
      do {
        line = reader.readLine();
        lineNumber++;
      } while (line != null && line.isBlank());
      nextDocument = line == null ? null : toDocument(parseLine(line));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private Document toDocument(List<String> fields) {
    try {
      return new Document(
          field(fields, "id"),
          Instant.parse(field(fields, "timestamp")),
          field(fields, "department").toUpperCase(Locale.ROOT),
          Sensitivity.parse(field(fields, "sensitivity")),
          field(fields, "title"),
          field(fields, "text"));
    } catch (RuntimeException e) {
      throw new IllegalArgumentException("Bad CSV row at line " + lineNumber + ": " + e.getMessage(), e);
    }
  }

  private String field(List<String> fields, String name) {
    int index = columns.get(name);
    return index < fields.size() ? fields.get(index).trim() : "";
  }

  /** Splits one CSV line, honoring double-quoted fields. */
  static List<String> parseLine(String line) {
    List<String> fields = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    boolean quoted = false;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (quoted) {
        if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
          current.append('"');
          i++;
        } else if (c == '"') {
          quoted = false;
        } else {
          current.append(c);
        }
      } else if (c == '"') {
        quoted = true;
      } else if (c == ',') {
        fields.add(current.toString());
        current.setLength(0);
      } else {
        current.append(c);
      }
    }
    fields.add(current.toString());
    return fields;
  }

  @Override
  public void close() throws IOException {
    reader.close();
  }
}
