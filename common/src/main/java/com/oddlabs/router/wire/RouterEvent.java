package com.oddlabs.router.wire;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.oddlabs.net.SerdePayload;
import io.micronaut.serde.annotation.Serdeable;
import java.util.Objects;

/// Sealed hierarchy of frames sent from the lockstep [com.oddlabs.router.Router] to connected clients.
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public sealed interface RouterEvent
    permits RouterEvent.Start,
        RouterEvent.Heartbeat,
        RouterEvent.ReceiveGameStatePayload,
        RouterEvent.ReceivePeerPayload,
        RouterEvent.PlayerDisconnected,
        RouterEvent.UnsupportedProtocolVersion {

  @Serdeable
  @JsonTypeName("Start")
  record Start() implements RouterEvent {}

  @Serdeable
  @JsonTypeName("Heartbeat")
  record Heartbeat(int millis) implements RouterEvent {}

  @Serdeable
  @JsonTypeName("ReceiveGameStatePayload")
  record ReceiveGameStatePayload(int clientId, int millis, SerdePayload payload) implements RouterEvent {
    public ReceiveGameStatePayload {
      Objects.requireNonNull(payload, "payload");
    }
  }

  @Serdeable
  @JsonTypeName("ReceivePeerPayload")
  record ReceivePeerPayload(int clientId, SerdePayload payload) implements RouterEvent {
    public ReceivePeerPayload {
      Objects.requireNonNull(payload, "payload");
    }
  }

  @Serdeable
  @JsonTypeName("PlayerDisconnected")
  record PlayerDisconnected(int clientId, boolean checksumError) implements RouterEvent {}

  @Serdeable
  @JsonTypeName("UnsupportedProtocolVersion")
  record UnsupportedProtocolVersion(int expectedVersion, int actualVersion) implements RouterEvent {}
}
