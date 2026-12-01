package com.oddlabs.net;

import io.micronaut.serde.annotation.Serdeable;

/// Unique identifier for a matchmaking-tunnelled connection scoped by host ID and sequence number.
@Serdeable
public record HostSequenceID(int hostId, int sequenceId) {

  @Override
  public String toString() {
    return hostId + " " + sequenceId;
  }
}
