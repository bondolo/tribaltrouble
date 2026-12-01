package com.oddlabs.tt.base.map;

import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.model.Tribe;
import java.math.BigInteger;
import org.jspecify.annotations.NullMarked;

/// Procedural island map code encoding and decoding.
@NullMarked
public final class MapCode {
  public static final String CHAR_TO_WORD = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  public static final String LOWER_CASE_CHARS = "abcdefghjklmnpqrstuvwxyz";

  public static final int MAX_PLAYERS = 6;
  public static final String SEED_CARDINALITY = "40000";
  public static final int SLIDER_CARDINALITY = 11;
  public static final int TERRAIN_TYPE_CARDINALITY = 2;
  public static final int SIZE_CARDINALITY = 3;
  public static final int DIFFICULTY_CARDINALITY = 4;
  public static final int TRIBE_CARDINALITY = 2;
  public static final int TEAM_CARDINALITY = 6;
  public static final BigInteger MAX_VALUE;

  static {
    BigInteger max = BigInteger.ONE;
    max = max.multiply(new BigInteger(SEED_CARDINALITY));
    max = max.multiply(new BigInteger(new byte[] {SLIDER_CARDINALITY}));
    max = max.multiply(new BigInteger(new byte[] {SLIDER_CARDINALITY}));
    max = max.multiply(new BigInteger(new byte[] {SLIDER_CARDINALITY}));
    max = max.multiply(new BigInteger(new byte[] {TERRAIN_TYPE_CARDINALITY}));
    max = max.multiply(new BigInteger(new byte[] {SIZE_CARDINALITY}));
    max = max.multiply(new BigInteger(new byte[] {TRIBE_CARDINALITY}));
    max = max.multiply(new BigInteger(new byte[] {TEAM_CARDINALITY}));
    for (int i = 1; i < MAX_PLAYERS; i++) {
      max = max.multiply(new BigInteger(new byte[] {DIFFICULTY_CARDINALITY}));
      max = max.multiply(new BigInteger(new byte[] {TRIBE_CARDINALITY}));
      max = max.multiply(new BigInteger(new byte[] {TEAM_CARDINALITY}));
    }
    MAX_VALUE = max;
  }

  private MapCode() {}

  private static int computeShifting() {
    return (int) (Math.log(CHAR_TO_WORD.length()) / Math.log(2));
  }

  public static BigInteger parseBits(String str) {
    byte[] index = new byte[1];
    BigInteger result = BigInteger.ZERO;
    int shifting = computeShifting();
    int accumShifting = 0;
    for (int i = str.length() - 1; i >= 0; i--) {
      char c = str.charAt(i);
      index[0] = (byte) CHAR_TO_WORD.indexOf(c);
      if (index[0] == -1) {
        throw new IllegalArgumentException("Invalid map code character: " + c);
      }
      BigInteger indexBig = new BigInteger(index);
      result = result.or(indexBig.shiftLeft(accumShifting));
      accumShifting += shifting;
    }
    return result;
  }

  public static String createString(BigInteger val) {
    StringBuilder result = new StringBuilder();
    int shifting = computeShifting();
    BigInteger filter = new BigInteger(new byte[] {(byte) (CHAR_TO_WORD.length() - 1)});
    for (int accumShifting = 0; accumShifting < val.bitLength(); accumShifting += shifting) {
      int charIndex = val.shiftRight(accumShifting).and(filter).intValue();
      result.insert(0, CHAR_TO_WORD.charAt(charIndex));
    }
    return result.toString();
  }

