package com.oddlabs.matchmaking.wire;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.matchmaking.ChatRoomEntry;
import com.oddlabs.matchmaking.ChatRoomUser;
import com.oddlabs.matchmaking.GameHost;
import com.oddlabs.matchmaking.GameSession;
import com.oddlabs.matchmaking.Login;
import com.oddlabs.matchmaking.LoginDetails;
import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.matchmaking.MatchmakingListType;
import com.oddlabs.matchmaking.Participant;
import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.RankingEntry;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.MessageCodecContractTest;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import com.oddlabs.net.WireFormat;
import com.oddlabs.util.ByteBufferOutputStream;
import io.micronaut.core.type.Argument;
import io.micronaut.core.type.GenericArgument;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@NullMarked
final class MatchmakingCodecTest {
  private static final SerdeMessageCodec<MatchmakingRequest> REQUEST_CODEC =
      new SerdeMessageCodec<>(MatchmakingRequest.class);
  private static final SerdeMessageCodec<MatchmakingResponse> RESPONSE_CODEC =
      new SerdeMessageCodec<>(MatchmakingResponse.class);
  private static final SerdeMessageCodec<SerdePayload> PAYLOAD_CODEC = new SerdeMessageCodec<>(SerdePayload.class);

  private static SerdePayload serdePayload(String json) {
    try {
      return PAYLOAD_CODEC.decode(ByteBuffer.wrap(json.getBytes(StandardCharsets.UTF_8)));
    } catch (IOException e) {
      throw new AssertionError("Failed to construct test SerdePayload from: " + json, e);
    }
  }

  private static SerdePayload sampleGame() {
    return serdePayload("{\"name\":\"Skirmish ⚔\",\"size\":\"LARGE\",\"terrainType\":\"VIKING\"}");
  }

  private static Profile sampleProfile() {
    return new Profile("Chief⚔", 1520, 12, 4, 1, 20);
  }

  @Test
  void gameDescriptorIsEmbeddedInlineOnTheWire() throws IOException {
    var encoded = REQUEST_CODEC.encodeMessage(new MatchmakingRequest.RegisterGame(sampleGame()));
    String json = new String(encoded.toByteArray(), StandardCharsets.UTF_8);

    assertTrue(json.contains("\"game\":{\"name\":\"Skirmish ⚔\""), json);
    MatchmakingRequest decoded = REQUEST_CODEC.decode(ByteBuffer.wrap(encoded.toByteArray()));
    assertEquals(sampleGame(), ((MatchmakingRequest.RegisterGame) decoded).game());
  }

  private static GameSession sampleSession() {
    return new GameSession(42, List.of(new Participant(1, "Chief⚔", 0, 0), new Participant(2, "Rival", 1, 1)), true);
  }

  @Nested
  final class MatchmakingRequestContractTest extends MessageCodecContractTest<MatchmakingRequest> {
    @Override
    @SuppressWarnings("unchecked")
    protected Class<MatchmakingRequest> messageType() {
      return (Class<MatchmakingRequest>) (Class<?>) MatchmakingRequest.class;
    }

    @Override
    protected Argument<MatchmakingRequest> messageArgument() {
      return new GenericArgument<>() {};
    }

    @Override
    protected List<MatchmakingRequest> sampleMessages() {
      HostSequenceID tunnelId = new HostSequenceID(10, 3);
      SerdePayload lobbyPayload = serdePayload("{\"type\":\"Chat\",\"text\":\"gl hf\"}");
      return List.of(
          new MatchmakingRequest.LoginRequest(new Login("user1", "digest123"), 20),
          new MatchmakingRequest.LoginRequest(99, new Login("", ""), 0),
          new MatchmakingRequest.CreateUser(new Login("newbie", "hash"), new LoginDetails("user@example.com"), 20),
          new MatchmakingRequest.LoginAsGuest(20),
          new MatchmakingRequest.RequestProfiles(),
          new MatchmakingRequest.SetProfile("Chief⚔"),
          new MatchmakingRequest.CreateProfile("NewNick"),
          new MatchmakingRequest.DeleteProfile("OldNick"),
          new MatchmakingRequest.LogPriority("Other", 5),
          new MatchmakingRequest.RegisterGame(sampleGame()),
          new MatchmakingRequest.UnregisterGame(),
          new MatchmakingRequest.SendRoomMessage(""),
          new MatchmakingRequest.SendRoomMessage("Skål ⚔"),
          new MatchmakingRequest.SendPrivateMessage("Rival", "gg"),
          new MatchmakingRequest.JoinRoom("Chatroom1"),
          new MatchmakingRequest.LeaveRoom(),
          new MatchmakingRequest.RequestInfo("Chief⚔"),
          new MatchmakingRequest.RequestList(MatchmakingListType.GAME, 0),
          new MatchmakingRequest.RequestList(MatchmakingListType.CHAT_ROOM_LIST, -1),
          new MatchmakingRequest.RequestList(MatchmakingListType.RANKING_LIST, Integer.MAX_VALUE),
          new MatchmakingRequest.OpenTunnel(7, 1),
          new MatchmakingRequest.AcceptTunnel(tunnelId),
          new MatchmakingRequest.CloseTunnel(tunnelId),
          new MatchmakingRequest.RouteTunnelPayload(tunnelId, lobbyPayload),
          new MatchmakingRequest.GameStarted(sampleSession()),
          new MatchmakingRequest.GameQuit("Rival"),
          new MatchmakingRequest.FreeQuitStop(),
          new MatchmakingRequest.GameLost(),
          new MatchmakingRequest.GameWon(),
          new MatchmakingRequest.UpdateGameStatus(0, List.of()),
          new MatchmakingRequest.UpdateGameStatus(1200, List.of(15, 30)));
    }

