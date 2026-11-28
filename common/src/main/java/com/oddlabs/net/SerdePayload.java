package com.oddlabs.net;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

/// Opaque Micronaut Serde structured payload serialized inline without intermediate string escaping.
@Serdeable
public final class SerdePayload {
  private final JsonNode node;

  @JsonCreator
  SerdePayload(JsonNode node) {
    this.node = node;
  }

  @JsonValue
  JsonNode node() {
    return node;
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    return obj instanceof SerdePayload other && node.equals(other.node);
  }

  @Override
  public int hashCode() {
    return node.hashCode();
  }

  @Override
  public String toString() {
    return node.toString();
  }
}
