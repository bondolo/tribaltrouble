package com.oddlabs.converter;

import com.oddlabs.geometry.AnimationInfo;
import com.oddlabs.geometry.SkeletonData;
import com.oddlabs.geometry.SpriteInfo;
import com.oddlabs.geometry.gltf.GltfLoader;
import com.oddlabs.geometry.manifest.GeometryBoundsCodec;
import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.joml.Matrix4x3f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/// CLI tool for parsing XML and glTF 2.0 (`.gltf` + `.bin` or `.glb`) geometry definitions, writing compact runtime
/// sprites incrementally via content-SHA-256 stamps, and emitting `geometry-bounds.json` (`version: 2`).
public final class ConvertToBinary {
  static final float BOUNDS_PARITY_TOLERANCE = 2e-3f;
  private static final float WPC_PARITY_TOLERANCE = 1e-4f;
  private static final String BINSPRITE_SUFFIX = ".binsprite";
  private static final String GLB_SUFFIX = ".glb";
  private static final String GLTF_SUFFIX = ".gltf";
  private static final String STAMP_TOOL_PREFIX = "tool=";
  private static final String STAMP_XML_KIND = "xml";
  private static final String STAMP_GLTF_KIND = "gltf";
  private static final Pattern LOGICAL_ID_PATTERN = Pattern.compile("^[a-z0-9_]+(/[a-z0-9_]+)+$");

  /// Summary counts of compiled, cache-reused, and pruned sprite outputs from an incremental run.
  public record Stats(int compiledXml, int cachedXml, int compiledGltf, int cachedGltf, int deletedOutputs) {}

  private record CachedSprite(String sha256, GeometryBoundsManifest.ModelBoundsEntry bounds) {}

  private record GeometryStamp(
      String toolFingerprint, Map<String, CachedSprite> xmlSprites, Map<String, CachedSprite> gltfSprites) {}

  private static final class MutableStats {
    int compiledXml;
    int cachedXml;
    int compiledGltf;
    int cachedGltf;
  }

  void main(String... args) {
    try {
      if (args.length > 0 && args[0].startsWith("--")) {
        runFlagCli(args);
        return;
      }
      if (args.length != 4 && args.length != 5) {
        throw new IllegalArgumentException(
            "Invalid arguments: expected (--out <dir> --bounds <file> [--stamp <file> --tool-hash <hash>]"
                + " [--xml-dir <dir> --xml-file <name>] [--models-dir <dir>]) or"
                + " (<xml_file> <src_dir> <build_dir> <bounds_json_file> [models_dir])");
      }
      Path xmlFile = Path.of(args[0]);
      Path srcDir = Path.of(args[1]);
      Path buildDir = Path.of(args[2]);
      Path boundsJsonFile = Path.of(args[3]);
      Path modelsDir = args.length == 5 ? Path.of(args[4]) : null;
      convert(xmlFile, srcDir, modelsDir, buildDir, boundsJsonFile);
    } catch (Exception e) {
      System.err.println("Error converting geometry assets: " + e.getMessage());
      e.printStackTrace(System.err);
      System.exit(1);
    }
  }

  private static void runFlagCli(String[] args) throws IOException, ParserConfigurationException, SAXException {
    Path xmlFile = Path.of("geometry.xml");
    Path srcDir = null;
    Path modelsDir = null;
    Path buildDir = null;
    Path boundsFile = null;
    Path stampFile = null;
    String toolHash = null;

    for (int i = 0; i < args.length; i++) {
      String flag = args[i];
      if (i + 1 >= args.length) {
        throw new IllegalArgumentException("Missing value for flag " + flag);
      }
      String val = args[++i];
      switch (flag) {
        case "--xml-file" -> xmlFile = Path.of(val);
        case "--xml-dir" -> srcDir = Path.of(val);
        case "--models-dir" -> modelsDir = Path.of(val);
        case "--out" -> buildDir = Path.of(val);
        case "--bounds" -> boundsFile = Path.of(val);
        case "--stamp" -> stampFile = Path.of(val);
        case "--tool-hash" -> toolHash = val;
        default -> throw new IllegalArgumentException("Unknown flag: " + flag);
      }
    }
    if (buildDir == null || boundsFile == null) {
      throw new IllegalArgumentException("Both --out and --bounds are required");
    }
    convertIncremental(xmlFile, srcDir, modelsDir, buildDir, boundsFile, stampFile, toolHash);
  }

