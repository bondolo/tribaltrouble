package com.oddlabs.geometry.gltf;

import com.oddlabs.util.SerdeMappers;
import io.micronaut.serde.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/// Reflection-free Micronaut Serde and {@link ByteBuffer} decoder and runtime `.glb` packer for standard glTF 2.0
/// (`.gltf` and `.glb`) 3D assets.
public final class GltfLoader {
  private static final int GLB_MAGIC = 0x46546C67;
  private static final int GLB_VERSION = 2;
  private static final int GLB_HEADER_BYTES = 12;
  private static final int CHUNK_HEADER_BYTES = 8;
  private static final int CHUNK_TYPE_JSON = 0x4E4F534A;
  private static final int CHUNK_TYPE_BIN = 0x004E4942;

  private static final int COMPONENT_UNSIGNED_BYTE = 5121;
  private static final int COMPONENT_UNSIGNED_SHORT = 5123;
  private static final int COMPONENT_UNSIGNED_INT = 5125;
  private static final int COMPONENT_FLOAT = 5126;

  private static final int TRIANGLES_MODE = 4;
  private static final int MAX_VERTICES_USHORT = 65535;
  private static final int MAX_BONES = 255;
  private static final int BONES_PER_VERTEX = 4;
  private static final float DEFAULT_ALPHA_CUTOFF = 0.5f;
  private static final String DATA_URI_BASE64_MARKER = ";base64,";

  /// Right-handed cyclic basis permutation converting standard glTF 2.0 (`+Z` forward, `+Y` up, `+X` left) to Tribal
  /// Trouble Z-up world space (`+X` forward, `+Y` left, `+Z` up): `(x_tt, y_tt, z_tt) = (z_gltf, x_gltf, y_gltf)`.
  private static final Matrix4fc GLTF_TO_TT =
      new Matrix4f(0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f);

  private static final Matrix4fc TT_TO_GLTF = new Matrix4f(GLTF_TO_TT).transpose();

  private static final ObjectMapper MAPPER = SerdeMappers.strictJsonMapper();

  private GltfLoader() {}

  private record ParsedContainer(GltfJson.Document document, ByteBuffer[] buffers) {}

  /// Pre-read external `.bin` buffer file paired with its in-memory bytes.
  public record ExternalBuffer(Path path, byte[] bytes) {}

  /// Pre-read glTF 2.0 source container avoiding duplicate disk reads and JSON parses during incremental baking.
  public static final class GltfSource {
    private final Path sourcePath;
    private final byte[] rawBytes;
    private final GltfJson.@Nullable Document parsedJsonDoc;
    private final List<ExternalBuffer> externalBuffers;
    private final Map<Path, byte[]> externalBytesByPath;

    private GltfSource(
        Path sourcePath,
        byte[] rawBytes,
        GltfJson.@Nullable Document parsedJsonDoc,
        List<ExternalBuffer> externalBuffers,
        Map<Path, byte[]> externalBytesByPath) {
      this.sourcePath = sourcePath;
      this.rawBytes = rawBytes;
      this.parsedJsonDoc = parsedJsonDoc;
      this.externalBuffers = externalBuffers;
      this.externalBytesByPath = externalBytesByPath;
    }

    public Path sourcePath() {
      return sourcePath;
    }

    public byte[] rawBytes() {
      return rawBytes;
    }

    public List<ExternalBuffer> externalBuffers() {
      return externalBuffers;
    }
  }

  /// Decoded Z-up glTF 2.0 asset paired with its stripped runtime `.glb` binary payload.
  public record CompiledGltf(GltfAsset asset, byte[] runtimeGlbBytes) {}

  /// Reads and validates a `.gltf` (with external `.bin` or `data:` buffers) or `.glb` file from `path`.
  public static GltfAsset read(Path path) throws IOException {
    byte[] rawBytes = Files.readAllBytes(path);
    ParsedContainer container = parseContainer(rawBytes, path.getParent(), null, null, path.toString());
    return decodeDocument(container.document(), container.buffers(), path.toString());
  }

  /// Reads and validates an in-memory `.glb` stream into Z-up Tribal Trouble geometry, materials, and scene graph.
  public static GltfAsset read(InputStream in, String sourceName) throws IOException {
    return read(in.readAllBytes(), sourceName);
  }

  /// Reads and validates an in-memory `.glb` or self-contained (`data:`-URI) `.gltf` byte buffer.
  public static GltfAsset read(byte[] rawBytes, String sourceName) throws IOException {
    ParsedContainer container = parseContainer(rawBytes, null, null, null, sourceName);
    return decodeDocument(container.document(), container.buffers(), sourceName);
  }

  /// Pre-reads a `.gltf` (including external `.bin` buffers) or `.glb` source once so callers can hash and compile it
  /// without duplicate disk reads or JSON parsing.
  public static GltfSource readSource(Path sourcePath) throws IOException {
    byte[] rawBytes = Files.readAllBytes(sourcePath);
    if (isGlbMagic(rawBytes)) {
      return new GltfSource(sourcePath, rawBytes, null, List.of(), Map.of());
    }
    GltfJson.Document doc = deserializeJson(rawBytes, sourcePath.toString());
    List<GltfJson.BufferDef> buffers = doc.buffers();
    Path baseDir = sourcePath.getParent();
    if (buffers == null || buffers.isEmpty() || baseDir == null) {
      return new GltfSource(sourcePath, rawBytes, doc, List.of(), Map.of());
    }
    List<ExternalBuffer> externalBuffers = new ArrayList<>(buffers.size());
    Map<Path, byte[]> bytesByPath = new LinkedHashMap<>();
    for (GltfJson.BufferDef buf : buffers) {
      String uri = buf.uri();
      if (uri == null || uri.isBlank() || uri.startsWith("data:")) {
        continue;
      }
      Path resolvedBin = baseDir.resolve(uri).normalize();
      if (bytesByPath.containsKey(resolvedBin)) {
        continue;
      }
      if (!Files.isRegularFile(resolvedBin)) {
        throw new IOException("External glTF binary buffer not found: " + resolvedBin + " (from " + sourcePath + ")");
      }
      byte[] bytes = Files.readAllBytes(resolvedBin);
      bytesByPath.put(resolvedBin, bytes);
      externalBuffers.add(new ExternalBuffer(resolvedBin, bytes));
    }
    return new GltfSource(
        sourcePath, rawBytes, doc, List.copyOf(externalBuffers), Collections.unmodifiableMap(bytesByPath));
  }

  /// Resolves any external `.bin` buffer files referenced by a `.gltf` file (returns empty for `.glb` or `data:` URIs).
  public static List<Path> resolveExternalBuffers(Path sourcePath) throws IOException {
    byte[] rawBytes = Files.readAllBytes(sourcePath);
    if (isGlbMagic(rawBytes)) {
      return List.of();
    }
    GltfJson.Document doc = deserializeJson(rawBytes, sourcePath.toString());
    List<GltfJson.BufferDef> buffers = doc.buffers();
    if (buffers == null || buffers.isEmpty()) {
      return List.of();
    }
    Path baseDir = sourcePath.getParent();
    if (baseDir == null) {
      return List.of();
    }
    List<Path> resolved = new ArrayList<>(buffers.size());
    for (GltfJson.BufferDef buf : buffers) {
      String uri = buf.uri();
      if (uri != null && !uri.isBlank() && !uri.startsWith("data:")) {
        resolved.add(baseDir.resolve(uri).normalize());
      }
    }
    return List.copyOf(resolved);
  }

  /// Single-pass decode and runtime `.glb` compaction for build bakers from a pre-read {@link GltfSource}.
  public static CompiledGltf compileRuntime(GltfSource source) throws IOException {
    String sourceName = source.sourcePath().toString();
    ParsedContainer container =
        parseContainer(
            source.rawBytes(),
            source.sourcePath().getParent(),
            source.parsedJsonDoc,
            source.externalBytesByPath,
            sourceName);
    GltfJson.Document doc = container.document();
    ByteBuffer[] buffers = container.buffers();
    GltfAsset asset = decodeDocument(doc, buffers, sourceName);
    return new CompiledGltf(asset, packRuntimeGlbBytes(doc, buffers, sourceName));
  }

