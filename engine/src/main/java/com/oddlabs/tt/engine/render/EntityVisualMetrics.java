package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.AbstractTreeGroup;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.CaptiveScenery;
import com.oddlabs.tt.simulation.model.GodScenery;
import com.oddlabs.tt.simulation.model.IronSupply;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.RallyPointScenery;
import com.oddlabs.tt.simulation.model.RockSupply;
import com.oddlabs.tt.simulation.model.SceneryModel;
import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.StatueScenery;
import com.oddlabs.tt.simulation.model.SupplyModel;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/// Central registry of visual-only metrics (shadow sizing, selection bounds, emitter offsets, and fragment hashes)
/// decoupled from simulation templates and models.
public final class EntityVisualMetrics {
  public static final float BUILDING_RING_PHYSICAL_THICKNESS = 0.2f;
  public static final float DEFAULT_SHADOW_OPACITY = 0.5f;
  public static final float DEFAULT_SHADOW_VERTICAL_CENTER = 0.6f;
  public static final float DEFAULT_STATUE_SHADOW_DIAMETER = 2.6f;
  public static final float LARGE_STATUE_SHADOW_DIAMETER = 4.5f;
  public static final float GOD_SHADOW_DIAMETER = 4.5f;
  public static final float SUPPLY_SHADOW_DIAMETER = 7.0f;
  public static final float ROCK_SHADOW_VERTICAL_CENTER = 0.0f;
  public static final float IRON_SHADOW_VERTICAL_CENTER = 0.3f;
  public static final int SUPPLY_FRAGMENT_COUNT = 5;

  /// Visual-only dimensions and emitter offsets for a building type.
  public record BuildingMetrics(
      float shadowDiameter,
      float smokeRadius,
      float smokeHeight,
      int numFragments,
      float builtSelectionRadius,
      float builtSelectionHeight,
      float halfbuiltSelectionRadius,
      float halfbuiltSelectionHeight,
      float startSelectionRadius,
      float startSelectionHeight,
      Vector3fc rallyOffset,
      Vector3fc chimneyOffset) {
    public float selectionRadius(Building.BuildStage stage) {
      return switch (stage) {
        case START -> startSelectionRadius;
        case HALFBUILT -> halfbuiltSelectionRadius;
        case UNPLACED, BUILT -> builtSelectionRadius;
      };
    }

    public float selectionHeight(Building.BuildStage stage) {
      return switch (stage) {
        case START -> startSelectionHeight;
        case HALFBUILT -> halfbuiltSelectionHeight;
        case UNPLACED, BUILT -> builtSelectionHeight;
      };
    }
  }

  /// Visual-only dimensions and stun star offset for a unit type.
  public record UnitMetrics(float shadowDiameter, float selectionRadius, float selectionHeight, Vector3fc stunOffset) {}

  /// Visual-only shadow metrics for a tree species.
  public record TreeMetrics(float shadowDiameter, float shadowOpacity, float shadowVerticalCenter) {}

  private static final BuildingMetrics VIKING_QUARTERS =
      new BuildingMetrics(
          22f, 6f, 9f, 30, 3.5f, 7f, 3.5f, 6f, 5f, 1f, new Vector3f(3.65f, 0.25f, 8f), new Vector3f(0f, 0f, 0f));

  private static final BuildingMetrics VIKING_ARMORY =
      new BuildingMetrics(
          22f, 6f, 9f, 30, 3.5f, 7f, 3.5f, 6f, 5f, 1f, new Vector3f(0f, 2.25f, 10f), new Vector3f(0.25f, -2.8f, 13.1f));

  private static final BuildingMetrics VIKING_TOWER =
      new BuildingMetrics(
          10f, 3f, 12f, 20, 1.25f, 11f, 2f, 7f, 2.5f, 1f, new Vector3f(0.85f, 0.85f, 9.5f), new Vector3f(0f, 0f, 0f));

  private static final BuildingMetrics NATIVE_QUARTERS =
      new BuildingMetrics(
          16f, 6f, 9f, 30, 4f, 8f, 4f, 6f, 5f, 1f, new Vector3f(-1.15f, -0.77f, 11f), new Vector3f(0f, 0f, 0f));

  private static final BuildingMetrics NATIVE_ARMORY =
      new BuildingMetrics(
          16f, 6f, 9f, 30, 4f, 8f, 4f, 6f, 5f, 1f, new Vector3f(0f, -0.4f, 12f), new Vector3f(0f, -1f, 11.5f));

  private static final BuildingMetrics NATIVE_TOWER =
      new BuildingMetrics(
          5f, 3f, 12f, 20, 1f, 14f, 1f, 14f, 1.5f, 2f, new Vector3f(0.95f, 0f, 13f), new Vector3f(0f, 0f, 0f));

  private static final UnitMetrics WARRIOR_METRICS = new UnitMetrics(1.9f, 0.4f, 1.2f, new Vector3f(0f, 0f, 2f));

  private static final UnitMetrics VIKING_PEON = new UnitMetrics(1.6f, 0.4f, 1.1f, new Vector3f(0.1f, 0f, 1.75f));

  private static final UnitMetrics NATIVE_PEON = new UnitMetrics(1.6f, 0.4f, 1.1f, new Vector3f(0f, 0f, 1.75f));

