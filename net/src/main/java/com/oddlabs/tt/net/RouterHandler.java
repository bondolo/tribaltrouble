package com.oddlabs.tt.net;

import com.oddlabs.router.wire.RouterEvent;

/// Callback interface for receiving framed [RouterEvent] notifications and transport errors from [RouterClient].
interface RouterHandler {
  void handleRouterEvent(RouterEvent event);

  void routerFailed(Exception e);

  void routerClosed();
}
