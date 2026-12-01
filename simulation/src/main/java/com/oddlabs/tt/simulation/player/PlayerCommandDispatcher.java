package com.oddlabs.tt.simulation.player;

import static com.oddlabs.tt.simulation.model.Ability.BUILD;
import static com.oddlabs.tt.simulation.model.Ability.MAGIC;

import com.oddlabs.tt.simulation.landscape.LandscapeTarget;
import com.oddlabs.tt.simulation.model.Action;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.DeployType;
import com.oddlabs.tt.simulation.model.Distributable;
import com.oddlabs.tt.simulation.model.MagicType;
import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.Target;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.WeaponTier;
import java.util.LinkedHashSet;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Inbound command dispatcher resolving entity IDs, validating ownership/capabilities, and mutating a [Player].
final class PlayerCommandDispatcher implements PlayerCommandExecutor {
  private static final int MAX_SELECTION_SIZE = 1024;

  private final Player player;

  PlayerCommandDispatcher(Player player) {
    this.player = player;
  }

  @Override
  public void execute(PlayerCommand command) {
    switch (command) {
      case PlayerCommand.DeployUnits cmd -> deployUnits(cmd.buildingId(), cmd.deployType(), cmd.numUnits());
      case PlayerCommand.BuildWeapons cmd ->
          buildWeapons(cmd.buildingId(), cmd.tier(), cmd.numWeapons(), cmd.infinite());
      case PlayerCommand.DoMagic cmd -> doMagic(cmd.chieftainId(), cmd.magic(), cmd.clearStack());
      case PlayerCommand.ExitTower cmd -> exitTower(cmd.buildingId());
      case PlayerCommand.TrainChieftain cmd -> trainChieftain(cmd.buildingId(), cmd.start());
      case PlayerCommand.PlaceBuilding cmd ->
          placeBuilding(cmd.selectionIds(), cmd.templateType(), cmd.gridX(), cmd.gridY());
      case PlayerCommand.SetRallyPointTarget cmd -> setRallyPoint(cmd.buildingId(), cmd.targetEntityId());
      case PlayerCommand.SetRallyPointCoords cmd -> setRallyPoint(cmd.buildingId(), cmd.gridX(), cmd.gridY());
      case PlayerCommand.SetTarget cmd ->
          setTarget(cmd.selectionIds(), cmd.targetEntityId(), cmd.action(), cmd.aggressive());
      case PlayerCommand.SetLandscapeTarget cmd ->
          setLandscapeTarget(cmd.selectionIds(), cmd.gridX(), cmd.gridY(), cmd.action(), cmd.aggressive());
      case PlayerCommand.SetPreferredGamespeed cmd -> player.applyPreferredGamespeed(cmd.speed());
      case PlayerCommand.ChangePreferredGamespeed cmd -> player.applyChangePreferredGamespeed(cmd.delta());
    }
  }

  private void deployUnits(int buildingId, DeployType deployType, int numUnits) {
    Building building = resolveOwnedBuilding(buildingId, "deployUnits");
    if (building == null) {
      return;
    }
    if (numUnits == 0 || numUnits == Integer.MIN_VALUE) {
      player.notifyRejected("deployUnits", building.getId(), CommandRejectionReason.INVALID_AMOUNT);
      return;
    }
    if (!building.canDeployUnits(deployType)) {
      player.notifyRejected("deployUnits", building.getId(), CommandRejectionReason.UNSUPPORTED_ACTION);
      return;
    }
    building.deployUnits(deployType, numUnits);
  }

  private void buildWeapons(int buildingId, WeaponTier tier, int numWeapons, boolean infinite) {
    Building building = resolveOwnedBuilding(buildingId, "buildWeapons");
    if (building == null) {
      return;
    }
    if ((!infinite && numWeapons == 0) || numWeapons == Integer.MIN_VALUE) {
      player.notifyRejected("buildWeapons", building.getId(), CommandRejectionReason.INVALID_AMOUNT);
      return;
    }
    if (!building.canBuildWeapons(tier)) {
      player.notifyRejected("buildWeapons", building.getId(), CommandRejectionReason.UNSUPPORTED_ACTION);
      return;
    }
    building.buildWeapons(tier, numWeapons, infinite);
  }

  private void doMagic(int chieftainId, MagicType magic, boolean clearStack) {
    Unit chieftain = resolveSelectable(chieftainId, Unit.class, "doMagic");
    if (chieftain == null) {
      return;
    }
    if (!player.isValid(chieftain)) {
      player.notifyRejected("doMagic", chieftain.getId(), CommandRejectionReason.NOT_OWNED);
      return;
    }
    if (!chieftain.hasAbility(MAGIC) || !player.getTribeInfo().getMagics().contains(magic)) {
      player.notifyRejected("doMagic", chieftain.getId(), CommandRejectionReason.UNSUPPORTED_ACTION);
      return;
    }
    chieftain.doMagic(magic, clearStack);
  }

