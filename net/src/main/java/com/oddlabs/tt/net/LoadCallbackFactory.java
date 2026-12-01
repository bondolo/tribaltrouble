package com.oddlabs.tt.net;

import com.oddlabs.tt.base.util.LoadCallback;
import com.oddlabs.tt.simulation.landscape.IslandConfig;
import com.oddlabs.tt.simulation.player.PlayerSlot;
import com.oddlabs.tt.simulation.player.UnitInfo;
import java.util.List;

/// Factory interface for creating game loading callbacks.
@FunctionalInterface
public interface LoadCallbackFactory {
  LoadCallback<?, ?> createCallback(
      int session_id,
      IslandConfig islandConfig,
      List<PlayerSlot> player_slots,
      List<UnitInfo> unit_infos,
      short player_slot);
}
