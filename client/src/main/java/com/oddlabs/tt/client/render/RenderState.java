package com.oddlabs.tt.client.render;

import com.oddlabs.tt.base.animation.AnimationManager;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.client.resource.AssetRegistry;
import com.oddlabs.tt.client.viewer.Selection;
import com.oddlabs.tt.effects.particle.Emitter;
import com.oddlabs.tt.effects.particle.Lightning;
import com.oddlabs.tt.effects.particle.SonicBlastEffect;
import com.oddlabs.tt.effects.render.CrackDecalRenderer;
import com.oddlabs.tt.effects.render.EmitterAccessory;
import com.oddlabs.tt.engine.procedural.GeneratorCrack;
import com.oddlabs.tt.engine.procedural.GeneratorRing;
import com.oddlabs.tt.engine.render.Accessory;
import com.oddlabs.tt.engine.render.AttachedRenderState;
import com.oddlabs.tt.engine.render.CameraState;
import com.oddlabs.tt.engine.render.DecalRenderer;
import com.oddlabs.tt.engine.render.ElementSceneContext;
import com.oddlabs.tt.engine.render.EntityVisualMetrics;
import com.oddlabs.tt.engine.render.ModelVisitor;
import com.oddlabs.tt.engine.render.RenderQueues;
import com.oddlabs.tt.engine.render.SceneContext;
import com.oddlabs.tt.engine.render.ShadowListKey;
import com.oddlabs.tt.engine.render.Shadowable;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.engine.render.StaticAccessory;
import com.oddlabs.tt.engine.render.TransformInterpolator;
import com.oddlabs.tt.engine.render.WhiteModelVisitor;
import com.oddlabs.tt.net.PeerHub;
import com.oddlabs.tt.simulation.model.AbstractElementNode;
import com.oddlabs.tt.simulation.model.CaptiveScenery;
import com.oddlabs.tt.simulation.model.ElementNode;
import com.oddlabs.tt.simulation.model.GodScenery;
import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.tt.simulation.model.RallyPointScenery;
import com.oddlabs.tt.simulation.model.RubberSupply;
import com.oddlabs.tt.simulation.model.SceneryModel;
import com.oddlabs.tt.simulation.model.Selectable;
import com.oddlabs.tt.simulation.model.StatueScenery;
import com.oddlabs.tt.simulation.model.SupplyModel;
import com.oddlabs.tt.simulation.model.Target;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.weapon.ThrowingWeapon;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.util.Color;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Queue;
import java.util.SequencedCollection;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/// Manages the rendering state and visit logic for world entities and their accessories.
public final class RenderState implements SceneContext, AutoCloseable {
  private static final GeneratorRing RESPOND_DESC =
      new GeneratorRing(
          DecalRenderer.HALO_LUT_RESOLUTION, new float[][] {{0.40f, 0f}, {0.41f, 1f}, {0.48f, 1f}, {0.49f, 0f}});
  private static final GeneratorCrack CRACK_DECAL_DESC = new GeneratorCrack();

  private final Queue<Emitter<?>> emitter_queue = new ArrayDeque<>();
  private final Queue<Lightning> lightning_queue = new ArrayDeque<>();
  private final Queue<SonicBlastEffect> sonic_blast_queue = new ArrayDeque<>();
  private final Set<SupplyVisualModel> spawningSupplies = new LinkedHashSet<>();
  private final RenderStateCache<ElementSceneContext<Model>> render_state_cache;
  private final RenderStateCache<AttachedRenderState> attached_state_cache;
  private final RenderStateCache<CrackDecalShadowable> crack_state_cache;
  private final RenderQueues render_queues;
  private final TargetRespondRenderer target_respond_renderer;
  private final SelectableShadowRenderer default_shadow_renderer;
  private final CrackDecalRenderer crack_shadow_renderer;
  private final Picker picker;
  private final @Nullable Selection selection;
  private final Player local_player;
  private final Matrix4f emitterTransform = new Matrix4f();
  private final AssetRegistry assets;
  private final PlayerColors playerColors;
  private final VisualModelRegistry visualModels;
  private final TransformInterpolator transformInterpolator;
  private final BooleanSupplier paused;
  private final ModelVisitor<Selectable<?>> selectable_visitor;
  private final WhiteModelVisitor<Model> default_model_visitor = new WhiteModelVisitor<>();

