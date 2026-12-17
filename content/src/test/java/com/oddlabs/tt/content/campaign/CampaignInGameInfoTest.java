package com.oddlabs.tt.content.campaign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.matchmaking.Game;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.content.skirmish.DefaultInGameInfo;
import com.oddlabs.tt.content.skirmish.MultiplayerInGameInfo;
import com.oddlabs.tt.content.tutorial.TutorialInGameInfo;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies {@link com.oddlabs.tt.client.viewer.InGameInfo} configuration across campaign, skirmish, multiplayer, and
/// tutorial game modes.
@NullMarked
final class CampaignInGameInfoTest {

  @Test
  void campaignInGameInfoEnablesLegacySupplyPlacement() {
    CampaignInGameInfo info =
        new CampaignInGameInfo(
            new CampaignState(new int[] {CampaignState.ISLAND_AVAILABLE}), () -> "obj", () -> {}, () -> {});

    assertTrue(info.useLegacySupplyPlacement());
    assertFalse(info.isMultiplayer());
    assertFalse(info.isRated());
    assertEquals(0f, info.getRandomStartPosition());
    assertTrue(info.showLoadingHints());
    assertEquals(GameSpeed.NORMAL, info.getInitialGameSpeed());
  }

  @Test
  void defaultInGameInfoUsesModernSupplyPlacement() {
    DefaultInGameInfo defaultInfo = new DefaultInGameInfo();
    assertFalse(defaultInfo.useLegacySupplyPlacement());
    assertFalse(defaultInfo.isMultiplayer());
    assertFalse(defaultInfo.isRated());
    assertEquals(GameSpeed.NORMAL, defaultInfo.getInitialGameSpeed());

    DefaultInGameInfo fastInfo = new DefaultInGameInfo(GameSpeed.FAST);
    assertFalse(fastInfo.useLegacySupplyPlacement());
    assertEquals(GameSpeed.FAST, fastInfo.getInitialGameSpeed());
  }

  @Test
  void tutorialInGameInfoUsesModernSupplyPlacement() {
    TutorialInGameInfo info = new TutorialInGameInfo();

    assertFalse(info.useLegacySupplyPlacement());
    assertFalse(info.showLoadingHints());
    assertFalse(info.isMultiplayer());
    assertFalse(info.isRated());
  }

  @Test
  void multiplayerInGameInfoUsesModernSupplyPlacementAndExposesGameMetadata() {
    Game game =
        new Game(
            "Skirmish",
            MapSize.SMALL,
            Terrain.VIKING,
            (byte) 1,
            (byte) 1,
            (byte) 1,
            true,
            GameSpeed.FAST,
            "CODE123",
            0.25f,
            100);
    MultiplayerInGameInfo info = new MultiplayerInGameInfo(game);

    assertFalse(info.useLegacySupplyPlacement());
    assertTrue(info.isMultiplayer());
    assertTrue(info.isRated());
    assertEquals(0.25f, info.getRandomStartPosition());
    assertEquals(GameSpeed.FAST, info.getInitialGameSpeed());
    assertSame(game, info.getGame());
  }
}
