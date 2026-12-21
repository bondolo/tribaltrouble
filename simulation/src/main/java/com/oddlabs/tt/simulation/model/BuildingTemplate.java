package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.FixedBounds;
import java.util.List;
import java.util.Set;

/// Template defining the static simulation properties and bounds of a building type.
public final class BuildingTemplate extends Template {
  private final BuildingType building_type;
  private final int placing_size;
  private final List<FixedBounds> built_bounds;
  private final List<FixedBounds> halfbuilt_bounds;
  private final List<FixedBounds> start_bounds;
  private final int max_hit_points;
  private final BuildingRoleFactory roleFactory;
  private final float hitOffsetZStart;
  private final float hitOffsetZHalfbuilt;
  private final float hitOffsetZBuilt;
  private final float mount_offset;

  BuildingTemplate(
      BuildingType building_type,
      int placing_size,
      List<FixedBounds> built_bounds,
      List<FixedBounds> halfbuilt_bounds,
      List<FixedBounds> start_bounds,
      int max_hit_points,
      BuildingRoleFactory roleFactory,
      Set<Ability> abilities,
      float hitOffsetZStart,
      float hitOffsetZHalfbuilt,
      float hitOffsetZBuilt,
      float mount_offset,
      float defense_chance,
      String nameKey) {
    super(abilities, defense_chance, nameKey);
    this.building_type = building_type;
    this.placing_size = placing_size;
    this.built_bounds = List.copyOf(built_bounds);
    this.halfbuilt_bounds = List.copyOf(halfbuilt_bounds);
    this.start_bounds = List.copyOf(start_bounds);

    this.max_hit_points = max_hit_points;
    this.roleFactory = roleFactory;
    this.hitOffsetZStart = hitOffsetZStart;
    this.hitOffsetZHalfbuilt = hitOffsetZHalfbuilt;
    this.hitOffsetZBuilt = hitOffsetZBuilt;
    this.mount_offset = mount_offset;
  }

  public BuildingType getBuildingType() {
    return building_type;
  }

  public int getPlacingSize() {
    return placing_size;
  }

  public List<FixedBounds> getBuiltBounds() {
    return built_bounds;
  }

  public List<FixedBounds> getStartBounds() {
    return start_bounds;
  }

  public List<FixedBounds> getHalfbuiltBounds() {
    return halfbuilt_bounds;
  }

  public int getMaxHitPoints() {
    return max_hit_points;
  }

  public BuildingRoleFactory getRoleFactory() {
    return roleFactory;
  }

  public float getHitOffsetZ(Building.BuildStage stage) {
    return switch (stage) {
      case START -> hitOffsetZStart;
      case HALFBUILT -> hitOffsetZHalfbuilt;
      case UNPLACED, BUILT -> hitOffsetZBuilt;
    };
  }

  public float getMountOffset() {
    return mount_offset;
  }
}
