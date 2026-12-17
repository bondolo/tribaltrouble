package com.oddlabs.tt.content.campaign;

import static com.oddlabs.tt.gui.Placement.BOTTOM_LEFT;

import com.oddlabs.tt.client.camera.Camera;
import com.oddlabs.tt.client.camera.StaticCamera;
import com.oddlabs.tt.client.delegate.GameStatsDelegate;
import com.oddlabs.tt.client.viewer.InGameInfo;
import com.oddlabs.tt.client.viewer.WorldViewer;
import com.oddlabs.tt.content.menu.InGameMainMenu;
import com.oddlabs.tt.content.menu.InGameMenuHook;
import com.oddlabs.tt.content.menu.Menu;
import com.oddlabs.tt.gui.Group;
import com.oddlabs.tt.gui.HorizButton;
import com.oddlabs.tt.gui.LabelBox;
import com.oddlabs.tt.gui.OKButton;
import java.util.function.Supplier;

/// In-game session handler and menu hook for campaign mode.
final class CampaignInGameInfo implements InGameInfo, InGameMenuHook {
  private final CampaignState state;
  private final Supplier<CharSequence> currentObjective;
  private final Runnable pushDelegate;
  private final Runnable onDefeated;

  CampaignInGameInfo(Campaign campaign) {
    this(campaign.getState(), campaign::getCurrentObjective, campaign::pushDelegate, campaign::doDefeated);
  }

  CampaignInGameInfo(
      CampaignState state, Supplier<CharSequence> currentObjective, Runnable pushDelegate, Runnable onDefeated) {
    this.state = state;
    this.currentObjective = currentObjective;
    this.pushDelegate = pushDelegate;
    this.onDefeated = onDefeated;
  }

  @Override
  public void openInGameMenu(WorldViewer viewer, Camera camera) {
    viewer.getGUIRoot().pushDelegate(new InGameMainMenu(viewer, new StaticCamera(camera.getState())));
  }

  @Override
  public boolean isRated() {
    return false;
  }

  @Override
  public boolean isMultiplayer() {
    return false;
  }

  @Override
  public float getRandomStartPosition() {
    return 0f;
  }

  @Override
  public boolean useLegacySupplyPlacement() {
    return true;
  }

  @Override
  public void addGUI(WorldViewer viewer, InGameMainMenu menu, Group game_infos) {
    menu.addAbortButton(Menu.i18n("end_game"));
    int screen_width = viewer.getGUIRoot().getWidth();
    var editFont = viewer.getGUIRoot().getSkin().getEditFont();
    LabelBox label_objective = new LabelBox(Menu.i18n("objective"), editFont, screen_width / 2);
    LabelBox label_description = new LabelBox(currentObjective.get(), editFont, screen_width / 2);
    game_infos.addChild(label_objective);
    game_infos.addChild(label_description);
    label_objective.place();
    label_description.place(label_objective, BOTTOM_LEFT);
    game_infos.compileCanvas();
  }

  @Override
  public void addGameOverGUI(WorldViewer viewer, final GameStatsDelegate delegate, int header_y, Group group) {
    HorizButton button_ok = new OKButton(viewer.getGUIRoot(), 150);
    button_ok.addMouseClickListener((_, _, _, _) -> delegate.startMenu());

    group.addChild(button_ok);
    button_ok.place();
  }

  @Override
  public void close(WorldViewer viewer) {
    if (state.getIslandState(0) != CampaignState.ISLAND_COMPLETED) {
      Menu.startMenu(viewer.getPeer(), viewer.getScreenManager());
    } else {
      pushDelegate.run();
    }
  }

  @Override
  public void abort(WorldViewer viewer) {
    viewer
        .getGUIRoot()
        .pushDelegate(new GameStatsDelegate(viewer, viewer.getDelegate().getCamera(), Menu.i18n("game_aborted")));
    onDefeated.run();
  }
}