  private @Nullable CameraState camera;
  private float frameAlpha = 1.0f;

  RenderState(
      Player local_player,
      RenderQueues render_queues,
      Picker picker,
      @Nullable Selection selection,
      AssetRegistry assets,
      PlayerColors playerColors,
      VisualModelFactory visualModelFactory,
      TransformInterpolator transformInterpolator,
      BooleanSupplier paused) {
    this.local_player = local_player;
    this.selection = selection;
    this.picker = picker;
    this.render_queues = render_queues;
    this.assets = assets;
    this.playerColors = playerColors;
    this.visualModels = new VisualModelRegistry(visualModelFactory::create);
    this.transformInterpolator = transformInterpolator;
    this.paused = paused;
    this.selectable_visitor = new SelectableVisitor<>(assets, playerColors);
    var respondKey =
        render_queues.registerShadowRenderer(
            RESPOND_DESC, TargetRespondRenderer.class, () -> new TargetRespondRenderer(RESPOND_DESC));
    this.target_respond_renderer = render_queues.getShadowRenderer(respondKey);

    this.default_shadow_renderer = render_queues.getShadowRenderer(assets.getDefaultShadow());

    var crackKey =
        render_queues.registerShadowRenderer(
            CRACK_DECAL_DESC, CrackDecalRenderer.class, () -> new CrackDecalRenderer(CRACK_DECAL_DESC));
    this.crack_shadow_renderer = render_queues.getShadowRenderer(crackKey);
    this.render_state_cache = new RenderStateCache<>(() -> new ElementSceneContext<>(RenderState.this));
    this.attached_state_cache = new RenderStateCache<>(AttachedRenderState::new);
    this.crack_state_cache = new RenderStateCache<>(CrackDecalShadowable::new);
  }

  void visit(AbstractElementNode<Model> root) {
    if (camera != null) {
      visitNode(root, camera.inNoDetailMode(), camera.getFrustum());
    }
  }

  private void visitNode(AbstractElementNode<Model> node, boolean fullyInside, FrustumIntersection frustum) {
    if (!fullyInside) {
      int res = node.intersectFrustum(frustum);
      if (res >= 0) {
        return;
      }
      fullyInside = (res == FrustumIntersection.INSIDE);
    }
    for (Model model = node.getModels().getFirst(); model != null; model = model.getNext()) {
      visitModel(model);
    }
    if (node instanceof ElementNode<Model> elementNode) {
      for (AbstractElementNode<Model> child : elementNode.children()) {
        visitNode(child, fullyInside, frustum);
      }
    }
  }

  private void visitModel(Model model) {
    if (!model.isRegistered() || model.isFinished()) {
      visualModels.detachOrClose(model);
      transformInterpolator.remove(model);
      return;
    }
    getOrCreateVisualModel(model).visit(this);
  }

  Player getLocalPlayer() {
    return local_player;
  }

  public SelectableShadowRenderer getDefaultShadowRenderer() {
    return default_shadow_renderer;
  }

  @Override
  public boolean isResponding(Model target) {
    return picker.getRespondManager().isResponding(target);
  }

  @Override
  public RenderQueues getRenderQueues() {
    return render_queues;
  }

  private float lastFrameTime = -1f;

  void setup(CameraState camera_state, float currentTime) {
    this.camera = camera_state;
    this.frameAlpha = transformInterpolator.getAlpha();
    render_state_cache.clear();
    attached_state_cache.clear();
    crack_state_cache.clear();
    // Clear queues for new frame
    emitter_queue.clear();
    lightning_queue.clear();
    sonic_blast_queue.clear();

    float gameDt =
        computeVisualUpdateDt(
            currentTime, lastFrameTime, local_player.getWorld().getSecondsPerTick(), paused.getAsBoolean());
    if (gameDt > 0f) {
      visualModels.update(gameDt);
    }
    if (currentTime >= 0f) {
      lastFrameTime = currentTime;
    }
    prepareTargetResponds();
    prepareEffects();
    prepareDetachedVisualEffects();
  }

