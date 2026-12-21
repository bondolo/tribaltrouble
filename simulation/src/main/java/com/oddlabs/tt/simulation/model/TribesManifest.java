package com.oddlabs.tt.simulation.model;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.model.weapon.ThrowingMotion;
import io.micronaut.serde.annotation.Serdeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Format-independent manifest of tribe building, unit, weapon, and magic definitions loaded from `tribes.json`.
@Serdeable
public record TribesManifest(int version, Map<Tribe, TribeEntry> tribes) {
  public static final int FORMAT_VERSION = 1;
  public static final String RESOURCE_PATH = "/data/tribes.json";

  public TribesManifest {
    tribes = immutableEnumMap(Tribe.class, tribes);
  }

  /// Loads and validates a fresh {@link TribesManifest} from {@link #RESOURCE_PATH}.
  static TribesManifest load() throws IOException {
    try (InputStream in = TribesManifest.class.getResourceAsStream(RESOURCE_PATH)) {
      if (in == null) {
        throw new IOException("Tribes manifest resource not found: " + RESOURCE_PATH);
      }
      return TribesCodec.read(in, RESOURCE_PATH);
    }
  }

  /// Evaluates a `[numerator, denominator]` frame ratio in IEEE-754 binary32 precision.
  static float evaluateRatio(List<Integer> ratio) {
    return (float) ratio.get(0) / (float) ratio.get(1);
  }

  private static <K extends Enum<K>, V> Map<K, V> immutableEnumMap(Class<K> keyType, Map<K, V> source) {
    if (source.isEmpty()) {
      return Map.of();
    }
    EnumMap<K, V> copy = new EnumMap<>(keyType);
    copy.putAll(source);
    return Collections.unmodifiableMap(copy);
  }

  /// Static definition for a single playable tribe.
  @Serdeable
  public record TribeEntry(
      String nameKey,
      Map<BuildingType, BuildingEntry> buildings,
      Map<UnitType, UnitEntry> units,
      List<MagicSpec> magics) {
    public TribeEntry {
      buildings = immutableEnumMap(BuildingType.class, buildings);
      units = immutableEnumMap(UnitType.class, units);
      magics = List.copyOf(magics);
    }
  }

  /// Static definition for a tribe building template.
  @Serdeable
  public record BuildingEntry(
      String nameKey,
      String model,
      int placingSize,
      int maxHitPoints,
      Set<Ability> abilities,
      List<Float> hitOffsetZ,
      float mountOffset,
      float defenseChance) {
    public BuildingEntry {
      abilities = Set.copyOf(abilities);
      hitOffsetZ = List.copyOf(hitOffsetZ);
    }
  }

  /// Static definition for a tribe unit template.
  @Serdeable
  public record UnitEntry(
      String nameKey,
      String model,
      Set<Ability> abilities,
      float metersPerSecond,
      List<Float> hitOffsetZ,
      float defenseChance,
      int maxHitPoints,
      int statusValue,
      @Nullable Integer maxCarryResources,
      WeaponSpec weapon) {
    public UnitEntry {
      abilities = Set.copyOf(abilities);
      hitOffsetZ = List.copyOf(hitOffsetZ);
    }
  }

  /// Discriminated union describing a unit's weapon configuration.
  @Serdeable
  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
  public sealed interface WeaponSpec permits InstantHitSpec, ThrowingSpec {
    float hitChance();

    float range();

    List<Integer> releaseRatio();

    @Nullable List<Integer> legacyReleaseRatio();

    /// Evaluates the active animation release ratio, selecting `legacyReleaseRatio` when present in legacy mode.
    default float resolveReleaseRatio(boolean legacyDeterministic) {
      List<Integer> legacy = legacyReleaseRatio();
      List<Integer> active = legacyDeterministic && legacy != null ? legacy : releaseRatio();
      return evaluateRatio(active);
    }
  }

  /// Weapon specification for immediate melee or hitscan attacks.
  @Serdeable
  @JsonTypeName("INSTANT_HIT")
  public record InstantHitSpec(
      float hitChance, float range, List<Integer> releaseRatio, @Nullable List<Integer> legacyReleaseRatio)
      implements WeaponSpec {
    public InstantHitSpec {
      releaseRatio = List.copyOf(releaseRatio);
      legacyReleaseRatio = legacyReleaseRatio == null ? null : List.copyOf(legacyReleaseRatio);
    }
  }

