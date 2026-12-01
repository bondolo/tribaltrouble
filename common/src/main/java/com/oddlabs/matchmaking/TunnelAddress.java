package com.oddlabs.matchmaking;

import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Network addressing details assigned to a matchmaking host for direct and tunnelled peer setup.
@Serdeable
public record TunnelAddress(int hostId, String address, String localAddress) {
  public TunnelAddress {
    Objects.requireNonNull(address, "address");
    Objects.requireNonNull(localAddress, "localAddress");
  }
}