  static float computeVisualUpdateDt(float currentTime, float lastFrameTime, float secondsPerTick, boolean paused) {
    if (paused || secondsPerTick <= 0f || currentTime < 0f || lastFrameTime < 0f) {
      return 0f;
    }
    float dt = Math.clamp(currentTime - lastFrameTime, 0.001f, 0.1f);
    float gameSpeedFactor = secondsPerTick / AnimationManager.ANIMATION_SECONDS_PER_TICK;
    return dt * gameSpeedFactor;
  }

  private void prepareEffects() {
    collectEffects(visualModels.activeModels());
    collectEffects(visualModels.detachedModels());
    prepareSupplySpawns();
  }

  private void prepareSupplySpawns() {
    collectSpawningSupplyEffects(
        spawningSupplies,
        camera,
        model -> getCachedState(supply_model_visitor, model).addToRenderList(),
        (model, decal) -> {
          CrackDecalShadowable crackState = crack_state_cache.get();
          crackState.setup(model, decal);
          crack_shadow_renderer.addToCrackList(crackState);
        },
        emitter_queue);
  }

  static void collectSpawningSupplyEffects(
      Set<SupplyVisualModel> spawningSupplies,
      @Nullable CameraState camera,
      Consumer<SupplyModel> meshConsumer,
      BiConsumer<SupplyModel, SupplyVisualModel.DecalProperties> crackConsumer,
      Collection<Emitter<?>> emitterQueue) {
    var it = spawningSupplies.iterator();
    while (it.hasNext()) {
      SupplyVisualModel svm = it.next();
      SupplyModel model = svm.getModel();
      if (!svm.isSpawning() || model.isDead() || !model.isRegistered()) {
        it.remove();
        continue;
      }
      if (!(model instanceof RubberSupply) && isSpawningMeshVisible(camera, model, svm.getOffsetZ())) {
        meshConsumer.accept(model);
      }
      var decal = svm.getDecalProperties();
      if (isCrackDecalVisible(camera, model, decal)) {
        crackConsumer.accept(model, decal);
      }
      if (svm instanceof EmitterAccessory ea) {
        ea.addEmitters(emitterQueue);
      }
    }
  }

  static boolean isSpawningMeshVisible(@Nullable CameraState camera, SupplyModel model, float offsetZ) {
    if (camera == null || camera.inNoDetailMode()) {
      return true;
    }
    return camera
        .getFrustum()
        .testAab(
            model.bmin_x, model.bmin_y, model.bmin_z + offsetZ, model.bmax_x, model.bmax_y, model.bmax_z + offsetZ);
  }

  static boolean isCrackDecalVisible(
      @Nullable CameraState camera, SupplyModel model, SupplyVisualModel.DecalProperties decal) {
    if (decal.opacity() <= 0.0f || decal.diameter() <= 0.0f) {
      return false;
    }
    if (camera == null || camera.inNoDetailMode()) {
      return true;
    }
    float radius = decal.diameter() * 0.5f;
    float x = model.getPositionX();
    float y = model.getPositionY();
    float z = model.getPositionZ();
    var leaf = model.getWorld().getHeightMap().getLeafFromCoordinates(x, y);
    float minZ = Math.min(z - radius, leaf.bmin_z);
    float maxZ = Math.max(z + radius, leaf.bmax_z);
    return camera.getFrustum().testAab(x - radius, y - radius, minZ, x + radius, y + radius, maxZ);
  }

  private void collectEffects(Iterable<VisualModel> models) {
    for (VisualModel vm : models) {
      switch (vm) {
        case LightningCloudVisualModel lca -> lightning_queue.addAll(lca.getActiveLightnings());
        case SonicBlastVisualModel sbv -> {
          SonicBlastEffect effect = sbv.getEffect();
          if (effect != null && !effect.isDead()) {
            sonic_blast_queue.add(effect);
          }
        }
        default -> {}
      }
    }
  }

