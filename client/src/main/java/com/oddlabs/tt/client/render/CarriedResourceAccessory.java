package com.oddlabs.tt.client.render;

import static com.oddlabs.tt.simulation.model.Ability.BUILD;

import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.ModelState;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.engine.render.SpriteList;
import com.oddlabs.tt.engine.render.StaticAccessory;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitSupplyContainer;
import java.util.Map;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/// Socket-attached accessory representing resources (wood, rock, iron, rubber) currently carried by a peon.
final class CarriedResourceAccessory implements StaticAccessory {
  static final String SOCKET_CARRY_RESOURCE = "socket_carry_resource";

  private final Unit unit;
  private final Map<SupplyType, SpriteKey> carriedSupplySprites;
  private final Matrix4f socketTransform = new Matrix4f();

  CarriedResourceAccessory(Unit unit, Map<SupplyType, SpriteKey> carriedSupplySprites) {
    assert null != unit.getSupplyContainer() : "Unit must have a supply container";
    this.unit = unit;
    this.carriedSupplySprites = carriedSupplySprites;
  }

  @Override
  public @Nullable SpriteKey getSpriteRenderer() {
    UnitSupplyContainer supply_container = unit.getSupplyContainer();
    if (supply_container != null) {
      return supply_container.getSupplyType().map(carriedSupplySprites::get).orElse(null);
    }
    return null;
  }

  @Override
  public boolean isVisible(Model parent, CameraState camera) {
    if (!unit.isRegistered()) {
      return false;
    }
    UnitSupplyContainer supply_container = unit.getSupplyContainer();
    return unit.hasAbility(BUILD)
        && supply_container != null
        && supply_container.getSupplyType().isPresent()
        && supply_container.getNumSupplies() > 0;
  }

  @Override
  public boolean isExpired() {
    return !unit.isRegistered();
  }

  @Override
  public void getRelativeTransform(Matrix4f dest, ModelState<?> parentState) {
    SpriteList spriteList = parentState.getSpriteList();
    if (spriteList == null) {
      return;
    }
    int animIndex = spriteList.resolveAnimationIndex(parentState.getAnimationName(), parentState.getAnimation());
    if (spriteList.getSocketTransform(
        SOCKET_CARRY_RESOURCE, animIndex, parentState.getAnimationTicks(), socketTransform)) {
      dest.mul(socketTransform);
    }
  }
}
