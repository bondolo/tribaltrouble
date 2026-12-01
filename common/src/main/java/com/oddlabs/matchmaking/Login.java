package com.oddlabs.matchmaking;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Account credentials carrying username and password digest for matchmaking authentication.
@Serdeable
public record Login(String username, String passwordDigest) {
  public Login {
    Objects.requireNonNull(username, "username");
    Objects.requireNonNull(passwordDigest, "passwordDigest");
  }

  @JsonIgnore
  public boolean isValid() {
    return !username.isEmpty() && !passwordDigest.isEmpty();
  }
}