  private void exitTower(int buildingId) {
    Building building = resolveOwnedBuilding(buildingId, "exitTower");
    if (building == null) {
      return;
    }
    if (!building.canExitTower()) {
      player.notifyRejected("exitTower", building.getId(), CommandRejectionReason.UNSUPPORTED_ACTION);
      return;
    }
    building.exitTower();
  }

  private void trainChieftain(int buildingId, boolean start) {
    Building building = resolveOwnedBuilding(buildingId, "trainChieftain");
    if (building == null) {
      return;
    }
    if ((start && !building.canBuildChieftain()) || (!start && !building.canStopChieftain())) {
      player.notifyRejected("trainChieftain", building.getId(), CommandRejectionReason.UNSUPPORTED_ACTION);
      return;
    }
    building.trainChieftain(start);
  }

  private void placeBuilding(List<Integer> selectionIds, BuildingType templateType, int gridX, int gridY) {
    if (!player.isGridInside(gridX, gridY)) {
      player.notifyRejected("placeBuilding", Distributable.NO_ID, CommandRejectionReason.OUT_OF_BOUNDS);
      return;
    }
    List<Selectable<?>> selection = resolveSelectables(selectionIds);
    if (selection.isEmpty()) {
      int entityId = selectionIds.isEmpty() ? Distributable.NO_ID : selectionIds.getFirst();
      player.notifyRejected("placeBuilding", entityId, CommandRejectionReason.ENTITY_NOT_FOUND);
      return;
    }
    boolean anyOwned = false;
    boolean anyBuilder = false;
    for (var s : selection) {
      if (player.isValid(s)) {
        anyOwned = true;
        if (s.hasAbility(BUILD)) {
          anyBuilder = true;
          break;
        }
      }
    }
    if (!anyOwned) {
      player.notifyRejected("placeBuilding", selection.getFirst().getId(), CommandRejectionReason.NOT_OWNED);
      return;
    }
    if (!anyBuilder) {
      player.notifyRejected("placeBuilding", Distributable.NO_ID, CommandRejectionReason.UNSUPPORTED_ACTION);
      return;
    }
    var template = player.getTribeInfo().getBuildingTemplate(templateType);
    if (!player.canBuild(templateType)
        || !Building.isPlacingLegal(player.getWorld().getUnitGrid(), template, gridX, gridY)) {
      player.notifyRejected("placeBuilding", Distributable.NO_ID, CommandRejectionReason.ILLEGAL_PLACEMENT);
      return;
    }
    Building building = new Building(player, template, gridX, gridY);
    for (var selectable : selection) {
      if (player.isValid(selectable)) {
        selectable.initTarget(building, Action.DEFAULT, false);
      }
    }
  }

  private void setRallyPoint(int buildingId, int targetEntityId) {
    Building building = resolveOwnedBuilding(buildingId, "setRallyPoint");
    if (building == null) {
      return;
    }
    if (!building.canSetRallyPoint()) {
      player.notifyRejected("setRallyPoint", building.getId(), CommandRejectionReason.UNSUPPORTED_ACTION);
      return;
    }
    Target target = resolveTarget(targetEntityId, "setRallyPoint");
    if (target != null) {
      building.setRallyPoint(target);
    }
  }

  private void setRallyPoint(int buildingId, int gridX, int gridY) {
    if (!player.isGridInside(gridX, gridY)) {
      player.notifyRejected("setRallyPoint", buildingId, CommandRejectionReason.OUT_OF_BOUNDS);
      return;
    }
    Building building = resolveOwnedBuilding(buildingId, "setRallyPoint");
    if (building == null) {
      return;
    }
    if (!building.canSetRallyPoint()) {
      player.notifyRejected("setRallyPoint", building.getId(), CommandRejectionReason.UNSUPPORTED_ACTION);
      return;
    }
    building.setRallyPoint(new LandscapeTarget(gridX, gridY));
  }

