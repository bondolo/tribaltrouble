package com.oddlabs.tt.client.render;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.client.resource.AssetRegistry;
import com.oddlabs.tt.engine.render.ElementSceneContext;
import com.oddlabs.tt.engine.render.ModelVisitor;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.engine.render.VisualPattern;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/// ModelVisitor implementation that resolves visual properties and sprite keys for selectable entities
/// (units/buildings).
final class SelectableVisitor<S extends Selectable<?>> extends ModelVisitor<S> {
  private final AssetRegistry assets;
  private final PlayerColors playerColors;

  SelectableVisitor(AssetRegistry assets, PlayerColors playerColors) {
    this.assets = assets;
    this.playerColors = playerColors;
  }

  @Override
  public @Nullable SpriteKey getSpriteKey(ElementSceneContext<S> render_state) {
    Selectable<?> selectable = render_state.getModel();
    Tribe tribe = selectable.getTribe();
    return switch (selectable) {
      case Unit unit -> assets.getUnitSprite(tribe, unit.getTemplate().getUnitType());
      case Building building -> {
        var visuals = assets.getBuildingVisuals(tribe, building.getTemplate().getBuildingType());
        yield switch (building.getBuildStage()) {
          case UNPLACED -> null;
          case START -> visuals.start();
          case HALFBUILT -> visuals.halfbuilt();
          case BUILT -> visuals.built();
        };
      }
    };
  }

  @Override
  public void getTransform(ElementSceneContext<S> render_state, Matrix4f dest) {
    S model = render_state.model;
    float x = render_state.sceneContext.getInterpolatedPositionX(model);
    float y = render_state.sceneContext.getInterpolatedPositionY(model);
    float z =
        render_state.sceneContext instanceof RenderState rs
            ? rs.getVisuallyCorrectHeight(x, y) + rs.getVisualOffsetZ(model)
            : render_state.sceneContext.getInterpolatedPositionZ(model);
    float angle = render_state.sceneContext.getInterpolatedAngle(model);
    dest.translation(x, y, z).rotate(angle, 0f, 0f, 1f);
  }

  @Override
  public int getAnimation(ElementSceneContext<S> render_state) {
    return render_state.model != null && render_state.sceneContext instanceof RenderState rs
        ? rs.getModelAnimation(render_state.model)
        : 0;
  }

  @Override
  public @Nullable String getAnimationName(ElementSceneContext<S> render_state) {
    return render_state.model != null && render_state.sceneContext instanceof RenderState rs
        ? rs.getModelAnimationName(render_state.model)
        : null;
  }

  @Override
  public float getAnimationTicks(ElementSceneContext<S> render_state) {
    return render_state.model != null && render_state.sceneContext instanceof RenderState rs
        ? rs.getModelAnimationTicks(render_state.model)
        : 0f;
  }

  static Color.Linear getTeamColor(Selectable<?> model, PlayerColors playerColors) {
    return playerColors.getColor(model.getOwner());
  }

  static Color.Linear resolveMaskColor(Selectable<?> model, PlayerColors playerColors) {
    return model instanceof Unit && model.getOwner().getPlayerInfo().team() == PlayerInfo.TEAM_NEUTRAL
        ? Color.Linear.WHITE
        : getTeamColor(model, playerColors);
  }

  @Override
  public Color.Linear getTeamColor(ElementSceneContext<S> render_state) {
    return getTeamColor(render_state.getModel(), playerColors);
  }

  @Override
  public Color.Linear getMaskColor(ElementSceneContext<S> render_state) {
    return resolveMaskColor(render_state.getModel(), playerColors);
  }

  static VisualPattern resolvePattern(Selectable<?> selectable, Player localPlayer) {
    boolean isBuilding = selectable instanceof Building;
    Player owner = selectable.getOwner();
    return owner == localPlayer
        ? isBuilding ? VisualPattern.FRIENDLY_BUILDING : VisualPattern.FRIENDLY
        : localPlayer.isEnemy(owner)
            ? isBuilding ? VisualPattern.ENEMY_BUILDING : VisualPattern.ENEMY
            : isBuilding ? VisualPattern.NEUTRAL_BUILDING : VisualPattern.NEUTRAL;
  }

  static Color.Linear resolveSelectionColor(
      Selectable<?> selectable, Player localPlayer, PlayerColors playerColors, boolean selected, boolean hovered) {
    VisualPattern pattern = resolvePattern(selectable, localPlayer);
    return selected
        ? pattern.selectedColor
        : hovered ? pattern.hoveredColor : playerColors.getColor(selectable.getOwner());
  }

  @Override
  public Color getSelectionColor(ElementSceneContext<S> render_state) {
    RenderState renderState = (RenderState) render_state.sceneContext;
    Player local_player = renderState.getLocalPlayer();
    S model = render_state.getModel();
    return resolveSelectionColor(
        model, local_player, playerColors, renderState.isSelected(model), renderState.isHovered(model));
  }

  @Override
  public VisualPattern getPattern(ElementSceneContext<S> render_state) {
    RenderState renderState = (RenderState) render_state.sceneContext;
    Player local_player = renderState.getLocalPlayer();
    return resolvePattern(render_state.getModel(), local_player);
  }

  @Override
  public void markDetailPoint(ElementSceneContext<S> render_state) {
    S selectable = render_state.model;
    if (!selectable.isDead()) super.markDetailPoint(render_state);
  }

  @Override
  public float getNoDetailSize(ElementSceneContext<S> render_state) {
    Selectable<?> selectable = render_state.getModel();
    return switch (selectable) {
      case Unit _ -> 1.0f;
      case Building building -> {
        Tribe tribe = selectable.getTribe();
        yield assets.getBuildingVisuals(tribe, building.getTemplate().getBuildingType()).noDetailSize();
      }
    };
  }
}