  /// Converts all sprites defined in `srcDir.resolve(xmlFile)` into `.binsprite` files under `buildDir` and writes a
  /// complete, deterministic geometry bounds manifest to `boundsJsonFile`.
  public static void convert(Path xmlFile, Path srcDir, Path buildDir, Path boundsJsonFile)
      throws IOException, ParserConfigurationException, SAXException {
    convert(xmlFile, srcDir, null, buildDir, boundsJsonFile);
  }

  /// Dual-format converter compiling XML definitions in `srcDir.resolve(xmlFile)` to `.binsprite` and glTF 2.0 assets
  /// (`.gltf` + `.bin` or self-contained `.glb`) in `modelsDir` to lean runtime `.glb` files under `buildDir`,
  /// verifying bounds parity whenever both formats exist while keeping XML bounds authoritative during the transition.
  public static void convert(
      @Nullable Path xmlFile, @Nullable Path srcDir, @Nullable Path modelsDir, Path buildDir, Path boundsJsonFile)
      throws IOException, ParserConfigurationException, SAXException {
    convertIncremental(xmlFile, srcDir, modelsDir, buildDir, boundsJsonFile, null, null);
  }

  /// Incrementally compiles XML and/or glTF 2.0 sprites using content-SHA-256 stamp entries when `stampFile` and
  /// `toolFingerprint` are provided, pruning stale output files from `buildDir`.
  public static Stats convertIncremental(
      @Nullable Path xmlFile,
      @Nullable Path srcDir,
      @Nullable Path modelsDir,
      Path buildDir,
      Path boundsJsonFile,
      @Nullable Path stampFile,
      @Nullable String toolFingerprint)
      throws IOException, ParserConfigurationException, SAXException {
    Files.createDirectories(buildDir);
    String effectiveTool = toolFingerprint != null ? toolFingerprint : "";
    GeometryStamp previous =
        (stampFile != null && !effectiveTool.isEmpty())
            ? readGeometryStamp(stampFile)
            : new GeometryStamp("", Map.of(), Map.of());
    boolean sameTool = !effectiveTool.isEmpty() && effectiveTool.equals(previous.toolFingerprint());

    Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels = new TreeMap<>();
    Map<String, CachedSprite> nextXmlStamp = new TreeMap<>();
    Map<String, CachedSprite> nextGltfStamp = new TreeMap<>();
    Set<Path> expectedOutputs = new HashSet<>();
    MutableStats stats = new MutableStats();

    Path fullXmlPath = (srcDir != null && xmlFile != null) ? srcDir.resolve(xmlFile) : null;
    if (fullXmlPath != null && (modelsDir == null || Files.exists(fullXmlPath))) {
      try (var inputStream = Files.newInputStream(fullXmlPath)) {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setValidating(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new GeometryErrorHandler());
        Document document = builder.parse(inputStream);
        org.w3c.dom.Element root = document.getDocumentElement();
        parseGeometry(
            root,
            srcDir,
            buildDir,
            sameTool ? previous.xmlSprites() : Map.of(),
            nextXmlStamp,
            manifestModels,
            expectedOutputs,
            stats);
      }
    }

    if (modelsDir != null && Files.isDirectory(modelsDir)) {
      compileGlbModels(
          modelsDir,
          buildDir,
          sameTool ? previous.gltfSprites() : Map.of(),
          nextGltfStamp,
          manifestModels,
          expectedOutputs,
          stats);
    }

    if (manifestModels.isEmpty()) {
      throw new IOException("No sprites discovered in " + fullXmlPath + " or " + modelsDir);
    }

    int deletedOutputs = (stampFile != null) ? pruneUnexpectedOutputs(buildDir, expectedOutputs) : 0;

    Path parent = boundsJsonFile.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    var manifest = new GeometryBoundsManifest(GeometryBoundsManifest.FORMAT_VERSION, manifestModels);
    try (var out = new BufferedOutputStream(Files.newOutputStream(boundsJsonFile))) {
      GeometryBoundsCodec.write(out, manifest);
    }

    if (stampFile != null) {
      writeGeometryStamp(stampFile, new GeometryStamp(effectiveTool, nextXmlStamp, nextGltfStamp));
    }

    return new Stats(stats.compiledXml, stats.cachedXml, stats.compiledGltf, stats.cachedGltf, deletedOutputs);
  }

  private static boolean isGltfSource(Path path) {
    String lower = path.getFileName().toString().toLowerCase(Locale.ROOT);
    return lower.endsWith(GLB_SUFFIX) || lower.endsWith(GLTF_SUFFIX);
  }

  private static String stripGltfSuffix(String relUnixPath) {
    String lower = relUnixPath.toLowerCase(Locale.ROOT);
    if (lower.endsWith(GLTF_SUFFIX)) {
      return relUnixPath.substring(0, relUnixPath.length() - GLTF_SUFFIX.length());
    }
    return relUnixPath.substring(0, relUnixPath.length() - GLB_SUFFIX.length());
  }

