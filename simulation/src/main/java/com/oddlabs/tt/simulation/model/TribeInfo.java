package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.model.weapon.MagicFactory;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/// Info for a playable tribe in the game (e.g., Natives or Vikings). Defines the templates for buildings, units, and
/// magical abilities available to the tribe.
public final class TribeInfo {
  private final Tribe tribe;
  private final Map<BuildingType, BuildingTemplate> buildings;
  private final Map<UnitType, UnitTemplate> units;
  private final List<MagicType> magics;
  private final Map<MagicType, MagicFactory> magicFactories;

  TribeInfo(
      Tribe tribe,
      Map<BuildingType, BuildingTemplate> buildings,
      Map<UnitType, UnitTemplate> units,
      List<MagicType> magics,
      Map<MagicType, MagicFactory> magicFactories) {
    this.tribe = tribe;
    this.buildings = Collections.unmodifiableMap(new EnumMap<>(buildings));
    this.units = Collections.unmodifiableMap(new EnumMap<>(units));
    this.magics = List.copyOf(magics);
    this.magicFactories = Collections.unmodifiableMap(new EnumMap<>(magicFactories));
  }

  public Tribe getTribe() {
    return tribe;
  }

  public BuildingTemplate getBuildingTemplate(BuildingType type) {
    BuildingTemplate template = buildings.get(type);
    if (template == null) {
      throw new IllegalArgumentException("No template registered for building type: " + type);
    }
    return template;
  }

  public UnitTemplate getUnitTemplate(UnitType type) {
    UnitTemplate template = units.get(type);
    if (template == null) {
      throw new IllegalArgumentException("No template registered for unit type: " + type);
    }
    return template;
  }

  public List<MagicType> getMagics() {
    return magics;
  }

  public MagicType getMagicType(int slotIndex) {
    return magics.get(slotIndex);
  }

  public MagicFactory getMagicFactory(MagicType type) {
    MagicFactory factory = magicFactories.get(type);
    if (factory == null) {
      throw new IllegalArgumentException("No magic factory registered for magic type: " + type);
    }
    return factory;
  }
}
