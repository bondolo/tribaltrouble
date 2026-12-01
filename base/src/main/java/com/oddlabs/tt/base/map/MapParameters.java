package com.oddlabs.tt.base.map;

import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Procedural island configuration and player slot parameters encoded in a map code.
 *
 * @param seed procedural terrain generation seed
 * @param hills hilliness slider factor (0-10)
 * @param vegetation vegetation slider factor (0-10)
 * @param supplies supply resources slider factor (0-10)
 * @param terrainType terrain type identifier (0: NATIVE, 1: VIKING)
 * @param size map size ({@link MapSize#SMALL}, {@link MapSize#MEDIUM}, {@link MapSize#LARGE})
 * @param player0Tribe tribe of player 0
 * @param player0Team team identifier of player 0
 * @param otherSlots slot settings for players 1 through 5
 */
@NullMarked
public record MapParameters(
    int seed,
    int hills,
    int vegetation,
    int supplies,
    Terrain terrainType,
    MapSize size,
    Tribe player0Tribe,
    int player0Team,
    List<SlotSetting> otherSlots) {

  public MapParameters {
    otherSlots = List.copyOf(otherSlots);
  }

  /**
   * Configuration setting for an additional player slot (slots 1 to 5).
   *
   * @param difficulty difficulty tier ({@link AIDifficulty#NONE} through {@link AIDifficulty#HARD})
   * @param tribe slot tribe (0: NATIVES, 1: VIKINGS)
   * @param team team identifier (0 to 5)
   */
  public record SlotSetting(AIDifficulty difficulty, Tribe tribe, int team) {}
}
