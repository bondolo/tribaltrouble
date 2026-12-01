package com.oddlabs.tt.client.settings;

import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.client.viewer.WorldViewer;

/// In-game options menu allowing adjustment of game speed, sound, graphics, and controls during active gameplay.
public final class InGameOptionsMenu extends AbstractOptionsMenu {
  private final WorldViewer viewer;

  public InGameOptionsMenu(WorldViewer viewer) {
    super(viewer.getGUIRoot(), viewer.getPeer());
    this.viewer = viewer;
    chooseGamespeed(getGamespeed());
  }

  private GameSpeed getGamespeed() {
    return viewer.getLocalPlayer().getGamespeed();
  }

  @Override
  protected void changeGamespeed(GameSpeed speed) {
    super.changeGamespeed(speed);
    viewer.getLocalPlayer().setPreferredGamespeed(speed);
  }
}
