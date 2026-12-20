package com.oddlabs.tt.client.resource;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.base.util.ProgressListener;
import com.oddlabs.tt.client.render.SelectableShadowRenderer;
import com.oddlabs.tt.engine.font.ColorGraphemeGenerator;
import com.oddlabs.tt.engine.procedural.GeneratorHalos;
import com.oddlabs.tt.engine.procedural.GeneratorLightning;
import com.oddlabs.tt.engine.procedural.GeneratorPoison;
import com.oddlabs.tt.engine.procedural.GeneratorSmoke;
import com.oddlabs.tt.engine.render.DecalRenderer;
import com.oddlabs.tt.engine.render.EntityVisualMetrics;
import com.oddlabs.tt.engine.render.RenderQueues;
import com.oddlabs.tt.engine.render.ShadowListKey;
import com.oddlabs.tt.engine.render.SpriteKey;
import com.oddlabs.tt.engine.render.SpriteList;
import com.oddlabs.tt.engine.render.Texture;
import com.oddlabs.tt.engine.render.TextureKey;
import com.oddlabs.tt.engine.resource.SpriteFile;
import com.oddlabs.tt.engine.resource.SpriteFileFactory;
import com.oddlabs.tt.engine.resource.TextureFile;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.model.WeaponTier;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.logging.Logger;

/// Loader that registers client-side tribe, effect, and emoji graphics assets and returns immutable asset bundles.
public final class TribalAssetsLoader {
  private static final Logger logger = Logger.getLogger(TribalAssetsLoader.class.getSimpleName());

  private TribalAssetsLoader() {}

  private static AssetRegistry.BuildingVisuals registerBuildingVisuals(
      RenderQueues queues,
      String built_name,
      String halfbuilt_name,
      String start_name,
      float shadow_diameter,
      float no_detail_size) {
    final float ring_mid = 0.445f;
    final float fadeout = 0.002f;
    final float ring_thickness = EntityVisualMetrics.BUILDING_RING_PHYSICAL_THICKNESS / shadow_diameter;
    Supplier<Texture[]> building_shadow_desc =
        new GeneratorHalos(
            DecalRenderer.HALO_LUT_RESOLUTION,
            new float[][] {{0.15f, 0.5f}, {0.5f, 0f}},
            new float[][] {
              {ring_mid - ring_thickness / 2 - fadeout, 0f},
              {ring_mid - ring_thickness / 2, 1f},
              {ring_mid + ring_thickness / 2, 1f},
              {ring_mid + ring_thickness / 2 + fadeout, 0f}
            });
    ShadowListKey<SelectableShadowRenderer> shadow_renderer =
        queues.registerShadowRenderer(
            building_shadow_desc,
            SelectableShadowRenderer.class,
            () -> new SelectableShadowRenderer(building_shadow_desc));
    SpriteFileFactory sprites = queues.spriteFiles();
    SpriteKey builtSprite = queues.register(sprites.standard(built_name));
    SpriteKey halfbuiltSprite = queues.register(sprites.standard(halfbuilt_name));
    SpriteKey startSprite = queues.register(sprites.standard(start_name));

    return new AssetRegistry.BuildingVisuals(
        startSprite, halfbuiltSprite, builtSprite, shadow_renderer, no_detail_size);
  }

