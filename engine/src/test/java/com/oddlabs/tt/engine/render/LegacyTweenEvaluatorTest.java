package com.oddlabs.tt.engine.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.oddlabs.geometry.AnimationInfo;
import org.joml.Matrix4f;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Unit tests for {@link SpriteList.LegacyTweenEvaluator} frame wrapping, clamping, and 3x4 bone matrix interpolation.
@NullMarked
final class LegacyTweenEvaluatorTest {

  @Test
  void resolvesFrameIndexForLoopAndPlainAnimations() {
    assertEquals(0, SpriteList.LegacyTweenEvaluator.resolveFrameIndex(0, 4, AnimationInfo.AnimationType.LOOP));
    assertEquals(3, SpriteList.LegacyTweenEvaluator.resolveFrameIndex(3, 4, AnimationInfo.AnimationType.LOOP));
    assertEquals(0, SpriteList.LegacyTweenEvaluator.resolveFrameIndex(4, 4, AnimationInfo.AnimationType.LOOP));
    assertEquals(1, SpriteList.LegacyTweenEvaluator.resolveFrameIndex(5, 4, AnimationInfo.AnimationType.LOOP));

    assertEquals(0, SpriteList.LegacyTweenEvaluator.resolveFrameIndex(0, 4, AnimationInfo.AnimationType.PLAIN));
    assertEquals(3, SpriteList.LegacyTweenEvaluator.resolveFrameIndex(3, 4, AnimationInfo.AnimationType.PLAIN));
    assertEquals(3, SpriteList.LegacyTweenEvaluator.resolveFrameIndex(4, 4, AnimationInfo.AnimationType.PLAIN));
    assertEquals(3, SpriteList.LegacyTweenEvaluator.resolveFrameIndex(9, 4, AnimationInfo.AnimationType.PLAIN));
  }

  @Test
  void interpolatesRowMajorBoneMatrixIntoColumnMajorMatrix4f() {
    float[] frame1 = new float[24];
    float[] frame2 = new float[24];
    // Bone index 1 at offset 12: identity in frame1, translated/scaled in frame2.
    int off = SpriteList.LegacyTweenEvaluator.FLOATS_PER_BONE_MATRIX;
    frame1[off] = 1.0f;
    frame1[off + 5] = 1.0f;
    frame1[off + 10] = 1.0f;

    frame2[off] = 3.0f;
    frame2[off + 3] = 4.0f;
    frame2[off + 5] = 5.0f;
    frame2[off + 7] = 8.0f;
    frame2[off + 10] = 1.0f;
    frame2[off + 11] = -12.0f;

    Matrix4f out = new Matrix4f();

    SpriteList.LegacyTweenEvaluator.interpolateBoneMatrix(frame1, frame2, 1, 0.0f, out);
    assertEquals(new Matrix4f(), out);

    SpriteList.LegacyTweenEvaluator.interpolateBoneMatrix(frame1, frame2, 1, 0.25f, out);
    assertEquals(1.5f, out.m00(), 1e-6f);
    assertEquals(2.0f, out.m11(), 1e-6f);
    assertEquals(1.0f, out.m22(), 1e-6f);
    assertEquals(1.0f, out.m30(), 1e-6f);
    assertEquals(2.0f, out.m31(), 1e-6f);
    assertEquals(-3.0f, out.m32(), 1e-6f);
    assertEquals(1.0f, out.m33(), 1e-6f);

    SpriteList.LegacyTweenEvaluator.interpolateBoneMatrix(frame1, frame2, 1, 1.0f, out);
    assertEquals(3.0f, out.m00(), 1e-6f);
    assertEquals(5.0f, out.m11(), 1e-6f);
    assertEquals(1.0f, out.m22(), 1e-6f);
    assertEquals(4.0f, out.m30(), 1e-6f);
    assertEquals(8.0f, out.m31(), 1e-6f);
    assertEquals(-12.0f, out.m32(), 1e-6f);
    assertEquals(1.0f, out.m33(), 1e-6f);
  }

  @Test
  void growsScratchBonesWithoutDroppingExistingEntries() {
    Matrix4f[] initial = new Matrix4f[48];
    for (int i = 0; i < initial.length; i++) {
      initial[i] = new Matrix4f().translation(i, 0.0f, 0.0f);
    }

    assertSame(initial, InstancedSpriteRenderer.growScratchBones(initial, 48));
    assertSame(initial, InstancedSpriteRenderer.growScratchBones(initial, 12));

    Matrix4f[] grown64 = InstancedSpriteRenderer.growScratchBones(initial, 64);
    assertEquals(96, grown64.length);
    for (int i = 0; i < grown64.length; i++) {
      assertNotNull(grown64[i]);
    }
    assertEquals(47.0f, grown64[47].m30(), 1e-6f);

    Matrix4f[] grown256 = InstancedSpriteRenderer.growScratchBones(grown64, 256);
    assertEquals(256, grown256.length);
    assertNotNull(grown256[255]);
  }
}
