package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.simulation.model.Model;
import com.oddlabs.util.Color;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/// Tracks the specific rendering properties (position, colour, pattern) for an individual world element.
public final class ElementSceneContext<M extends Model> implements ModelState<M> {

  public final SceneContext sceneContext;
  public @Nullable ModelVisitor<M> visitor;
  public @Nullable M model;
  private Color.Linear color = Color.Linear.WHITE;

  public ElementSceneContext(SceneContext sceneContext) {
    this.sceneContext = sceneContext;
  }

  @Override
  public Color.Linear getColor() {
    return color;
  }

  public void setColor(Color.Linear color) {
    this.color = color;
  }

  public void resetColor() {
    this.color = Color.Linear.WHITE;
  }

  @Override
  public @Nullable M getModel() {
    return model;
  }

  @Override
  public Matrix4f getTransform(Matrix4f dest) {
    visitor.getTransform(this, dest);
    return dest;
  }

  @Override
  public int getAnimation() {
    return visitor.getAnimation(this);
  }

  @Override
  public @Nullable String getAnimationName() {
    return visitor.getAnimationName(this);
  }

  @Override
  public float getAnimationTicks() {
    return visitor.getAnimationTicks(this);
  }

  @Override
  public Color getTeamColor() {
    return visitor.getTeamColor(this);
  }

  @Override
  public Color getMaskColor() {
    return visitor.getMaskColor(this);
  }

  @Override
  public Color getSelectionColor() {
    return visitor.getSelectionColor(this);
  }

  @Override
  public VisualPattern getPattern() {
    return visitor.getPattern(this);
  }

  @Override
  public float getNoDetailSize() {
    return visitor.getNoDetailSize(this);
  }

  public void setup(ModelVisitor<M> visitor, M model) {
    this.visitor = visitor;
    this.model = model;
    resetColor();
  }

  public void markDetailPoint() {
    visitor.markDetailPoint(this);
  }

  public void addToRenderList() {
    visitor.addToRenderList(this);
  }

  public SpriteRenderer getRenderer(SpriteKey key) {
    return sceneContext.getRenderQueues().getRenderer(key);
  }

  @Override
  public @Nullable SpriteList getSpriteList() {
    SpriteKey key = visitor.getSpriteKey(this);
    return key != null ? getRenderer(key).getSpriteList() : null;
  }

  @Override
  public float getInterpolatedPositionX() {
    return model != null ? sceneContext.getInterpolatedPositionX(model) : 0f;
  }

  @Override
  public float getInterpolatedPositionY() {
    return model != null ? sceneContext.getInterpolatedPositionY(model) : 0f;
  }
}