  /// Single-pass decode and runtime `.glb` compaction for build bakers, avoiding duplicate file parsing and validation.
  public static CompiledGltf compileRuntime(Path sourcePath) throws IOException {
    return compileRuntime(readSource(sourcePath));
  }

  /// Compacts a `.gltf` (+ external `.bin`) or self-contained embedded-PNG `.glb` into a lean runtime `.glb` byte array
  /// containing only geometry, skinning, and animation buffer views (stripping embedded PNG bytes, since the OpenGL
  /// runtime loads pre-compressed `.dds` textures via `TextureFile`).
  public static byte[] toRuntimeGlbBytes(Path sourcePath) throws IOException {
    return compileRuntime(sourcePath).runtimeGlbBytes();
  }

  private static boolean isGlbMagic(byte[] rawBytes) {
    return rawBytes.length >= 4
        && ByteBuffer.wrap(rawBytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt(0) == GLB_MAGIC;
  }

  private static ByteBuffer resolveBufferSlice(
      GltfJson.Document doc, ByteBuffer[] buffers, GltfJson.BufferView bv, String sourceName) throws IOException {
    int bufIdx = bv.buffer();
    if (bufIdx < 0 || bufIdx >= buffers.length) {
      throw new IOException(
          "BufferView buffer index " + bufIdx + " out of range (buffers=" + buffers.length + ") in " + sourceName);
    }
    return buffers[bufIdx];
  }

  private static byte[] packRuntimeGlbBytes(GltfJson.Document doc, ByteBuffer[] buffers, String sourceName)
      throws IOException {

    Set<Integer> keepBufferViews = new HashSet<>();
    if (doc.accessors() != null) {
      for (GltfJson.Accessor acc : doc.accessors()) {
        if (acc.bufferView() != null) {
          keepBufferViews.add(acc.bufferView());
        }
        GltfJson.SparseAccessor sparse = acc.sparse();
        if (sparse != null) {
          if (sparse.indices() != null) {
            keepBufferViews.add(sparse.indices().bufferView());
          }
          if (sparse.values() != null) {
            keepBufferViews.add(sparse.values().bufferView());
          }
        }
      }
    }

    List<GltfJson.BufferView> oldViews = doc.bufferViews() != null ? doc.bufferViews() : List.of();
    int[] viewRemap = new int[oldViews.size()];
    Arrays.fill(viewRemap, -1);
    List<GltfJson.BufferView> newViews = new ArrayList<>(keepBufferViews.size());
    ByteArrayOutputStream newBinOut = new ByteArrayOutputStream();

    for (int oldIdx = 0; oldIdx < oldViews.size(); oldIdx++) {
      if (!keepBufferViews.contains(oldIdx)) {
        continue;
      }
      GltfJson.BufferView bv = oldViews.get(oldIdx);
      ByteBuffer srcBin = resolveBufferSlice(doc, buffers, bv, sourceName);
      int srcOff = bv.byteOffset() != null ? bv.byteOffset() : 0;
      int srcLen = bv.byteLength();
      if (srcOff < 0 || srcLen < 0 || srcOff + srcLen > srcBin.limit()) {
        throw new IOException(
            "BufferView slice [" + srcOff + ", +" + srcLen + "] exceeds buffer bounds in " + sourceName);
      }
      while (newBinOut.size() % 4 != 0) {
        newBinOut.write(0);
      }
      int dstOff = newBinOut.size();
      byte[] slice = new byte[srcLen];
      ByteBuffer dup = srcBin.duplicate();
      dup.position(srcOff).limit(srcOff + srcLen);
      dup.get(slice);
      newBinOut.write(slice);
      viewRemap[oldIdx] = newViews.size();
      newViews.add(new GltfJson.BufferView(0, dstOff, srcLen, bv.byteStride()));
    }
    while (newBinOut.size() % 4 != 0) {
      newBinOut.write(0);
    }
    byte[] newBin = newBinOut.toByteArray();

    List<GltfJson.Accessor> newAccessors = null;
    if (doc.accessors() != null) {
      newAccessors = new ArrayList<>(doc.accessors().size());
      for (GltfJson.Accessor acc : doc.accessors()) {
        Integer mappedBv = acc.bufferView() != null ? viewRemap[acc.bufferView()] : null;
        GltfJson.SparseAccessor sparse = acc.sparse();
        GltfJson.SparseAccessor mappedSparse = null;
        if (sparse != null) {
          GltfJson.SparseIndices si =
              sparse.indices() != null
                  ? new GltfJson.SparseIndices(
                      viewRemap[sparse.indices().bufferView()],
                      sparse.indices().byteOffset(),
                      sparse.indices().componentType())
                  : null;
          GltfJson.SparseValues sv =
              sparse.values() != null
                  ? new GltfJson.SparseValues(viewRemap[sparse.values().bufferView()], sparse.values().byteOffset())
                  : null;
          mappedSparse = new GltfJson.SparseAccessor(sparse.count(), si, sv);
        }
        newAccessors.add(
            new GltfJson.Accessor(
                mappedBv,
                acc.byteOffset(),
                acc.componentType(),
                acc.normalized(),
                acc.count(),
                acc.type(),
                mappedSparse));
      }
    }

    List<GltfJson.ImageDef> strippedImages = null;
    if (doc.images() != null) {
      strippedImages = new ArrayList<>(doc.images().size());
      for (GltfJson.ImageDef img : doc.images()) {
        String stem = extractTextureStem(img.uri() != null ? img.uri() : img.name());
        String cleanName = stem != null ? stem : img.name();
        strippedImages.add(
            new GltfJson.ImageDef(cleanName, cleanName != null ? (cleanName + ".png") : null, null, null));
      }
    }

    List<GltfJson.BufferDef> newBuffers =
        newBin.length > 0 ? List.of(new GltfJson.BufferDef(newBin.length, null)) : null;

    GltfJson.Document strippedDoc =
        new GltfJson.Document(
            doc.asset(),
            doc.scene(),
            doc.scenes(),
            doc.nodes(),
            doc.meshes(),
            doc.skins(),
            doc.animations(),
            doc.materials(),
            doc.textures(),
            strippedImages,
            newAccessors,
            newViews,
            newBuffers,
            doc.extensions());

    byte[] jsonBytes = MAPPER.writeValueAsBytes(strippedDoc);
    int jsonPad = (4 - (jsonBytes.length % 4)) % 4;
    int jsonChunkLen = jsonBytes.length + jsonPad;
    int totalLen =
        GLB_HEADER_BYTES
            + CHUNK_HEADER_BYTES
            + jsonChunkLen
            + (newBin.length > 0 ? CHUNK_HEADER_BYTES + newBin.length : 0);

    ByteBuffer out = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN);
    out.putInt(GLB_MAGIC).putInt(GLB_VERSION).putInt(totalLen);
    out.putInt(jsonChunkLen).putInt(CHUNK_TYPE_JSON).put(jsonBytes);
    for (int i = 0; i < jsonPad; i++) {
      out.put((byte) ' ');
    }
    if (newBin.length > 0) {
      out.putInt(newBin.length).putInt(CHUNK_TYPE_BIN).put(newBin);
    }
    return out.array();
  }

  private static ParsedContainer parseContainer(
      byte[] rawBytes,
      @Nullable Path baseDir,
      GltfJson.@Nullable Document preParsedJsonDoc,
      @Nullable Map<Path, byte[]> preloadedFiles,
      String sourceName)
      throws IOException {
    if (isGlbMagic(rawBytes)) {
      return parseGlbContainer(rawBytes, baseDir, preloadedFiles, sourceName);
    }
    return parseGltfJsonContainer(rawBytes, baseDir, preParsedJsonDoc, preloadedFiles, sourceName);
  }