  private void prepareDetachedVisualEffects() {
    for (VisualModel vm : visualModels.detachedModels()) {
      Model model = vm.getModel();
      ElementSceneContext<Model> parentState = getCachedState(default_model_visitor, model);
      for (Accessory accessory : vm.getAccessories()) {
        if (!accessory.isExpired()) {
          if (accessory.isVisible(model, camera)) {
            visitAccessory(accessory, parentState);
          } else if (accessory instanceof EmitterAccessory ea) {
            ea.addEmitters(emitter_queue);
          }
        }
      }
    }
  }

  private void prepareTargetResponds() {
    var responds = picker.getTargetResponds();
    responds.removeIf(LandscapeTargetRespond::isFinished);
    for (LandscapeTargetRespond respond : responds) {
      if (camera.inNoDetailMode() || respond.getBounds().testFrustum(camera.getFrustum())) {
        target_respond_renderer.addToTargetList(respond);
      }
    }
  }

  @Override
  public @Nullable CameraState getCamera() {
    return camera;
  }

  WhiteModelVisitor<Model> getDefaultModelVisitor() {
    return default_model_visitor;
  }

  @SuppressWarnings("unchecked")
  private <M extends Model> ElementSceneContext<M> doGetCachedState() {
    return (ElementSceneContext<M>) render_state_cache.get();
  }

  <M extends Model> ElementSceneContext<M> getCachedState(ModelVisitor<M> visitor, M model) {
    ElementSceneContext<M> state = doGetCachedState();
    state.setup(visitor, model);
    return state;
  }

  boolean isHovered(Selectable<?> selectable) {
    return selectable == picker.getCurrentHovered();
  }

  boolean isSelected(Selectable<?> selectable) {
    return selection != null && selection.getCurrentSelection().contains(selectable);
  }

  void visitSelectable(Selectable<?> selectable) {
    Player owner = selectable.getOwner();
    boolean isMapPoint =
        camera != null
            && camera.inNoDetailMode()
            && (!local_player.isEnemy(owner)
                || (!owner.teamHasBuilding() && PeerHub.getFreeQuitTimeLeft(local_player.getWorld()) < 0f));
    ElementSceneContext<Selectable<?>> state = getCachedState(selectable_visitor, selectable);
    if (isMapPoint) {
      state.markDetailPoint();
    } else {
      state.addToRenderList();
      if (selectable.isEnabled()) {
        ShadowListKey<SelectableShadowRenderer> shadowKey = assets.getSelectableShadow(selectable);
        SelectableShadowRenderer shadow_renderer = render_queues.getShadowRenderer(shadowKey);
        if (isHovered(selectable) || isSelected(selectable)) {
          shadow_renderer.addToSelectionList(state);
        } else if (selectable instanceof Unit && EntityVisualMetrics.shadowDiameter(selectable) > 0f) {
          shadow_renderer.addToShadowList(state);
        }
      }
      visitAccessories(selectable, state);
    }
  }

  VisualModel getOrCreateVisualModel(Model model) {
    return visualModels.getOrCreate(model);
  }

  int getModelAnimation(Model model) {
    return getOrCreateVisualModel(model) instanceof AnimatedVisualModel avm ? avm.getAnimation() : 0;
  }

  @Nullable String getModelAnimationName(Model model) {
    return getOrCreateVisualModel(model) instanceof AnimatedVisualModel avm ? avm.getAnimationName() : null;
  }

  float getModelAnimationTicks(Model model) {
    return getOrCreateVisualModel(model) instanceof AnimatedVisualModel avm ? avm.getAnimationTicks() : 0f;
  }

  float getVisualOffsetZ(Selectable<?> selectable) {
    return getOrCreateVisualModel(selectable) instanceof SelectableVisualModel<?> svm
        ? svm.getVisualOffsetZ()
        : selectable.getOffsetZ();
  }

