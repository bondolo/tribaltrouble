package com.oddlabs.tt.scenery;

import com.oddlabs.tt.engine.util.Stitcher;
import com.oddlabs.tt.engine.vbo.FloatVBO;
import com.oddlabs.tt.engine.vbo.ShortVBO;
import com.oddlabs.tt.simulation.landscape.HeightMap;
import com.oddlabs.tt.simulation.landscape.LandscapeEnvironment;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;

/// Concentric outer ring mesh connecting the island perimeter to the distant horizon.
public final class ConcentricRingMesh implements AutoCloseable {
  private static final int NUM_WATER_RINGS = 6;
  private static final float START_ANGLE = (float) (Math.PI / 4.0);
  static final float OCEAN_ALPHA_START_WORLD_SCALE = 0.5f;
  static final float OPAQUE_RADIUS_WORLD_SCALE = 1.5f;
  static final float WAVE_ATTENUATION_START_WORLD_SCALE = 0.75f;
  static final float WAVE_ATTENUATION_END_WORLD_SCALE = 2.0f;

  /// Pure-Java mesh geometry, blended/opaque partition, and per-band culling bounds for {@link ConcentricRingMesh}.
  record RingMeshData(
      float[] xyPositions,
      short[] indices,
      int blendedIndexCount,
      int[] bandEndIndexCounts,
      float[] bandOuterChordRadii) {
    BandBounds toBandBounds(int metersPerWorld, float seaLevelMeters) {
      return new BandBounds(
          metersPerWorld, seaLevelMeters, blendedIndexCount, indices.length, bandEndIndexCounts, bandOuterChordRadii);
    }
  }

  /// Per-band cumulative index counts and outer chord radii used for radial horizon culling.
  record BandBounds(
      int metersPerWorld,
      float seaLevelMeters,
      int blendedIndexCount,
      int totalIndexCount,
      int[] bandEndIndexCounts,
      float[] bandOuterChordRadii) {
    int indexCountForRadius(float requiredRadius) {
      for (int i = 0; i < bandOuterChordRadii.length; i++) {
        if (bandOuterChordRadii[i] >= requiredRadius) {
          return Math.max(blendedIndexCount, bandEndIndexCounts[i]);
        }
      }
      return totalIndexCount;
    }
  }

  private final FloatVBO waterVertices;
  private final FloatVBO bottomVertices;
  private final ShortVBO indices;
  private final BandBounds bandBounds;

  public ConcentricRingMesh(LandscapeEnvironment heightMap, float radius, int subdivAxis) {
    RingMeshData data =
        buildMeshData(heightMap.getGridUnitsPerWorld(), heightMap.getMetersPerWorld(), radius, subdivAxis);

    ShortBuffer allIndices = BufferUtils.createShortBuffer(data.indices().length);
    allIndices.put(data.indices()).flip();

    this.indices = new ShortVBO(GL15.GL_STATIC_DRAW, allIndices);
    this.waterVertices = toVBO(data.xyPositions(), heightMap.getSeaLevelMeters());
    this.bottomVertices = toVBO(data.xyPositions(), 0.0f);
    this.bandBounds = data.toBandBounds(heightMap.getMetersPerWorld(), heightMap.getSeaLevelMeters());
  }

  static RingMeshData buildMeshData(int gridUnitsPerWorld, int metersPerWorld, float radius, int subdivAxis) {
    float innerRadius = (float) (metersPerWorld * Math.sqrt(2) / 2);
    float originX = metersPerWorld / 2f;
    float originY = metersPerWorld / 2f;
    float opaqueThreshold = OPAQUE_RADIUS_WORLD_SCALE * metersPerWorld;
    float chordCosine = (float) Math.cos(Math.PI / subdivAxis);

    List<RingStitchVertex[]> verticesStitchList = new ArrayList<>();
    List<ShortBuffer> stitchIndicesList = new ArrayList<>();
    int[] bandEndIndexCounts = new int[NUM_WATER_RINGS];
    float[] bandOuterChordRadii = new float[NUM_WATER_RINGS];
    int numVertices = 0;
    int numIndices = 0;
    int blendedIndexCount = 0;
    boolean opaqueStarted = false;
    float prevBandMinRadius = metersPerWorld * OCEAN_ALPHA_START_WORLD_SCALE;

    RingStitchVertex[] previousVertices = makeLandscapeVertices(gridUnitsPerWorld, metersPerWorld);
    verticesStitchList.add(previousVertices);
    numVertices += previousVertices.length;

    for (int i = 0; i < NUM_WATER_RINGS; i++) {
      float radiusFactor = (float) (i + 1) / NUM_WATER_RINGS;
      float ringRadius = innerRadius + (radius - innerRadius) * radiusFactor * radiusFactor;
      RingStitchVertex[] ringVertices =
          makeDomeVertices(metersPerWorld, subdivAxis, i + 1, numVertices, ringRadius, originX, originY);
      verticesStitchList.add(ringVertices);
      numVertices += ringVertices.length;

      RingStitchVertex[] stitchVertices = new RingStitchVertex[ringVertices.length + previousVertices.length];
      System.arraycopy(previousVertices, 0, stitchVertices, 0, previousVertices.length);
      System.arraycopy(ringVertices, 0, stitchVertices, previousVertices.length, ringVertices.length);

      ShortBuffer stitchIndices = Stitcher.stitch(stitchVertices);
      stitchIndicesList.add(stitchIndices);
      int bandIndexCount = stitchIndices.remaining();
      if (!opaqueStarted && prevBandMinRadius < opaqueThreshold) {
        blendedIndexCount += bandIndexCount;
      } else {
        opaqueStarted = true;
      }
      numIndices += bandIndexCount;
      float outerChordRadius = ringRadius * chordCosine;
      bandEndIndexCounts[i] = numIndices;
      bandOuterChordRadii[i] = outerChordRadius;
      previousVertices = ringVertices;
      prevBandMinRadius = outerChordRadius;
    }

    float[] xyPositions = new float[numVertices * 2];
    int vertexOffset = 0;
    for (RingStitchVertex[] vertices : verticesStitchList) {
      for (RingStitchVertex vertex : vertices) {
        assert vertex.getIndex() == vertexOffset : vertex.getIndex() + " " + vertexOffset;
        xyPositions[vertexOffset * 2] = vertex.x;
        xyPositions[vertexOffset * 2 + 1] = vertex.y;
        vertexOffset++;
      }
    }

    short[] indices = new short[numIndices];
    int indexOffset = 0;
    for (ShortBuffer ind : stitchIndicesList) {
      int count = ind.remaining();
      ind.get(indices, indexOffset, count);
      indexOffset += count;
    }

    return new RingMeshData(xyPositions, indices, blendedIndexCount, bandEndIndexCounts, bandOuterChordRadii);
  }

