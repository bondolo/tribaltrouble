package com.oddlabs.tt.client.viewer;

import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.client.camera.Camera;
import com.oddlabs.tt.client.delegate.GameStatsDelegate;
import com.oddlabs.tt.gui.Group;

/// Interface defining lifecycle and GUI integration hooks for active game modes.
public interface InGameInfo {
  void addGameOverGUI(WorldViewer viewer, GameStatsDelegate delegate, int header_y, Group buttons);

  default void openInGameMenu(WorldViewer viewer, Camera camera) {}

  void abort(WorldViewer viewer);

  void close(WorldViewer viewer);

  boolean isMultiplayer();

  boolean isRated();

  float getRandomStartPosition();

  /// {@return true if loading hints should be shown on the progress form for this game mode}
  default boolean showLoadingHints() {
    return true;
  }

  /// {@return the initial simulation game speed for this session}
  default GameSpeed getInitialGameSpeed() {
    return GameSpeed.NORMAL;
  }

  /// {@return true if resource placement preserves the legacy neighbor-check quirk required by hardcoded campaign
  /// layouts}
  default boolean useLegacySupplyPlacement() {
    return false;
  }
}
