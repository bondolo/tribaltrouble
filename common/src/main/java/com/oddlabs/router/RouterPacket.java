package com.oddlabs.router;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.oddlabs.net.SerdePayload;
import io.micronaut.serde.annotation.Serdeable;

/// Sealed hierarchy of frames sent from a game client to the lockstep [Router].
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public sealed interface RouterPacket
    permits RouterPacket.Login,
        RouterPacket.RelayGameStatePayload,
        RouterPacket.RelayBroadcastPayload,
        RouterPacket.RelayTargetPayload,
        RouterPacket.Checksum {
  int PROTOCOL_VERSION = 1;

  @Serdeable
  @JsonTypeName("Login")
  record Login(int protocolVersion, SessionID sessionId, SessionInfo sessionInfo, int clientId)
      implements RouterPacket {
    public Login(SessionID sessionId, SessionInfo sessionInfo, int clientId) {
      this(PROTOCOL_VERSION, sessionId, sessionInfo, clientId);
    }
  }

  @Serdeable
  @JsonTypeName("RelayGameStatePayload")
  record RelayGameStatePayload(SerdePayload payload) implements RouterPacket {}

  @Serdeable
  @JsonTypeName("RelayBroadcastPayload")
  record RelayBroadcastPayload(SerdePayload payload) implements RouterPacket {}

  @Serdeable
  @JsonTypeName("RelayTargetPayload")
  record RelayTargetPayload(int targetClientId, SerdePayload payload) implements RouterPacket {}

  @Serdeable
  @JsonTypeName("Checksum")
  record Checksum(int checksum) implements RouterPacket {}
}
