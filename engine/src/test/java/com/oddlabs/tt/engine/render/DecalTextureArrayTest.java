package com.oddlabs.tt.engine.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.oddlabs.tt.engine.image.GLImage;
import com.oddlabs.tt.engine.image.GLIntImage;
import com.oddlabs.tt.engine.render.state.RenderContext;
import com.oddlabs.util.DXTImage;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/// Verifies lazy layer assignment, resizing, GL unit guarding, validation, and disposal in {@link DecalTextureArray}.
@NullMarked
final class DecalTextureArrayTest {

  private static final class TestSourceTexture extends Texture {
    TestSourceTexture(int width, int height) {
      super(width, height);
    }
  }

  private static final class FakeArrayTexture extends Texture {
    private final int handle;
    private int closeCount;

    FakeArrayTexture(int width, int height, int handle) {
      super(width, height);
      this.handle = handle;
    }

    @Override
    public int getHandle() {
      return handle;
    }

    @Override
    public int getTarget() {
      return GL30.GL_TEXTURE_2D_ARRAY;
    }

    @Override
    public void close() {
      closeCount++;
      super.close();
    }

    int closeCount() {
      return closeCount;
    }
  }

  private record BuildCall(int width, int height, Map<Integer, GLImage[]> sources, FakeArrayTexture texture) {}

  private static RenderContext recordingContext(List<String> events) {
    return (RenderContext)
        Proxy.newProxyInstance(
            RenderContext.class.getClassLoader(),
            new Class<?>[] {RenderContext.class},
            (_, method, args) -> {
              switch (method.getName()) {
                case "setActiveTexture" -> events.add("setActiveTexture(" + args[0] + ")");
                case "setTexture" -> {
                  int unit = (int) args[0];
                  if (args.length == 2 && args[1] instanceof Texture texture) {
                    events.add("setTexture(" + unit + ", " + texture.getHandle() + ", " + texture.getTarget() + ")");
                  } else if (args.length == 2 && args[1] == null) {
                    events.add("setTexture(" + unit + ", 0, " + GL11.GL_TEXTURE_2D + ")");
                  } else if (args.length == 2 && args[1] instanceof Integer handle) {
                    events.add("setTexture(" + unit + ", " + handle + ", " + GL11.GL_TEXTURE_2D + ")");
                  } else if (args.length == 3) {
                    events.add("setTexture(" + unit + ", " + args[1] + ", " + args[2] + ")");
                  }
                }
                default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
              }
              return null;
            });
  }

  private static Texture sourceWithMipmaps(int width, int height) {
    TestSourceTexture texture = new TestSourceTexture(width, height);
    texture.setSourceMipmaps(new GLImage[] {new GLIntImage(width, height, GL11.GL_RGBA)});
    return texture;
  }

  @Test
  void assignsStableLayersByTextureIdentityAndSkipsSteadyStateRebuild() {
    List<BuildCall> builds = new ArrayList<>();
    List<String> events = new ArrayList<>();
    RenderContext context = recordingContext(events);

    try (DecalTextureArray pool =
        new DecalTextureArray(
            2,
            (width, height, sources) -> {
              FakeArrayTexture array = new FakeArrayTexture(width, height, 100 + builds.size());
              builds.add(new BuildCall(width, height, new HashMap<>(sources), array));
              return array;
            })) {
      Texture first = sourceWithMipmaps(256, 1);
      Texture second = sourceWithMipmaps(256, 1);

      assertEquals(0, pool.getOrAssignLayer(first));
      assertEquals(1, pool.getOrAssignLayer(second));
      assertEquals(0, pool.getOrAssignLayer(first));
      assertEquals(1, pool.getOrAssignLayer(second));

      pool.bind(context);
      assertEquals(1, builds.size());
      assertEquals(2, builds.getFirst().sources().size());

      pool.bind(context);
      assertEquals(1, builds.size());
    }
  }

  @Test
  void radialLutPoolPreservesRectangular256x1Dimensions() {
    List<BuildCall> builds = new ArrayList<>();
    RenderContext context = recordingContext(new ArrayList<>());

    try (DecalTextureArray pool =
        new DecalTextureArray(
            2,
            (width, height, sources) -> {
              FakeArrayTexture array = new FakeArrayTexture(width, height, 200);
              builds.add(new BuildCall(width, height, new HashMap<>(sources), array));
              return array;
            })) {
      Texture halo = sourceWithMipmaps(256, 1);
      Texture ring = sourceWithMipmaps(256, 1);

      assertEquals(0, pool.getOrAssignLayer(halo));
      assertEquals(1, pool.getOrAssignLayer(ring));
      pool.bind(context);

      assertEquals(1, builds.size());
      assertEquals(256, builds.getFirst().width());
      assertEquals(1, builds.getFirst().height());
      assertEquals(2, builds.getFirst().sources().size());
    }
  }

