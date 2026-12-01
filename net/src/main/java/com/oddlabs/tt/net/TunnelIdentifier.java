package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.TunnelAddress;

/// Identifies a peer connecting through a matchmaking tunnel.
record TunnelIdentifier(Profile profile, TunnelAddress address) {

  @Override
  public String toString() {
    return "profile: " + profile + " tunnel address: " + address;
  }
}
