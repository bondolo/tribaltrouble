package com.oddlabs.tt.simulation.model;

import com.oddlabs.tt.simulation.state.Idling;
import com.oddlabs.tt.simulation.state.UnitState;

/// Garrison mount descriptor for a warrior stationed atop a defensive tower.
public record TowerMount(
    Building host, float offsetZ, float rangeBonus, float attackHitChanceMultiplier, int statusValueMultiplier)
    implements UnitMount {

  public TowerMount(Building host) {
    this(host, host.getTemplate().getMountOffset(), host.getWorld().getRules().tower());
  }

  public TowerMount(Building host, float offsetZ, float rangeBonus) {
    this(host, offsetZ, rangeBonus, host.getWorld().getRules().tower());
  }

  private TowerMount(Building host, float offsetZ, float rangeBonus, SimulationRules.TowerRules rules) {
    this(host, offsetZ, rangeBonus, rules.attackHitChanceMultiplier(), rules.statusValueMultiplier());
  }

  private TowerMount(Building host, float offsetZ, SimulationRules.TowerRules rules) {
    this(host, offsetZ, rules.rangeBonusMeters(), rules.attackHitChanceMultiplier(), rules.statusValueMultiplier());
  }

  @Override
  public boolean forwardsDamageToHost() {
    return true;
  }

  @Override
  public float attackHitChanceMultiplier() {
    return attackHitChanceMultiplier;
  }

  @Override
  public int statusValueMultiplier() {
    return statusValueMultiplier;
  }

  @Override
  public UnitState mountedDefaultState() {
    int towerRange = (int) (host.getWorld().getTribeData().maxThrowRange() + rangeBonus);
    return new Idling(towerRange, false);
  }
}
