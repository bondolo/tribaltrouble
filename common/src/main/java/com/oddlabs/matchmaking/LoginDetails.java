package com.oddlabs.matchmaking;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.oddlabs.util.Utils;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Registration details supplied when creating a new matchmaking account.
@Serdeable
public record LoginDetails(String email) {
  public static final int MAX_EMAIL_LENGTH = 60;

  public LoginDetails {
    Objects.requireNonNull(email, "email");
  }

  @JsonIgnore
  public boolean isValid() {
    return email.length() <= MAX_EMAIL_LENGTH && Utils.EMAIL_PATTERN.matcher(email).matches();
  }
}
