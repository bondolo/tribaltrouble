package com.oddlabs.net;

import java.io.IOException;
import java.net.SocketAddress;

/// Internal callback target for asynchronous DNS resolution in [DNSTask].
interface Connectable {
  void connect(SocketAddress address);

  void dnsError(IOException e);
}