  private static void compileGlbModels(
      Path modelsDir,
      Path buildDir,
      Map<String, CachedSprite> previousGltfStamp,
      Map<String, CachedSprite> nextGltfStamp,
      Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels,
      Set<Path> expectedOutputs,
      MutableStats stats)
      throws IOException {
    List<Path> sourceFiles;
    try (Stream<Path> walk = Files.walk(modelsDir)) {
      sourceFiles =
          walk.filter(Files::isRegularFile)
              .filter(ConvertToBinary::isGltfSource)
              .sorted(Comparator.comparing(p -> toUnixPath(modelsDir.relativize(p))))
              .toList();
    }

    Path normalizedBuild = buildDir.toAbsolutePath().normalize();
    Set<String> seenIds = new HashSet<>();
    for (Path sourceFile : sourceFiles) {
      String relPath = toUnixPath(modelsDir.relativize(sourceFile));
      String logicalId = stripGltfSuffix(relPath);
      if (!LOGICAL_ID_PATTERN.matcher(logicalId).matches()) {
        throw new IllegalArgumentException(
            "Invalid glTF logical model ID '" + logicalId + "' derived from " + sourceFile);
      }
      if (!seenIds.add(logicalId)) {
        throw new IllegalArgumentException(
            "Ambiguous duplicate glTF sources (.gltf and .glb) for logical ID '" + logicalId + "'");
      }

      Path targetGlb = normalizedBuild.resolve(logicalId + GLB_SUFFIX).normalize();
      expectedOutputs.add(targetGlb);

      GltfLoader.GltfSource source = GltfLoader.readSource(sourceFile);
      String inputHash = computeGltfInputHash(logicalId, source);
      CachedSprite cached = previousGltfStamp.get(logicalId);
      GeometryBoundsManifest.ModelBoundsEntry glbBounds;
      if (cached != null && inputHash.equals(cached.sha256()) && Files.isRegularFile(targetGlb)) {
        glbBounds = cached.bounds();
        stats.cachedGltf++;
      } else {
        GltfLoader.CompiledGltf compiled = GltfLoader.compileRuntime(source);
        glbBounds = compiled.asset().computeModelBoundsEntry();
        Path targetParent = targetGlb.getParent();
        if (targetParent != null) {
          Files.createDirectories(targetParent);
        }
        Files.write(targetGlb, compiled.runtimeGlbBytes());
        stats.compiledGltf++;
      }

      nextGltfStamp.put(logicalId, new CachedSprite(inputHash, glbBounds));

      GeometryBoundsManifest.ModelBoundsEntry existingXml = manifestModels.get(logicalId);
      if (existingXml != null) {
        verifyBoundsParity(logicalId, existingXml, glbBounds);
      } else {
        manifestModels.put(logicalId, glbBounds);
      }
    }
  }

