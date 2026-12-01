package com.oddlabs.tt.net;

import com.oddlabs.matchmaking.Profile;
import com.oddlabs.matchmaking.TunnelAddress;
import com.oddlabs.net.HostSequenceID;
import com.oddlabs.net.MessageChannel;
import com.oddlabs.net.MessageChannelHandler;
import com.oddlabs.net.SerdeMessageCodec;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.channels.ClosedChannelException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/// Listener accepting incoming matchmaking tunnel connections.
final class TunnelledConnectionListener implements AutoCloseable {
  interface Listener {
    void incomingTunnel(TunnelIdentifier identifier);

    void error(IOException e);
  }

  private final Deque<HostSequenceID> pendingTunnels = new ArrayDeque<>();
  private final MatchmakingClient matchmakingClient;
  private final Listener listener;
  private boolean open = true;

  TunnelledConnectionListener(MatchmakingClient matchmakingClient, Listener listener) {
    this.matchmakingClient = matchmakingClient;
    this.listener = listener;
    matchmakingClient.registerTunnelledListener(this);
  }

  void requestTunnelledConnection(
      HostSequenceID address, InetAddress remoteAddress, InetAddress localAddress, Profile profile) {
    pendingTunnels.add(address);
    listener.incomingTunnel(
        new TunnelIdentifier(profile, new TunnelAddress(address.getHostID(), remoteAddress, localAddress)));
  }

  <OUT, IN> MessageChannel<OUT, IN> accept(
      SerdeMessageCodec<OUT> outCodec,
      SerdeMessageCodec<IN> inCodec,
      Function<MessageChannel<OUT, IN>, @Nullable MessageChannelHandler<OUT, IN>> handlerFactory) {
    HostSequenceID next = pendingTunnels.removeFirst();
    return new TunnelledConnection<>(matchmakingClient, next, outCodec, inCodec, handlerFactory);
  }

  void rejectConnection() {
    HostSequenceID next = pendingTunnels.removeFirst();
    matchmakingClient.closeTunnel(next);
  }

  void connectionClosed() {
    if (!open) {
      return;
    }
    open = false;
    pendingTunnels.clear();
    listener.error(new ClosedChannelException());
  }

  @Override
  public void close() {
    if (open) {
      open = false;
      while (!pendingTunnels.isEmpty()) {
        matchmakingClient.closeTunnel(pendingTunnels.removeFirst());
      }
      matchmakingClient.unregisterTunnelledListener(this);
    }
  }
}