  <M extends Model> void visitAccessories(M model, ElementSceneContext<M> parentState) {
    VisualModel visualModel = getOrCreateVisualModel(model);

    if (visualModel instanceof UnitVisualModel unitVisualModel) {
      unitVisualModel.updateStunStars(local_player.getWorld());
    }

    SequencedCollection<Accessory> accessories = visualModel.getAccessories();
    for (Accessory accessory : accessories) {
      if (accessory == visualModel && visualModel instanceof SupplyVisualModel svm && spawningSupplies.contains(svm)) {
        continue;
      }
      if (accessory.isVisible(model, camera)) {
        visitAccessory(accessory, parentState);
      }
    }
  }

  private <M extends Model> void visitAccessory(Accessory accessory, ElementSceneContext<M> parentState) {
    switch (accessory) {
      case EmitterAccessory ea -> {
        Emitter<?> emitter = ea.getEmitter();
        if (emitter != null) {
          updateEmitterWorldPosition(emitter, ea, parentState);
        }
        ea.addEmitters(emitter_queue);
      }
      case StaticAccessory s -> {
        AttachedRenderState state = attached_state_cache.get();
        state.setup(parentState, s);
        state.addToRenderList();
      }
      default -> {
        AttachedRenderState state = attached_state_cache.get();
        state.setup(parentState, accessory);
        state.addToRenderList();
      }
    }
  }

  private <M extends Model> void updateEmitterWorldPosition(
      Emitter<?> emitter, Accessory accessory, ElementSceneContext<M> parentState) {
    parentState.getTransform(emitterTransform);
    float sx =
        (float)
            Math.sqrt(
                emitterTransform.m00() * emitterTransform.m00()
                    + emitterTransform.m01() * emitterTransform.m01()
                    + emitterTransform.m02() * emitterTransform.m02());
    float sy =
        (float)
            Math.sqrt(
                emitterTransform.m10() * emitterTransform.m10()
                    + emitterTransform.m11() * emitterTransform.m11()
                    + emitterTransform.m12() * emitterTransform.m12());
    float sz =
        (float)
            Math.sqrt(
                emitterTransform.m20() * emitterTransform.m20()
                    + emitterTransform.m21() * emitterTransform.m21()
                    + emitterTransform.m22() * emitterTransform.m22());
    if (sx > 0f && sy > 0f && sz > 0f) {
      emitter.scale(sx, sy, sz);
    }
    accessory.getRelativeTransform(emitterTransform, parentState.model);
    emitter.getPosition().set(emitterTransform.m30(), emitterTransform.m31(), emitterTransform.m32());
  }

  @Override
  public float getInterpolatedPositionX(Model model) {
    return transformInterpolator.getPositionX(model, frameAlpha);
  }

  @Override
  public float getInterpolatedPositionY(Model model) {
    return transformInterpolator.getPositionY(model, frameAlpha);
  }

  @Override
  public float getInterpolatedPositionZ(Model model) {
    return transformInterpolator.getPositionZ(model, frameAlpha);
  }

  @Override
  public float getInterpolatedAngle(Model model) {
    return transformInterpolator.getAngle(model, frameAlpha);
  }

  float getVisuallyCorrectHeight(float x_f, float y_f) {
    return local_player.getWorld().getHeightMap().computeInterpolatedHeight(0, x_f, y_f);
  }

  private final ModelVisitor<SupplyModel> supply_model_visitor =
      new WhiteModelVisitor<>() {
        @Override
        public SpriteKey getSpriteKey(ElementSceneContext<SupplyModel> render_state) {
          SupplyModel model = render_state.getModel();
          if (getOrCreateVisualModel(model) instanceof SupplyVisualModel svm) {
            return svm.getSpriteKey();
          }
          return assets.getSupplySprite(model);
        }

        @Override
        public void getTransform(ElementSceneContext<SupplyModel> render_state, Matrix4f dest) {
          SupplyModel model = render_state.getModel();
          if (getOrCreateVisualModel(model) instanceof SupplyVisualModel svm) {
            float offsetZ = svm.getOffsetZ();
            dest.translation(model.getPositionX(), model.getPositionY(), model.getPositionZ() + offsetZ)
                .rotate(svm.getRotation(), 0f, 0f, 1f);

            Color.Linear tint = svm.getSpawnColorTint();
            if (tint != null) {
              render_state.setColor(tint);
            }
          } else {
            dest.translation(model.getPositionX(), model.getPositionY(), model.getPositionZ());
          }
        }
      };

