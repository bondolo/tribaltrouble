package com.oddlabs.tt.simulation.model;

import static com.oddlabs.tt.simulation.model.Ability.ATTACK;
import static com.oddlabs.tt.simulation.model.Ability.BUILD;
import static com.oddlabs.tt.simulation.model.Ability.HARVEST;
import static com.oddlabs.tt.simulation.model.Ability.MAGIC;
import static com.oddlabs.tt.simulation.model.Ability.TARGET;
import static com.oddlabs.tt.simulation.model.Ability.THROW;

import com.oddlabs.tt.base.geom.GeometryBounds;
import com.oddlabs.tt.base.global.AppConfig;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.base.util.Utils;
import com.oddlabs.tt.simulation.model.weapon.InstantHitFactory;
import com.oddlabs.tt.simulation.model.weapon.IronAxeWeapon;
import com.oddlabs.tt.simulation.model.weapon.IronSpearWeapon;
import com.oddlabs.tt.simulation.model.weapon.LightningCloudFactory;
import com.oddlabs.tt.simulation.model.weapon.MagicFactory;
import com.oddlabs.tt.simulation.model.weapon.PoisonFogFactory;
import com.oddlabs.tt.simulation.model.weapon.RockAxeWeapon;
import com.oddlabs.tt.simulation.model.weapon.RockSpearWeapon;
import com.oddlabs.tt.simulation.model.weapon.RubberAxeWeapon;
import com.oddlabs.tt.simulation.model.weapon.RubberSpearWeapon;
import com.oddlabs.tt.simulation.model.weapon.SonicBlastFactory;
import com.oddlabs.tt.simulation.model.weapon.StunFactory;
import com.oddlabs.tt.simulation.model.weapon.ThrowingFactory;
import com.oddlabs.tt.simulation.model.weapon.WeaponFactory;
import java.util.EnumMap;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.stream.IntStream;

/// Central model-side registry for game tribe statistics and template configs.
public final class TribeData {
  private static final ResourceBundle bundle = ResourceBundle.getBundle(TribeData.class.getName());

  private static String i18n(String key, Object... args) {
    return Utils.getBundleString(bundle, key, args);
  }

  public static final int QUARTERS_SIZE = 5;
  public static final int ARMORY_SIZE = 5;
  public static final int TOWER_SIZE = 3;
  public static final int MAX_BUILDING_SIZE = IntStream.of(QUARTERS_SIZE, ARMORY_SIZE, TOWER_SIZE).max().orElseThrow();
  public static final int QUARTERS_HIT_POINTS = 200;
  public static final int ARMORY_HIT_POINTS = 200;
  public static final int TOWER_HIT_POINTS = 100;
  public static final int VIKING_CHIEFTAIN_HIT_POINTS = 60;
  public static final int NATIVE_CHIEFTAIN_HIT_POINTS = 40;

  public static final float THROW_RANGE = 6f;
  private static final int MAX_UNIT_RESOURCES = 1;

  private final EnumMap<Tribe, TribeInfo> tribeInfos;

  public static String getTribeName(Tribe tribe) {
    return switch (tribe) {
      case NATIVES -> i18n("natives");
      case VIKINGS -> i18n("vikings");
    };
  }

  public TribeData(GeometryBounds geometryBounds) {
    this.tribeInfos = createDefaultTribeInfos(new TribeGeometry(geometryBounds));
  }

  public TribeInfo getTribeInfo(Tribe tribe) {
    return tribeInfos.get(tribe);
  }

  private static EnumMap<Tribe, TribeInfo> createDefaultTribeInfos(TribeGeometry geometry) {
    EnumMap<Tribe, TribeInfo> tribeInfos = new EnumMap<>(Tribe.class);
    tribeInfos.put(Tribe.NATIVES, createNativesTribeInfo(geometry));
    tribeInfos.put(Tribe.VIKINGS, createVikingsTribeInfo(geometry));
    return tribeInfos;
  }

  private static BuildingTemplate createBuildingTemplate(
      BuildingType buildingType,
      TribeGeometry.BuildingBounds bounds,
      int placingSize,
      int maxHitPoints,
      BuildingRoleFactory roleFactory,
      Set<Ability> abilities,
      float[] hitOffsetZ,
      float mountOffset,
      String name) {
    assert hitOffsetZ.length == 3;
    return new BuildingTemplate(
        buildingType,
        placingSize,
        bounds.built(),
        bounds.halfbuilt(),
        bounds.start(),
        maxHitPoints,
        roleFactory,
        abilities,
        hitOffsetZ,
        mountOffset,
        0f,
        name);
  }