  private void setTarget(List<Integer> selectionIds, int targetEntityId, Action action, boolean aggressive) {
    Target target = resolveTarget(targetEntityId, "setTarget");
    if (target == null) {
      return;
    }
    List<Selectable<?>> selection = resolveSelectables(selectionIds);
    if (selection.isEmpty()) {
      if (!selectionIds.isEmpty()) {
        player.notifyRejected("setTarget", selectionIds.getFirst(), CommandRejectionReason.ENTITY_NOT_FOUND);
      }
      return;
    }
    if (!hasAnyOwned(selection)) {
      player.notifyRejected("setTarget", selection.getFirst().getId(), CommandRejectionReason.NOT_OWNED);
      return;
    }
    for (Selectable<?> selectable : selection) {
      if (player.isValid(selectable)) {
        selectable.initTarget(target, action, aggressive);
      }
    }
  }

  private void setLandscapeTarget(List<Integer> selectionIds, int gridX, int gridY, Action action, boolean aggressive) {
    if (!player.isGridInside(gridX, gridY)) {
      player.notifyRejected("setLandscapeTarget", Distributable.NO_ID, CommandRejectionReason.OUT_OF_BOUNDS);
      return;
    }
    List<Selectable<?>> selection = resolveSelectables(selectionIds);
    if (selection.isEmpty()) {
      if (!selectionIds.isEmpty()) {
        player.notifyRejected("setLandscapeTarget", selectionIds.getFirst(), CommandRejectionReason.ENTITY_NOT_FOUND);
      }
      return;
    }
    if (selection.size() == 1) {
      Selectable<?> unit = selection.getFirst();
      if (!player.isValid(unit)) {
        player.notifyRejected("setLandscapeTarget", unit.getId(), CommandRejectionReason.NOT_OWNED);
        return;
      }
      Target target = player.getWorld().getUnitGrid().findGridTarget(gridX, gridY, false);
      if (target != null) {
        unit.initTarget(target, action, aggressive);
      }
      return;
    }
    if (!hasAnyOwned(selection)) {
      player.notifyRejected("setLandscapeTarget", selection.getFirst().getId(), CommandRejectionReason.NOT_OWNED);
      return;
    }
    var targets = player.getWorld().getUnitGrid().findGridTargets(gridX, gridY, selection.size(), true);
    for (int i = 0; i < selection.size(); i++) {
      Selectable<?> selectable = selection.get(i);
      if (player.isValid(selectable)) {
        selectable.initTarget(targets[i], action, aggressive);
      }
    }
  }

  private boolean hasAnyOwned(List<Selectable<?>> selection) {
    for (var s : selection) {
      if (player.isValid(s)) {
        return true;
      }
    }
    return false;
  }

  private @Nullable Building resolveOwnedBuilding(int buildingId, String action) {
    Building building = resolveSelectable(buildingId, Building.class, action);
    if (building == null) {
      return null;
    }
    if (!player.isValid(building)) {
      player.notifyRejected(action, building.getId(), CommandRejectionReason.NOT_OWNED);
      return null;
    }
    return building;
  }

  private <T extends Selectable<?>> @Nullable T resolveSelectable(int entityId, Class<T> type, String action) {
    var distributable = player.getWorld().getDistributableTable().getDistributable(entityId);
    if (!type.isInstance(distributable)) {
      player.notifyRejected(action, entityId, CommandRejectionReason.ENTITY_NOT_FOUND);
      return null;
    }
    T entity = type.cast(distributable);
    if (entity.isDead()) {
      player.notifyRejected(action, entityId, CommandRejectionReason.ENTITY_NOT_FOUND);
      return null;
    }
    return entity;
  }

  private @Nullable Target resolveTarget(int targetEntityId, String action) {
    var distributable = player.getWorld().getDistributableTable().getDistributable(targetEntityId);
    if (!(distributable instanceof Target target) || (target instanceof Selectable<?> s && s.isDead())) {
      player.notifyRejected(action, targetEntityId, CommandRejectionReason.ENTITY_NOT_FOUND);
      return null;
    }
    return target;
  }

  private List<Selectable<?>> resolveSelectables(List<Integer> entityIds) {
    if (entityIds.isEmpty()) {
      return List.of();
    }
    var table = player.getWorld().getDistributableTable();
    if (entityIds.size() == 1) {
      var d = table.getDistributable(entityIds.getFirst());
      return (d instanceof Selectable<?> s && !s.isDead()) ? List.of(s) : List.of();
    }
    int limit = Math.min(entityIds.size(), MAX_SELECTION_SIZE);
    var unique = LinkedHashSet.<Selectable<?>>newLinkedHashSet(limit);
    for (int i = 0; i < limit; i++) {
      var d = table.getDistributable(entityIds.get(i));
      if (d instanceof Selectable<?> s && !s.isDead()) {
        unique.add(s);
      }
    }
    return List.copyOf(unique);
  }
}