  void visitSupplyModel(final SupplyModel model) {
    ElementSceneContext<SupplyModel> state = getCachedState(supply_model_visitor, model);
    if (!(getOrCreateVisualModel(model) instanceof SupplyVisualModel svm && spawningSupplies.contains(svm))) {
      state.addToRenderList();
    }
    visitAccessories(model, state);
  }

  private final ModelVisitor<RubberSupply> rubber_model_visitor =
      new WhiteModelVisitor<>() {
        @Override
        public SpriteKey getSpriteKey(ElementSceneContext<RubberSupply> render_state) {
          return assets.getChickenSprite();
        }

        @Override
        public void getTransform(ElementSceneContext<RubberSupply> render_state, Matrix4f dest) {
          RubberSupply model = render_state.model;
          float x = getInterpolatedPositionX(model);
          float y = getInterpolatedPositionY(model);
          float z = getVisuallyCorrectHeight(x, y) + model.getOffsetZ();
          float angle = getInterpolatedAngle(model);
          dest.translation(x, y, z).rotate(angle, 0f, 0f, 1f);
        }

        @Override
        public int getAnimation(ElementSceneContext<RubberSupply> render_state) {
          return getModelAnimation(render_state.getModel());
        }

        @Override
        public @Nullable String getAnimationName(ElementSceneContext<RubberSupply> render_state) {
          return getModelAnimationName(render_state.getModel());
        }

        @Override
        public float getAnimationTicks(ElementSceneContext<RubberSupply> render_state) {
          return getModelAnimationTicks(render_state.getModel());
        }
      };

  void visitRubberSupply(final RubberSupply model) {
    ElementSceneContext<RubberSupply> state = getCachedState(rubber_model_visitor, model);
    state.addToRenderList();
    visitAccessories(model, state);
  }

  static Color.Linear resolveSceneryTeamColor(SceneryModel scenery) {
    return switch (scenery) {
      case CaptiveScenery _, GodScenery _, RallyPointScenery _ -> Color.Linear.WHITE;
      case StatueScenery _ -> Color.Linear.TRANSPARENT;
    };
  }

  static Color.Linear resolveSceneryMaskColor(SceneryModel scenery) {
    return switch (scenery) {
      case CaptiveScenery _, GodScenery _ -> Color.Linear.WHITE;
      case RallyPointScenery _, StatueScenery _ -> Color.Linear.TRANSPARENT;
    };
  }

  private final ModelVisitor<SceneryModel> scenery_model_visitor =
      new WhiteModelVisitor<>() {
        @Override
        public SpriteKey getSpriteKey(ElementSceneContext<SceneryModel> render_state) {
          return assets.getScenerySprite(render_state.getModel());
        }

        @Override
        public Color getTeamColor(ElementSceneContext<SceneryModel> render_state) {
          return resolveSceneryTeamColor(render_state.getModel());
        }

        @Override
        public Color getMaskColor(ElementSceneContext<SceneryModel> render_state) {
          return resolveSceneryMaskColor(render_state.getModel());
        }

        @Override
        public int getAnimation(ElementSceneContext<SceneryModel> render_state) {
          return getModelAnimation(render_state.getModel());
        }

        @Override
        public @Nullable String getAnimationName(ElementSceneContext<SceneryModel> render_state) {
          return getModelAnimationName(render_state.getModel());
        }

        @Override
        public float getAnimationTicks(ElementSceneContext<SceneryModel> render_state) {
          return getModelAnimationTicks(render_state.getModel());
        }
      };

