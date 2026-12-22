package com.oddlabs.tt.simulation.model.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.model.WeaponTier;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.BounceSpecEntry;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.BuildingEntry;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.InstantHitSpec;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.LightningCloudSpec;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.MagicSpec;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.PoisonFogSpec;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.SonicBlastSpec;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.StunSpec;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.ThrowingSpec;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.TribeEntry;
import com.oddlabs.tt.simulation.model.manifest.TribesManifest.UnitEntry;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests verifying {@link TribesCodec} round-trip fidelity, ratio math, and rejection of invalid manifests.
@NullMarked
final class TribesCodecTest {

  private static TribesManifest loadPackaged() throws IOException {
    try (InputStream in = TribesCodecTest.class.getResourceAsStream(TribesManifest.RESOURCE_PATH)) {
      assertNotNull(in, "Missing packaged tribes.json");
      return TribesCodec.read(in, TribesManifest.RESOURCE_PATH);
    }
  }

  private static void assertInvalidJson(String json) {
    var in = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
    assertThrows(IOException.class, () -> TribesCodec.read(in, "test.json"));
  }

  private static String replaceRequired(String json, String target, String replacement) {
    assertTrue(json.contains(target), "Expected serialized JSON to contain " + target);
    return json.replace(target, replacement);
  }

  private static TribesManifest withTribe(
      TribesManifest base, Tribe tribe, Function<TribeEntry, TribeEntry> transform) {
    EnumMap<Tribe, TribeEntry> tribes = new EnumMap<>(base.tribes());
    tribes.put(tribe, transform.apply(tribes.get(tribe)));
    return new TribesManifest(base.version(), tribes);
  }

  private static TribesManifest withBuilding(
      TribesManifest base, Tribe tribe, BuildingType type, Function<BuildingEntry, BuildingEntry> transform) {
    return withTribe(
        base,
        tribe,
        entry -> {
          EnumMap<BuildingType, BuildingEntry> buildings = new EnumMap<>(entry.buildings());
          buildings.put(type, transform.apply(buildings.get(type)));
          return new TribeEntry(entry.nameKey(), buildings, entry.units(), entry.magics());
        });
  }

  private static TribesManifest withUnit(
      TribesManifest base, Tribe tribe, UnitType type, Function<UnitEntry, UnitEntry> transform) {
    return withTribe(
        base,
        tribe,
        entry -> {
          EnumMap<UnitType, UnitEntry> units = new EnumMap<>(entry.units());
          units.put(type, transform.apply(units.get(type)));
          return new TribeEntry(entry.nameKey(), entry.buildings(), units, entry.magics());
        });
  }

