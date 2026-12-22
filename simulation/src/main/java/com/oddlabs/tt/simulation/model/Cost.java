package com.oddlabs.tt.simulation.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Immutable supply types and amounts needed for a production.
public final class Cost {
  private final Map<SupplyType, Integer> costs;
  private final int[] amounts;

  /// Functional consumer for iterating supply costs without allocation.
  @FunctionalInterface
  public interface CostConsumer {
    void accept(SupplyType type, int amount);
  }

  public Cost(Map<SupplyType, Integer> costs) {
    this.costs = costs.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(costs));
    this.amounts = createAmounts(this.costs);
  }

  private static int[] createAmounts(Map<SupplyType, Integer> map) {
    SupplyType[] types = SupplyType.getValues();
    int[] arr = new int[types.length];
    for (SupplyType type : types) {
      arr[type.ordinal()] = map.getOrDefault(type, 0);
    }
    return arr;
  }

  public Map<SupplyType, Integer> costs() {
    return costs;
  }

  public int getCost(SupplyType supplyType) {
    return amounts[supplyType.ordinal()];
  }

  /// Invokes action for each supply type with a non-zero required cost without allocating an iterator.
  public void forEachCost(CostConsumer action) {
    SupplyType[] types = SupplyType.getValues();
    for (SupplyType type : types) {
      int amount = amounts[type.ordinal()];
      if (amount > 0) {
        action.accept(type, amount);
      }
    }
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    return this == obj || (obj instanceof Cost other && costs.equals(other.costs));
  }

  @Override
  public int hashCode() {
    return costs.hashCode();
  }

  @Override
  public String toString() {
    return "Cost" + costs;
  }
}
