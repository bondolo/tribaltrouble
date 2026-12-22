package com.oddlabs.tt.simulation.model.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.simulation.SimulationConfig;
import com.oddlabs.tt.simulation.landscape.HeightMap;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.DeployType;
import com.oddlabs.tt.simulation.model.MagicType;
import com.oddlabs.tt.simulation.model.SimulationData;
import com.oddlabs.tt.simulation.model.SimulationRules;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.WeaponTier;
import com.oddlabs.tt.simulation.model.manifest.RulesManifest.CombatEntry;
import com.oddlabs.tt.simulation.model.manifest.RulesManifest.MagicEntry;
import com.oddlabs.tt.simulation.model.manifest.RulesManifest.PlayerEntry;
import com.oddlabs.tt.simulation.model.manifest.RulesManifest.TowerEntry;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/// Unit tests verifying {@link RulesCodec} round-trip fidelity, ratio math, domain conversion, and invalid rejections.
@NullMarked
final class RulesCodecTest {

  private record InvalidMutation(String label, String target, String replacement) {}

  private static RulesManifest loadPackaged() throws IOException {
    try (InputStream in = RulesCodecTest.class.getResourceAsStream(RulesManifest.RESOURCE_PATH)) {
      assertNotNull(in, "Missing packaged rules.json");
      return RulesCodec.read(in, RulesManifest.RESOURCE_PATH);
    }
  }