  private static TribeInfo createVikingsTribeInfo(TribeGeometry geometry) {
    BuildingTemplate vikingQuarters =
        createBuildingTemplate(
            BuildingType.QUARTERS,
            geometry.vikingQuarters,
            QUARTERS_SIZE,
            QUARTERS_HIT_POINTS,
            QuartersRole::new,
            Set.of(TARGET),
            new float[] {0f, 1f, 3f},
            0f,
            i18n("quarters"));

    BuildingTemplate vikingArmory =
        createBuildingTemplate(
            BuildingType.ARMORY,
            geometry.vikingArmory,
            ARMORY_SIZE,
            ARMORY_HIT_POINTS,
            ArmoryRole::new,
            Set.of(TARGET),
            new float[] {0f, 1f, 3f},
            0f,
            i18n("armory"));

    BuildingTemplate vikingTower =
        createBuildingTemplate(
            BuildingType.TOWER,
            geometry.vikingTower,
            TOWER_SIZE,
            TOWER_HIT_POINTS,
            TowerRole::new,
            Set.of(ATTACK, TARGET),
            new float[] {0f, 2f, 7.5f},
            9.55f,
            i18n("tower"));

    TribeGeometry.UnitBounds warriorGeom = geometry.vikingWarrior;
    TribeGeometry.UnitBounds peonGeom = geometry.vikingPeon;
    TribeGeometry.UnitBounds chieftainGeom = geometry.vikingChieftain;

    WeaponFactory vikingWarriorRockWeapon =
        new ThrowingFactory<>(WeaponTier.ROCK, RockAxeWeapon::new, 0.5f, THROW_RANGE, 29f / 58f);
    WeaponFactory vikingWarriorIronWeapon =
        new ThrowingFactory<>(WeaponTier.IRON, IronAxeWeapon::new, 0.75f, THROW_RANGE, 29f / 58f);
    WeaponFactory vikingWarriorRubberWeapon =
        new ThrowingFactory<>(WeaponTier.RUBBER, RubberAxeWeapon::new, 0.95f, THROW_RANGE, 29f / 58f);

    UnitTemplate vikingWarriorRock =
        new UnitTemplate(
            Set.of(ATTACK, TARGET, THROW),
            4f,
            vikingWarriorRockWeapon,
            UnitType.WARRIOR_ROCK,
            warriorGeom.bounds(),
            null,
            new float[] {1.2f},
            .5f,
            i18n("rock_warrior"),
            1,
            3);

    UnitTemplate vikingWarriorIron =
        new UnitTemplate(
            Set.of(ATTACK, TARGET, THROW),
            4f,
            vikingWarriorIronWeapon,
            UnitType.WARRIOR_IRON,
            warriorGeom.bounds(),
            null,
            new float[] {1.2f},
            .7f,
            i18n("iron_warrior"),
            1,
            5);

    UnitTemplate vikingWarriorRubber =
        new UnitTemplate(
            Set.of(ATTACK, TARGET, THROW),
            4f,
            vikingWarriorRubberWeapon,
            UnitType.WARRIOR_RUBBER,
            warriorGeom.bounds(),
            null,
            new float[] {1.2f},
            .7f,
            i18n("chicken_warrior"),
            1,
            10);

    UnitTemplate vikingPeon =
        new UnitTemplate(
            Set.of(BUILD, HARVEST, ATTACK, TARGET),
            5f,
            new InstantHitFactory(1 / 5f, 0f, 11f / 38f),
            UnitType.PEON,
            peonGeom.bounds(),
            new UnitSupplyContainerFactory(MAX_UNIT_RESOURCES),
            new float[] {.7f},
            0f,
            i18n("peon"),
            1,
            1);

    UnitTemplate vikingChieftain =
        new UnitTemplate(
            Set.of(ATTACK, TARGET, MAGIC),
            4f,
            new InstantHitFactory(3 / 4f, 0f, 75f / 119f),
            UnitType.CHIEFTAIN,
            chieftainGeom.bounds(),
            null,
            new float[] {1.7f},
            0.5f,
            i18n("chieftain"),
            VIKING_CHIEFTAIN_HIT_POINTS,
            40);

    EnumMap<MagicType, MagicFactory> vikingMagic = new EnumMap<>(MagicType.class);
    vikingMagic.put(MagicType.STUN, new StunFactory(2.57f, 0f, 3.8f, 36f, 30f, 10f, 6f, 57f / 159f, 100f / 159f));
    vikingMagic.put(
        MagicType.SONIC_BLAST,
        new SonicBlastFactory(2.57f, 0f, 3.8f, 36f, 17f, 2f, 150, 30, .8f, 6f, 57f / 159f, 100f / 159f));

    return new TribeInfo(
        Tribe.VIKINGS,
        vikingQuarters,
        vikingArmory,
        vikingTower,
        vikingWarriorRock,
        vikingWarriorIron,
        vikingWarriorRubber,
        vikingPeon,
        vikingChieftain,
        vikingMagic);
  }

