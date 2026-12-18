package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.geom.BoundingBox;
import java.util.Set;

/// Template defining the static simulation properties and bounds of a building type.
public final class BuildingTemplate extends Template {
  private final BuildingType building_type;
  private final int placing_size;
  private final BoundingBox[] built_bounds;
  private final BoundingBox[] halfbuilt_bounds;
  private final BoundingBox[] start_bounds;
  private final int max_hit_points;
  private final BuildingRoleFactory roleFactory;
  private final float mount_offset;

  public BuildingTemplate(
      BuildingType building_type,
      int placing_size,
      BoundingBox[] built_bounds,
      BoundingBox[] halfbuilt_bounds,
      BoundingBox[] start_bounds,
      int max_hit_points,
      BuildingRoleFactory roleFactory,
      Set<Ability> abilities,
      float[] hit_offset_z,
      float mount_offset,
      float defense_chance,
      String name) {
    super(abilities, hit_offset_z, defense_chance, name);
    this.building_type = building_type;
    this.placing_size = placing_size;
    this.built_bounds = built_bounds;
    this.halfbuilt_bounds = halfbuilt_bounds;
    this.start_bounds = start_bounds;

    this.max_hit_points = max_hit_points;
    this.roleFactory = roleFactory;
    this.mount_offset = mount_offset;
  }

  public BuildingType getBuildingType() {
    return building_type;
  }

  public int getPlacingSize() {
    return placing_size;
  }

  public BoundingBox[] getBuiltBounds() {
    return built_bounds;
  }

  public BoundingBox[] getStartBounds() {
    return start_bounds;
  }

  public BoundingBox[] getHalfbuiltBounds() {
    return halfbuilt_bounds;
  }

  public int getMaxHitPoints() {
    return max_hit_points;
  }

  public BuildingRoleFactory getRoleFactory() {
    return roleFactory;
  }

  public float getMountOffset() {
    return mount_offset;
  }
}
