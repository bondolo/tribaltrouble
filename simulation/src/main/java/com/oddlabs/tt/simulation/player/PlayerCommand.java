package com.oddlabs.tt.simulation.player;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.simulation.model.Action;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.DeployType;
import com.oddlabs.tt.simulation.model.MagicType;
import com.oddlabs.tt.simulation.model.WeaponTier;
import io.micronaut.core.bind.annotation.Bindable;
import io.micronaut.serde.annotation.Serdeable;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Sealed hierarchy of stateless simulation commands submitted by human or automated player controllers.
@Serdeable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public sealed interface PlayerCommand
    permits PlayerCommand.DeployUnits,
        PlayerCommand.BuildWeapons,
        PlayerCommand.DoMagic,
        PlayerCommand.ExitTower,
        PlayerCommand.TrainChieftain,
        PlayerCommand.PlaceBuilding,
        PlayerCommand.SetRallyPointTarget,
        PlayerCommand.SetRallyPointCoords,
        PlayerCommand.SetTarget,
        PlayerCommand.SetLandscapeTarget,
        PlayerCommand.SetPreferredGamespeed,
        PlayerCommand.ChangePreferredGamespeed {

  @Serdeable
  @JsonTypeName("DeployUnits")
  record DeployUnits(int buildingId, DeployType deployType, int numUnits) implements PlayerCommand {
    public DeployUnits {
      Objects.requireNonNull(deployType, "deployType");
    }
  }

  @Serdeable
  @JsonTypeName("BuildWeapons")
  record BuildWeapons(int buildingId, WeaponTier tier, int numWeapons, boolean infinite) implements PlayerCommand {
    public BuildWeapons {
      Objects.requireNonNull(tier, "tier");
    }
  }

  @Serdeable
  @JsonTypeName("DoMagic")
  record DoMagic(int chieftainId, MagicType magic, @Bindable(defaultValue = "true") boolean clearStack)
      implements PlayerCommand {
    public DoMagic {
      Objects.requireNonNull(magic, "magic");
    }

    public DoMagic(int chieftainId, MagicType magic) {
      this(chieftainId, magic, true);
    }
  }

  @Serdeable
  @JsonTypeName("ExitTower")
  record ExitTower(int buildingId) implements PlayerCommand {}

  @Serdeable
  @JsonTypeName("TrainChieftain")
  record TrainChieftain(int buildingId, boolean start) implements PlayerCommand {}

  @Serdeable
  @JsonTypeName("PlaceBuilding")
  record PlaceBuilding(List<Integer> selectionIds, BuildingType templateType, int gridX, int gridY)
      implements PlayerCommand {
    public PlaceBuilding {
      selectionIds = List.copyOf(selectionIds);
      Objects.requireNonNull(templateType, "templateType");
    }
  }

  @Serdeable
  @JsonTypeName("SetRallyPointTarget")
  record SetRallyPointTarget(int buildingId, int targetEntityId) implements PlayerCommand {}

  @Serdeable
  @JsonTypeName("SetRallyPointCoords")
  record SetRallyPointCoords(int buildingId, int gridX, int gridY) implements PlayerCommand {}

  @Serdeable
  @JsonTypeName("SetTarget")
  record SetTarget(List<Integer> selectionIds, int targetEntityId, Action action, boolean aggressive)
      implements PlayerCommand {
    public SetTarget {
      selectionIds = List.copyOf(selectionIds);
      Objects.requireNonNull(action, "action");
    }
  }

  @Serdeable
  @JsonTypeName("SetLandscapeTarget")
  record SetLandscapeTarget(List<Integer> selectionIds, int gridX, int gridY, Action action, boolean aggressive)
      implements PlayerCommand {
    public SetLandscapeTarget {
      selectionIds = List.copyOf(selectionIds);
      Objects.requireNonNull(action, "action");
    }
  }

  @Serdeable
  @JsonTypeName("SetPreferredGamespeed")
  record SetPreferredGamespeed(@Nullable GameSpeed speed) implements PlayerCommand {}

  @Serdeable
  @JsonTypeName("ChangePreferredGamespeed")
  record ChangePreferredGamespeed(int delta) implements PlayerCommand {}
}
