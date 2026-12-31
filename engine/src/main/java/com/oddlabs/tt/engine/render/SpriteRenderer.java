package com.oddlabs.tt.engine.render;

import com.oddlabs.util.Color;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/// Manages the geometry and textures for a single sprite type.
public final class SpriteRenderer {
  private final SpriteList sprite_list;
  private final int tex_index;
  private final List<ModelState<?>> render_list = new ArrayList<>();
  private final List<ModelState<?>> respond_render_list = new ArrayList<>();
  private final Texture texture;
  private final @Nullable Texture team_texture;
  private final @Nullable Texture bump_texture;
  private final @Nullable Texture emissive_texture;
  private final float emissive_strength;
  private final InstancedSpriteRenderer instancedSpriteRenderer;
  private final Matrix4f tempMatrix = new Matrix4f();
  private final InstancedSpriteRenderer.RenderBatch opaqueBatch;
  private final InstancedSpriteRenderer.RenderBatch respondBatch;

  SpriteRenderer(SpriteList sprite_list, int tex_index, InstancedSpriteRenderer instancedSpriteRenderer) {
    this.sprite_list = sprite_list;
    this.tex_index = tex_index;
    this.instancedSpriteRenderer = instancedSpriteRenderer;

    Sprite sprite = sprite_list.getSprite();
    this.texture = sprite.textures[tex_index][Sprite.TEXTURE_NORMAL];
    this.team_texture = sprite.textures[tex_index][Sprite.TEXTURE_TEAM];
    this.bump_texture = sprite.hasBumpMap(tex_index) ? sprite.textures[tex_index][Sprite.TEXTURE_BUMP] : null;
    this.emissive_texture =
        sprite.hasEmissiveMap(tex_index) ? sprite.textures[tex_index][Sprite.TEXTURE_EMISSIVE] : null;
    this.emissive_strength = sprite.getEmissiveStrength(tex_index);
    boolean modulate = sprite.modulateColor();
    boolean blend = modulate || sprite.isAlphaBlended(tex_index);
    boolean culled = sprite.isCulled(tex_index);
    float alphaTestValue = sprite.getAlphaTestValue(tex_index);
    this.opaqueBatch =
        instancedSpriteRenderer.getBatch(
            sprite_list,
            texture,
            team_texture,
            bump_texture,
            emissive_texture,
            emissive_strength,
            culled,
            alphaTestValue,
            false,
            blend,
            !blend,
            true);
    this.respondBatch =
        instancedSpriteRenderer.getBatch(
            sprite_list,
            texture,
            team_texture,
            bump_texture,
            emissive_texture,
            emissive_strength,
            culled,
            alphaTestValue,
            true,
            true,
            false,
            true);
  }

  SpriteRenderer(SpriteList sprite_list, Texture texture, InstancedSpriteRenderer instancedSpriteRenderer) {
    this.sprite_list = sprite_list;
    this.tex_index = 0;
    this.instancedSpriteRenderer = instancedSpriteRenderer;
    this.texture = texture;
    this.team_texture = null;
    this.bump_texture = null;
    this.emissive_texture = null;
    this.emissive_strength = sprite_list.getSprite().getEmissiveStrength();
    boolean modulate = sprite_list.getSprite().modulateColor();
    this.opaqueBatch =
        instancedSpriteRenderer.getBatch(
            sprite_list, texture, team_texture, bump_texture, false, modulate, !modulate, true);
    this.respondBatch =
        instancedSpriteRenderer.getBatch(sprite_list, texture, team_texture, bump_texture, true, true, false, true);
  }

  public int getTextureIndex() {
    return tex_index;
  }

  public SpriteList getSpriteList() {
    return sprite_list;
  }

  public void addToRenderList(ModelState<?> model, boolean respond) {
    if (respond) {
      respond_render_list.add(model);
    } else {
      render_list.add(model);
    }
  }

  public void addOpaqueInstance(Matrix4fc modelMatrix, Color color, Color decalColor) {
    opaqueBatch.addInstance(modelMatrix, color, decalColor);
  }

  void renderAll() {
    if (!render_list.isEmpty()) {
      boolean skeletal = sprite_list.isSkeletal();
      for (ModelState<?> modelState : render_list) {
        RenderTools.draw(modelState.getModel());
        int boneBaseOffset =
            skeletal
                ? instancedSpriteRenderer.getOrEvaluateBoneOffset(
                    sprite_list,
                    sprite_list.resolveAnimationIndex(modelState.getAnimationName(), modelState.getAnimation()),
                    modelState.getAnimationTicks())
                : -1;
        Color maskColor = modelState.getMaskColor();
        opaqueBatch.addInstance(
            boneBaseOffset,
            modelState.getTransform(tempMatrix),
            modelState.getColorR(),
            modelState.getColorG(),
            modelState.getColorB(),
            modelState.getColorA(),
            modelState.getTeamColorR(),
            modelState.getTeamColorG(),
            modelState.getTeamColorB(),
            modelState.getTeamColorA(),
            maskColor);
      }
      render_list.clear();
    }

    if (!respond_render_list.isEmpty()) {
      boolean skeletal = sprite_list.isSkeletal();
      for (ModelState<?> model : respond_render_list) {
        RenderTools.draw(model.getModel());
        int boneBaseOffset =
            skeletal
                ? instancedSpriteRenderer.getOrEvaluateBoneOffset(
                    sprite_list,
                    sprite_list.resolveAnimationIndex(model.getAnimationName(), model.getAnimation()),
                    model.getAnimationTicks())
                : -1;
        Color maskColor = model.getMaskColor();
        respondBatch.addInstance(
            boneBaseOffset,
            model.getTransform(tempMatrix),
            1f,
            1f,
            1f,
            1f,
            model.getTeamColorR(),
            model.getTeamColorG(),
            model.getTeamColorB(),
            model.getTeamColorA(),
            maskColor);
      }
      respond_render_list.clear();
    }
  }

  public void addInstance(
      int animation,
      float animTicks,
      boolean respond,
      boolean blend,
      boolean depthWrite,
      boolean depthTest,
      Matrix4f modelMatrix,
      Color color,
      Color decalColor) {
    instancedSpriteRenderer.add(
        sprite_list,
        animation,
        animTicks,
        texture,
        team_texture,
        bump_texture,
        emissive_texture,
        emissive_strength,
        respond,
        blend,
        depthWrite,
        depthTest,
        modelMatrix,
        color,
        decalColor);
  }
}