  public static String encode(MapParameters params) {
    BigInteger max_val = BigInteger.ONE;
    BigInteger result = BigInteger.ZERO;
    result = result.add((new BigInteger("" + params.seed())).multiply(max_val));
    max_val = max_val.multiply(new BigInteger(SEED_CARDINALITY));

    result = result.add((new BigInteger(new byte[] {(byte) params.hills()})).multiply(max_val));
    max_val = max_val.multiply(new BigInteger(new byte[] {SLIDER_CARDINALITY}));

    result = result.add((new BigInteger(new byte[] {(byte) params.vegetation()})).multiply(max_val));
    max_val = max_val.multiply(new BigInteger(new byte[] {SLIDER_CARDINALITY}));

    result = result.add((new BigInteger(new byte[] {(byte) params.supplies()})).multiply(max_val));
    max_val = max_val.multiply(new BigInteger(new byte[] {SLIDER_CARDINALITY}));

    result = result.add((new BigInteger(new byte[] {(byte) params.terrainType().ordinal()})).multiply(max_val));
    max_val = max_val.multiply(new BigInteger(new byte[] {TERRAIN_TYPE_CARDINALITY}));

    result = result.add((new BigInteger(new byte[] {(byte) params.size().ordinal()})).multiply(max_val));
    max_val = max_val.multiply(new BigInteger(new byte[] {SIZE_CARDINALITY}));

    result = result.add((new BigInteger(new byte[] {(byte) params.player0Tribe().ordinal()})).multiply(max_val));
    max_val = max_val.multiply(new BigInteger(new byte[] {TRIBE_CARDINALITY}));

    result = result.add((new BigInteger(new byte[] {(byte) params.player0Team()})).multiply(max_val));
    max_val = max_val.multiply(new BigInteger(new byte[] {TEAM_CARDINALITY}));

    for (int i = 0; i < MAX_PLAYERS - 1; i++) {
      MapParameters.SlotSetting setting =
          (i < params.otherSlots().size())
              ? params.otherSlots().get(i)
              : new MapParameters.SlotSetting(AIDifficulty.NONE, Tribe.NATIVES, 0);
      int difficultyOrdinal = setting.difficulty().ordinal();
      if (difficultyOrdinal >= DIFFICULTY_CARDINALITY) {
        throw new IllegalArgumentException("Unsupported map code difficulty: " + setting.difficulty());
      }

      result = result.add((new BigInteger(new byte[] {(byte) difficultyOrdinal})).multiply(max_val));
      max_val = max_val.multiply(new BigInteger(new byte[] {DIFFICULTY_CARDINALITY}));

      result = result.add((new BigInteger(new byte[] {(byte) setting.tribe().ordinal()})).multiply(max_val));
      max_val = max_val.multiply(new BigInteger(new byte[] {TRIBE_CARDINALITY}));

      result = result.add((new BigInteger(new byte[] {(byte) setting.team()})).multiply(max_val));
      max_val = max_val.multiply(new BigInteger(new byte[] {TEAM_CARDINALITY}));
    }

    return createString(result);
  }

  public static MapParameters decode(String mapCode) {
    return decode(parseBits(mapCode.toUpperCase()));
  }

  public static MapParameters decode(BigInteger bits) {
    BigInteger result = bits;
    BigInteger max_val = MAX_VALUE;

    MapParameters.SlotSetting[] otherSlots = new MapParameters.SlotSetting[MAX_PLAYERS - 1];

    for (int i = MAX_PLAYERS - 1; i >= 1; i--) {
      result = result.mod(max_val);
      max_val = max_val.divide(new BigInteger(new byte[] {TEAM_CARDINALITY}));
      int team = result.divide(max_val).intValue();

      result = result.mod(max_val);
      max_val = max_val.divide(new BigInteger(new byte[] {TRIBE_CARDINALITY}));
      Tribe tribe = Tribe.values()[result.divide(max_val).intValue()];

      result = result.mod(max_val);
      max_val = max_val.divide(new BigInteger(new byte[] {DIFFICULTY_CARDINALITY}));
      AIDifficulty difficulty = AIDifficulty.values()[result.divide(max_val).intValue()];

      otherSlots[i - 1] = new MapParameters.SlotSetting(difficulty, tribe, team);
    }

    result = result.mod(max_val);
    max_val = max_val.divide(new BigInteger(new byte[] {TEAM_CARDINALITY}));
    int player0Team = result.divide(max_val).intValue();

    result = result.mod(max_val);
    max_val = max_val.divide(new BigInteger(new byte[] {TRIBE_CARDINALITY}));
    Tribe player0Tribe = Tribe.values()[result.divide(max_val).intValue()];

    result = result.mod(max_val);
    max_val = max_val.divide(new BigInteger(new byte[] {SIZE_CARDINALITY}));
    MapSize size = MapSize.values()[result.divide(max_val).intValue()];

    result = result.mod(max_val);
    max_val = max_val.divide(new BigInteger(new byte[] {TERRAIN_TYPE_CARDINALITY}));
    Terrain terrainType = Terrain.values()[result.divide(max_val).intValue()];

    result = result.mod(max_val);
    max_val = max_val.divide(new BigInteger(new byte[] {SLIDER_CARDINALITY}));
    int supplies = result.divide(max_val).intValue();

    result = result.mod(max_val);
    max_val = max_val.divide(new BigInteger(new byte[] {SLIDER_CARDINALITY}));
    int vegetation = result.divide(max_val).intValue();

    result = result.mod(max_val);
    max_val = max_val.divide(new BigInteger(new byte[] {SLIDER_CARDINALITY}));
    int hills = result.divide(max_val).intValue();

    result = result.mod(max_val);
    max_val = max_val.divide(new BigInteger(SEED_CARDINALITY));
    int seed = result.divide(max_val).intValue();

    return new MapParameters(
        seed, hills, vegetation, supplies, terrainType, size, player0Tribe, player0Team, java.util.List.of(otherSlots));
  }
}