  private static ParsedContainer parseGlbContainer(
      byte[] rawBytes, @Nullable Path baseDir, @Nullable Map<Path, byte[]> preloadedFiles, String sourceName)
      throws IOException {
    if (rawBytes.length < GLB_HEADER_BYTES + CHUNK_HEADER_BYTES) {
      throw new IOException("Truncated GLB header in " + sourceName + " (" + rawBytes.length + " bytes)");
    }
    ByteBuffer header = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN);
    int version = header.getInt(4);
    if (version != GLB_VERSION) {
      throw new IOException("Unsupported GLB version " + version + " in " + sourceName + " (expected 2)");
    }
    int declaredLength = header.getInt(8);
    if (declaredLength < GLB_HEADER_BYTES || declaredLength > rawBytes.length) {
      throw new IOException(
          "Invalid GLB declared byte length " + declaredLength + " (actual " + rawBytes.length + ") in " + sourceName);
    }

    byte @Nullable [] jsonChunk = null;
    ByteBuffer binChunk = ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN);
    int offset = GLB_HEADER_BYTES;
    while (offset < declaredLength) {
      if (offset + CHUNK_HEADER_BYTES > declaredLength) {
        throw new IOException("Truncated GLB chunk header at offset " + offset + " in " + sourceName);
      }
      int chunkLength = header.getInt(offset);
      int chunkType = header.getInt(offset + 4);
      offset += CHUNK_HEADER_BYTES;
      if (chunkLength < 0 || offset + chunkLength > declaredLength) {
        throw new IOException("GLB chunk exceeds container bounds at offset " + offset + " in " + sourceName);
      }
      if (chunkType == CHUNK_TYPE_JSON) {
        if (jsonChunk != null) {
          throw new IOException("Duplicate JSON chunk in " + sourceName);
        }
        jsonChunk = Arrays.copyOfRange(rawBytes, offset, offset + chunkLength);
      } else if (chunkType == CHUNK_TYPE_BIN) {
        binChunk = ByteBuffer.wrap(rawBytes, offset, chunkLength).slice().order(ByteOrder.LITTLE_ENDIAN);
      }
      offset += chunkLength;
    }

    if (jsonChunk == null) {
      throw new IOException("Missing JSON chunk in " + sourceName);
    }
    GltfJson.Document doc = deserializeJson(jsonChunk, sourceName);
    List<GltfJson.BufferDef> bufferDefs = doc.buffers();
    if (bufferDefs == null || bufferDefs.isEmpty()) {
      return new ParsedContainer(doc, new ByteBuffer[] {binChunk});
    }
    ByteBuffer[] resolved = new ByteBuffer[bufferDefs.size()];
    for (int i = 0; i < bufferDefs.size(); i++) {
      GltfJson.BufferDef buf = bufferDefs.get(i);
      String uri = buf.uri();
      if (i == 0 && (uri == null || uri.isBlank())) {
        if (buf.byteLength() > 0 && binChunk.limit() < buf.byteLength()) {
          throw new IOException(
              "GLB buffer[0] truncated (" + binChunk.limit() + " < " + buf.byteLength() + ") in " + sourceName);
        }
        resolved[i] = binChunk;
      } else {
        resolved[i] = loadUriBuffer(buf, i, baseDir, preloadedFiles, sourceName);
      }
    }
    return new ParsedContainer(doc, resolved);
  }

  private static ParsedContainer parseGltfJsonContainer(
      byte[] rawBytes,
      @Nullable Path baseDir,
      GltfJson.@Nullable Document preParsedJsonDoc,
      @Nullable Map<Path, byte[]> preloadedFiles,
      String sourceName)
      throws IOException {
    GltfJson.Document doc = preParsedJsonDoc != null ? preParsedJsonDoc : deserializeJson(rawBytes, sourceName);
    List<GltfJson.BufferDef> buffers = doc.buffers();
    if (buffers == null || buffers.isEmpty()) {
      return new ParsedContainer(doc, new ByteBuffer[0]);
    }
    ByteBuffer[] resolved = new ByteBuffer[buffers.size()];
    for (int i = 0; i < buffers.size(); i++) {
      resolved[i] = loadUriBuffer(buffers.get(i), i, baseDir, preloadedFiles, sourceName);
    }
    return new ParsedContainer(doc, resolved);
  }

  private static ByteBuffer loadUriBuffer(
      GltfJson.BufferDef buf,
      int index,
      @Nullable Path baseDir,
      @Nullable Map<Path, byte[]> preloadedFiles,
      String sourceName)
      throws IOException {
    if (buf.byteLength() == 0 && (buf.uri() == null || buf.uri().isBlank())) {
      return ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN);
    }
    String uri = buf.uri();
    if (uri == null || uri.isBlank()) {
      throw new IOException("Non-empty glTF buffer[" + index + "] missing uri in " + sourceName);
    }
    byte[] binBytes;
    if (uri.startsWith("data:")) {
      int marker = uri.indexOf(DATA_URI_BASE64_MARKER);
      if (marker < 0) {
        throw new IOException("Unsupported non-base64 data URI on buffer[" + index + "] in " + sourceName);
      }
      try {
        binBytes = Base64.getDecoder().decode(uri.substring(marker + DATA_URI_BASE64_MARKER.length()).trim());
      } catch (IllegalArgumentException e) {
        throw new IOException("Malformed base64 data URI on buffer[" + index + "] in " + sourceName, e);
      }
    } else {
      if (baseDir == null) {
        throw new IOException("Cannot resolve external .bin URI '" + uri + "' without base directory in " + sourceName);
      }
      Path resolvedBin = baseDir.resolve(uri).normalize();
      byte @Nullable [] cached = preloadedFiles != null ? preloadedFiles.get(resolvedBin) : null;
      if (cached != null) {
        binBytes = cached;
      } else {
        if (!Files.isRegularFile(resolvedBin)) {
          throw new IOException("External glTF binary buffer not found: " + resolvedBin + " (from " + sourceName + ")");
        }
        binBytes = Files.readAllBytes(resolvedBin);
      }
    }
    if (binBytes.length < buf.byteLength()) {
      throw new IOException(
          "glTF buffer[" + index + "] truncated (" + binBytes.length + " < " + buf.byteLength() + ") in " + sourceName);
    }
    return ByteBuffer.wrap(binBytes).order(ByteOrder.LITTLE_ENDIAN);
  }

  private static GltfJson.Document deserializeJson(byte[] jsonBytes, String sourceName) throws IOException {
    String trimmed = new String(jsonBytes, StandardCharsets.UTF_8).trim();
    if (trimmed.isEmpty() || trimmed.charAt(0) != '{') {
      throw new IOException("Invalid glTF 2.0 header/JSON in " + sourceName);
    }
    GltfJson.Document doc;
    try {
      doc = MAPPER.readValue(jsonBytes, GltfJson.Document.class);
    } catch (RuntimeException e) {
      throw new IOException("Malformed glTF 2.0 JSON in " + sourceName, e);
    }
    if (doc == null) {
      throw new IOException("Empty glTF 2.0 JSON in " + sourceName);
    }
    return doc;
  }

  private static GltfAsset decodeDocument(GltfJson.Document doc, ByteBuffer[] buffers, String sourceName)
      throws IOException {
    if (doc.asset() == null || !doc.asset().version().startsWith("2.")) {
      String got = doc.asset() != null ? doc.asset().version() : "null";
      throw new IOException("Unsupported glTF asset.version '" + got + "' in " + sourceName);
    }
    List<GltfJson.MeshDef> meshes = doc.meshes();
    if (meshes == null || meshes.isEmpty()) {
      throw new IOException("glTF contains no meshes in " + sourceName);
    }
    List<GltfJson.NodeDef> nodeDefs = doc.nodes() != null ? doc.nodes() : List.of();
    int[] parentOf = buildParentTable(nodeDefs, sourceName);
    int[] topologicalOrder = computeTopologicalOrder(nodeDefs, parentOf, sourceName);
    GltfSceneGraph.Node[] nodesTt = buildZUpNodes(nodeDefs, parentOf);

    // Build temporary graph without clips/joints to read exact rest world transforms.
    GltfSceneGraph restGraph =
        new GltfSceneGraph(
            nodesTt, topologicalOrder, new int[0], new Matrix4fc[0], new GltfSceneGraph.AnimationClip[0]);

    int meshIndex = 0;
    int skinIndex = -1;
    Matrix4f meshWorldTt = new Matrix4f();
    for (int i = 0; i < nodeDefs.size(); i++) {
      GltfJson.NodeDef node = nodeDefs.get(i);
      if (node.mesh() != null) {
        meshIndex = node.mesh();
        meshWorldTt.set(restGraph.restWorldMatrix(i));
        if (node.skin() != null) {
          skinIndex = node.skin();
        }
        break;
      }
    }
    if (meshIndex < 0 || meshIndex >= meshes.size()) {
      throw new IOException("Node mesh index " + meshIndex + " out of range in " + sourceName);
    }

    GltfJson.MeshDef meshDef = meshes.get(meshIndex);
    if (meshDef.primitives().isEmpty()) {
      throw new IOException("Mesh '" + meshDef.name() + "' has no primitives in " + sourceName);
    }

    boolean isSkinned = skinIndex >= 0;
    List<GltfJson.SkinDef> skins = doc.skins() != null ? doc.skins() : List.of();
    GltfJson.@Nullable SkinDef skinDef = null;
    if (isSkinned) {
      if (skinIndex >= skins.size()) {
        throw new IOException("Node skin index " + skinIndex + " out of range in " + sourceName);
      }
      skinDef = skins.get(skinIndex);
      if (skinDef.joints().isEmpty()) {
        throw new IOException("Skin has zero joints in " + sourceName);
      }
      if (skinDef.joints().size() > MAX_BONES) {
        throw new IOException("Skin joint count (" + skinDef.joints().size() + ") exceeds 255 in " + sourceName);
      }
    }

    // Per glTF 2.0 §3.7.3.2, skinned mesh vertices live in bind space (ignoring the mesh node's own world transform),
    // whereas static mesh vertices include the mesh node's world transform.
    Matrix4f geomToTt = isSkinned ? new Matrix4f(GLTF_TO_TT) : new Matrix4f(meshWorldTt).mul(GLTF_TO_TT);
    Matrix3f normalToTt = new Matrix3f();
    geomToTt.normal(normalToTt);
    Matrix3f tangentToTt = new Matrix3f(geomToTt);
    float handednessFlip = geomToTt.determinant() < 0.0f ? -1.0f : 1.0f;

    DecodedGeometry geometry =
        decodePrimitives(
            doc,
            buffers,
            meshDef.primitives(),
            isSkinned,
            geomToTt,
            normalToTt,
            tangentToTt,
            handednessFlip,
            sourceName);

    GltfMaterialSpec[] materials = resolveMaterials(doc, meshDef.primitives().getFirst());
    GltfSceneGraph sceneGraph =
        buildSceneGraph(doc, buffers, nodesTt, topologicalOrder, restGraph, skinDef, sourceName);

    return new GltfAsset(
        geometry.indices(),
        geometry.vertices(),
        geometry.normals(),
        geometry.tangents(),
        geometry.texCoords(),
        materials,
        geometry.boneIndices(),
        geometry.boneWeights(),
        sceneGraph);
  }

  private static GltfSceneGraph buildSceneGraph(
      GltfJson.Document doc,
      ByteBuffer[] buffers,
      GltfSceneGraph.Node[] nodesTt,
      int[] topologicalOrder,
      GltfSceneGraph restGraph,
      GltfJson.@Nullable SkinDef skinDef,
      String sourceName)
      throws IOException {
    int[] jointNodes;
    Matrix4fc[] ibmTt;
    if (skinDef != null) {
      List<Integer> joints = skinDef.joints();
      jointNodes = new int[joints.size()];
      ibmTt = new Matrix4fc[joints.size()];
      float[] rawIbms =
          skinDef.inverseBindMatrices() != null
              ? readFloatAccessor(doc, buffers, skinDef.inverseBindMatrices(), 16, "MAT4", sourceName)
              : null;
      if (rawIbms != null && rawIbms.length != joints.size() * 16) {
        throw new IOException("inverseBindMatrices count mismatch in " + sourceName);
      }
      Matrix4f tmpGltf = new Matrix4f();
      for (int j = 0; j < joints.size(); j++) {
        int nodeIdx = joints.get(j);
        if (nodeIdx < 0 || nodeIdx >= nodesTt.length) {
          throw new IOException("Joint node index " + nodeIdx + " out of range in " + sourceName);
        }
        jointNodes[j] = nodeIdx;
        if (rawIbms != null) {
          tmpGltf.set(rawIbms, j * 16);
          ibmTt[j] = conjugateToTt(tmpGltf);
        } else {
          ibmTt[j] = new Matrix4f(restGraph.restWorldMatrix(nodeIdx)).invert();
        }
      }
    } else {
      jointNodes = new int[0];
      ibmTt = new Matrix4fc[0];
    }

    List<GltfJson.AnimationDef> animDefs = doc.animations() != null ? doc.animations() : List.of();
    GltfSceneGraph.AnimationClip[] clips = new GltfSceneGraph.AnimationClip[animDefs.size()];
    for (int a = 0; a < animDefs.size(); a++) {
      clips[a] = decodeAnimationClip(doc, buffers, animDefs.get(a), a, nodesTt.length, sourceName);
    }

    return new GltfSceneGraph(nodesTt, topologicalOrder, jointNodes, ibmTt, clips);
  }

  private static GltfSceneGraph.AnimationClip decodeAnimationClip(
      GltfJson.Document doc,
      ByteBuffer[] buffers,
      GltfJson.AnimationDef animDef,
      int animIndex,
      int nodeCount,
      String sourceName)
      throws IOException {
    String name = (animDef.name() != null && !animDef.name().isBlank()) ? animDef.name() : ("anim_" + animIndex);
    GltfJson.OddlabsAnimationExtras oddlabs = animDef.extras() != null ? animDef.extras().oddlabs() : null;
    boolean loop = oddlabs == null || oddlabs.loop() == null || oddlabs.loop();
    float wpc =
        (oddlabs != null
                && oddlabs.worldUnitsPerCycle() != null
                && Float.isFinite(oddlabs.worldUnitsPerCycle())
                && oddlabs.worldUnitsPerCycle() > 0.0f)
            ? oddlabs.worldUnitsPerCycle()
            : 1.0f;

    List<GltfJson.Sampler> samplerDefs = animDef.samplers();
    float[][] samplerTimes = new float[samplerDefs.size()][];
    GltfSceneGraph.Interpolation[] samplerInterps = new GltfSceneGraph.Interpolation[samplerDefs.size()];
    float maxTime = 0.0f;
    List<float[]> allTimeArrays = new ArrayList<>(samplerDefs.size());

    Map<Integer, float[]> timesByAccessor = new HashMap<>();
    for (int s = 0; s < samplerDefs.size(); s++) {
      GltfJson.Sampler sDef = samplerDefs.get(s);
      int inputAccIdx = sDef.input();
      float[] times = timesByAccessor.get(inputAccIdx);
      if (times == null) {
        times = readFloatAccessor(doc, buffers, inputAccIdx, 1, "SCALAR", sourceName);
        timesByAccessor.put(inputAccIdx, times);
        if (times.length > 0) {
          maxTime = Math.max(maxTime, times[times.length - 1]);
          allTimeArrays.add(times);
        }
      }
      samplerTimes[s] = times;
      String interpRaw = sDef.interpolation() != null ? sDef.interpolation().toUpperCase(Locale.ROOT) : "LINEAR";
      samplerInterps[s] =
          switch (interpRaw) {
            case "STEP" -> GltfSceneGraph.Interpolation.STEP;
            case "CUBICSPLINE" -> GltfSceneGraph.Interpolation.CUBICSPLINE;
            case "LINEAR" -> GltfSceneGraph.Interpolation.LINEAR;
            default ->
                throw new IOException("Unsupported glTF sampler interpolation '" + interpRaw + "' in " + sourceName);
          };
    }

    List<GltfSceneGraph.Channel> channels = new ArrayList<>(animDef.channels().size());
    for (GltfJson.Channel chDef : animDef.channels()) {
      Integer targetNode = chDef.target().node();
      if (targetNode == null || targetNode < 0 || targetNode >= nodeCount) {
        continue;
      }
      int sIdx = chDef.sampler();
      if (sIdx < 0 || sIdx >= samplerDefs.size()) {
        throw new IOException("Animation channel sampler index " + sIdx + " out of range in " + sourceName);
      }
      GltfJson.Sampler sDef = samplerDefs.get(sIdx);
      GltfSceneGraph.TargetPath path =
          switch (chDef.target().path()) {
            case "translation" -> GltfSceneGraph.TargetPath.TRANSLATION;
            case "rotation" -> GltfSceneGraph.TargetPath.ROTATION;
            case "scale" -> GltfSceneGraph.TargetPath.SCALE;
            default -> null;
          };
      if (path == null) {
        continue;
      }

      float[] permutedValues;
      if (path == GltfSceneGraph.TargetPath.ROTATION) {
        float[] rawQuats = readNormalizedOrFloatAccessor(doc, buffers, sDef.output(), 4, "VEC4", sourceName);
        permutedValues = new float[rawQuats.length];
        for (int i = 0; i < rawQuats.length; i += 4) {
          // Cyclic SO(3) permutation (x_g, y_g, z_g, w_g) -> (z_g, x_g, y_g, w_g)
          permutedValues[i] = rawQuats[i + 2];
          permutedValues[i + 1] = rawQuats[i];
          permutedValues[i + 2] = rawQuats[i + 1];
          permutedValues[i + 3] = rawQuats[i + 3];
        }
      } else {
        float[] rawVecs = readNormalizedOrFloatAccessor(doc, buffers, sDef.output(), 3, "VEC3", sourceName);
        permutedValues = new float[rawVecs.length];
        for (int i = 0; i < rawVecs.length; i += 3) {
          // Cyclic SO(3) permutation (x_g, y_g, z_g) -> (z_g, x_g, y_g)
          permutedValues[i] = rawVecs[i + 2];
          permutedValues[i + 1] = rawVecs[i];
          permutedValues[i + 2] = rawVecs[i + 1];
        }
      }

      int expectedElements =
          samplerTimes[sIdx].length * (samplerInterps[sIdx] == GltfSceneGraph.Interpolation.CUBICSPLINE ? 3 : 1);
      int compWidth = path == GltfSceneGraph.TargetPath.ROTATION ? 4 : 3;
      if (permutedValues.length != expectedElements * compWidth) {
        throw new IOException(
            "Animation sampler "
                + sIdx
                + " output count mismatch (expected "
                + expectedElements
                + ", got "
                + (permutedValues.length / compWidth)
                + ") in "
                + sourceName);
      }

      channels.add(
          new GltfSceneGraph.Channel(targetNode, path, samplerInterps[sIdx], samplerTimes[sIdx], permutedValues));
    }

    float[] distinctTimes = mergeDistinctTimestamps(allTimeArrays);
    return new GltfSceneGraph.AnimationClip(
        name, loop, wpc, maxTime, channels.toArray(GltfSceneGraph.Channel[]::new), distinctTimes);
  }

  private static float[] mergeDistinctTimestamps(List<float[]> timeArrays) {
    int total = 0;
    for (float[] arr : timeArrays) {
      total += arr.length;
    }
    if (total == 0) {
      return new float[] {0.0f};
    }
    float[] combined = new float[total];
    int pos = 0;
    for (float[] arr : timeArrays) {
      System.arraycopy(arr, 0, combined, pos, arr.length);
      pos += arr.length;
    }
    Arrays.sort(combined);
    int unique = 1;
    for (int i = 1; i < combined.length; i++) {
      if (combined[i] - combined[unique - 1] > 1e-6f) {
        combined[unique++] = combined[i];
      }
    }
    return Arrays.copyOf(combined, unique);
  }

  private record DecodedGeometry(
      short[] indices,
      float[] vertices,
      float[] normals,
      float[] tangents,
      float[] texCoords,
      byte @Nullable [] boneIndices,
      float @Nullable [] boneWeights) {}

  private static DecodedGeometry decodePrimitives(
      GltfJson.Document doc,
      ByteBuffer[] buffers,
      List<GltfJson.Primitive> primitives,
      boolean isSkinned,
      Matrix4fc geomToTt,
      Matrix3f normalToTt,
      Matrix3f tangentToTt,
      float handednessFlip,
      String sourceName)
      throws IOException {
    int totalVerts = 0;
    int totalIndices = 0;
    for (GltfJson.Primitive prim : primitives) {
      int mode = prim.mode() != null ? prim.mode() : TRIANGLES_MODE;
      if (mode != TRIANGLES_MODE) {
        throw new IOException("Unsupported glTF primitive mode " + mode + " (expected TRIANGLES=4) in " + sourceName);
      }
      Integer posAccIdx = prim.attributes().get("POSITION");
      if (posAccIdx == null) {
        throw new IOException("Primitive missing POSITION attribute in " + sourceName);
      }
      GltfJson.Accessor posAcc = getAccessor(doc, posAccIdx, sourceName);
      totalVerts += posAcc.count();
      if (prim.indices() != null) {
        GltfJson.Accessor idxAcc = getAccessor(doc, prim.indices(), sourceName);
        totalIndices += idxAcc.count();
      } else {
        totalIndices += posAcc.count();
      }
    }

    if (totalVerts <= 0 || totalVerts > MAX_VERTICES_USHORT) {
      throw new IOException(
          "glTF vertex count "
              + totalVerts
              + " outside supported 16-bit range [1, "
              + MAX_VERTICES_USHORT
              + "] in "
              + sourceName);
    }
    if (totalIndices <= 0 || totalIndices % 3 != 0) {
      throw new IOException(
          "glTF triangle index count must be a positive multiple of 3, got " + totalIndices + " in " + sourceName);
    }

    short[] allIndices = new short[totalIndices];
    float[] allVertices = new float[totalVerts * 3];
    float[] allNormals = new float[totalVerts * 3];
    float[] allTangents = new float[totalVerts * 4];
    float[] allTexCoords = new float[totalVerts * 2];
    byte[] allBoneIndices = isSkinned ? new byte[totalVerts * BONES_PER_VERTEX] : null;
    float[] allBoneWeights = isSkinned ? new float[totalVerts * BONES_PER_VERTEX] : null;
    boolean allHaveTangents = true;

    Vector3f vecScratch = new Vector3f();
    int vertBase = 0;
    int idxBase = 0;

    for (GltfJson.Primitive prim : primitives) {
      int posAccIdx = prim.attributes().get("POSITION");
      float[] rawPos = readFloatAccessor(doc, buffers, posAccIdx, 3, "VEC3", sourceName);
      int vCount = rawPos.length / 3;

      for (int v = 0; v < vCount; v++) {
        geomToTt.transformPosition(rawPos[v * 3], rawPos[v * 3 + 1], rawPos[v * 3 + 2], vecScratch);
        int dst = (vertBase + v) * 3;
        allVertices[dst] = vecScratch.x;
        allVertices[dst + 1] = vecScratch.y;
        allVertices[dst + 2] = vecScratch.z;
      }

      Integer normAccIdx = prim.attributes().get("NORMAL");
      if (normAccIdx != null) {
        float[] rawNorm = readFloatAccessor(doc, buffers, normAccIdx, 3, "VEC3", sourceName);
        if (rawNorm.length != vCount * 3) {
          throw new IOException("NORMAL count mismatch in " + sourceName);
        }
        for (int v = 0; v < vCount; v++) {
          vecScratch.set(rawNorm[v * 3], rawNorm[v * 3 + 1], rawNorm[v * 3 + 2]).mul(normalToTt);
          if (vecScratch.lengthSquared() > 1e-12f) {
            vecScratch.normalize();
          } else {
            vecScratch.set(0.0f, 0.0f, 1.0f);
          }
          int dst = (vertBase + v) * 3;
          allNormals[dst] = vecScratch.x;
          allNormals[dst + 1] = vecScratch.y;
          allNormals[dst + 2] = vecScratch.z;
        }
      } else {
        for (int v = 0; v < vCount; v++) {
          allNormals[(vertBase + v) * 3 + 2] = 1.0f;
        }
      }

      Integer uvAccIdx = prim.attributes().get("TEXCOORD_0");
      if (uvAccIdx != null) {
        float[] rawUv = readFloatAccessor(doc, buffers, uvAccIdx, 2, "VEC2", sourceName);
        if (rawUv.length != vCount * 2) {
          throw new IOException("TEXCOORD_0 count mismatch in " + sourceName);
        }
        for (int v = 0; v < vCount; v++) {
          int dst = (vertBase + v) * 2;
          allTexCoords[dst] = rawUv[v * 2];
          // glTF 2.0 UV origin (0, 0) is upper-left; Tribal Trouble pre-flipped DDS textures use lower-left (0, 0).
          allTexCoords[dst + 1] = 1.0f - rawUv[v * 2 + 1];
        }
      }

      Integer tanAccIdx = prim.attributes().get("TANGENT");
      if (tanAccIdx != null) {
        float[] rawTan = readFloatAccessor(doc, buffers, tanAccIdx, 4, "VEC4", sourceName);
        if (rawTan.length != vCount * 4) {
          throw new IOException("TANGENT count mismatch in " + sourceName);
        }
        for (int v = 0; v < vCount; v++) {
          vecScratch.set(rawTan[v * 4], rawTan[v * 4 + 1], rawTan[v * 4 + 2]).mul(tangentToTt);
          if (vecScratch.lengthSquared() > 1e-12f) {
            vecScratch.normalize();
          } else {
            vecScratch.set(1.0f, 0.0f, 0.0f);
          }
          int dst = (vertBase + v) * 4;
          allTangents[dst] = vecScratch.x;
          allTangents[dst + 1] = vecScratch.y;
          allTangents[dst + 2] = vecScratch.z;
          allTangents[dst + 3] = (rawTan[v * 4 + 3] < 0.0f ? -1.0f : 1.0f) * handednessFlip;
        }
      } else {
        allHaveTangents = false;
      }

      if (isSkinned && allBoneIndices != null && allBoneWeights != null) {
        Integer jointsAccIdx = prim.attributes().get("JOINTS_0");
        Integer weightsAccIdx = prim.attributes().get("WEIGHTS_0");
        if (jointsAccIdx != null && weightsAccIdx != null) {
          int[] rawJoints = readUnsignedIntAccessor(doc, buffers, jointsAccIdx, BONES_PER_VERTEX, "VEC4", sourceName);
          float[] rawWeights =
              readNormalizedOrFloatAccessor(doc, buffers, weightsAccIdx, BONES_PER_VERTEX, "VEC4", sourceName);
          if (rawJoints.length != vCount * BONES_PER_VERTEX || rawWeights.length != vCount * BONES_PER_VERTEX) {
            throw new IOException("JOINTS_0 / WEIGHTS_0 count mismatch in " + sourceName);
          }
          for (int v = 0; v < vCount; v++) {
            int srcBase = v * BONES_PER_VERTEX;
            int dstBase = (vertBase + v) * BONES_PER_VERTEX;
            float sum = 0.0f;
            for (int i = 0; i < BONES_PER_VERTEX; i++) {
              int jIdx = rawJoints[srcBase + i];
              if (jIdx < 0 || jIdx > MAX_BONES) {
                throw new IOException("Joint index " + jIdx + " exceeds 8-bit bone limit in " + sourceName);
              }
              float w = Math.max(0.0f, rawWeights[srcBase + i]);
              allBoneIndices[dstBase + i] = (byte) jIdx;
              allBoneWeights[dstBase + i] = w;
              sum += w;
            }
            if (sum > 0.0f) {
              float invSum = 1.0f / sum;
              for (int i = 0; i < BONES_PER_VERTEX; i++) {
                allBoneWeights[dstBase + i] *= invSum;
              }
            } else {
              allBoneIndices[dstBase] = 0;
              allBoneWeights[dstBase] = 1.0f;
            }
          }
        } else {
          for (int v = 0; v < vCount; v++) {
            allBoneWeights[(vertBase + v) * BONES_PER_VERTEX] = 1.0f;
          }
        }
      }

      if (prim.indices() != null) {
        int[] primIdx = readUnsignedIntAccessor(doc, buffers, prim.indices(), 1, "SCALAR", sourceName);
        for (int i = 0; i < primIdx.length; i++) {
          int local = primIdx[i];
          if (local < 0 || local >= vCount) {
            throw new IOException("Index " + local + " out of range for " + vCount + " vertices in " + sourceName);
          }
          allIndices[idxBase + i] = (short) (vertBase + local);
        }
        idxBase += primIdx.length;
      } else {
        for (int i = 0; i < vCount; i++) {
          allIndices[idxBase + i] = (short) (vertBase + i);
        }
        idxBase += vCount;
      }
      vertBase += vCount;
    }

    if (!allHaveTangents) {
      allTangents = GltfTangentCalculator.generate(totalVerts, allIndices, allVertices, allNormals, allTexCoords);
    }

    return new DecodedGeometry(
        allIndices, allVertices, allNormals, allTangents, allTexCoords, allBoneIndices, allBoneWeights);
  }

  private static GltfMaterialSpec[] resolveMaterials(GltfJson.Document doc, GltfJson.Primitive primaryPrim) {
    List<GltfJson.MaterialDef> materials = doc.materials() != null ? doc.materials() : List.of();
    if (materials.isEmpty()) {
      return new GltfMaterialSpec[0];
    }

    GltfJson.RootExtensions rootExt = doc.extensions();
    GltfJson.PrimitiveExtensions primExt = primaryPrim.extensions();
    if (rootExt != null
        && rootExt.materialsVariants() != null
        && primExt != null
        && primExt.materialsVariants() != null) {
      int variantCount = rootExt.materialsVariants().variants().size();
      int[] variantMatIdx = new int[variantCount];
      Arrays.fill(variantMatIdx, -1);
      for (GltfJson.VariantMapping mapping : primExt.materialsVariants().mappings()) {
        for (int vIdx : mapping.variants()) {
          if (vIdx >= 0 && vIdx < variantCount) {
            variantMatIdx[vIdx] = mapping.material();
          }
        }
      }
      List<GltfMaterialSpec> resolved = new ArrayList<>(variantCount);
      for (int matIdx : variantMatIdx) {
        if (matIdx >= 0 && matIdx < materials.size()) {
          GltfMaterialSpec spec = decodeMaterialSpec(doc, materials.get(matIdx));
          if (spec != null) {
            resolved.add(spec);
          }
        }
      }
      if (!resolved.isEmpty()) {
        return resolved.toArray(GltfMaterialSpec[]::new);
      }
    }

    int matIdx = primaryPrim.material() != null ? primaryPrim.material() : 0;
    if (matIdx >= 0 && matIdx < materials.size()) {
      GltfMaterialSpec spec = decodeMaterialSpec(doc, materials.get(matIdx));
      if (spec != null) {
        return new GltfMaterialSpec[] {spec};
      }
    }
    return new GltfMaterialSpec[0];
  }

  private static @Nullable GltfMaterialSpec decodeMaterialSpec(GltfJson.Document doc, GltfJson.MaterialDef mat) {
    GltfJson.OddlabsMaterialExtras oddlabs = mat.extras() != null ? mat.extras().oddlabs() : null;
    @Nullable String teamMask =
        (oddlabs != null && oddlabs.teamMask() != null && !oddlabs.teamMask().isBlank())
            ? oddlabs.teamMask().trim()
            : null;

    String albedoStem = null;
    if (oddlabs != null && oddlabs.generator() != null && !oddlabs.generator().isBlank()) {
      albedoStem = "Generator:" + oddlabs.generator().trim();
    } else if (mat.pbrMetallicRoughness() != null && mat.pbrMetallicRoughness().baseColorTexture() != null) {
      albedoStem = resolveTextureImageStem(doc, mat.pbrMetallicRoughness().baseColorTexture().index());
    }
    if (albedoStem == null) {
      albedoStem = extractTextureStem(mat.name());
    }
    if (albedoStem == null) {
      return null;
    }

    @Nullable String normalStem =
        mat.normalTexture() != null ? resolveTextureImageStem(doc, mat.normalTexture().index()) : null;
    @Nullable String ormStem = null;
    if (mat.pbrMetallicRoughness() != null && mat.pbrMetallicRoughness().metallicRoughnessTexture() != null) {
      ormStem = resolveTextureImageStem(doc, mat.pbrMetallicRoughness().metallicRoughnessTexture().index());
    } else if (mat.occlusionTexture() != null) {
      ormStem = resolveTextureImageStem(doc, mat.occlusionTexture().index());
    }
    @Nullable String emissiveStem =
        mat.emissiveTexture() != null ? resolveTextureImageStem(doc, mat.emissiveTexture().index()) : null;

    String rawAlphaMode = mat.alphaMode() != null ? mat.alphaMode().trim().toUpperCase(Locale.ROOT) : "OPAQUE";
    GltfMaterialSpec.AlphaMode alphaMode =
        switch (rawAlphaMode) {
          case "MASK" -> GltfMaterialSpec.AlphaMode.MASK;
          case "BLEND" -> GltfMaterialSpec.AlphaMode.BLEND;
          default -> GltfMaterialSpec.AlphaMode.OPAQUE;
        };
    float alphaCutoff =
        (mat.alphaCutoff() != null && Float.isFinite(mat.alphaCutoff())) ? mat.alphaCutoff() : DEFAULT_ALPHA_CUTOFF;
    boolean doubleSided = Boolean.TRUE.equals(mat.doubleSided());
    float emissiveStrength = 1.0f;
    if (mat.extensions() != null
        && mat.extensions().emissiveStrength() != null
        && mat.extensions().emissiveStrength().emissiveStrength() != null
        && Float.isFinite(mat.extensions().emissiveStrength().emissiveStrength())) {
      emissiveStrength = mat.extensions().emissiveStrength().emissiveStrength();
    }

    return new GltfMaterialSpec(
        albedoStem, teamMask, normalStem, ormStem, emissiveStem, alphaMode, alphaCutoff, doubleSided, emissiveStrength);
  }

  private static @Nullable String resolveTextureImageStem(GltfJson.Document doc, int textureIndex) {
    List<GltfJson.TextureDef> texDefs = doc.textures() != null ? doc.textures() : List.of();
    List<GltfJson.ImageDef> imgDefs = doc.images() != null ? doc.images() : List.of();
    if (textureIndex < 0 || textureIndex >= texDefs.size()) {
      return null;
    }
    Integer srcIdx = texDefs.get(textureIndex).source();
    if (srcIdx == null || srcIdx < 0 || srcIdx >= imgDefs.size()) {
      return null;
    }
    GltfJson.ImageDef img = imgDefs.get(srcIdx);
    String candidate = (img.uri() != null && !img.uri().startsWith("data:")) ? img.uri() : img.name();
    return extractTextureStem(candidate);
  }

  private static @Nullable String extractTextureStem(@Nullable String uriOrName) {
    if (uriOrName == null || uriOrName.isBlank()) {
      return null;
    }
    String clean = uriOrName.replace('\\', '/').trim();
    int slash = clean.lastIndexOf('/');
    if (slash >= 0) {
      clean = clean.substring(slash + 1);
    }
    int dot = clean.lastIndexOf('.');
    if (dot > 0) {
      clean = clean.substring(0, dot);
    }
    return clean.isBlank() ? null : clean;
  }

  private static Matrix4f conjugateToTt(Matrix4fc gltfMat) {
    return new Matrix4f(GLTF_TO_TT).mul(gltfMat).mul(TT_TO_GLTF);
  }

  private static int[] buildParentTable(List<GltfJson.NodeDef> nodes, String sourceName) throws IOException {
    int[] parentOf = new int[nodes.size()];
    Arrays.fill(parentOf, -1);
    for (int i = 0; i < nodes.size(); i++) {
      List<Integer> children = nodes.get(i).children();
      if (children == null) {
        continue;
      }
      for (int child : children) {
        if (child < 0 || child >= nodes.size()) {
          throw new IOException("Node child index " + child + " out of range in " + sourceName);
        }
        if (parentOf[child] != -1) {
          throw new IOException("Node " + child + " has multiple parents in " + sourceName);
        }
        parentOf[child] = i;
      }
    }
    return parentOf;
  }

  private static int[] computeTopologicalOrder(List<GltfJson.NodeDef> nodes, int[] parentOf, String sourceName)
      throws IOException {
    int n = nodes.size();
    int[] state = new int[n];
    int[] order = new int[n];
    int[] cursor = {0};

    for (int i = 0; i < n; i++) {
      if (parentOf[i] == -1) {
        visitNodeTopological(i, nodes, state, order, cursor, sourceName);
      }
    }
    if (cursor[0] != n) {
      throw new IOException("Cycle detected in glTF scene node hierarchy in " + sourceName);
    }
    return order;
  }

  private static void visitNodeTopological(
      int nodeIdx, List<GltfJson.NodeDef> nodes, int[] state, int[] order, int[] cursor, String sourceName)
      throws IOException {
    if (state[nodeIdx] == 2) {
      return;
    }
    if (state[nodeIdx] == 1) {
      throw new IOException("Cycle detected at node " + nodeIdx + " in " + sourceName);
    }
    state[nodeIdx] = 1;
    order[cursor[0]++] = nodeIdx;
    List<Integer> children = nodes.get(nodeIdx).children();
    if (children != null) {
      for (int child : children) {
        visitNodeTopological(child, nodes, state, order, cursor, sourceName);
      }
    }
    state[nodeIdx] = 2;
  }

  private static GltfSceneGraph.Node[] buildZUpNodes(List<GltfJson.NodeDef> nodeDefs, int[] parentOf) {
    GltfSceneGraph.Node[] out = new GltfSceneGraph.Node[nodeDefs.size()];
    Matrix4f tmpGltf = new Matrix4f();
    for (int i = 0; i < nodeDefs.size(); i++) {
      GltfJson.NodeDef n = nodeDefs.get(i);
      String name = n.name() != null ? n.name() : "";
      List<Float> mat = n.matrix();
      boolean hasMatrix = false;
      Matrix4f explicitTt = new Matrix4f();
      Vector3f transTt = new Vector3f();
      Quaternionf rotTt = new Quaternionf();
      Vector3f scaleTt = new Vector3f(1.0f, 1.0f, 1.0f);

      if (mat != null && mat.size() == 16) {
        hasMatrix = true;
        float[] arr = new float[16];
        for (int k = 0; k < 16; k++) {
          arr[k] = mat.get(k);
        }
        tmpGltf.set(arr);
        explicitTt = conjugateToTt(tmpGltf);
      } else {
        List<Float> tr = n.translation();
        if (tr != null && tr.size() == 3) {
          transTt.set(tr.get(2), tr.get(0), tr.get(1));
        }
        List<Float> rot = n.rotation();
        if (rot != null && rot.size() == 4) {
          rotTt.set(rot.get(2), rot.get(0), rot.get(1), rot.get(3)).normalize();
        }
        List<Float> sc = n.scale();
        if (sc != null && sc.size() == 3) {
          scaleTt.set(sc.get(2), sc.get(0), sc.get(1));
        }
      }
      out[i] = new GltfSceneGraph.Node(name, parentOf[i], hasMatrix, explicitTt, transTt, rotTt, scaleTt);
    }
    return out;
  }

  private static GltfJson.Accessor getAccessor(GltfJson.Document doc, int index, String sourceName) throws IOException {
    List<GltfJson.Accessor> accessors = doc.accessors();
    if (accessors == null || index < 0 || index >= accessors.size()) {
      throw new IOException("Accessor index " + index + " out of range in " + sourceName);
    }
    return accessors.get(index);
  }

  private static GltfJson.BufferView getBufferView(GltfJson.Document doc, int index, String sourceName)
      throws IOException {
    List<GltfJson.BufferView> views = doc.bufferViews();
    if (views == null || index < 0 || index >= views.size()) {
      throw new IOException("BufferView index " + index + " out of range in " + sourceName);
    }
    return views.get(index);
  }

  private static float[] readFloatAccessor(
      GltfJson.Document doc,
      ByteBuffer[] buffers,
      int accessorIndex,
      int componentCount,
      String expectedType,
      String sourceName)
      throws IOException {
    GltfJson.Accessor acc = getAccessor(doc, accessorIndex, sourceName);
    if (!expectedType.equals(acc.type())) {
      throw new IOException("Expected accessor type " + expectedType + " but got " + acc.type() + " in " + sourceName);
    }
    if (acc.componentType() != COMPONENT_FLOAT) {
      throw new IOException(
          "Expected FLOAT (5126) accessor componentType, got " + acc.componentType() + " in " + sourceName);
    }
    float[] out = new float[acc.count() * componentCount];
    if (acc.bufferView() == null) {
      return out;
    }
    GltfJson.BufferView bv = getBufferView(doc, acc.bufferView(), sourceName);
    ByteBuffer bin = resolveBufferSlice(doc, buffers, bv, sourceName);
    int bvOffset = bv.byteOffset() != null ? bv.byteOffset() : 0;
    int accOffset = acc.byteOffset() != null ? acc.byteOffset() : 0;
    int elemBytes = componentCount * Float.BYTES;
    int stride = bv.byteStride() != null ? bv.byteStride() : elemBytes;
    validateBufferSlice(bin, bvOffset, bv.byteLength(), accOffset, acc.count(), stride, elemBytes, sourceName);

    int baseStart = bvOffset + accOffset;
    for (int i = 0; i < acc.count(); i++) {
      int pos = baseStart + i * stride;
      for (int c = 0; c < componentCount; c++) {
        out[i * componentCount + c] = bin.getFloat(pos + c * Float.BYTES);
      }
    }
    return out;
  }

  private static float[] readNormalizedOrFloatAccessor(
      GltfJson.Document doc,
      ByteBuffer[] buffers,
      int accessorIndex,
      int componentCount,
      String expectedType,
      String sourceName)
      throws IOException {
    GltfJson.Accessor acc = getAccessor(doc, accessorIndex, sourceName);
    if (acc.componentType() == COMPONENT_FLOAT) {
      return readFloatAccessor(doc, buffers, accessorIndex, componentCount, expectedType, sourceName);
    }
    if (!expectedType.equals(acc.type())) {
      throw new IOException("Expected accessor type " + expectedType + " but got " + acc.type() + " in " + sourceName);
    }
    int compBytes =
        switch (acc.componentType()) {
          case COMPONENT_UNSIGNED_BYTE -> Byte.BYTES;
          case COMPONENT_UNSIGNED_SHORT -> Short.BYTES;
          default ->
              throw new IOException("Unsupported weight componentType " + acc.componentType() + " in " + sourceName);
        };
    float scale = acc.componentType() == COMPONENT_UNSIGNED_BYTE ? (1.0f / 255.0f) : (1.0f / 65535.0f);
    float[] out = new float[acc.count() * componentCount];
    if (acc.bufferView() == null) {
      return out;
    }
    GltfJson.BufferView bv = getBufferView(doc, acc.bufferView(), sourceName);
    ByteBuffer bin = resolveBufferSlice(doc, buffers, bv, sourceName);
    int bvOffset = bv.byteOffset() != null ? bv.byteOffset() : 0;
    int accOffset = acc.byteOffset() != null ? acc.byteOffset() : 0;
    int elemBytes = componentCount * compBytes;
    int stride = bv.byteStride() != null ? bv.byteStride() : elemBytes;
    validateBufferSlice(bin, bvOffset, bv.byteLength(), accOffset, acc.count(), stride, elemBytes, sourceName);

    int baseStart = bvOffset + accOffset;
    for (int i = 0; i < acc.count(); i++) {
      int pos = baseStart + i * stride;
      for (int c = 0; c < componentCount; c++) {
        int raw =
            acc.componentType() == COMPONENT_UNSIGNED_BYTE
                ? Byte.toUnsignedInt(bin.get(pos + c))
                : Short.toUnsignedInt(bin.getShort(pos + c * Short.BYTES));
        out[i * componentCount + c] = raw * scale;
      }
    }
    return out;
  }

  private static int[] readUnsignedIntAccessor(
      GltfJson.Document doc,
      ByteBuffer[] buffers,
      int accessorIndex,
      int componentCount,
      String expectedType,
      String sourceName)
      throws IOException {
    GltfJson.Accessor acc = getAccessor(doc, accessorIndex, sourceName);
    if (!expectedType.equals(acc.type())) {
      throw new IOException("Expected accessor type " + expectedType + " but got " + acc.type() + " in " + sourceName);
    }
    int compBytes =
        switch (acc.componentType()) {
          case COMPONENT_UNSIGNED_BYTE -> Byte.BYTES;
          case COMPONENT_UNSIGNED_SHORT -> Short.BYTES;
          case COMPONENT_UNSIGNED_INT -> Integer.BYTES;
          default ->
              throw new IOException("Unsupported integer componentType " + acc.componentType() + " in " + sourceName);
        };
    int[] out = new int[acc.count() * componentCount];
    if (acc.bufferView() == null) {
      return out;
    }
    GltfJson.BufferView bv = getBufferView(doc, acc.bufferView(), sourceName);
    ByteBuffer bin = resolveBufferSlice(doc, buffers, bv, sourceName);
    int bvOffset = bv.byteOffset() != null ? bv.byteOffset() : 0;
    int accOffset = acc.byteOffset() != null ? acc.byteOffset() : 0;
    int elemBytes = componentCount * compBytes;
    int stride = bv.byteStride() != null ? bv.byteStride() : elemBytes;
    validateBufferSlice(bin, bvOffset, bv.byteLength(), accOffset, acc.count(), stride, elemBytes, sourceName);

    int baseStart = bvOffset + accOffset;
    for (int i = 0; i < acc.count(); i++) {
      int pos = baseStart + i * stride;
      for (int c = 0; c < componentCount; c++) {
        int val =
            switch (acc.componentType()) {
              case COMPONENT_UNSIGNED_BYTE -> Byte.toUnsignedInt(bin.get(pos + c));
              case COMPONENT_UNSIGNED_SHORT -> Short.toUnsignedInt(bin.getShort(pos + c * Short.BYTES));
              default -> bin.getInt(pos + c * Integer.BYTES);
            };
        if (val < 0) {
          throw new IOException("Unsigned index overflow (" + Integer.toUnsignedString(val) + ") in " + sourceName);
        }
        out[i * componentCount + c] = val;
      }
    }
    return out;
  }

  private static void validateBufferSlice(
      ByteBuffer bin,
      int bvOffset,
      int bvLength,
      int accOffset,
      int count,
      int stride,
      int elemBytes,
      String sourceName)
      throws IOException {
    if (bvOffset < 0 || bvLength < 0 || bvOffset + bvLength > bin.limit()) {
      throw new IOException(
          "BufferView slice [" + bvOffset + ", +" + bvLength + "] exceeds BIN chunk in " + sourceName);
    }
    if (accOffset < 0 || stride < elemBytes || count < 0) {
      throw new IOException("Invalid accessor offset/stride in " + sourceName);
    }
    if (count > 0) {
      long endWithinView = (long) accOffset + (long) (count - 1) * stride + elemBytes;
      if (endWithinView > bvLength) {
        throw new IOException(
            "Accessor exceeds BufferView bounds (" + endWithinView + " > " + bvLength + ") in " + sourceName);
      }
    }
  }
}