  private static void assertRatioBits(float expected, int numerator, int denominator) {
    float actual = ManifestValidation.evaluateRatio(List.of(numerator, denominator));
    assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual));
  }

  @Test
  void packagedManifestRoundTripsExactly() throws IOException {
    TribesManifest original = loadPackaged();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    TribesCodec.write(out, original);
    TribesManifest roundTripped = TribesCodec.read(new ByteArrayInputStream(out.toByteArray()), "roundtrip.json");
    assertEquals(original, roundTripped);
  }

  @Test
  void frameRatiosEvaluateBitExactBinary32() {
    assertRatioBits(44f / 100f, 44, 100);
    assertRatioBits(46f / 100f, 46, 100);
    assertRatioBits(29f / 58f, 29, 58);
    assertRatioBits(11f / 38f, 11, 38);
    assertRatioBits(51f / 83f, 51, 83);
    assertRatioBits(75f / 119f, 75, 119);
    assertRatioBits(75f / 129f, 75, 129);
    assertRatioBits(57f / 159f, 57, 159);
    assertRatioBits(100f / 159f, 100, 159);
    assertRatioBits(80f / 224f, 80, 224);
    assertRatioBits(163f / 224f, 163, 224);
  }

  @Test
  void rejectsMalformedAndNullJson() {
    assertInvalidJson("{not valid json");
    assertInvalidJson("null");
    assertInvalidJson("{\"version\": 1, \"tribes\": {}}");
  }

  @Test
  void rejectsUnknownWeaponAndMagicDiscriminators() throws IOException {
    TribesManifest valid = loadPackaged();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    TribesCodec.write(out, valid);
    String json = out.toString(StandardCharsets.UTF_8);

    assertInvalidJson(replaceRequired(json, "\"INSTANT_HIT\"", "\"LASER\""));
    assertInvalidJson(replaceRequired(json, "\"STUN\"", "\"METEOR\""));
    assertInvalidJson(replaceRequired(json, "[0.0,1.0,3.0]", "[0.0,null,3.0]"));
    assertInvalidJson(replaceRequired(json, "\"nameKey\":\"natives\",", "\"nameKey\":null,"));

    String forwardCompatJson = replaceRequired(json, "\"version\":1,", "\"version\":1,\"futureField\":123,");
    TribesManifest parsed =
        TribesCodec.read(new ByteArrayInputStream(forwardCompatJson.getBytes(StandardCharsets.UTF_8)), "future.json");
    assertEquals(valid, parsed);
  }

  @Test
  void rejectsInvalidTopLevelAndMissingEntries() throws IOException {
    TribesManifest valid = loadPackaged();

    assertThrows(
        IOException.class, () -> TribesCodec.validate(new TribesManifest(99, valid.tribes()), "bad-version.json"));
    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                new TribesManifest(1, Map.of(Tribe.NATIVES, valid.tribes().get(Tribe.NATIVES))), "missing-tribe.json"));

    TribesManifest missingBuilding =
        withTribe(
            valid,
            Tribe.VIKINGS,
            e -> {
              EnumMap<BuildingType, BuildingEntry> buildings = new EnumMap<>(e.buildings());
              buildings.remove(BuildingType.TOWER);
              return new TribeEntry(e.nameKey(), buildings, e.units(), e.magics());
            });
    assertThrows(IOException.class, () -> TribesCodec.validate(missingBuilding, "missing-building.json"));

    TribesManifest missingUnit =
        withTribe(
            valid,
            Tribe.NATIVES,
            e -> {
              EnumMap<UnitType, UnitEntry> units = new EnumMap<>(e.units());
              units.remove(UnitType.CHIEFTAIN);
              return new TribeEntry(e.nameKey(), e.buildings(), units, e.magics());
            });
    assertThrows(IOException.class, () -> TribesCodec.validate(missingUnit, "missing-unit.json"));

    TribesManifest blankTribeKey =
        withTribe(valid, Tribe.VIKINGS, e -> new TribeEntry("  ", e.buildings(), e.units(), e.magics()));
    assertThrows(IOException.class, () -> TribesCodec.validate(blankTribeKey, "blank-name.json"));
  }

  @Test
  void rejectsInvalidBuildingEntries() throws IOException {
    TribesManifest valid = loadPackaged();

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withBuilding(
                    valid,
                    Tribe.VIKINGS,
                    BuildingType.TOWER,
                    b ->
                        new BuildingEntry(
                            " ",
                            b.model(),
                            b.placingSize(),
                            b.maxHitPoints(),
                            b.abilities(),
                            b.hitOffsetZ(),
                            b.mountOffset(),
                            b.defenseChance())),
                "blank-building-key.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withBuilding(
                    valid,
                    Tribe.VIKINGS,
                    BuildingType.TOWER,
                    b ->
                        new BuildingEntry(
                            b.nameKey(),
                            "/bad/id.binsprite",
                            b.placingSize(),
                            b.maxHitPoints(),
                            b.abilities(),
                            b.hitOffsetZ(),
                            b.mountOffset(),
                            b.defenseChance())),
                "bad-model-id.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withBuilding(
                    valid,
                    Tribe.VIKINGS,
                    BuildingType.TOWER,
                    b ->
                        new BuildingEntry(
                            b.nameKey(),
                            b.model(),
                            0,
                            b.maxHitPoints(),
                            b.abilities(),
                            b.hitOffsetZ(),
                            b.mountOffset(),
                            b.defenseChance())),
                "zero-size.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withBuilding(
                    valid,
                    Tribe.VIKINGS,
                    BuildingType.TOWER,
                    b ->
                        new BuildingEntry(
                            b.nameKey(),
                            b.model(),
                            b.placingSize(),
                            b.maxHitPoints(),
                            b.abilities(),
                            List.of(0f, 1f),
                            b.mountOffset(),
                            b.defenseChance())),
                "bad-hit-offset.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withBuilding(
                    valid,
                    Tribe.VIKINGS,
                    BuildingType.TOWER,
                    b ->
                        new BuildingEntry(
                            b.nameKey(),
                            b.model(),
                            b.placingSize(),
                            b.maxHitPoints(),
                            b.abilities(),
                            b.hitOffsetZ(),
                            Float.NaN,
                            b.defenseChance())),
                "nan-mount.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withBuilding(
                    valid,
                    Tribe.VIKINGS,
                    BuildingType.TOWER,
                    b ->
                        new BuildingEntry(
                            b.nameKey(),
                            b.model(),
                            b.placingSize(),
                            b.maxHitPoints(),
                            b.abilities(),
                            b.hitOffsetZ(),
                            b.mountOffset(),
                            1.1f)),
                "bad-defense.json"));
  }

  @Test
  void rejectsInvalidUnitAndWeaponEntries() throws IOException {
    TribesManifest valid = loadPackaged();

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withUnit(
                    valid,
                    Tribe.NATIVES,
                    UnitType.PEON,
                    u ->
                        new UnitEntry(
                            u.nameKey(),
                            u.model(),
                            u.abilities(),
                            0f,
                            u.hitOffsetZ(),
                            u.defenseChance(),
                            u.maxHitPoints(),
                            u.statusValue(),
                            u.maxCarryResources(),
                            u.weapon())),
                "zero-speed.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withUnit(
                    valid,
                    Tribe.NATIVES,
                    UnitType.PEON,
                    u ->
                        new UnitEntry(
                            u.nameKey(),
                            u.model(),
                            u.abilities(),
                            u.metersPerSecond(),
                            List.of(0.5f, 1.0f),
                            u.defenseChance(),
                            u.maxHitPoints(),
                            u.statusValue(),
                            u.maxCarryResources(),
                            u.weapon())),
                "bad-unit-hit-offset.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withUnit(
                    valid,
                    Tribe.NATIVES,
                    UnitType.PEON,
                    u ->
                        new UnitEntry(
                            u.nameKey(),
                            u.model(),
                            u.abilities(),
                            u.metersPerSecond(),
                            u.hitOffsetZ(),
                            u.defenseChance(),
                            u.maxHitPoints(),
                            u.statusValue(),
                            0,
                            u.weapon())),
                "zero-carry.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withUnit(
                    valid,
                    Tribe.NATIVES,
                    UnitType.PEON,
                    u ->
                        new UnitEntry(
                            u.nameKey(),
                            u.model(),
                            u.abilities(),
                            u.metersPerSecond(),
                            u.hitOffsetZ(),
                            u.defenseChance(),
                            u.maxHitPoints(),
                            u.statusValue(),
                            u.maxCarryResources(),
                            new InstantHitSpec(0.2f, 0f, List.of(5, 0), null))),
                "zero-den.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withUnit(
                    valid,
                    Tribe.NATIVES,
                    UnitType.PEON,
                    u ->
                        new UnitEntry(
                            u.nameKey(),
                            u.model(),
                            u.abilities(),
                            u.metersPerSecond(),
                            u.hitOffsetZ(),
                            u.defenseChance(),
                            u.maxHitPoints(),
                            u.statusValue(),
                            u.maxCarryResources(),
                            new InstantHitSpec(0.2f, 0f, List.of(6, 5), null))),
                "ratio-gt-1.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withUnit(
                    valid,
                    Tribe.NATIVES,
                    UnitType.PEON,
                    u ->
                        new UnitEntry(
                            u.nameKey(),
                            u.model(),
                            u.abilities(),
                            u.metersPerSecond(),
                            u.hitOffsetZ(),
                            u.defenseChance(),
                            u.maxHitPoints(),
                            u.statusValue(),
                            u.maxCarryResources(),
                            new InstantHitSpec(0.2f, 0f, List.of(1), null))),
                "ratio-len-1.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withUnit(
                    valid,
                    Tribe.VIKINGS,
                    UnitType.WARRIOR_ROCK,
                    u -> {
                      ThrowingSpec w = (ThrowingSpec) u.weapon();
                      return new UnitEntry(
                          u.nameKey(),
                          u.model(),
                          u.abilities(),
                          u.metersPerSecond(),
                          u.hitOffsetZ(),
                          u.defenseChance(),
                          u.maxHitPoints(),
                          u.statusValue(),
                          u.maxCarryResources(),
                          new ThrowingSpec(
                              WeaponTier.IRON,
                              w.motion(),
                              w.hitChance(),
                              w.range(),
                              w.releaseRatio(),
                              w.legacyReleaseRatio(),
                              w.damage(),
                              w.offset(),
                              w.bounce()));
                    }),
                "tier-mismatch.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withUnit(
                    valid,
                    Tribe.VIKINGS,
                    UnitType.WARRIOR_RUBBER,
                    u -> {
                      ThrowingSpec w = (ThrowingSpec) u.weapon();
                      return new UnitEntry(
                          u.nameKey(),
                          u.model(),
                          u.abilities(),
                          u.metersPerSecond(),
                          u.hitOffsetZ(),
                          u.defenseChance(),
                          u.maxHitPoints(),
                          u.statusValue(),
                          u.maxCarryResources(),
                          new ThrowingSpec(
                              w.tier(),
                              w.motion(),
                              w.hitChance(),
                              w.range(),
                              w.releaseRatio(),
                              w.legacyReleaseRatio(),
                              w.damage(),
                              w.offset(),
                              new BounceSpecEntry(3, 0.5f, Float.POSITIVE_INFINITY)));
                    }),
                "inf-bounce-speed.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withUnit(
                    valid,
                    Tribe.VIKINGS,
                    UnitType.WARRIOR_RUBBER,
                    u -> {
                      ThrowingSpec w = (ThrowingSpec) u.weapon();
                      return new UnitEntry(
                          u.nameKey(),
                          u.model(),
                          u.abilities(),
                          u.metersPerSecond(),
                          u.hitOffsetZ(),
                          u.defenseChance(),
                          u.maxHitPoints(),
                          u.statusValue(),
                          u.maxCarryResources(),
                          new ThrowingSpec(
                              w.tier(),
                              w.motion(),
                              w.hitChance(),
                              w.range(),
                              w.releaseRatio(),
                              w.legacyReleaseRatio(),
                              0,
                              w.offset(),
                              w.bounce()));
                    }),
                "zero-damage.json"));
  }

  @Test
  void rejectsInvalidMagicEntries() throws IOException {
    TribesManifest valid = loadPackaged();
    List<MagicSpec> vikingMagics = valid.tribes().get(Tribe.VIKINGS).magics();
    List<MagicSpec> nativeMagics = valid.tribes().get(Tribe.NATIVES).magics();
    StunSpec stun = (StunSpec) vikingMagics.get(0);
    SonicBlastSpec sonic = (SonicBlastSpec) vikingMagics.get(1);
    PoisonFogSpec poison = (PoisonFogSpec) nativeMagics.get(0);
    LightningCloudSpec lightning = (LightningCloudSpec) nativeMagics.get(1);

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withTribe(valid, Tribe.VIKINGS, e -> new TribeEntry(e.nameKey(), e.buildings(), e.units(), List.of())),
                "empty-magics.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withTribe(
                    valid,
                    Tribe.VIKINGS,
                    e -> new TribeEntry(e.nameKey(), e.buildings(), e.units(), List.of(stun, stun))),
                "dup-magics.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withTribe(
                    valid,
                    Tribe.VIKINGS,
                    e ->
                        new TribeEntry(
                            e.nameKey(),
                            e.buildings(),
                            e.units(),
                            List.of(
                                new StunSpec(
                                    stun.offset(),
                                    stun.secondsPerAnim(),
                                    List.of(101, 159),
                                    List.of(100, 159),
                                    stun.hitRadius(),
                                    stun.stunTimeClosest(),
                                    stun.stunTimeFarthest()),
                                sonic))),
                "init-gt-release.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withTribe(
                    valid,
                    Tribe.VIKINGS,
                    e ->
                        new TribeEntry(
                            e.nameKey(),
                            e.buildings(),
                            e.units(),
                            List.of(
                                new StunSpec(
                                    stun.offset(),
                                    stun.secondsPerAnim(),
                                    stun.initRatio(),
                                    stun.releaseRatio(),
                                    stun.hitRadius(),
                                    5f,
                                    10f),
                                sonic))),
                "stun-range-inverted.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withTribe(
                    valid,
                    Tribe.VIKINGS,
                    e ->
                        new TribeEntry(
                            e.nameKey(),
                            e.buildings(),
                            e.units(),
                            List.of(
                                stun,
                                new SonicBlastSpec(
                                    sonic.offset(),
                                    sonic.secondsPerAnim(),
                                    sonic.initRatio(),
                                    sonic.releaseRatio(),
                                    sonic.hitRadius(),
                                    1f,
                                    2f,
                                    sonic.damageClosest(),
                                    sonic.damageFarthest(),
                                    sonic.seconds())))),
                "sonic-hitchance-inverted.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withTribe(
                    valid,
                    Tribe.VIKINGS,
                    e ->
                        new TribeEntry(
                            e.nameKey(),
                            e.buildings(),
                            e.units(),
                            List.of(
                                stun,
                                new SonicBlastSpec(
                                    sonic.offset(),
                                    sonic.secondsPerAnim(),
                                    sonic.initRatio(),
                                    sonic.releaseRatio(),
                                    sonic.hitRadius(),
                                    sonic.hitChanceClosest(),
                                    sonic.hitChanceFarthest(),
                                    10,
                                    30,
                                    sonic.seconds())))),
                "sonic-damage-inverted.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withTribe(
                    valid,
                    Tribe.NATIVES,
                    e ->
                        new TribeEntry(
                            e.nameKey(),
                            e.buildings(),
                            e.units(),
                            List.of(
                                new PoisonFogSpec(
                                    poison.offset(),
                                    poison.secondsPerAnim(),
                                    poison.initRatio(),
                                    poison.releaseRatio(),
                                    poison.hitRadius(),
                                    poison.hitChance(),
                                    0f,
                                    poison.duration(),
                                    poison.damage()),
                                lightning))),
                "poison-zero-interval.json"));

    assertThrows(
        IOException.class,
        () ->
            TribesCodec.validate(
                withTribe(
                    valid,
                    Tribe.NATIVES,
                    e ->
                        new TribeEntry(
                            e.nameKey(),
                            e.buildings(),
                            e.units(),
                            List.of(
                                poison,
                                new LightningCloudSpec(
                                    lightning.offset(),
                                    lightning.secondsPerAnim(),
                                    lightning.initRatio(),
                                    lightning.releaseRatio(),
                                    lightning.secondsToLive(),
                                    lightning.secondsPerHit(),
                                    lightning.metersPerSecond(),
                                    lightning.hitChance(),
                                    lightning.damage(),
                                    Float.NaN)))),
                "lightning-nan-height.json"));

    assertTrue(valid.tribes().containsKey(Tribe.VIKINGS));
  }
}
