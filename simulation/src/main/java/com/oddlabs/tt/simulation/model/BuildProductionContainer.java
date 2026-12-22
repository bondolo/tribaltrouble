package com.oddlabs.tt.simulation.model;

/// Manages production and resource consumption for manufactured goods in a building.
public final class BuildProductionContainer extends SupplyContainer {
  private final SupplyContainer dest_container;
  private final SupplyStorage supplyStorage;
  private final WeaponTier tier;
  private final SimulationRules.WeaponTierRules tierRules;

  private float man_seconds = 0;
  private boolean infinite = false;
  private int num_orders = 0;

  BuildProductionContainer(
      int max_supply_count,
      SupplyContainer dest_container,
      SupplyStorage supplyStorage,
      WeaponTier tier,
      SimulationRules.WeaponTierRules tierRules) {
    super(max_supply_count);
    this.dest_container = dest_container;
    this.supplyStorage = supplyStorage;
    this.tier = tier;
    this.tierRules = tierRules;
  }

  public WeaponTier getTier() {
    return tier;
  }

  public void orderSupply(int amount) {
    orderSupply(amount, amount);
  }

  private void orderSupply(int amount, int orders) {
    increaseSupply(amount);
    int updated = num_orders + orders;
    if (orders > 0 && updated < num_orders) {
      num_orders = Integer.MAX_VALUE;
    } else if (orders < 0 && updated > num_orders) {
      num_orders = 0;
    } else {
      num_orders = Math.max(0, updated);
    }
  }

  public int getNumOrders() {
    return num_orders;
  }

  public void orderSupply(int amount, boolean infinite) {
    this.infinite = infinite;
    if (infinite) orderSupply(getMaxSupplyCount() - getNumSupplies(), amount);
    else orderSupply(amount);
  }

  public boolean hasEnoughSupplies() {
    SupplyType[] types = SupplyType.getValues();
    for (SupplyType type : types) {
      int needed = tierRules.cost().getCost(type);
      if (needed > 0) {
        SupplyContainer sc = supplyStorage.getSupplyContainerDirect(type);
        if (sc == null || sc.getNumSupplies() < needed) {
          return false;
        }
      }
    }
    return true;
  }

  public void build(float delta) {
    man_seconds += delta;
    if (man_seconds >= tierRules.buildManSeconds()) {
      man_seconds = 0;
      if (!dest_container.isSupplyFull()) {
        tierRules
            .cost()
            .forEachCost((type, amount) -> {
              SupplyContainer sc = supplyStorage.getSupplyContainerDirect(type);
              if (sc != null) {
                sc.increaseSupply(-amount);
              }
            });
        if (!infinite) increaseSupply(-1);
        dest_container.increaseSupply(1);
      } else {
        stopProduction();
      }
    }
  }

  public float getBuildProgress() {
    return man_seconds / tierRules.buildManSeconds();
  }

  private void stopProduction() {
    increaseSupply(-getNumSupplies());
  }
}