  @Test
  void decalPoolResizesFrom16x16To128x128ClosingPriorArrayAndPreservingSources() {
    List<BuildCall> builds = new ArrayList<>();
    RenderContext context = recordingContext(new ArrayList<>());

    try (DecalTextureArray pool =
        new DecalTextureArray(
            3,
            (width, height, sources) -> {
              FakeArrayTexture array = new FakeArrayTexture(width, height, 300 + builds.size());
              builds.add(new BuildCall(width, height, new HashMap<>(sources), array));
              return array;
            })) {
      Texture siteMarker = sourceWithMipmaps(16, 16);
      Texture crack = sourceWithMipmaps(128, 128);
      GLImage[] siteMips = siteMarker.getSourceMipmaps();
      GLImage[] crackMips = crack.getSourceMipmaps();

      assertEquals(0, pool.getOrAssignLayer(siteMarker));
      pool.bind(context);
      assertEquals(1, builds.size());
      assertEquals(16, builds.getFirst().width());
      assertEquals(16, builds.getFirst().height());
      assertEquals(1, builds.getFirst().sources().size());
      assertEquals(0, builds.getFirst().texture().closeCount());

      assertEquals(1, pool.getOrAssignLayer(crack));
      pool.bind(context);
      assertEquals(2, builds.size());
      assertEquals(1, builds.getFirst().texture().closeCount());
      assertEquals(128, builds.get(1).width());
      assertEquals(128, builds.get(1).height());
      assertEquals(2, builds.get(1).sources().size());
      assertSame(siteMips, builds.get(1).sources().get(0));
      assertSame(crackMips, builds.get(1).sources().get(1));
    }
  }

  @Test
  void roundsNonPowerOfTwoDimensionsUp() {
    List<BuildCall> builds = new ArrayList<>();
    RenderContext context = recordingContext(new ArrayList<>());

    try (DecalTextureArray pool =
        new DecalTextureArray(
            3,
            (width, height, sources) -> {
              FakeArrayTexture array = new FakeArrayTexture(width, height, 400);
              builds.add(new BuildCall(width, height, new HashMap<>(sources), array));
              return array;
            })) {
      pool.getOrAssignLayer(sourceWithMipmaps(19, 33));
      pool.bind(context);

      assertEquals(1, builds.size());
      assertEquals(32, builds.getFirst().width());
      assertEquals(64, builds.getFirst().height());
    }
  }

  @Test
  void emptyPoolBindsZeroArrayWithoutCallingFactory() {
    int[] buildCount = {0};
    List<String> events = new ArrayList<>();
    RenderContext context = recordingContext(events);

    try (DecalTextureArray pool =
        new DecalTextureArray(
            2,
            (width, height, _) -> {
              buildCount[0]++;
              return new FakeArrayTexture(width, height, 500);
            })) {
      pool.bind(context);
    }

    assertEquals(0, buildCount[0]);
    assertEquals(List.of("setTexture(2, 0, " + GL30.GL_TEXTURE_2D_ARRAY + ")"), events);
  }

  @Test
  void rebuildSetsTextureAndActiveUnitBeforeFactoryBuild() {
    List<String> events = new ArrayList<>();
    RenderContext context = recordingContext(events);

    try (DecalTextureArray pool =
        new DecalTextureArray(
            3,
            (width, height, _) -> {
              events.add("factory.build(" + width + "x" + height + ")");
              return new FakeArrayTexture(width, height, 600);
            })) {
      pool.getOrAssignLayer(sourceWithMipmaps(16, 16));
      pool.bind(context);
    }

    assertEquals(
        List.of(
            "setTexture(3, 0, " + GL30.GL_TEXTURE_2D_ARRAY + ")",
            "setActiveTexture(3)",
            "factory.build(16x16)",
            "setTexture(3, 600, " + GL30.GL_TEXTURE_2D_ARRAY + ")"),
        events);
  }

  @Test
  void rejectsMissingEmptyOrCompressedSources() {
    try (DecalTextureArray pool =
        new DecalTextureArray(2, (width, height, _) -> new FakeArrayTexture(width, height, 700))) {
      TestSourceTexture missing = new TestSourceTexture(16, 16);
      assertThrows(IllegalArgumentException.class, () -> pool.getOrAssignLayer(missing));

      TestSourceTexture empty = new TestSourceTexture(16, 16);
      empty.setSourceMipmaps(new GLImage[0]);
      assertThrows(IllegalArgumentException.class, () -> pool.getOrAssignLayer(empty));

      TestSourceTexture nullEntry = new TestSourceTexture(16, 16);
      nullEntry.setSourceMipmaps(new GLImage[] {null});
      assertThrows(IllegalArgumentException.class, () -> pool.getOrAssignLayer(nullEntry));

      TestSourceTexture compressed = new TestSourceTexture(4, 4);
      compressed.setSourceDXT(new DXTImage((short) 4, (short) 4, DXTImage.FOURCC_DXT5, new byte[][] {new byte[16]}));
      assertThrows(IllegalArgumentException.class, () -> pool.getOrAssignLayer(compressed));
    }
  }

  @Test
  void closeDisposesArrayIsIdempotentAndResetsState() {
    List<FakeArrayTexture> created = new ArrayList<>();
    RenderContext context = recordingContext(new ArrayList<>());

    DecalTextureArray pool =
        new DecalTextureArray(
            2,
            (width, height, _) -> {
              FakeArrayTexture array = new FakeArrayTexture(width, height, 800 + created.size());
              created.add(array);
              return array;
            });

    Texture first = sourceWithMipmaps(256, 1);
    assertEquals(0, pool.getOrAssignLayer(first));
    pool.bind(context);
    assertEquals(1, created.size());
    assertEquals(0, created.getFirst().closeCount());

    pool.close();
    assertEquals(1, created.getFirst().closeCount());

    pool.close();
    assertEquals(1, created.getFirst().closeCount());

    List<String> events = new ArrayList<>();
    pool.bind(recordingContext(events));
    assertEquals(List.of("setTexture(2, 0, " + GL30.GL_TEXTURE_2D_ARRAY + ")"), events);
    assertEquals(1, created.size());

    assertEquals(0, pool.getOrAssignLayer(first));
    pool.bind(context);
    assertEquals(2, created.size());
    pool.close();
    assertEquals(1, created.get(1).closeCount());
  }
}
