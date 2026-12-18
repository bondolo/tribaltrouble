package com.oddlabs.tt.client.render;

import com.oddlabs.tt.base.global.SettingsRegistry;
import com.oddlabs.tt.engine.settings.AccessibilitySettings;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.util.Color;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.IntFunction;

/// Resolves player team rendering colors from a live palette without storing colors in simulation models.
public final class PlayerColors {
  private final IdentityHashMap<Player, Integer> playerSlots;
  private final IntFunction<Color.Linear> colorBySlot;

  private PlayerColors(List<Player> players, IntFunction<Color.Linear> colorBySlot) {
    IdentityHashMap<Player, Integer> slots = new IdentityHashMap<>(players.size());
    for (int i = 0; i < players.size(); i++) {
      slots.put(players.get(i), i);
    }
    this.playerSlots = slots;
    this.colorBySlot = colorBySlot;
  }

  /// Creates a resolver backed live by [AccessibilitySettings] so palette edits apply on the next frame.
  public static PlayerColors fromSettings(World world, SettingsRegistry settings) {
    AccessibilitySettings accessibility = AccessibilitySettings.from(settings);
    return new PlayerColors(world.getPlayers(), accessibility::getLinearPlayerColour);
  }

  /// Creates a resolver backed by a fixed linear color palette matching player slot order.
  static PlayerColors of(World world, Color.Linear... colors) {
    if (colors.length == 0) {
      throw new IllegalArgumentException("Player color palette must not be empty");
    }
    Color.Linear[] paletteCopy = colors.clone();
    return new PlayerColors(world.getPlayers(), slot -> paletteCopy[slot % paletteCopy.length]);
  }

  /// Returns the current linear rendering color assigned to the given player's world slot.
  public Color.Linear getColor(Player player) {
    Integer slot = playerSlots.get(player);
    if (slot == null) {
      throw new IllegalArgumentException("Unknown player: " + player.getPlayerInfo().name());
    }
    return colorBySlot.apply(slot);
  }
}