    @Override
    protected List<byte[]> invalidPayloads(WireFormat format) {
      if (!format.equals(WireFormat.JSON_V1)) {
        return List.of();
      }
      return utf8Payloads(
          "null",
          "{\"type\":\"Bogus\"}",
          "{\"type\":\"SetProfile\",\"nick\":null}",
          "{\"type\":\"RequestList\",\"listType\":\"BOGUS\",\"updateKey\":0}",
          "{\"type\":\"RouteTunnelPayload\",\"tunnelId\":{\"hostId\":1,\"sequenceId\":2},\"payload\":null}",
          "{\"type\":\"UpdateGameStatus\",\"tick\":1,\"status\":null}",
          "{\"type\":\"GameStarted\",\"gameSession\":{\"sessionId\":1,\"participants\":null,\"rated\":false}}",
          "{\"type\":\"GameStarted\",\"gameSession\":{\"sessionId\":1,\"participants\":[null],\"rated\":false}}",
          "{\"type\":\"Login\",\"protocolVersion\":1,\"login\":{\"username\":null,\"passwordDigest\":\"x\"},\"revision\":20}");
    }
  }

  @Nested
  final class MatchmakingResponseContractTest extends MessageCodecContractTest<MatchmakingResponse> {
    @Override
    @SuppressWarnings("unchecked")
    protected Class<MatchmakingResponse> messageType() {
      return (Class<MatchmakingResponse>) (Class<?>) MatchmakingResponse.class;
    }

    @Override
    protected Argument<MatchmakingResponse> messageArgument() {
      return new GenericArgument<>() {};
    }

    @Override
    protected List<MatchmakingResponse> sampleMessages() {
      HostSequenceID tunnelId = new HostSequenceID(10, 3);
      SerdePayload lobbyPayload = serdePayload("{\"type\":\"StartGame\",\"sessionId\":77}");
      Profile profile = sampleProfile();
      return List.of(
          new MatchmakingResponse.LoginOk("user1", 10),
          new MatchmakingResponse.LoginError(MatchmakingError.USER_NO_SUCH_USER),
          new MatchmakingResponse.LoginError(MatchmakingError.USER_VERSION_TOO_OLD),
          new MatchmakingResponse.LoginError(MatchmakingError.USER_INVALID_EMAIL),
          new MatchmakingResponse.UnsupportedProtocolVersion(MatchmakingRequest.PROTOCOL_VERSION, 99),
          new MatchmakingResponse.UpdateProfileList(List.of(), null),
          new MatchmakingResponse.UpdateProfileList(List.of(profile), "Chief⚔"),
          new MatchmakingResponse.UpdateProfile(profile),
          new MatchmakingResponse.CreateProfileSuccess(),
          new MatchmakingResponse.CreateProfileError(MatchmakingError.USERNAME_TOO_MANY),
          new MatchmakingResponse.CreateProfileError(MatchmakingError.PROFILE_GUEST),
          new MatchmakingResponse.CreateProfileError(MatchmakingError.USERNAME_ALREADY_EXISTS),
          new MatchmakingResponse.CreateProfileError(MatchmakingError.USERNAME_INVALID_CHARACTERS),
          new MatchmakingResponse.CreateProfileError(MatchmakingError.USERNAME_TOO_LONG),
          new MatchmakingResponse.CreateProfileError(MatchmakingError.USERNAME_TOO_SHORT),
          new MatchmakingResponse.JoiningChatRoom("Chatroom1"),
          new MatchmakingResponse.ChatRoomUsers(List.of()),
          new MatchmakingResponse.ChatRoomUsers(
              List.of(new ChatRoomUser("Chief⚔", true), new ChatRoomUser("Rival", false))),
          new MatchmakingResponse.ChatRoomMessage("Chief⚔", ""),
          new MatchmakingResponse.PrivateMessage("Server", "Welcome ⚔"),
          new MatchmakingResponse.ReceiveInfo(profile),
          new MatchmakingResponse.ErrorResponse(MatchmakingError.CHAT_TOO_MANY_USERS),
          new MatchmakingResponse.ErrorResponse(MatchmakingError.CHAT_INVALID_NAME),
          new MatchmakingResponse.ErrorResponse(MatchmakingError.CHAT_NO_SUCH_NICK),
          new MatchmakingResponse.UpdateStart(MatchmakingListType.GAME),
          new MatchmakingResponse.UpdateStart(MatchmakingListType.CHAT_ROOM_LIST),
          new MatchmakingResponse.UpdateStart(MatchmakingListType.RANKING_LIST),
          new MatchmakingResponse.UpdateGameList(List.of()),
          new MatchmakingResponse.UpdateGameList(List.of(new GameHost(sampleGame(), 7, 20))),
          new MatchmakingResponse.UpdateChatRoomList(List.of()),
          new MatchmakingResponse.UpdateChatRoomList(List.of(new ChatRoomEntry("Chatroom1", 12))),
          new MatchmakingResponse.UpdateRankingList(List.of()),
          new MatchmakingResponse.UpdateRankingList(List.of(new RankingEntry(1, "Chief⚔", 1520, 12, 4, 1))),
          new MatchmakingResponse.UpdateComplete(Integer.MAX_VALUE),
          new MatchmakingResponse.GameWonAck(),
          new MatchmakingResponse.TunnelOpened(tunnelId, profile),
          new MatchmakingResponse.TunnelClosed(tunnelId),
          new MatchmakingResponse.TunnelAccepted(tunnelId),
          new MatchmakingResponse.ReceiveTunnelPayload(tunnelId, lobbyPayload));
    }

