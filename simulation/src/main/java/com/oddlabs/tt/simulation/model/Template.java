package com.oddlabs.tt.simulation.model;

import java.util.Set;

/// Base abstract template defining properties shared by all unit and building types in the game.
public abstract sealed class Template permits BuildingTemplate, UnitTemplate {
  private final Set<Ability> abilities;
  private final float defense_chance;
  private final String nameKey;

  protected Template(Set<Ability> abilities, float defense_chance, String nameKey) {
    this.abilities = Set.copyOf(abilities);
    this.defense_chance = defense_chance;
    this.nameKey = nameKey;
  }

  public final String getNameKey() {
    return nameKey;
  }

  public final Set<Ability> getAbilities() {
    return abilities;
  }

  public final boolean hasAbility(Ability ability) {
    return abilities.contains(ability);
  }

  public final float getDefenseChance() {
    return defense_chance;
  }
}