  static boolean hasSceneryShadow(SceneryModel scenery) {
    return EntityVisualMetrics.shadowDiameter(scenery) > 0f;
  }

  void visitSceneryModel(final SceneryModel model) {
    ElementSceneContext<SceneryModel> state = getCachedState(scenery_model_visitor, model);
    state.addToRenderList();
    if (hasSceneryShadow(model)) {
      default_shadow_renderer.addToShadowList(state);
    }
  }

  private final ModelVisitor<ThrowingWeapon> weapon_model_visitor =
      new WhiteModelVisitor<>() {
        @Override
        public SpriteKey getSpriteKey(ElementSceneContext<ThrowingWeapon> render_state) {
          ThrowingWeapon model = render_state.getModel();
          Tribe tribe = model.getSrc().getTribe();
          return assets.getWeaponSprite(tribe, model.getWeaponTier());
        }

        @Override
        public void getTransform(ElementSceneContext<ThrowingWeapon> render_state, Matrix4f dest) {
          if (getOrCreateVisualModel(render_state.getModel()) instanceof ThrowingWeaponVisualModel<?> vm) {
            vm.getTransform(dest, RenderState.this);
          }
        }

        @Override
        public Color getTeamColor(ElementSceneContext<ThrowingWeapon> render_state) {
          return playerColors.getColor(render_state.getModel().getSrc().getOwner());
        }
      };

  ModelVisitor<ThrowingWeapon> getWeaponModelVisitor() {
    return weapon_model_visitor;
  }

  public Queue<Emitter<?>> getEmitterQueue() {
    return emitter_queue;
  }

  public Queue<Lightning> getLightningQueue() {
    return lightning_queue;
  }

  public Queue<SonicBlastEffect> getSonicBlastQueue() {
    return sonic_blast_queue;
  }

  public void onLightningStrike(Model model, Target target) {
    if (getOrCreateVisualModel(model) instanceof LightningAccessory la) {
      la.triggerStrike(target);
    }
  }

  public void onSonicBlast(Model model) {
    if (getOrCreateVisualModel(model) instanceof SonicBlastAccessory sba) {
      sba.triggerBlast();
    }
  }

  public void addAccessory(Model model, Accessory accessory) {
    VisualModel vm = getOrCreateVisualModel(model);
    vm.addAccessory(accessory);
  }

  public void onSupplySpawn(SupplyModel supplyModel) {
    if (getOrCreateVisualModel(supplyModel) instanceof SupplyVisualModel svm) {
      new SupplySpawnAnimation(svm);
      spawningSupplies.add(svm);
    }
  }

  public void onModelRemoved(Model model) {
    spawningSupplies.removeIf(svm -> svm.getModel() == model);
    visualModels.detachOrClose(model);
    transformInterpolator.remove(model);
  }

  @Override
  public void close() {
    spawningSupplies.clear();
    visualModels.close();
    transformInterpolator.close();
  }

  /// Reusable {@link Shadowable} adapter avoiding per-frame allocations for supply crack decals.
  private static final class CrackDecalShadowable implements Shadowable {
    private float posX;
    private float posY;
    private float diameter;
    private float opacity;
    private Color.Linear color = Color.Linear.BLACK;
    private float pattern;

    void setup(SupplyModel model, SupplyVisualModel.DecalProperties decal) {
      this.posX = model.getPositionX();
      this.posY = model.getPositionY();
      this.diameter = decal.diameter();
      this.opacity = decal.opacity();
      Color.Linear decalColor = decal.color();
      this.color = decalColor != null ? decalColor : Color.Linear.BLACK;
      this.pattern = decal.pattern();
    }

    @Override
    public float getPositionX() {
      return posX;
    }

    @Override
    public float getPositionY() {
      return posY;
    }

    @Override
    public float getShadowDiameter() {
      return diameter;
    }

    @Override
    public float getShadowOpacity() {
      return opacity;
    }

    @Override
    public Color.Linear getShadowColor() {
      return color;
    }

    @Override
    public float getShadowPattern() {
      return pattern;
    }
  }
}
