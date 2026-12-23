package com.oddlabs.tt.engine.render.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

/// Headless unit tests for {@link GLRenderContext} buffer and VAO binding cache invariants.
@NullMarked
final class GLRenderContextBufferCacheTest {
  private record BindCall(int target, int buffer) {}

  @Test
  void bindBufferDeduplicatesAndRebindsAfterUnbind() {
    List<BindCall> calls = new ArrayList<>();
    try (var context = new GLRenderContext((target, buffer) -> calls.add(new BindCall(target, buffer)), _ -> {})) {
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 7);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 7);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 0);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 7);
    }

    assertEquals(
        List.of(
            new BindCall(GL15.GL_ARRAY_BUFFER, 7),
            new BindCall(GL15.GL_ARRAY_BUFFER, 0),
            new BindCall(GL15.GL_ARRAY_BUFFER, 7)),
        calls);
  }

  @Test
  void bindBufferTracksArrayAndElementTargetsIndependentlyAndPassesThroughOthers() {
    List<BindCall> calls = new ArrayList<>();
    try (var context = new GLRenderContext((target, buffer) -> calls.add(new BindCall(target, buffer)), _ -> {})) {
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 5);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 5);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 5);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 5);
      context.bindBuffer(GL31.GL_UNIFORM_BUFFER, 5);
      context.bindBuffer(GL31.GL_UNIFORM_BUFFER, 5);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 5);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 5);
    }

    assertEquals(
        List.of(
            new BindCall(GL15.GL_ARRAY_BUFFER, 5),
            new BindCall(GL15.GL_ELEMENT_ARRAY_BUFFER, 5),
            new BindCall(GL31.GL_UNIFORM_BUFFER, 5),
            new BindCall(GL31.GL_UNIFORM_BUFFER, 5)),
        calls);
  }

  @Test
  void invalidateBufferEvictsOnlyMatchingHandle() {
    List<BindCall> calls = new ArrayList<>();
    try (var context = new GLRenderContext((target, buffer) -> calls.add(new BindCall(target, buffer)), _ -> {})) {
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 11);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 22);

      context.invalidateBuffer(99);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 11);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 22);

      context.invalidateBuffer(11);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 11);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 22);

      context.invalidateBuffer(22);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 11);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 22);
    }

    assertEquals(
        List.of(
            new BindCall(GL15.GL_ARRAY_BUFFER, 11),
            new BindCall(GL15.GL_ELEMENT_ARRAY_BUFFER, 22),
            new BindCall(GL15.GL_ARRAY_BUFFER, 11),
            new BindCall(GL15.GL_ELEMENT_ARRAY_BUFFER, 22)),
        calls);
  }

  @Test
  void bindVertexArrayInvalidatesElementArrayOnlyAndInvalidateVertexArrayForcesRebind() {
    List<BindCall> bufferCalls = new ArrayList<>();
    List<Integer> vaoCalls = new ArrayList<>();
    try (var context =
        new GLRenderContext((target, buffer) -> bufferCalls.add(new BindCall(target, buffer)), vaoCalls::add)) {
      context.bindVertexArray(1);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 10);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 20);

      context.bindVertexArray(2);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 10);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 20);

      context.bindVertexArray(2);
      context.invalidateVertexArray(2);
      context.bindVertexArray(2);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 10);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 20);
    }

    assertEquals(List.of(1, 2, 2), vaoCalls);
    assertEquals(
        List.of(
            new BindCall(GL15.GL_ARRAY_BUFFER, 10),
            new BindCall(GL15.GL_ELEMENT_ARRAY_BUFFER, 20),
            new BindCall(GL15.GL_ELEMENT_ARRAY_BUFFER, 20),
            new BindCall(GL15.GL_ELEMENT_ARRAY_BUFFER, 20)),
        bufferCalls);
  }

  @Test
  void clearBufferAndVaoCacheForcesRebindOfAllTrackedSlots() {
    List<BindCall> bufferCalls = new ArrayList<>();
    List<Integer> vaoCalls = new ArrayList<>();
    try (var context =
        new GLRenderContext((target, buffer) -> bufferCalls.add(new BindCall(target, buffer)), vaoCalls::add)) {
      context.bindVertexArray(3);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 12);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 34);

      context.clearBufferAndVaoCache();

      context.bindVertexArray(3);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 12);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 34);
    }

    assertEquals(List.of(3, 3), vaoCalls);
    assertEquals(
        List.of(
            new BindCall(GL15.GL_ARRAY_BUFFER, 12),
            new BindCall(GL15.GL_ELEMENT_ARRAY_BUFFER, 34),
            new BindCall(GL15.GL_ARRAY_BUFFER, 12),
            new BindCall(GL15.GL_ELEMENT_ARRAY_BUFFER, 34)),
        bufferCalls);
  }

  @Test
  void validateBufferAndVaoBindingsDetectsTrackedMismatchesAndSkipsUntrackedSlots() {
    try (var context = new GLRenderContext((_, _) -> {}, _ -> {})) {
      assertEquals(
          List.of(),
          context.validateBufferAndVaoBindings(_ -> {
            throw new AssertionError("Untracked slots must not query GL");
          }));

      context.bindVertexArray(4);
      context.bindBuffer(GL15.GL_ARRAY_BUFFER, 15);
      context.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 25);

      assertEquals(
          List.of(),
          context.validateBufferAndVaoBindings(pname ->
              switch (pname) {
                case GL30.GL_VERTEX_ARRAY_BINDING -> 4;
                case GL15.GL_ARRAY_BUFFER_BINDING -> 15;
                case GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING -> 25;
                default -> throw new AssertionError("Unexpected pname: " + pname);
              }));

      List<String> allMismatches = context.validateBufferAndVaoBindings(_ -> 0);
      assertEquals(3, allMismatches.size());
      assertTrue(allMismatches.get(0).contains("Vertex Array Binding Mismatch"));
      assertTrue(allMismatches.get(1).contains("Array Buffer Binding Mismatch"));
      assertTrue(allMismatches.get(2).contains("Element Array Buffer Binding Mismatch"));

      context.bindVertexArray(5);
      List<String> arrayOnly =
          context.validateBufferAndVaoBindings(pname ->
              switch (pname) {
                case GL30.GL_VERTEX_ARRAY_BINDING -> 5;
                case GL15.GL_ARRAY_BUFFER_BINDING -> 0;
                default -> throw new AssertionError("Unexpected pname: " + pname);
              });
      assertEquals(1, arrayOnly.size());
      assertTrue(arrayOnly.getFirst().contains("Array Buffer Binding Mismatch"));
    }
  }
}
