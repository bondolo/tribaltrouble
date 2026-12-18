package com.oddlabs.tt.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.oddlabs.tt.base.global.PropertiesSerializer;
import com.oddlabs.tt.base.global.SettingsRegistry;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.engine.settings.AccessibilitySettings;
import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.NoSuchElementException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies client-side slot mapping, palette wraparound, and live settings updates in {@link PlayerColors}.
@NullMarked
final class PlayerColorsTest {

  private static World createWorld(int playerCount) {
    var infos = new java.util.ArrayList<PlayerInfo>(playerCount);
    for (int i = 0; i < playerCount; i++) {
      infos.add(new PlayerInfo(i, Tribe.VIKINGS, "Player-" + i));
    }
    return TestWorlds.flat(32, infos);
  }

  private static SettingsRegistry registryWith(AccessibilitySettings accessibility) {
    return new SettingsRegistry() {
      @Override
      public <T extends PropertiesSerializer> T get(Class<T> type) {
        if (type.isInstance(accessibility)) {
          return type.cast(accessibility);
        }
        throw new NoSuchElementException(type.getName());
      }
    };
  }

  @Test
  void mapsPlayerSlotsInOrderAndWrapsAroundPalette() {
    World world = createWorld(3);
    Color.Linear red = new Color.Linear(1f, 0f, 0f, 1f);
    Color.Linear blue = new Color.Linear(0f, 0f, 1f, 1f);
    PlayerColors playerColors = PlayerColors.of(world, red, blue);

    assertEquals(red, playerColors.getColor(world.getPlayers().get(0)));
    assertEquals(blue, playerColors.getColor(world.getPlayers().get(1)));
    assertEquals(red, playerColors.getColor(world.getPlayers().get(2)));
  }

  @Test
  void reflectsLiveAccessibilitySettingsChangesWithoutWorldRegistration() {
    World world = createWorld(2);
    AccessibilitySettings accessibility = new AccessibilitySettings();
    PlayerColors playerColors = PlayerColors.fromSettings(world, registryWith(accessibility));
    var player0 = world.getPlayers().getFirst();
    var player1 = world.getPlayers().get(1);

    assertEquals(accessibility.getLinearPlayerColour(0), playerColors.getColor(player0));
    assertEquals(accessibility.getLinearPlayerColour(1), playerColors.getColor(player1));

    Color.Standard updated = new Color.Standard(0xFF_00_FF_00);
    accessibility.setPlayerColour(1, updated);

    assertEquals(new Color.Linear(updated), playerColors.getColor(player1));
    assertEquals(accessibility.getLinearPlayerColour(0), playerColors.getColor(player0));

    accessibility.resetPlayerColour(1);
    assertEquals(accessibility.getLinearPlayerColour(1), playerColors.getColor(player1));
  }

  @Test
  void rejectsEmptyPaletteAndUnknownPlayers() {
    World worldA = createWorld(1);
    World worldB = createWorld(1);
    assertThrows(IllegalArgumentException.class, () -> PlayerColors.of(worldA));

    PlayerColors playerColors = PlayerColors.of(worldA, new Color.Linear(1f, 0f, 0f, 1f));
    var otherPlayer = worldB.getPlayers().getFirst();
    assertThrows(IllegalArgumentException.class, () -> playerColors.getColor(otherPlayer));
  }
}
