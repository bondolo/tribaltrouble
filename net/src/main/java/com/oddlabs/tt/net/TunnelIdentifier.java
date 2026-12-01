package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.Profile;

/// Identifies a peer connecting through a matchmaking tunnel.
record TunnelIdentifier(Profile profile, int hostId) {

  @Override
  public String toString() {
    return "profile: " + profile + " hostId: " + hostId;
  }
}
