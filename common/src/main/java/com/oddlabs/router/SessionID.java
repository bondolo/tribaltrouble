package com.oddlabs.router;

import io.micronaut.serde.annotation.Serdeable;

/// Unique identifier for a lockstep router session.
@Serdeable
public record SessionID(long id) {}
