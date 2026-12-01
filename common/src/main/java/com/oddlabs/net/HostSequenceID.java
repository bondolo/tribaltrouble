package com.oddlabs.net;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

/// Unique identifier for a matchmaking-tunnelled connection scoped by host ID and sequence number.
@Serdeable
public final class HostSequenceID {

  private final int host_id;
  private final int seq_id;

  @JsonCreator
  public HostSequenceID(@JsonProperty("hostId") int host_id, @JsonProperty("sequenceId") int seq_id) {
    this.host_id = host_id;
    this.seq_id = seq_id;
  }

  @JsonProperty("hostId")
  public int getHostID() {
    return host_id;
  }

  @JsonProperty("sequenceId")
  public int getSequenceID() {
    return seq_id;
  }

  @Override
  public int hashCode() {
    return host_id ^ seq_id;
  }

  @Override
  public String toString() {
    return host_id + " " + seq_id;
  }

  @Override
  public boolean equals(@Nullable Object other) {
    return other instanceof HostSequenceID other_id && host_id == other_id.host_id && seq_id == other_id.seq_id;
  }
}
