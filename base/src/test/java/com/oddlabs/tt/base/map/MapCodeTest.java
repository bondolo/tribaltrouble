package com.oddlabs.tt.base.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import java.util.List;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link MapCode} encoding and decoding.
final class MapCodeTest {

  @Test
  void testEncodeDecodeRoundTrip() {
    List<MapParameters.SlotSetting> otherSlots =
        List.of(
            new MapParameters.SlotSetting(AIDifficulty.EASY, Tribe.NATIVES, 1),
            new MapParameters.SlotSetting(AIDifficulty.NORMAL, Tribe.VIKINGS, 1),
            new MapParameters.SlotSetting(AIDifficulty.HARD, Tribe.NATIVES, 2),
            new MapParameters.SlotSetting(AIDifficulty.NONE, Tribe.VIKINGS, 0),
            new MapParameters.SlotSetting(AIDifficulty.NONE, Tribe.NATIVES, 0));

    MapParameters original =
        new MapParameters(12345, 7, 4, 8, Terrain.VIKING, MapSize.LARGE, Tribe.VIKINGS, 0, otherSlots);

    String encoded = MapCode.encode(original);
    assertNotNull(encoded);

    MapParameters decoded = MapCode.decode(encoded);

    assertEquals(original.seed(), decoded.seed());
    assertEquals(original.hills(), decoded.hills());
    assertEquals(original.vegetation(), decoded.vegetation());
    assertEquals(original.supplies(), decoded.supplies());
    assertEquals(original.terrainType(), decoded.terrainType());
    assertEquals(original.size(), decoded.size());
    assertEquals(original.player0Tribe(), decoded.player0Tribe());
    assertEquals(original.player0Team(), decoded.player0Team());
    assertEquals(original.otherSlots().size(), decoded.otherSlots().size());

    for (int i = 0; i < original.otherSlots().size(); i++) {
      assertEquals(original.otherSlots().get(i), decoded.otherSlots().get(i));
    }

    // Test re-encoding produces identical string
    assertEquals(encoded, MapCode.encode(decoded));
  }

  @Test
  void testStandardMapCodeDecodes() {
    String testCode = "4Y4SDR388K";
    MapParameters params = MapCode.decode(testCode);

    assertNotNull(params);
    assertEquals(5, params.otherSlots().size());
  }

  @Test
  void encodeRejectsCampaignOnlyDifficulty() {
    MapParameters params =
        new MapParameters(
            123,
            5,
            5,
            5,
            Terrain.NATIVE,
            MapSize.MEDIUM,
            Tribe.NATIVES,
            0,
            List.of(new MapParameters.SlotSetting(AIDifficulty.PASSIVE_CAMPAIGN, Tribe.VIKINGS, 1)));

    assertThrows(IllegalArgumentException.class, () -> MapCode.encode(params));
  }
}
