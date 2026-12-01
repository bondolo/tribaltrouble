package com.oddlabs.tt.simulation.player;

import com.oddlabs.tt.base.model.GameSpeed;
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
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Outbound domain-object facade translating simulation entities into [PlayerCommand]s.
@FunctionalInterface
public interface PlayerInterface extends PlayerCommandExecutor {

  default void deployUnits(@Nullable Building building, DeployType type, int numUnits) {
    execute(new PlayerCommand.DeployUnits(toId(building), type, numUnits));
  }

  default void buildWeapons(@Nullable Building building, WeaponTier tier, int numWeapons, boolean infinite) {
    execute(new PlayerCommand.BuildWeapons(toId(building), tier, numWeapons, infinite));
  }

  default void doMagic(@Nullable Unit chieftain, MagicType magic) {
    doMagic(chieftain, magic, true);
  }

  default void doMagic(@Nullable Unit chieftain, MagicType magic, boolean clearStack) {
    execute(new PlayerCommand.DoMagic(toId(chieftain), magic, clearStack));
  }

  default void exitTower(@Nullable Building building) {
    execute(new PlayerCommand.ExitTower(toId(building)));
  }

  default void trainChieftain(@Nullable Building building, boolean start) {
    execute(new PlayerCommand.TrainChieftain(toId(building), start));
  }

  default void placeBuilding(
      @Nullable List<? extends Selectable<?>> selection, BuildingType templateType, int gridX, int gridY) {
    execute(new PlayerCommand.PlaceBuilding(toIds(selection), templateType, gridX, gridY));
  }

  default void setRallyPoint(@Nullable Building building, @Nullable Target target) {
    if (target instanceof LandscapeTarget(int gridX, int gridY)) {
      execute(new PlayerCommand.SetRallyPointCoords(toId(building), gridX, gridY));
    } else {
      execute(new PlayerCommand.SetRallyPointTarget(toId(building), toId(target)));
    }
  }

  default void setRallyPoint(@Nullable Building building, int gridX, int gridY) {
    execute(new PlayerCommand.SetRallyPointCoords(toId(building), gridX, gridY));
  }

  default void setTarget(
      @Nullable List<? extends Selectable<?>> selection, @Nullable Target target, Action action, boolean aggressive) {
    if (target instanceof LandscapeTarget(int gridX, int gridY)) {
      execute(new PlayerCommand.SetLandscapeTarget(toIds(selection), gridX, gridY, action, aggressive));
    } else {
      execute(new PlayerCommand.SetTarget(toIds(selection), toId(target), action, aggressive));
    }
  }

  default void setTarget(@Nullable Selectable<?> unit, @Nullable Target target, Action action, boolean aggressive) {
    if (target instanceof LandscapeTarget(int gridX, int gridY)) {
      execute(new PlayerCommand.SetLandscapeTarget(List.of(toId(unit)), gridX, gridY, action, aggressive));
    } else {
      execute(new PlayerCommand.SetTarget(List.of(toId(unit)), toId(target), action, aggressive));
    }
  }

  default void setLandscapeTarget(
      @Nullable List<? extends Selectable<?>> selection, int gridX, int gridY, Action action, boolean aggressive) {
    execute(new PlayerCommand.SetLandscapeTarget(toIds(selection), gridX, gridY, action, aggressive));
  }

  default void setLandscapeTarget(
      @Nullable Selectable<?> unit, int gridX, int gridY, Action action, boolean aggressive) {
    execute(new PlayerCommand.SetLandscapeTarget(List.of(toId(unit)), gridX, gridY, action, aggressive));
  }

  default void setPreferredGamespeed(@Nullable GameSpeed speed) {
    execute(new PlayerCommand.SetPreferredGamespeed(speed));
  }

  default void changePreferredGamespeed(int delta) {
    execute(new PlayerCommand.ChangePreferredGamespeed(delta));
  }

  private static int toId(@Nullable Target target) {
    return target instanceof Distributable d ? d.getId() : Distributable.NO_ID;
  }

  private static List<Integer> toIds(@Nullable List<? extends Selectable<?>> selection) {
    if (selection == null || selection.isEmpty()) {
      return List.of();
    }
    Integer[] ids = new Integer[selection.size()];
    for (int i = 0; i < selection.size(); i++) {
      Selectable<?> selectable = selection.get(i);
      ids[i] = selectable != null ? selectable.getId() : Distributable.NO_ID;
    }
    return List.of(ids);
  }
}