  /// Weapon specification for thrown projectile attacks.
  @Serdeable
  @JsonTypeName("THROWING")
  public record ThrowingSpec(
      WeaponTier tier,
      ThrowingMotion motion,
      float hitChance,
      float range,
      List<Integer> releaseRatio,
      @Nullable List<Integer> legacyReleaseRatio,
      int damage,
      List<Float> offset,
      @Nullable BounceSpecEntry bounce)
      implements WeaponSpec {
    public ThrowingSpec {
      releaseRatio = List.copyOf(releaseRatio);
      legacyReleaseRatio = legacyReleaseRatio == null ? null : List.copyOf(legacyReleaseRatio);
      offset = List.copyOf(offset);
    }
  }

  /// Optional bounce parameters serialized inside {@link ThrowingSpec}.
  @Serdeable
  public record BounceSpecEntry(int scanRadius, float bounceChance, @Nullable Float bouncingMetersPerSecond) {}

  /// Discriminated union describing a chieftain magic spell configuration.
  @Serdeable
  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
  public sealed interface MagicSpec permits StunSpec, SonicBlastSpec, PoisonFogSpec, LightningCloudSpec {
    MagicType magicType();

    List<Float> offset();

    float secondsPerAnim();

    List<Integer> initRatio();

    List<Integer> releaseRatio();
  }

  /// Spell specification for {@link MagicType#STUN}.
  @Serdeable
  @JsonTypeName("STUN")
  public record StunSpec(
      List<Float> offset,
      float secondsPerAnim,
      List<Integer> initRatio,
      List<Integer> releaseRatio,
      float hitRadius,
      float stunTimeClosest,
      float stunTimeFarthest)
      implements MagicSpec {
    public StunSpec {
      offset = List.copyOf(offset);
      initRatio = List.copyOf(initRatio);
      releaseRatio = List.copyOf(releaseRatio);
    }

    @Override
    public MagicType magicType() {
      return MagicType.STUN;
    }
  }

  /// Spell specification for {@link MagicType#SONIC_BLAST}.
  @Serdeable
  @JsonTypeName("SONIC_BLAST")
  public record SonicBlastSpec(
      List<Float> offset,
      float secondsPerAnim,
      List<Integer> initRatio,
      List<Integer> releaseRatio,
      float hitRadius,
      float hitChanceClosest,
      float hitChanceFarthest,
      int damageClosest,
      int damageFarthest,
      float seconds)
      implements MagicSpec {
    public SonicBlastSpec {
      offset = List.copyOf(offset);
      initRatio = List.copyOf(initRatio);
      releaseRatio = List.copyOf(releaseRatio);
    }

    @Override
    public MagicType magicType() {
      return MagicType.SONIC_BLAST;
    }
  }

  /// Spell specification for {@link MagicType#POISON_FOG}.
  @Serdeable
  @JsonTypeName("POISON_FOG")
  public record PoisonFogSpec(
      List<Float> offset,
      float secondsPerAnim,
      List<Integer> initRatio,
      List<Integer> releaseRatio,
      float hitRadius,
      float hitChance,
      float interval,
      float duration,
      int damage)
      implements MagicSpec {
    public PoisonFogSpec {
      offset = List.copyOf(offset);
      initRatio = List.copyOf(initRatio);
      releaseRatio = List.copyOf(releaseRatio);
    }

    @Override
    public MagicType magicType() {
      return MagicType.POISON_FOG;
    }
  }

  /// Spell specification for {@link MagicType#LIGHTNING_CLOUD}.
  @Serdeable
  @JsonTypeName("LIGHTNING_CLOUD")
  public record LightningCloudSpec(
      List<Float> offset,
      float secondsPerAnim,
      List<Integer> initRatio,
      List<Integer> releaseRatio,
      float secondsToLive,
      float secondsPerHit,
      float metersPerSecond,
      float hitChance,
      int damage,
      float height)
      implements MagicSpec {
    public LightningCloudSpec {
      offset = List.copyOf(offset);
      initRatio = List.copyOf(initRatio);
      releaseRatio = List.copyOf(releaseRatio);
    }

    @Override
    public MagicType magicType() {
      return MagicType.LIGHTNING_CLOUD;
    }
  }
}
