package com.oddlabs.router;

import io.micronaut.serde.annotation.Serdeable;

/// Session metadata specifying participant count and heartbeat interval for a lockstep router session.
@Serdeable
public record SessionInfo(int numParticipants, int millisecondsPerHeartbeat) {}
