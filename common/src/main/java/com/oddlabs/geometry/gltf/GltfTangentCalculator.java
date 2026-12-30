package com.oddlabs.geometry.gltf;

import org.joml.Vector3f;
import org.joml.Vector3fc;

/// Computes MikkTSpace-compatible `vec4(tx, ty, tz, handedness)` tangents for indexed `.glb` meshes that omit the
/// optional `TANGENT` vertex attribute.
final class GltfTangentCalculator {
  private static final float DET_EPSILON = 1e-8f;
  private static final float LEN_SQ_EPSILON = 1e-12f;

  private GltfTangentCalculator() {}

  static float[] generate(int vertexCount, short[] indices, float[] vertices, float[] normals, float[] uvs) {
    Vector3f[] sumT = new Vector3f[vertexCount];
    Vector3f[] sumB = new Vector3f[vertexCount];
    for (int i = 0; i < vertexCount; i++) {
      sumT[i] = new Vector3f();
      sumB[i] = new Vector3f();
    }

    Vector3f p0 = new Vector3f();
    Vector3f p1 = new Vector3f();
    Vector3f p2 = new Vector3f();
    Vector3f e1 = new Vector3f();
    Vector3f e2 = new Vector3f();
    Vector3f e12 = new Vector3f();
    Vector3f negE1 = new Vector3f();
    Vector3f negE2 = new Vector3f();
    Vector3f negE12 = new Vector3f();
    Vector3f t = new Vector3f();
    Vector3f b = new Vector3f();

    int triCount = indices.length / 3;
    for (int tri = 0; tri < triCount; tri++) {
      int i0 = Short.toUnsignedInt(indices[tri * 3]);
      int i1 = Short.toUnsignedInt(indices[tri * 3 + 1]);
      int i2 = Short.toUnsignedInt(indices[tri * 3 + 2]);

      p0.set(vertices[i0 * 3], vertices[i0 * 3 + 1], vertices[i0 * 3 + 2]);
      p1.set(vertices[i1 * 3], vertices[i1 * 3 + 1], vertices[i1 * 3 + 2]);
      p2.set(vertices[i2 * 3], vertices[i2 * 3 + 1], vertices[i2 * 3 + 2]);
      p1.sub(p0, e1);
      p2.sub(p0, e2);

      float u0 = uvs[i0 * 2];
      float v0 = uvs[i0 * 2 + 1];
      float du1 = uvs[i1 * 2] - u0;
      float dv1 = uvs[i1 * 2 + 1] - v0;
      float du2 = uvs[i2 * 2] - u0;
      float dv2 = uvs[i2 * 2 + 1] - v0;

      float det = du1 * dv2 - dv1 * du2;
      if (Math.abs(det) <= DET_EPSILON) {
        continue;
      }
      float invDet = 1.0f / det;
      t.set(e1).mul(dv2).fma(-dv1, e2).mul(invDet);
      if (t.lengthSquared() > LEN_SQ_EPSILON) {
        t.normalize();
      }
      b.set(e2).mul(du1).fma(-du2, e1).mul(invDet);
      if (b.lengthSquared() > LEN_SQ_EPSILON) {
        b.normalize();
      }

      p2.sub(p1, e12);
      e1.negate(negE1);
      e2.negate(negE2);
      e12.negate(negE12);

      float w0 = cornerAngle(e1, e2);
      float w1 = cornerAngle(negE1, e12);
      float w2 = cornerAngle(negE2, negE12);
      sumT[i0].fma(w0, t);
      sumB[i0].fma(w0, b);
      sumT[i1].fma(w1, t);
      sumB[i1].fma(w1, b);
      sumT[i2].fma(w2, t);
      sumB[i2].fma(w2, b);
    }

    Vector3f n = new Vector3f();
    Vector3f ot = new Vector3f();
    Vector3f cross = new Vector3f();
    Vector3f axis = new Vector3f();
    float[] tangents = new float[vertexCount * 4];
    for (int i = 0; i < vertexCount; i++) {
      n.set(normals[i * 3], normals[i * 3 + 1], normals[i * 3 + 2]);
      ot.set(sumT[i]).fma(-n.dot(sumT[i]), n);

      float outW;
      if (ot.lengthSquared() > LEN_SQ_EPSILON) {
        ot.normalize();
        outW = n.cross(ot, cross).dot(sumB[i]) < 0.0f ? -1.0f : 1.0f;
      } else {
        float ay = Math.abs(n.z) < 0.999f ? 0.0f : 1.0f;
        float az = Math.abs(n.z) < 0.999f ? 1.0f : 0.0f;
        axis.set(0.0f, ay, az);
        axis.cross(n, ot).normalize();
        outW = 1.0f;
      }

      int base = i * 4;
      tangents[base] = ot.x;
      tangents[base + 1] = ot.y;
      tangents[base + 2] = ot.z;
      tangents[base + 3] = outW;
    }
    return tangents;
  }

  private static float cornerAngle(Vector3fc a, Vector3fc b) {
    if (a.lengthSquared() <= LEN_SQ_EPSILON || b.lengthSquared() <= LEN_SQ_EPSILON) {
      return 1.0f;
    }
    return a.angle(b);
  }
}
