package com.oddlabs.tt.net;

import com.oddlabs.net.EncodedMessage;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.SerdeMessageCodec;
import com.oddlabs.net.SerdePayload;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/// [MessageChannel] implementation tunneling framed payloads through [MatchmakingClient].
final class TunnelledConnection<OUT, IN> implements MessageChannel<OUT, IN> {
  private final MatchmakingClient matchmakingClient;
  private final HostSequenceID address;
  private final SerdeMessageCodec<OUT> outCodec;
  private final SerdeMessageCodec<IN> inCodec;
  private final @Nullable MessageChannelHandler<OUT, IN> handler;
  private boolean connected;
  private boolean open = true;

  TunnelledConnection(
      MatchmakingClient matchmakingClient,
      HostSequenceID address,
      SerdeMessageCodec<OUT> outCodec,
      SerdeMessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory) {
    this.matchmakingClient = matchmakingClient;
    this.address = address;
    this.outCodec = outCodec;
    this.inCodec = inCodec;
    this.handler = handlerFactory.apply(this);
    this.connected = true;
    matchmakingClient.registerTunnel(this.address, this);
    matchmakingClient.acceptTunnel(this.address);
    if (this.handler != null) {
      this.handler.connected(this);
    }
  }

  TunnelledConnection(
      MatchmakingClient matchmakingClient,
      int hostId,
      SerdeMessageCodec<OUT> outCodec,
      SerdeMessageCodec<IN> inCodec,
      @Nullable MessageChannelHandler<OUT, IN> handler) {
    this.matchmakingClient = matchmakingClient;
    this.outCodec = outCodec;
    this.inCodec = inCodec;
    this.handler = handler;
    this.address = matchmakingClient.registerTunnel(hostId, this);
  }

  @Override
  public boolean isConnected() {
    return open && connected;
  }

  @Override
  public void send(OUT message) {
    if (!open) {
      return;
    }
    SerdePayload payload;
    try {
      payload = outCodec.encodePayload(message);
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to encode outbound tunnel message", e);
    }
    sendPayload(payload);
  }

  @Override
  public void send(EncodedMessage<OUT> encoded) {
    if (!open) {
      return;
    }
    SerdePayload payload;
    try {
      payload = outCodec.toPayload(encoded);
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to encode outbound tunnel message", e);
    }
    sendPayload(payload);
  }

  private void sendPayload(SerdePayload payload) {
    matchmakingClient.sendTunnelPayload(address, payload);
    if (open && handler != null) {
      handler.writeBufferDrained(this);
    }
  }

  void receivePayload(SerdePayload payload) {
    if (!open) {
      return;
    }
    IN message;
    try {
      message = inCodec.decodePayload(payload);
    } catch (IOException e) {
      tunnelError(e);
      return;
    }
    if (handler != null) {
      handler.handle(this, message);
    }
  }

  void notifyConnected() {
    if (open && !connected) {
      connected = true;
      if (handler != null) {
        handler.connected(this);
      }
    }
  }

  void tunnelClosed() {
    if (!open) {
      return;
    }
    open = false;
    connected = false;
    if (handler != null) {
      handler.error(this, new IOException("Connection closed"));
    }
  }

  void tunnelError(IOException e) {
    if (!open) {
      return;
    }
    open = false;
    connected = false;
    matchmakingClient.unregisterTunnel(address, this);
    if (handler != null) {
      handler.error(this, e);
    }
  }

  @Override
  public void close() {
    if (open) {
      open = false;
      connected = false;
      matchmakingClient.unregisterTunnel(address, this);
    }
  }
}
