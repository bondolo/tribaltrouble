package com.oddlabs.net;

import java.io.IOException;

/// Lifecycle and inbound message callback interface for a [MessageChannel].
public interface MessageChannelHandler<OUT, IN> {
  void handle(MessageChannel<OUT, IN> channel, IN message);

  default void connected(MessageChannel<OUT, IN> channel) {}

  /// Called when the peer sends a TLS `close_notify` alert.
  default void closed(MessageChannel<OUT, IN> channel) {}

  default void writeBufferDrained(MessageChannel<OUT, IN> channel) {}

  void error(MessageChannel<OUT, IN> channel, IOException e);
}