  private static String serialize(RulesManifest manifest) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    RulesCodec.write(out, manifest);
    return out.toString(StandardCharsets.UTF_8);
  }

  private static void assertInvalidJson(String json) {
    var in = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
    assertThrows(IOException.class, () -> RulesCodec.read(in, "test.json"));
  }

  private static String replaceRequired(String json, String target, String replacement) {
    assertTrue(json.contains(target), "Expected serialized JSON to contain " + target);
    return json.replace(target, replacement);
  }

  private static void assertFloatBits(float expected, float actual) {
    assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual));
  }

  private static void assertRatioBits(float expected, List<Integer> ratio) {
    assertFloatBits(expected, ManifestValidation.evaluateRatio(ratio));
  }

  @Test
  void packagedManifestRoundTripsExactly() throws IOException {
    RulesManifest original = loadPackaged();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    RulesCodec.write(out, original);
    RulesManifest roundTripped = RulesCodec.read(new ByteArrayInputStream(out.toByteArray()), "roundtrip.json");
    assertEquals(original, roundTripped);
  }

  @Test
  void ratiosEvaluateBitExactBinary32() throws IOException {
    RulesManifest manifest = loadPackaged();
    SimulationRules rules = SimulationData.load().rules();

    assertRatioBits(1f / 10f, manifest.building().removeDelaySeconds());
    assertRatioBits(1f / 40f, manifest.building().chieftainProgressPerTick());
    assertRatioBits(1f / 11f, manifest.building().reproductionBaseRatePerSecond());
    assertRatioBits(1f / 3f, manifest.building().reproductionExponent());
    assertRatioBits(1f / 5f, manifest.production().forgeBreakProbability());
    assertRatioBits(4f / 5f, manifest.units().transportSpeedScale());

    assertFloatBits(1f / 10f, rules.building().removeDelaySeconds());
    assertFloatBits(1f / 40f, rules.building().chieftainProgressPerTick());
    assertFloatBits(1f / 11f, rules.building().reproductionBaseRatePerSecond());
    assertFloatBits(1f / 3f, rules.building().reproductionExponent());
    assertFloatBits(1f / 5f, rules.production().forgeBreakProbability());
    assertFloatBits(4f / 5f, rules.units().transportSpeedScale());
    assertFloatBits(0.25f / 20f, rules.combat().terrainBonusPerMeter());
  }

  @Test
  void domainConversionExposesImmutableMapsAndExpectedValues() throws IOException {
    SimulationRules rules = SimulationData.load().rules();

    assertEquals(AnimationManager.ANIMATION_MILLISECONDS_PER_TICK, rules.world().tickMilliseconds());
    assertEquals(HeightMap.METERS_PER_UNIT_GRID, rules.world().metersPerGridUnit());
    assertEquals(HeightMap.GRID_UNITS_PER_PATCH_EXP, rules.world().gridUnitsPerPatchExp());
    assertFloatBits(SimulationConfig.SEA_LEVEL, rules.world().seaLevelFraction());
    assertFloatBits(0f, rules.world().gameSpeedMultiplier(GameSpeed.PAUSE));
    assertFloatBits(0.5f, rules.world().gameSpeedMultiplier(GameSpeed.SLOW));
    assertFloatBits(1f, rules.world().gameSpeedMultiplier(GameSpeed.NORMAL));
    assertFloatBits(1.75f, rules.world().gameSpeedMultiplier(GameSpeed.FAST));
    assertFloatBits(4f, rules.world().gameSpeedMultiplier(GameSpeed.LUDICROUS));

    assertEquals(20, rules.player().initialUnitCount());
    assertEquals(250, rules.player().defaultMaxUnitCount());
    assertEquals(20, rules.player().maxBuildingCount());
    assertFloatBits(30f, rules.player().radialSpawnRadiusMeters());

    assertEquals(30, rules.production().infiniteLimit());
    assertEquals(10, rules.supplies().hitsPerHarvest());
    assertEquals(10, rules.supplies().initialCount(SupplyType.WOOD));
    assertEquals(10, rules.supplies().initialCount(SupplyType.ROCK));
    assertEquals(10, rules.supplies().initialCount(SupplyType.IRON));
    assertEquals(1, rules.supplies().initialCount(SupplyType.RUBBER));
    assertEquals(3, rules.rubber().maxGroups());
    assertEquals(3, rules.rubber().minChickensPerGroup());
    assertEquals(7, rules.rubber().maxChickensPerGroup());

    assertFloatBits(1f, rules.deploySeconds(DeployType.ROCK_WARRIOR));
    assertFloatBits(1.5f, rules.deploySeconds(DeployType.IRON_WARRIOR));
    assertFloatBits(2f, rules.deploySeconds(DeployType.RUBBER_WARRIOR));
    for (DeployType type : DeployType.values()) {
      if (WeaponTier.fromDeployType(type) == null) {
        assertFloatBits(0.5f, rules.deploySeconds(type));
      }
    }

    assertFloatBits(40f, rules.magic().maxEnergySeconds(MagicType.POISON_FOG));
    assertFloatBits(70f, rules.magic().maxEnergySeconds(MagicType.LIGHTNING_CLOUD));
    assertFloatBits(40f, rules.magic().maxEnergySeconds(MagicType.STUN));
    assertFloatBits(70f, rules.magic().maxEnergySeconds(MagicType.SONIC_BLAST));

    assertThrows(
        UnsupportedOperationException.class, () -> rules.world().gameSpeedMultipliers().put(GameSpeed.NORMAL, 2f));
    assertThrows(UnsupportedOperationException.class, () -> rules.weaponTiers().remove(WeaponTier.ROCK));
    assertThrows(
        UnsupportedOperationException.class,
        () -> rules.weaponTier(WeaponTier.ROCK).cost().costs().put(SupplyType.WOOD, 99));
    assertThrows(UnsupportedOperationException.class, () -> rules.supplies().initialCounts().put(SupplyType.WOOD, 99));
    assertThrows(UnsupportedOperationException.class, () -> rules.magic().maxEnergySeconds().put(MagicType.STUN, 1f));
  }

  @Test
  void ignoresUnknownFieldsForForwardCompatibility() throws IOException {
    RulesManifest original = loadPackaged();
    String json = serialize(original);
    String withUnknown = replaceRequired(json, "\"version\":1", "\"version\":1,\"futureField\":123");
    RulesManifest parsed =
        RulesCodec.read(new ByteArrayInputStream(withUnknown.getBytes(StandardCharsets.UTF_8)), "future.json");
    assertEquals(original, parsed);
  }

  @Test
  void rejectsMalformedAndNullJsonAndStrictNullability() throws IOException {
    assertInvalidJson("{not valid json");
    assertInvalidJson("null");
    assertInvalidJson("{\"version\":1}");

    String json = serialize(loadPackaged());
    assertInvalidJson(
        replaceRequired(json, "\"player\":{\"initialUnitCount\"", "\"player\":null,\"x\":{\"initialUnitCount\""));
    assertInvalidJson(replaceRequired(json, "\"WOOD\":10", "\"WOOD\":null"));
    assertInvalidJson(replaceRequired(json, "\"removeDelaySeconds\":[1,10]", "\"removeDelaySeconds\":[null,10]"));
  }

  static Stream<InvalidMutation> invalidMutations() {
    return Stream.of(
        new InvalidMutation("wrong version", "\"version\":1", "\"version\":2"),
        new InvalidMutation("wrong tickMilliseconds", "\"tickMilliseconds\":20", "\"tickMilliseconds\":25"),
        new InvalidMutation("wrong metersPerGridUnit", "\"metersPerGridUnit\":2", "\"metersPerGridUnit\":4"),
        new InvalidMutation("wrong gridUnitsPerPatchExp", "\"gridUnitsPerPatchExp\":4", "\"gridUnitsPerPatchExp\":5"),
        new InvalidMutation("wrong seaLevelFraction", "\"seaLevelFraction\":0.1", "\"seaLevelFraction\":0.2"),
        new InvalidMutation("missing FAST speed", "\"FAST\":1.75,", ""),
        new InvalidMutation("non-zero PAUSE speed", "\"PAUSE\":0.0", "\"PAUSE\":0.5"),
        new InvalidMutation("zero initialUnitCount", "\"initialUnitCount\":20", "\"initialUnitCount\":0"),
        new InvalidMutation(
            "inverted defaultMaxUnitCount", "\"defaultMaxUnitCount\":250", "\"defaultMaxUnitCount\":10"),
        new InvalidMutation(
            "short removeDelaySeconds ratio", "\"removeDelaySeconds\":[1,10]", "\"removeDelaySeconds\":[1]"),
        new InvalidMutation("zero numerator ratio", "\"removeDelaySeconds\":[1,10]", "\"removeDelaySeconds\":[0,10]"),
        new InvalidMutation(
            "negative placingBorderGridTiles", "\"placingBorderGridTiles\":1", "\"placingBorderGridTiles\":-1"),
        new InvalidMutation(
            "chieftain ratio > 1", "\"chieftainProgressPerTick\":[1,40]", "\"chieftainProgressPerTick\":[41,40]"),
        new InvalidMutation("zero infiniteLimit", "\"infiniteLimit\":30", "\"infiniteLimit\":0"),
        new InvalidMutation(
            "forgeBreakProbability > 1", "\"forgeBreakProbability\":[1,5]", "\"forgeBreakProbability\":[6,5]"),
        new InvalidMutation("empty ROCK cost", "\"cost\":{\"WOOD\":2,\"ROCK\":1}", "\"cost\":{}"),
        new InvalidMutation(
            "zero ROCK cost amount", "\"cost\":{\"WOOD\":2,\"ROCK\":1}", "\"cost\":{\"WOOD\":0,\"ROCK\":1}"),
        new InvalidMutation("missing IRON initialCount", "\"IRON\":10,", ""),
        new InvalidMutation("maxEmptyFraction > 1", "\"maxEmptyFraction\":0.75", "\"maxEmptyFraction\":1.5"),
        new InvalidMutation("inverted chicken counts", "\"minChickensPerGroup\":3", "\"minChickensPerGroup\":8"),
        new InvalidMutation("terrainMaxHitBonus > 1", "\"terrainMaxHitBonus\":0.25", "\"terrainMaxHitBonus\":1.1"),
        new InvalidMutation("negative tower rangeBonusMeters", "\"rangeBonusMeters\":8.0", "\"rangeBonusMeters\":-1.0"),
        new InvalidMutation(
            "inverted idleScanDelay", "\"idleScanDelayMinSeconds\":1.0", "\"idleScanDelayMinSeconds\":3.0"),
        new InvalidMutation(
            "transportSpeedScale > 1", "\"transportSpeedScale\":[4,5]", "\"transportSpeedScale\":[6,5]"),
        new InvalidMutation("negative deathLyingSeconds", "\"deathLyingSeconds\":1.0", "\"deathLyingSeconds\":-0.5"),
        new InvalidMutation(
            "negative deathCorpsePersistenceSeconds",
            "\"deathCorpsePersistenceSeconds\":60.0",
            "\"deathCorpsePersistenceSeconds\":-1.0"),
        new InvalidMutation("missing SONIC_BLAST magic", ",\"SONIC_BLAST\":70.0", ""));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidMutations")
  void rejectsInvalidManifestJson(InvalidMutation mutation) throws IOException {
    String json = serialize(loadPackaged());
    String mutated = replaceRequired(json, mutation.target(), mutation.replacement());
    assertInvalidJson(mutated);
  }

  @Test
  void rejectsNonFiniteFloatsAndInvalidWrite() throws IOException {
    RulesManifest base = loadPackaged();
    RulesManifest nanRadius =
        new RulesManifest(
            base.version(),
            base.world(),
            new PlayerEntry(20, 250, 20, Float.NaN),
            base.building(),
            base.production(),
            base.weaponTiers(),
            base.supplies(),
            base.combat(),
            base.units(),
            base.magic());
    assertThrows(IOException.class, () -> RulesCodec.validate(nanRadius, "nan.json"));

    CombatEntry c = base.combat();
    TowerEntry tw = c.tower();
    RulesManifest infTower =
        new RulesManifest(
            base.version(),
            base.world(),
            base.player(),
            base.building(),
            base.production(),
            base.weaponTiers(),
            base.supplies(),
            new CombatEntry(
                c.unitScanRangeGridTiles(),
                c.terrainMaxHitBonus(),
                c.terrainBonusHeightSpanMeters(),
                new TowerEntry(tw.rangeBonusMeters(), Float.POSITIVE_INFINITY, tw.statusValueMultiplier())),
            base.units(),
            base.magic());
    assertThrows(IOException.class, () -> RulesCodec.validate(infTower, "inf.json"));

    EnumMap<MagicType, Float> missingMagic = new EnumMap<>(base.magic().maxEnergySeconds());
    missingMagic.remove(MagicType.SONIC_BLAST);
    RulesManifest invalidMagic =
        new RulesManifest(
            base.version(),
            base.world(),
            base.player(),
            base.building(),
            base.production(),
            base.weaponTiers(),
            base.supplies(),
            base.combat(),
            base.units(),
            new MagicEntry(missingMagic));
    assertThrows(IOException.class, () -> RulesCodec.write(new ByteArrayOutputStream(), invalidMagic));
  }

  @Test
  void simulationRulesRejectsIncompleteMapsAndInvalidCombatBounds() throws IOException {
    SimulationRules valid = SimulationData.load().rules();
    assertThrows(IllegalArgumentException.class, () -> new SimulationRules.WorldRules(20L, 2, 4, 0.1f, Map.of()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new SimulationRules(
                valid.world(),
                valid.player(),
                valid.building(),
                valid.production(),
                Map.of(),
                valid.supplies(),
                valid.rubber(),
                valid.combat(),
                valid.tower(),
                valid.units(),
                valid.death(),
                valid.magic()));
    assertThrows(IllegalArgumentException.class, () -> new SimulationRules.SupplyRules(10, Map.of(), 10f, 0.75f));
    assertThrows(IllegalArgumentException.class, () -> new SimulationRules.MagicRules(Map.of()));
    assertThrows(IllegalArgumentException.class, () -> new SimulationRules.CombatRules(0, 0.25f, 20f));
    assertThrows(IllegalArgumentException.class, () -> new SimulationRules.CombatRules(8, 1.1f, 20f));
    assertThrows(IllegalArgumentException.class, () -> new SimulationRules.CombatRules(8, 0.25f, 0f));

    WorldParameters defaults = WorldParameters.withDefaults("map", valid);
    assertEquals("map", defaults.mapCode());
    assertEquals(valid.player().initialUnitCount(), defaults.initialUnitCount());
    assertEquals(valid.player().defaultMaxUnitCount(), defaults.maxUnitCount());

    WorldParameters customInitial = WorldParameters.withInitialUnits("map", 5, valid);
    assertEquals("map", customInitial.mapCode());
    assertEquals(5, customInitial.initialUnitCount());
    assertEquals(valid.player().defaultMaxUnitCount(), customInitial.maxUnitCount());
  }
}
