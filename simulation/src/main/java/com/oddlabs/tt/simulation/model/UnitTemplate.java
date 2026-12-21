package com.oddlabs.tt.simulation.model;

import static com.oddlabs.tt.simulation.model.Ability.MAGIC;

import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.simulation.model.weapon.WeaponFactory;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/// Template defining the base characteristics for a unit type.
public final class UnitTemplate extends Template {
  private final float meters_per_second;
  private final WeaponFactory weapon_factory;
  private final UnitType unit_type;
  private final List<FixedBounds> bounds;
  private final @Nullable UnitSupplyContainerFactory supply_container_factory;
  private final float hit_offset_z;
  private final int max_hit_points;
  private final int status_value;

  UnitTemplate(
      Set<Ability> abilities,
      float meters_per_second,
      WeaponFactory weapon_factory,
      UnitType unit_type,
      List<FixedBounds> bounds,
      @Nullable UnitSupplyContainerFactory supply_container_factory,
      float hit_offset_z,
      float defense_chance,
      String nameKey,
      int max_hit_points,
      int status_value) {
    super(abilities, defense_chance, nameKey);
    this.meters_per_second = meters_per_second;
    this.weapon_factory = weapon_factory;
    this.unit_type = unit_type;
    this.bounds = List.copyOf(bounds);
    this.supply_container_factory = supply_container_factory;
    this.hit_offset_z = hit_offset_z;

    this.max_hit_points = max_hit_points;
    this.status_value = status_value;
  }

  public float getMetersPerSecond() {
    return meters_per_second;
  }

  public WeaponFactory getWeaponFactory() {
    return weapon_factory;
  }

  public UnitType getUnitType() {
    return unit_type;
  }

  public List<FixedBounds> getBounds() {
    return bounds;
  }

  public @Nullable UnitSupplyContainerFactory getUnitSupplyContainerFactory() {
    return supply_container_factory;
  }

  public float getHitOffsetZ() {
    return hit_offset_z;
  }

  public int getMaxHitPoints() {
    return max_hit_points;
  }

  public int getStatusValue() {
    return status_value;
  }

  public boolean hasMagic() {
    return hasAbility(MAGIC);
  }
}