    @Override
    protected List<byte[]> invalidPayloads(WireFormat format) {
      if (!format.equals(WireFormat.JSON_V1)) {
        return List.of();
      }
      return utf8Payloads(
          "null",
          "{\"type\":\"Bogus\"}",
          "{\"type\":\"LoginError\",\"error\":\"BOGUS\"}",
          "{\"type\":\"UpdateStart\",\"listType\":\"BOGUS\"}",
          "{\"type\":\"UpdateProfileList\",\"profiles\":null}",
          "{\"type\":\"ReceiveTunnelPayload\",\"from\":{\"hostId\":1,\"sequenceId\":2},\"payload\":null}");
    }
  }

  @Test
  void tunnelPayloadsSerializeInlineAndCustomEqualityFieldsRoundTrip() throws IOException {
    HostSequenceID tunnelId = new HostSequenceID(5, 9);
    SerdePayload payload = serdePayload("{\"type\":\"StartGame\",\"sessionId\":123}");
    ByteBufferOutputStream out = new ByteBufferOutputStream(false);

    REQUEST_CODEC.encode(new MatchmakingRequest.RouteTunnelPayload(tunnelId, payload), out);
    String reqJson = new String(out.toByteArray(), StandardCharsets.UTF_8);
    assertFalse(reqJson.contains("\\\""), "Payload should be nested JSON, not escaped string: " + reqJson);
    assertFalse(reqJson.contains("\"node\""), "SerdePayload must serialize inline without wrapper: " + reqJson);

    out.reset();
    RESPONSE_CODEC.encode(new MatchmakingResponse.ReceiveTunnelPayload(tunnelId, payload), out);
    String respJson = new String(out.toByteArray(), StandardCharsets.UTF_8);
    assertFalse(respJson.contains("\\\""), "Payload should be nested JSON, not escaped string: " + respJson);
    assertFalse(respJson.contains("\"node\""), "SerdePayload must serialize inline without wrapper: " + respJson);

    // ChatRoomUser.equals ignores playing; verify playing flag round-trips accurately.
    out.reset();
    RESPONSE_CODEC.encode(
        new MatchmakingResponse.ChatRoomUsers(
            List.of(new ChatRoomUser("PlayingUser", true), new ChatRoomUser("IdleUser", false))),
        out);
    MatchmakingResponse.ChatRoomUsers decodedUsers =
        (MatchmakingResponse.ChatRoomUsers) RESPONSE_CODEC.decode(ByteBuffer.wrap(out.toByteArray()));
    assertTrue(decodedUsers.users().get(0).playing());
    assertFalse(decodedUsers.users().get(1).playing());

    // Participant.equals ignores nick; verify nick round-trips accurately.
    out.reset();
    REQUEST_CODEC.encode(new MatchmakingRequest.GameStarted(sampleSession()), out);
    MatchmakingRequest.GameStarted decodedStarted =
        (MatchmakingRequest.GameStarted) REQUEST_CODEC.decode(ByteBuffer.wrap(out.toByteArray()));
    assertEquals("Chief⚔", decodedStarted.gameSession().participants().get(0).nick());
    assertEquals("Rival", decodedStarted.gameSession().participants().get(1).nick());
  }
}