  public static AssetRegistry.GameAssets load(RenderQueues queues, Map<EmojiType, SpriteKey> extraEmojis) {
    int num_progress = 23;
    SpriteFileFactory sprites = queues.spriteFiles();
    SpriteFile native_rock_sprite = sprites.standard("natives/rock_resource");
    ProgressListener.progress(1f / num_progress);
    SpriteFile native_wood_sprite = sprites.standard("natives/wood_resource");
    SpriteFile native_rubber_sprite = sprites.standard("natives/rubber_resource");
    ProgressListener.progress(1f / num_progress);

    EnumMap<SupplyType, SpriteKey> nativeCarriedSupplies = new EnumMap<>(SupplyType.class);
    nativeCarriedSupplies.put(SupplyType.WOOD, queues.register(native_wood_sprite));
    nativeCarriedSupplies.put(SupplyType.ROCK, queues.register(native_rock_sprite));
    nativeCarriedSupplies.put(SupplyType.IRON, queues.register(native_rock_sprite, 1));
    nativeCarriedSupplies.put(SupplyType.RUBBER, queues.register(native_rubber_sprite));

    SpriteFile viking_wood_sprite = sprites.standard("vikings/wood_resource");
    SpriteFile viking_rubber_sprite = sprites.standard("vikings/rubber_resource");
    ProgressListener.progress(1f / num_progress);
    SpriteFile viking_rock_sprite = sprites.standard("vikings/rock_resource");
    ProgressListener.progress(1f / num_progress);

    EnumMap<SupplyType, SpriteKey> vikingCarriedSupplies = new EnumMap<>(SupplyType.class);
    vikingCarriedSupplies.put(SupplyType.WOOD, queues.register(viking_wood_sprite));
    vikingCarriedSupplies.put(SupplyType.ROCK, queues.register(viking_rock_sprite));
    vikingCarriedSupplies.put(SupplyType.IRON, queues.register(viking_rock_sprite, 1));
    vikingCarriedSupplies.put(SupplyType.RUBBER, queues.register(viking_rubber_sprite));

    List<TextureKey> smokeTextures = List.of(queues.registerEffectTexture(new GeneratorSmoke(42, 0.6f, 1.0f), 0, 0));

    List<TextureKey> damageSmokeTextures =
        List.of(queues.registerEffectTexture(new GeneratorSmoke(43, 1.0f, 0.5f), 0, 1));

    List<TextureKey> poisonTextures = List.of(queues.registerEffectTexture(new GeneratorPoison(), 0, 2));

    TextureKey lightningTexture = queues.registerTexture(new GeneratorLightning(), 0);

    List<TextureKey> noteTextures = new ArrayList<>(8);
    for (int i = 0; i < 8; i++) {
      noteTextures.add(queues.registerEffectTexture(TextureFile.forEffect("/textures/effects/note" + (i + 1)), 3 + i));
    }

    List<TextureKey> starTextures =
        List.of(queues.registerEffectTexture(TextureFile.forEffect("/textures/effects/star"), 11));

    queues.ensureTextureArray();
    ProgressListener.progress(1f / num_progress);

    EnumMap<BuildingType, AssetRegistry.BuildingVisuals> vikingBuildings = new EnumMap<>(BuildingType.class);
    vikingBuildings.put(
        BuildingType.QUARTERS,
        registerBuildingVisuals(
            queues,
            "vikings/quarters/built",
            "vikings/quarters/halfbuilt",
            "vikings/quarters/start",
            EntityVisualMetrics.building(Tribe.VIKINGS, BuildingType.QUARTERS).shadowDiameter(),
            6f));
    ProgressListener.progress(1f / num_progress);

    vikingBuildings.put(
        BuildingType.ARMORY,
        registerBuildingVisuals(
            queues,
            "vikings/armory/built",
            "vikings/armory/halfbuilt",
            "vikings/armory/start",
            EntityVisualMetrics.building(Tribe.VIKINGS, BuildingType.ARMORY).shadowDiameter(),
            6f));
    ProgressListener.progress(1f / num_progress);

    vikingBuildings.put(
        BuildingType.TOWER,
        registerBuildingVisuals(
            queues,
            "vikings/tower/built",
            "vikings/tower/halfbuilt",
            "vikings/tower/start",
            EntityVisualMetrics.building(Tribe.VIKINGS, BuildingType.TOWER).shadowDiameter(),
            2.5f));
    ProgressListener.progress(1f / num_progress);

    EnumMap<BuildingType, AssetRegistry.BuildingVisuals> nativeBuildings = new EnumMap<>(BuildingType.class);
    nativeBuildings.put(
        BuildingType.QUARTERS,
        registerBuildingVisuals(
            queues,
            "natives/quarters/built",
            "natives/quarters/halfbuilt",
            "natives/quarters/start",
            EntityVisualMetrics.building(Tribe.NATIVES, BuildingType.QUARTERS).shadowDiameter(),
            6f));
    ProgressListener.progress(1f / num_progress);

    nativeBuildings.put(
        BuildingType.ARMORY,
        registerBuildingVisuals(
            queues,
            "natives/armory/built",
            "natives/armory/halfbuilt",
            "natives/armory/start",
            EntityVisualMetrics.building(Tribe.NATIVES, BuildingType.ARMORY).shadowDiameter(),
            6f));
    ProgressListener.progress(1f / num_progress);

    nativeBuildings.put(
        BuildingType.TOWER,
        registerBuildingVisuals(
            queues,
            "natives/tower/built",
            "natives/tower/halfbuilt",
            "natives/tower/start",
            EntityVisualMetrics.building(Tribe.NATIVES, BuildingType.TOWER).shadowDiameter(),
            2.5f));
    ProgressListener.progress(1f / num_progress);
    ProgressListener.progress(1f / num_progress);

    SpriteFile sprite_list_warrior = sprites.standard("vikings/warrior");
    ProgressListener.progress(1f / num_progress);

    SpriteFile sprite_list_chieftain = sprites.standard("vikings/chieftain");
    SpriteFile sprite_list_peon = sprites.standard("vikings/peon");
    ProgressListener.progress(1f / num_progress);

    SpriteFile sprite_list_native_peon = sprites.standard("natives/peon");
    ProgressListener.progress(1f / num_progress);

    SpriteFile sprite_list_native_warrior = sprites.standard("natives/warrior");
    ProgressListener.progress(1f / num_progress);

    SpriteFile sprite_list_native_chieftain = sprites.standard("natives/chieftain");

    SpriteFile viking_warrior_axe = sprites.standard("vikings/axe");
    ProgressListener.progress(1f / num_progress);

    SpriteFile native_warrior_spear = sprites.standard("natives/spear");
    ProgressListener.progress(1f / num_progress);

    EnumMap<WeaponTier, SpriteKey> vikingWeapons = new EnumMap<>(WeaponTier.class);
    vikingWeapons.put(WeaponTier.ROCK, queues.register(viking_warrior_axe, UnitType.WARRIOR_ROCK.getValue()));
    vikingWeapons.put(WeaponTier.IRON, queues.register(viking_warrior_axe, UnitType.WARRIOR_IRON.getValue()));
    vikingWeapons.put(WeaponTier.RUBBER, queues.register(viking_warrior_axe, UnitType.WARRIOR_RUBBER.getValue()));

    EnumMap<WeaponTier, SpriteKey> nativeWeapons = new EnumMap<>(WeaponTier.class);
    nativeWeapons.put(WeaponTier.ROCK, queues.register(native_warrior_spear, UnitType.WARRIOR_ROCK.getValue()));
    nativeWeapons.put(WeaponTier.IRON, queues.register(native_warrior_spear, UnitType.WARRIOR_IRON.getValue()));
    nativeWeapons.put(WeaponTier.RUBBER, queues.register(native_warrior_spear, UnitType.WARRIOR_RUBBER.getValue()));

    ProgressListener.progress(1f / num_progress);

    EnumMap<UnitType, SpriteKey> vikingUnits = new EnumMap<>(UnitType.class);
    vikingUnits.put(UnitType.WARRIOR_ROCK, queues.register(sprite_list_warrior, UnitType.WARRIOR_ROCK.getValue()));
    vikingUnits.put(UnitType.WARRIOR_IRON, queues.register(sprite_list_warrior, UnitType.WARRIOR_IRON.getValue()));
    vikingUnits.put(UnitType.WARRIOR_RUBBER, queues.register(sprite_list_warrior, UnitType.WARRIOR_RUBBER.getValue()));
    vikingUnits.put(UnitType.PEON, queues.register(sprite_list_peon));
    vikingUnits.put(UnitType.CHIEFTAIN, queues.register(sprite_list_chieftain));

    EnumMap<UnitType, SpriteKey> nativeUnits = new EnumMap<>(UnitType.class);
    nativeUnits.put(
        UnitType.WARRIOR_ROCK, queues.register(sprite_list_native_warrior, UnitType.WARRIOR_ROCK.getValue()));
    nativeUnits.put(
        UnitType.WARRIOR_IRON, queues.register(sprite_list_native_warrior, UnitType.WARRIOR_IRON.getValue()));
    nativeUnits.put(
        UnitType.WARRIOR_RUBBER, queues.register(sprite_list_native_warrior, UnitType.WARRIOR_RUBBER.getValue()));
    nativeUnits.put(UnitType.PEON, queues.register(sprite_list_native_peon));
    nativeUnits.put(UnitType.CHIEFTAIN, queues.register(sprite_list_native_chieftain));

    ProgressListener.progress(1f / num_progress);
    SpriteKey nativeRallyPoint = queues.register(sprites.standard("natives/rally_point"));
    SpriteKey vikingRallyPoint = queues.register(sprites.standard("vikings/rally_point"));

    List<SpriteKey> woodFragments =
        List.of(
            queues.register(sprites.standard("misc/wood_2"), 0),
            queues.register(sprites.standard("misc/wood_3")),
            queues.register(sprites.standard("misc/wood_4")),
            queues.register(sprites.standard("misc/wood_5")));

    List<SpriteKey> treasures =
        List.of(
            queues.register(sprites.standard("misc/icon")),
            queues.register(sprites.standard("misc/treasure_1")),
            queues.register(sprites.standard("misc/treasure_2")),
            queues.register(sprites.standard("misc/treasure_3")),
            queues.register(sprites.standard("misc/treasure_4")),
            queues.register(sprites.standard("misc/treasure_5")));

    logger.info("RaceData: beginning emoji sprite registration");
    SpriteKey gravestoneEmojiSprite =
        queues.registerDynamicSprite(
            SpriteList.getQuadInstance(), queues.registerTexture(new ColorGraphemeGenerator("🪦"), 0));
    List<SpriteKey> chickenEmojiSprites =
        "🐓🥚🐣🌽🐛"
            .codePoints()
            .mapToObj(ColorGraphemeGenerator::new)
            .map(tg -> queues.registerTexture(tg, 0))
            .map(tk -> queues.registerDynamicSprite(SpriteList.getQuadInstance(), tk))
            .toList();
    SpriteKey sawEmojiSprite =
        queues.registerDynamicSprite(
            SpriteList.getQuadInstance(), queues.registerTexture(new ColorGraphemeGenerator("🪚"), 0));
    SpriteKey hammerEmojiSprite =
        queues.registerDynamicSprite(
            SpriteList.getQuadInstance(), queues.registerTexture(new ColorGraphemeGenerator("🔨"), 0));

    EnumMap<EmojiType, SpriteKey> emojisMap = new EnumMap<>(EmojiType.class);
    emojisMap.putAll(extraEmojis);
    emojisMap.put(EmojiType.GRAVESTONE, gravestoneEmojiSprite);
    emojisMap.put(EmojiType.REPAIR_SAW, sawEmojiSprite);
    emojisMap.put(EmojiType.REPAIR_HAMMER, hammerEmojiSprite);

    EnumMap<Tribe, AssetRegistry.TribalVisuals> tribes = new EnumMap<>(Tribe.class);
    tribes.put(
        Tribe.VIKINGS,
        new AssetRegistry.TribalVisuals(
            vikingUnits, vikingBuildings, vikingWeapons, vikingCarriedSupplies, vikingRallyPoint));
    tribes.put(
        Tribe.NATIVES,
        new AssetRegistry.TribalVisuals(
            nativeUnits, nativeBuildings, nativeWeapons, nativeCarriedSupplies, nativeRallyPoint));

    var effects =
        new AssetRegistry.EffectAssets(
            smokeTextures,
            damageSmokeTextures,
            poisonTextures,
            lightningTexture,
            noteTextures,
            starTextures,
            woodFragments);
    var emojis = new AssetRegistry.EmojiAssets(emojisMap, chickenEmojiSprites);

    ProgressListener.progress(1f / num_progress);
    ProgressListener.progress(1f / num_progress);
    return new AssetRegistry.GameAssets(tribes, effects, treasures, emojis);
  }
}