  private static final UnitMetrics VIKING_CHIEFTAIN =
      new UnitMetrics(2.2f, 0.4f, 1.4f, new Vector3f(-0.07f, 0.312f, 2.7f));

  private static final UnitMetrics NATIVE_CHIEFTAIN =
      new UnitMetrics(2.2f, 0.4f, 1.4f, new Vector3f(0.878f, 0.151f, 2.8f));

  private static final TreeMetrics JUNGLE_TREE = new TreeMetrics(16.0f, 0.50f, 0.6f);
  private static final TreeMetrics PALM_TREE = new TreeMetrics(20.0f, 0.30f, 1.0f);
  private static final TreeMetrics OAK_TREE = new TreeMetrics(20.0f, 0.50f, 0.6f);
  private static final TreeMetrics PINE_TREE = new TreeMetrics(12.0f, 0.60f, 0.3f);

  private EntityVisualMetrics() {}

  public static BuildingMetrics building(Tribe tribe, BuildingType type) {
    return switch (tribe) {
      case VIKINGS ->
          switch (type) {
            case QUARTERS -> VIKING_QUARTERS;
            case ARMORY -> VIKING_ARMORY;
            case TOWER -> VIKING_TOWER;
          };
      case NATIVES ->
          switch (type) {
            case QUARTERS -> NATIVE_QUARTERS;
            case ARMORY -> NATIVE_ARMORY;
            case TOWER -> NATIVE_TOWER;
          };
    };
  }

  public static BuildingMetrics building(Building building) {
    return building(building.getOwnerNoCheck().getTribeInfo().getTribe(), building.getTemplate().getBuildingType());
  }

  public static UnitMetrics unit(Tribe tribe, UnitType type) {
    return switch (type) {
      case WARRIOR_ROCK, WARRIOR_IRON, WARRIOR_RUBBER -> WARRIOR_METRICS;
      case PEON -> tribe == Tribe.VIKINGS ? VIKING_PEON : NATIVE_PEON;
      case CHIEFTAIN -> tribe == Tribe.VIKINGS ? VIKING_CHIEFTAIN : NATIVE_CHIEFTAIN;
    };
  }

  public static UnitMetrics unit(Unit unit) {
    return unit(unit.getOwnerNoCheck().getTribeInfo().getTribe(), unit.getTemplate().getUnitType());
  }

  public static TreeMetrics tree(AbstractTreeGroup.TreeType type) {
    return switch (type) {
      case JUNGLE -> JUNGLE_TREE;
      case PALM -> PALM_TREE;
      case OAK -> OAK_TREE;
      case PINE -> PINE_TREE;
    };
  }

  public static float selectionRadius(Selectable<?> selectable) {
    return switch (selectable) {
      case Unit u -> unit(u).selectionRadius();
      case Building b -> building(b).selectionRadius(b.getBuildStage());
    };
  }

  public static float selectionHeight(Selectable<?> selectable) {
    return switch (selectable) {
      case Unit u -> unit(u).selectionHeight();
      case Building b -> building(b).selectionHeight(b.getBuildStage());
    };
  }

  public static float shadowDiameter(SceneryModel scenery) {
    return switch (scenery) {
      case CaptiveScenery captive -> unit(captive.getTribe(), captive.getUnitType()).shadowDiameter();
      case GodScenery _ -> GOD_SHADOW_DIAMETER;
      case StatueScenery statue ->
          statue.getTreasureIndex() == 0 ? LARGE_STATUE_SHADOW_DIAMETER : DEFAULT_STATUE_SHADOW_DIAMETER;
      case RallyPointScenery _ -> 0f;
    };
  }

  public static float shadowDiameter(Model model) {
    return switch (model) {
      case Unit u -> unit(u).shadowDiameter();
      case Building b -> building(b).shadowDiameter();
      case RockSupply _, IronSupply _ -> SUPPLY_SHADOW_DIAMETER;
      case SceneryModel s -> shadowDiameter(s);
      default -> 0f;
    };
  }

  public static float shadowOpacity(Model model) {
    return switch (model) {
      case Building b ->
          switch (b.getBuildStage()) {
            case UNPLACED, START, HALFBUILT -> 0.0f;
            case BUILT -> DEFAULT_SHADOW_OPACITY;
          };
      case RockSupply rock -> rock.isEmpty() ? 0.0f : DEFAULT_SHADOW_OPACITY;
      case IronSupply iron -> iron.isEmpty() ? 0.0f : DEFAULT_SHADOW_OPACITY;
      default -> DEFAULT_SHADOW_OPACITY;
    };
  }

  public static float shadowVerticalCenter(Model model) {
    return switch (model) {
      case RockSupply _ -> ROCK_SHADOW_VERTICAL_CENTER;
      case IronSupply _ -> IRON_SHADOW_VERTICAL_CENTER;
      default -> DEFAULT_SHADOW_VERTICAL_CENTER;
    };
  }

  public static int supplyFragmentIndex(SupplyModel supply) {
    return Math.floorMod(supply.getGridX() * 31 + supply.getGridY() * 17, SUPPLY_FRAGMENT_COUNT);
  }
}