  private static FloatVBO toVBO(float[] xyPositions, float height) {
    int vertexCount = xyPositions.length / 2;
    FloatBuffer vertexBuffer = BufferUtils.createFloatBuffer(vertexCount * 3);
    for (int i = 0; i < vertexCount; i++) {
      vertexBuffer.put(xyPositions[i * 2]).put(xyPositions[i * 2 + 1]).put(height);
    }
    vertexBuffer.flip();
    return new FloatVBO(GL15.GL_STATIC_DRAW, vertexBuffer);
  }

  private static RingStitchVertex[] makeDomeVertices(
      int metersPerWorld, int subdivAxis, int ringId, int indexOffset, float ringRadius, float originX, float originY) {
    float angleInc = (float) Math.PI * 2 / subdivAxis;
    return IntStream.range(0, subdivAxis)
        .mapToObj(i -> {
          int index = i + indexOffset;
          return new RingStitchVertex(
              metersPerWorld,
              index,
              ringId,
              (float) Math.cos(START_ANGLE + angleInc * i) * ringRadius + originX,
              (float) Math.sin(START_ANGLE + angleInc * i) * ringRadius + originY);
        })
        .toArray(RingStitchVertex[]::new);
  }

  private static RingStitchVertex[] makeLandscapeVertices(int gridUnitsPerWorld, int metersPerWorld) {
    int size = 4 * gridUnitsPerWorld;
    RingStitchVertex[] result = new RingStitchVertex[size];

    int metersPerUnit = HeightMap.METERS_PER_UNIT_GRID;

    for (int i = 0; i < gridUnitsPerWorld; i++) {
      int index = i;
      result[index] = new RingStitchVertex(metersPerWorld, index, 0, 0, i * metersPerUnit);

      index = i + gridUnitsPerWorld;
      result[index] = new RingStitchVertex(metersPerWorld, index, 0, i * metersPerUnit, metersPerWorld);

      index = i + gridUnitsPerWorld * 2;
      result[index] =
          new RingStitchVertex(metersPerWorld, index, 0, metersPerWorld, metersPerWorld - i * metersPerUnit);

      index = i + gridUnitsPerWorld * 3;
      result[index] = new RingStitchVertex(metersPerWorld, index, 0, metersPerWorld - i * metersPerUnit, 0);
    }
    return result;
  }

  FloatVBO waterVertices() {
    return waterVertices;
  }

  FloatVBO bottomVertices() {
    return bottomVertices;
  }

  ShortVBO indices() {
    return indices;
  }

  int blendedIndexCount() {
    return bandBounds.blendedIndexCount();
  }

  int totalIndexCount() {
    return bandBounds.totalIndexCount();
  }

  BandBounds bandBounds() {
    return bandBounds;
  }

  @Override
  public void close() {
    waterVertices.close();
    bottomVertices.close();
    indices.close();
  }

  private static final class RingStitchVertex extends Stitcher.Vertex<RingStitchVertex> {
    private final float x;
    private final float y;
    private final float theta;

    private RingStitchVertex(int metersPerWorld, int index, int side, float x, float y) {
      super(index, side);
      this.x = x;
      this.y = y;
      float halfWorldSize = metersPerWorld * 0.5f;
      this.theta = (float) Math.atan2(y - halfWorldSize, x - halfWorldSize);
    }

    @Override
    public int compareTo(RingStitchVertex other) {
      if (other == this) {
        return 0;
      }
      int cmp = Float.compare(other.theta, theta);
      if (cmp != 0) {
        return cmp;
      }
      return Integer.compare(side, other.side);
    }
  }
}
