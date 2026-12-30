package com.oddlabs.tt.engine.render;

import com.oddlabs.tt.simulation.model.Model;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/// An accessory that is logically attached to a {@link Model}. These accessories do not exist independently in the
/// world quadtree and instead share the lifecycle and visibility context of their parent.
public sealed interface Accessory extends AutoCloseable permits StaticAccessory, AnimatedAccessory {
  /// {@return The sprite to render, or null if this accessory is rendered via other means (e.g. emitters).}
  @Nullable default SpriteKey getSpriteRenderer() {
    return null;
  }

  boolean isVisible(Model parent, CameraState camera);

  default boolean isExpired() {
    return false;
  }

  /// {@return animation index.}
  default int getAnimation() {
    return 0;
  }

  /// {@return animation index for the attached state relative to its parent state.}
  default int getAnimation(ModelState<?> parentState) {
    return getAnimation();
  }

  /// {@return semantic animation clip name for the attached state, or null when static or index-only.}
  default @Nullable String getAnimationName(ModelState<?> parentState) {
    return null;
  }

  default float getAnimationTicks(ModelState<?> parentState) {
    return parentState.getAnimationTicks();
  }

  /// {@return whether this accessory should inherit and output the parent's team color in stencil masks.}
  default boolean hasTeamColor() {
    return true;
  }

  default void getRelativeTransform(Matrix4f dest, @Nullable Model parent) {}

  default void getRelativeTransform(Matrix4f dest, ModelState<?> parentState) {
    getRelativeTransform(dest, parentState.getModel());
  }

  @Override
  default void close() {}
}