  private static TribeInfo createNativesTribeInfo(TribeGeometry geometry) {
    BuildingTemplate nativeQuarters =
        createBuildingTemplate(
            BuildingType.QUARTERS,
            geometry.nativeQuarters,
            QUARTERS_SIZE,
            QUARTERS_HIT_POINTS,
            QuartersRole::new,
            Set.of(TARGET),
            new float[] {0f, 1f, 3f},
            0f,
            i18n("quarters"));

    BuildingTemplate nativeArmory =
        createBuildingTemplate(
            BuildingType.ARMORY,
            geometry.nativeArmory,
            ARMORY_SIZE,
            ARMORY_HIT_POINTS,
            ArmoryRole::new,
            Set.of(TARGET),
            new float[] {0f, 1f, 3f},
            0f,
            i18n("armory"));

    BuildingTemplate nativeTower =
        createBuildingTemplate(
            BuildingType.TOWER,
            geometry.nativeTower,
            TOWER_SIZE,
            TOWER_HIT_POINTS,
            TowerRole::new,
            Set.of(ATTACK, TARGET),
            new float[] {0f, 11.5f, 11.5f},
            13f,
            i18n("tower"));

    TribeGeometry.UnitBounds warriorGeom = geometry.nativeWarrior;
    TribeGeometry.UnitBounds peonGeom = geometry.nativePeon;
    TribeGeometry.UnitBounds chieftainGeom = geometry.nativeChieftain;

    float nativeSpearReleaseRatio = AppConfig.LEGACY_DETERMINISTIC ? 46f / 100f : 44f / 100f;
    WeaponFactory nativeWarriorRockWeapon =
        new ThrowingFactory<>(WeaponTier.ROCK, RockSpearWeapon::new, 0.5f, THROW_RANGE, nativeSpearReleaseRatio);
    WeaponFactory nativeWarriorIronWeapon =
        new ThrowingFactory<>(WeaponTier.IRON, IronSpearWeapon::new, 0.75f, THROW_RANGE, nativeSpearReleaseRatio);
    WeaponFactory nativeWarriorRubberWeapon =
        new ThrowingFactory<>(WeaponTier.RUBBER, RubberSpearWeapon::new, 0.95f, THROW_RANGE, nativeSpearReleaseRatio);

    UnitTemplate nativeWarriorRock =
        new UnitTemplate(
            Set.of(ATTACK, TARGET, THROW),
            4f,
            nativeWarriorRockWeapon,
            UnitType.WARRIOR_ROCK,
            warriorGeom.bounds(),
            null,
            new float[] {1.2f},
            .5f,
            i18n("rock_warrior"),
            1,
            3);

    UnitTemplate nativeWarriorIron =
        new UnitTemplate(
            Set.of(ATTACK, TARGET, THROW),
            4f,
            nativeWarriorIronWeapon,
            UnitType.WARRIOR_IRON,
            warriorGeom.bounds(),
            null,
            new float[] {1.2f},
            .7f,
            i18n("iron_warrior"),
            1,
            5);

    UnitTemplate nativeWarriorRubber =
        new UnitTemplate(
            Set.of(ATTACK, TARGET, THROW),
            4f,
            nativeWarriorRubberWeapon,
            UnitType.WARRIOR_RUBBER,
            warriorGeom.bounds(),
            null,
            new float[] {1.2f},
            .7f,
            i18n("chicken_warrior"),
            1,
            10);

    UnitTemplate nativePeon =
        new UnitTemplate(
            Set.of(BUILD, HARVEST, ATTACK, TARGET),
            5f,
            new InstantHitFactory(1 / 5f, 0f, 51f / 83f),
            UnitType.PEON,
            peonGeom.bounds(),
            new UnitSupplyContainerFactory(MAX_UNIT_RESOURCES),
            new float[] {.7f},
            0f,
            i18n("peon"),
            1,
            1);

    UnitTemplate nativeChieftain =
        new UnitTemplate(
            Set.of(ATTACK, TARGET, MAGIC),
            4f,
            new InstantHitFactory(3 / 4f, 0f, 75f / 129f),
            UnitType.CHIEFTAIN,
            chieftainGeom.bounds(),
            null,
            new float[] {1.7f},
            0.5f,
            i18n("chieftain"),
            NATIVE_CHIEFTAIN_HIT_POINTS,
            40);

    EnumMap<MagicType, MagicFactory> nativeMagic = new EnumMap<>(MagicType.class);
    nativeMagic.put(
        MagicType.POISON_FOG,
        new PoisonFogFactory(0.9f, 0f, 0.55f, 26f, .5f, 2f, 20f, 10, 5f, 80f / 224f, 163f / 224f));
    nativeMagic.put(
        MagicType.LIGHTNING_CLOUD,
        new LightningCloudFactory(0.9f, 0f, 0.55f, 22f, 1f, 8f, 1f, 30, 18f, 5f, 80f / 224f, 163f / 224f));

    return new TribeInfo(
        Tribe.NATIVES,
        nativeQuarters,
        nativeArmory,
        nativeTower,
        nativeWarriorRock,
        nativeWarriorIron,
        nativeWarriorRubber,
        nativePeon,
        nativeChieftain,
        nativeMagic);
  }
}