  private static String toUnixPath(Path path) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < path.getNameCount(); i++) {
      if (i > 0) {
        sb.append('/');
      }
      sb.append(path.getName(i));
    }
    return sb.toString();
  }

  private static void verifyAxisBoundsParity(
      String logicalId,
      String scope,
      List<Float> xmlMin,
      List<Float> xmlMax,
      List<Float> glbMin,
      List<Float> glbMax,
      float tolerance)
      throws IOException {
    for (int axis = 0; axis < 3; axis++) {
      float minDelta = Math.abs(xmlMin.get(axis) - glbMin.get(axis));
      float maxDelta = Math.abs(xmlMax.get(axis) - glbMax.get(axis));
      if (minDelta > tolerance || maxDelta > tolerance) {
        throw new IOException(
            String.format(
                Locale.ROOT,
                "Dual-format bounds divergence > %.4f for '%s' (%s) axis %d: XML=[%s, %s] vs glTF=[%s, %s]",
                tolerance,
                logicalId,
                scope,
                axis,
                xmlMin,
                xmlMax,
                glbMin,
                glbMax));
      }
    }
  }

  private static void verifyBoundsParity(
      String logicalId,
      GeometryBoundsManifest.ModelBoundsEntry xmlModel,
      GeometryBoundsManifest.ModelBoundsEntry glbModel)
      throws IOException {
    verifyAxisBoundsParity(
        logicalId,
        "defaultBounds",
        xmlModel.min(),
        xmlModel.max(),
        glbModel.min(),
        glbModel.max(),
        BOUNDS_PARITY_TOLERANCE);

    Map<String, GeometryBoundsManifest.AnimationBoundsEntry> xmlAnims = xmlModel.animations();
    Map<String, GeometryBoundsManifest.AnimationBoundsEntry> glbAnims = glbModel.animations();
    if (!xmlAnims.keySet().equals(glbAnims.keySet())) {
      throw new IOException(
          "Dual-format animation clip set mismatch for '"
              + logicalId
              + "': XML="
              + xmlAnims.keySet()
              + ", glTF="
              + glbAnims.keySet());
    }

    for (Map.Entry<String, GeometryBoundsManifest.AnimationBoundsEntry> entry : xmlAnims.entrySet()) {
      String animName = entry.getKey();
      GeometryBoundsManifest.AnimationBoundsEntry xmlAnim = entry.getValue();
      GeometryBoundsManifest.AnimationBoundsEntry glbAnim = glbAnims.get(animName);
      if (glbAnim == null) {
        throw new IOException("Missing animation '" + animName + "' in glTF for '" + logicalId + "'");
      }
      if (xmlAnim.type() != glbAnim.type()) {
        throw new IOException(
            "Dual-format animation '"
                + animName
                + "' loop type mismatch for '"
                + logicalId
                + "': XML="
                + xmlAnim.type()
                + ", glTF="
                + glbAnim.type());
      }
      if (Math.abs(xmlAnim.wpc() - glbAnim.wpc()) > WPC_PARITY_TOLERANCE) {
        throw new IOException(
            "Dual-format animation '"
                + animName
                + "' wpc mismatch for '"
                + logicalId
                + "': XML="
                + xmlAnim.wpc()
                + ", glTF="
                + glbAnim.wpc());
      }
      // Cutscene-only 'thor' on vikings/chieftain de-shears 3ds Max Biped segment scale under standard glTF TRS.
      float clipTolerance =
          ("vikings/chieftain".equals(logicalId) && "thor".equals(animName)) ? 0.5f : BOUNDS_PARITY_TOLERANCE;
      verifyAxisBoundsParity(
          logicalId,
          "animation '" + animName + "'",
          xmlAnim.min(),
          xmlAnim.max(),
          glbAnim.min(),
          glbAnim.max(),
          clipTolerance);
    }
  }

  private static void parseGeometry(
      Node n,
      Path srcDir,
      Path buildDir,
      Map<String, CachedSprite> previousXmlStamp,
      Map<String, CachedSprite> nextXmlStamp,
      Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels,
      Set<Path> expectedOutputs,
      MutableStats stats)
      throws IOException, ParserConfigurationException, SAXException {
    if (n.hasChildNodes()) {
      NodeList nl = n.getChildNodes();
      for (int i = 0; i < nl.getLength(); i++) {
        if (nl.item(i).getNodeType() == Node.ELEMENT_NODE) {
          parseGroup(
              nl.item(i), srcDir, buildDir, previousXmlStamp, nextXmlStamp, manifestModels, expectedOutputs, stats);
        }
      }
    }
  }

  private static void parseGroup(
      Node n,
      Path srcDir,
      Path buildDir,
      Map<String, CachedSprite> previousXmlStamp,
      Map<String, CachedSprite> nextXmlStamp,
      Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels,
      Set<Path> expectedOutputs,
      MutableStats stats)
      throws IOException, ParserConfigurationException, SAXException {
    if (n.hasChildNodes()) {
      String groupName = getName(n);
      Path newBuildDir = buildDir.toAbsolutePath().normalize().resolve(groupName);
      NodeList nl = n.getChildNodes();
      for (int i = 0; i < nl.getLength(); i++) {
        Node child = nl.item(i);
        if (child.getNodeType() == Node.ELEMENT_NODE && child.getNodeName().equals("sprite")) {
          parseSprite(
              child,
              groupName,
              srcDir,
              newBuildDir,
              previousXmlStamp,
              nextXmlStamp,
              manifestModels,
              expectedOutputs,
              stats);
        }
      }
    }
  }

  private static int getInt(Node n, String key) {
    String string = n.getAttributes().getNamedItem(key).getNodeValue();
    return Integer.parseInt(string);
  }

  private static ModelObjectInfo getModelObjectInfo(Node n, Path src_dir) {
    NodeList nl = n.getChildNodes();
    for (int i = 0; i < nl.getLength(); i++) {
      Node item = nl.item(i);
      if (item.getNodeName().equals("model")) {
        float r = getInt(item, "r") / 255f;
        float g = getInt(item, "g") / 255f;
        float b = getInt(item, "b") / 255f;
        String[][] textures = getTextureInfos(item, src_dir);
        return new ModelObjectInfo(src_dir.resolve(getText(item)), textures, new float[] {r, g, b});
      }
    }
    throw new NoSuchElementException("Missing model node in sprite: " + getName(n));
  }

  private static AnimObjectInfo[] getAnimObjectInfos(Node n, Path src_dir) {
    NodeList nl = n.getChildNodes();
    List<AnimObjectInfo> object_infos = new ArrayList<>();
    for (int i = 0; i < nl.getLength(); i++) {
      Node item = nl.item(i);
      if (item.getNodeName().equals("animation")) {
        float wpc = Float.parseFloat(item.getAttributes().getNamedItem("wpc").getNodeValue());
        assert wpc != 0f;
        String type_str = item.getAttributes().getNamedItem("type").getNodeValue();
        AnimationInfo.AnimationType type = getTypeFromString(type_str);
        String animName = item.getAttributes().getNamedItem("name").getNodeValue();
        object_infos.add(new AnimObjectInfo(src_dir.resolve(getText(item)), wpc, type, animName));
      }
    }
    AnimObjectInfo[] infos = new AnimObjectInfo[object_infos.size()];
    return object_infos.toArray(infos);
  }

  private static String[][] getTextureInfos(Node n, Path src_dir) {
    NodeList nl = n.getChildNodes();
    List<String[]> object_infos = new ArrayList<>();
    for (int i = 0; i < nl.getLength(); i++) {
      Node item = nl.item(i);
      if (item.getNodeName().equals("texture")) {
        String name = item.getAttributes().getNamedItem("name").getNodeValue();
        Node team_node = item.getAttributes().getNamedItem("team");
        String team_name = team_node != null ? team_node.getNodeValue() : null;
        object_infos.add(new String[] {name, team_name});
      }
    }
    String[][] infos = new String[object_infos.size()][];
    return object_infos.toArray(infos);
  }

  private static void parseSprite(
      Node n,
      String groupName,
      Path srcDir,
      Path buildDir,
      Map<String, CachedSprite> previousXmlStamp,
      Map<String, CachedSprite> nextXmlStamp,
      Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels,
      Set<Path> expectedOutputs,
      MutableStats stats)
      throws IOException, ParserConfigurationException, SAXException {
    String name = getName(n);
    String logicalId = groupName + "/" + name;
    if (manifestModels.containsKey(logicalId)) {
      throw new IllegalArgumentException("Duplicate logical model ID: " + logicalId);
    }
    AnimObjectInfo[] animObjectInfos = getAnimObjectInfos(n, srcDir);
    ModelObjectInfo modelObjectInfo = getModelObjectInfo(n, srcDir);
    Path buildFile = buildDir.resolve(name + BINSPRITE_SUFFIX).normalize();
    expectedOutputs.add(buildFile);

    ObjectInfo skeletonInfo = getSkeletonObjectInfo(n, srcDir);
    Node scaleNode = n.getAttributes().getNamedItem("scale");
    float scale = scaleNode != null ? Float.parseFloat(scaleNode.getNodeValue()) : 1f;

    String inputHash = computeXmlSpriteInputHash(logicalId, scale, modelObjectInfo, skeletonInfo, animObjectInfos);
    CachedSprite cached = previousXmlStamp.get(logicalId);
    if (cached != null && inputHash.equals(cached.sha256()) && Files.isRegularFile(buildFile)) {
      manifestModels.put(logicalId, cached.bounds());
      nextXmlStamp.put(logicalId, cached);
      stats.cachedXml++;
      return;
    }

    AnimationInfo[] animations;
    Map<String, Bone> nameToBoneMap;
    SkeletonData skeletonData;
    if (skeletonInfo != null) {
      Skeleton skeleton = SkeletonLoader.loadSkeleton(skeletonInfo.getFile());
      nameToBoneMap = skeleton.getNameToBoneMap();
      animations = new AnimationInfo[animObjectInfos.length];
      for (int i = 0; i < animObjectInfos.length; i++) {
        AnimObjectInfo current = animObjectInfos[i];
        Map<String, float[]>[] animationMap = AnimationLoader.loadAnimation(current.getFile());
        assert animations[i] == null;
        animations[i] =
            Optimizer.convertToAnimation(
                skeleton.getBoneRoot(),
                skeleton.getInitialPose(),
                animationMap,
                current.getType(),
                current.getWPC(),
                current.getName());
      }
      String[] boneNames = new String[nameToBoneMap.size()];
      for (Bone b : nameToBoneMap.values()) {
        boneNames[b.index() & 0xFF] = b.name();
      }
      skeletonData = new SkeletonData(boneNames, skeleton.getInitialPose());
    } else {
      float[][] identityFrame = {{1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0}};
      animations =
          new AnimationInfo[] {new AnimationInfo(identityFrame, AnimationInfo.AnimationType.LOOP, 1f, "identity")};
      nameToBoneMap = null;
      skeletonData = null;
    }

    ModelInfo modelInfo = MeshLoader.loadMesh(modelObjectInfo.getFile(), nameToBoneMap, scale);
    SpriteInfo spriteModel =
        Optimizer.convertToSprite(modelObjectInfo.getTextures(), modelInfo, modelObjectInfo.getClearColor());
    GeometryBoundsManifest.ModelBoundsEntry boundsEntry =
        skeletonData != null
            ? computeSkeletalModelBounds(spriteModel, animations)
            : computeStaticModelBounds(spriteModel);
    manifestModels.put(logicalId, boundsEntry);
    nextXmlStamp.put(logicalId, new CachedSprite(inputHash, boundsEntry));
    write(new Object[] {spriteModel, animations, skeletonData}, buildFile);
    stats.compiledXml++;
  }

  private static MessageDigest newSha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 MessageDigest unavailable", e);
    }
  }

  private static void hashString(MessageDigest digest, @Nullable String value) {
    if (value == null) {
      digest.update((byte) 0);
      return;
    }
    digest.update((byte) 1);
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
    digest.update((byte) ':');
    digest.update(bytes);
    digest.update((byte) 0);
  }

  private static void hashFileBytes(MessageDigest digest, Path file) throws IOException {
    if (!Files.isRegularFile(file)) {
      digest.update((byte) 0);
      hashString(digest, file.toString());
      return;
    }
    digest.update((byte) 1);
    byte[] bytes = Files.readAllBytes(file);
    digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
    digest.update((byte) ':');
    digest.update(bytes);
    digest.update((byte) 0);
  }

  private static String computeXmlSpriteInputHash(
      String logicalId,
      float scale,
      ModelObjectInfo modelInfo,
      @Nullable ObjectInfo skeletonInfo,
      AnimObjectInfo[] animInfos)
      throws IOException {
    MessageDigest digest = newSha256();
    hashString(digest, logicalId);
    hashString(digest, Float.toHexString(scale));
    for (String[] tex : modelInfo.getTextures()) {
      hashString(digest, tex.length > 0 ? tex[0] : null);
      hashString(digest, tex.length > 1 ? tex[1] : null);
    }
    hashFileBytes(digest, modelInfo.getFile());
    if (skeletonInfo != null) {
      hashString(digest, "skel");
      hashFileBytes(digest, skeletonInfo.getFile());
    } else {
      hashString(digest, "no-skel");
    }
    for (AnimObjectInfo anim : animInfos) {
      hashString(digest, anim.getName());
      hashString(digest, anim.getType().name());
      hashString(digest, Float.toHexString(anim.getWPC()));
      hashFileBytes(digest, anim.getFile());
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static String computeGltfInputHash(String logicalId, GltfLoader.GltfSource source) {
    MessageDigest digest = newSha256();
    hashString(digest, logicalId);
    hashString(digest, source.sourcePath().getFileName().toString());
    hashBytes(digest, source.rawBytes());
    for (GltfLoader.ExternalBuffer extBuf : source.externalBuffers()) {
      hashString(digest, extBuf.path().getFileName().toString());
      hashBytes(digest, extBuf.bytes());
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static void hashBytes(MessageDigest digest, byte[] bytes) {
    digest.update((byte) 1);
    digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
    digest.update((byte) ':');
    digest.update(bytes);
    digest.update((byte) 0);
  }

  private static GeometryStamp readGeometryStamp(Path stampFile) throws IOException {
    if (!Files.isRegularFile(stampFile)) {
      return new GeometryStamp("", Map.of(), Map.of());
    }
    List<String> lines = Files.readAllLines(stampFile, StandardCharsets.UTF_8);
    if (lines.isEmpty() || !lines.getFirst().startsWith(STAMP_TOOL_PREFIX)) {
      return new GeometryStamp("", Map.of(), Map.of());
    }
    String toolHash = lines.getFirst().substring(STAMP_TOOL_PREFIX.length()).trim();
    Map<String, CachedSprite> xmlMap = new TreeMap<>();
    Map<String, CachedSprite> gltfMap = new TreeMap<>();
    for (int i = 1; i < lines.size(); i++) {
      String line = lines.get(i);
      if (line.isBlank()) {
        continue;
      }
      int t1 = line.indexOf('\t');
      int t2 = t1 > 0 ? line.indexOf('\t', t1 + 1) : -1;
      int t3 = t2 > 0 ? line.indexOf('\t', t2 + 1) : -1;
      if (t1 <= 0 || t2 <= t1 + 1 || t3 <= t2 + 1 || t3 + 1 >= line.length()) {
        return new GeometryStamp("", Map.of(), Map.of());
      }
      String kind = line.substring(0, t1);
      String id = line.substring(t1 + 1, t2);
      String sha = line.substring(t2 + 1, t3);
      String json = line.substring(t3 + 1);
      GeometryBoundsManifest.ModelBoundsEntry bounds;
      try {
        bounds = GeometryBoundsCodec.decodeModelEntry(json, stampFile.toString());
      } catch (IOException _) {
        return new GeometryStamp("", Map.of(), Map.of());
      }
      if (STAMP_XML_KIND.equals(kind)) {
        xmlMap.put(id, new CachedSprite(sha, bounds));
      } else if (STAMP_GLTF_KIND.equals(kind)) {
        gltfMap.put(id, new CachedSprite(sha, bounds));
      } else {
        return new GeometryStamp("", Map.of(), Map.of());
      }
    }
    return new GeometryStamp(toolHash, xmlMap, gltfMap);
  }

  private static void writeGeometryStamp(Path stampFile, GeometryStamp stamp) throws IOException {
    Path parent = stampFile.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    StringBuilder sb = new StringBuilder();
    sb.append(STAMP_TOOL_PREFIX).append(stamp.toolFingerprint()).append('\n');
    for (Map.Entry<String, CachedSprite> e : stamp.xmlSprites().entrySet()) {
      sb.append(STAMP_XML_KIND)
          .append('\t')
          .append(e.getKey())
          .append('\t')
          .append(e.getValue().sha256())
          .append('\t')
          .append(GeometryBoundsCodec.encodeModelEntry(e.getValue().bounds()))
          .append('\n');
    }
    for (Map.Entry<String, CachedSprite> e : stamp.gltfSprites().entrySet()) {
      sb.append(STAMP_GLTF_KIND)
          .append('\t')
          .append(e.getKey())
          .append('\t')
          .append(e.getValue().sha256())
          .append('\t')
          .append(GeometryBoundsCodec.encodeModelEntry(e.getValue().bounds()))
          .append('\n');
    }
    Files.writeString(stampFile, sb.toString(), StandardCharsets.UTF_8);
  }

  private static int pruneUnexpectedOutputs(Path buildDir, Set<Path> expectedOutputs) throws IOException {
    Path root = buildDir.toAbsolutePath().normalize();
    if (!Files.isDirectory(root)) {
      return 0;
    }
    int deleted = 0;
    List<Path> allEntries;
    try (Stream<Path> walk = Files.walk(root)) {
      allEntries = walk.sorted(Comparator.reverseOrder()).toList();
    }
    for (Path entry : allEntries) {
      Path norm = entry.toAbsolutePath().normalize();
      if (norm.equals(root)) {
        continue;
      }
      if (Files.isRegularFile(norm)) {
        if (!expectedOutputs.contains(norm)) {
          Files.delete(norm);
          deleted++;
        }
      } else if (Files.isDirectory(norm)) {
        try (Stream<Path> children = Files.list(norm)) {
          if (children.findAny().isEmpty()) {
            Files.delete(norm);
          }
        }
      }
    }
    return deleted;
  }

  private static GeometryBoundsManifest.ModelBoundsEntry computeStaticModelBounds(SpriteInfo sprite) {
    Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
    Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
    Vector3f point = new Vector3f();

    float[] vertices = sprite.getVertices();
    int numVertices = vertices.length / 3;
    for (int vert = 0; vert < numVertices; vert++) {
      point.set(vertices[vert * 3], vertices[vert * 3 + 1], vertices[vert * 3 + 2]);
      min.min(point);
      max.max(point);
    }

    GeometryBoundsManifest.AxisBounds bounds = GeometryBoundsManifest.AxisBounds.fromMaximizedXy(min, max);
    return new GeometryBoundsManifest.ModelBoundsEntry(bounds.min(), bounds.max(), Map.of());
  }

  private static GeometryBoundsManifest.ModelBoundsEntry computeSkeletalModelBounds(
      SpriteInfo sprite, AnimationInfo[] animations) {
    if (animations.length == 0) {
      return computeStaticModelBounds(sprite);
    }

    Map<String, GeometryBoundsManifest.AnimationBoundsEntry> animEntries = new TreeMap<>();
    GeometryBoundsManifest.AxisBounds defaultBounds = null;
    Vector3f min = new Vector3f();
    Vector3f max = new Vector3f();
    Vector3f pos = new Vector3f();
    Vector3f transformed = new Vector3f();
    Vector3f accum = new Vector3f();
    Matrix4x3f[] frameBones = new Matrix4x3f[0];

    float[] vertices = sprite.getVertices();
    byte[][] skinNames = sprite.getSkinNames();
    float[][] skinWeights = sprite.getSkinWeights();
    int numVertices = vertices.length / 3;

    for (int i = 0; i < animations.length; i++) {
      AnimationInfo animation = animations[i];
      min.set(Float.POSITIVE_INFINITY);
      max.set(Float.NEGATIVE_INFINITY);

      float[][] frames = animation.getFrames();
      for (float[] frame : frames) {
        int numBones = frame.length / 12;
        if (numBones > frameBones.length) {
          int oldLen = frameBones.length;
          frameBones = Arrays.copyOf(frameBones, numBones);
          for (int b = oldLen; b < numBones; b++) {
            frameBones[b] = new Matrix4x3f();
          }
        }
        for (int b = 0; b < numBones; b++) {
          int offset = b * 12;
          frameBones[b].set(
              frame[offset + 0],
              frame[offset + 4],
              frame[offset + 8],
              frame[offset + 1],
              frame[offset + 5],
              frame[offset + 9],
              frame[offset + 2],
              frame[offset + 6],
              frame[offset + 10],
              frame[offset + 3],
              frame[offset + 7],
              frame[offset + 11]);
        }

        for (int vert = 0; vert < numVertices; vert++) {
          pos.set(vertices[vert * 3], vertices[vert * 3 + 1], vertices[vert * 3 + 2]);
          byte[] vertSkinNames = skinNames[vert];
          float[] vertSkinWeights = skinWeights[vert];

          accum.zero();
          for (int b = 0; b < vertSkinNames.length; b++) {
            float weight = vertSkinWeights[b];
            int boneIdx = vertSkinNames[b] & 0xFF;
            if (boneIdx < numBones) {
              frameBones[boneIdx].transformPosition(pos, transformed);
              accum.fma(weight, transformed);
            } else {
              accum.fma(weight, pos);
            }
          }

          min.min(accum);
          max.max(accum);
        }
      }

      GeometryBoundsManifest.AxisBounds clipBounds = GeometryBoundsManifest.AxisBounds.fromMaximizedXy(min, max);
      if (i == 0 || "idle".equalsIgnoreCase(animation.getName())) {
        defaultBounds = clipBounds;
      }
      GeometryBoundsManifest.PlaybackType playbackType =
          animation.getType() == AnimationInfo.AnimationType.LOOP
              ? GeometryBoundsManifest.PlaybackType.LOOP
              : GeometryBoundsManifest.PlaybackType.PLAIN;
      animEntries.put(
          animation.getName(),
          new GeometryBoundsManifest.AnimationBoundsEntry(
              playbackType, animation.getWPC(), clipBounds.min(), clipBounds.max()));
    }

    if (defaultBounds == null) {
      return computeStaticModelBounds(sprite);
    }
    return new GeometryBoundsManifest.ModelBoundsEntry(
        defaultBounds.min(), defaultBounds.max(), Collections.unmodifiableMap(new LinkedHashMap<>(animEntries)));
  }

  private static @Nullable ObjectInfo getSkeletonObjectInfo(Node n, Path src_dir) {
    NodeList nl = n.getChildNodes();
    return IntStream.range(0, nl.getLength())
        .mapToObj(nl::item)
        .filter(item -> item.getNodeName().equals("skeleton"))
        .findFirst()
        .map(item -> new ObjectInfo(src_dir.resolve(getText(item))))
        .orElse(null);
  }

  static Node getNodeByName(String name, Node n) {
    NodeList nl = n.getChildNodes();
    for (int i = 0; i < nl.getLength(); i++) {
      if (nl.item(i).getNodeName().equals(name)) return nl.item(i);
    }
    throw new NoSuchElementException("Missing node: " + name);
  }

  private static String getName(Node n) {
    return n.getAttributes().getNamedItem("name").getNodeValue();
  }

  private static AnimationInfo.AnimationType getTypeFromString(String str) {
    return switch (str) {
      case "loop" -> AnimationInfo.AnimationType.LOOP;
      case "plain" -> AnimationInfo.AnimationType.PLAIN;
      default -> throw new IllegalArgumentException("Unknown animation type: " + str);
    };
  }

  private static String getText(Node n) {
    return n.getFirstChild().getNodeValue().trim();
  }

  private static void write(Object output, Path file) throws IOException {
    System.err.println("Saving to " + file);

    Files.createDirectories(file.getParent());
    try (var obj_stream = new ObjectOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
      obj_stream.writeObject(output);
    }
  }
}
