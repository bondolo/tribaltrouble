package com.oddlabs.converter;

import com.oddlabs.geometry.AnimationInfo;
import com.oddlabs.geometry.SkeletonData;
import com.oddlabs.geometry.SpriteInfo;
import com.oddlabs.geometry.manifest.GeometryBoundsCodec;
import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.TreeMap;
import java.util.stream.IntStream;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/// CLI tool for parsing XML geometry definitions, writing binary sprites, and emitting `geometry-bounds.json`.
public final class ConvertToBinary {
  void main(String... args) {
    if (args.length != 4) {
      throw new IllegalArgumentException(
          "Invalid number of arguments : <xml_file> <src_dir> <build_dir> <bounds_json_file>");
    }
    Path xml_file = Path.of(args[0]);
    Path src_dir = Path.of(args[1]);
    Path build_dir = Path.of(args[2]);
    Path bounds_json_file = Path.of(args[3]);

    try {
      convert(xml_file, src_dir, build_dir, bounds_json_file);
    } catch (Exception e) {
      System.err.println("Error processing " + xml_file);
      e.printStackTrace(System.err);
      System.exit(1);
    }
  }

  /// Converts all sprites defined in `srcDir.resolve(xmlFile)` into `.binsprite` files under `buildDir` and writes a
  /// complete, deterministic geometry bounds manifest to `boundsJsonFile`.
  public static void convert(Path xmlFile, Path srcDir, Path buildDir, Path boundsJsonFile)
      throws IOException, ParserConfigurationException, SAXException {
    Path fullXmlPath = srcDir.resolve(xmlFile);
    Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels = new TreeMap<>();
    try (var inputStream = Files.newInputStream(fullXmlPath)) {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setValidating(true);
      DocumentBuilder builder = factory.newDocumentBuilder();
      builder.setErrorHandler(new GeometryErrorHandler());
      Document document = builder.parse(inputStream);
      org.w3c.dom.Element root = document.getDocumentElement();
      parseGeometry(root, srcDir, buildDir, manifestModels);
    }
    Path parent = boundsJsonFile.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    var manifest = new GeometryBoundsManifest(GeometryBoundsManifest.FORMAT_VERSION, manifestModels);
    try (var out = new BufferedOutputStream(Files.newOutputStream(boundsJsonFile))) {
      GeometryBoundsCodec.write(out, manifest);
    }
  }

  private static void parseGeometry(
      Node n, Path srcDir, Path buildDir, Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels)
      throws IOException, ParserConfigurationException, SAXException {
    if (n.hasChildNodes()) {
      NodeList nl = n.getChildNodes();
      for (int i = 0; i < nl.getLength(); i++) {
        if (nl.item(i).getNodeType() == Node.ELEMENT_NODE) {
          parseGroup(nl.item(i), srcDir, buildDir, manifestModels);
        }
      }
    }
  }

  private static void parseGroup(
      Node n, Path srcDir, Path buildDir, Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels)
      throws IOException, ParserConfigurationException, SAXException {
    if (n.hasChildNodes()) {
      String groupName = getName(n);
      Path newBuildDir = buildDir.resolve(groupName);
      NodeList nl = n.getChildNodes();
      for (int i = 0; i < nl.getLength(); i++) {
        Node child = nl.item(i);
        if (child.getNodeType() == Node.ELEMENT_NODE && child.getNodeName().equals("sprite")) {
          parseSprite(child, groupName, srcDir, newBuildDir, manifestModels);
        }
      }
    }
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
        String team_name;
        if (team_node != null) team_name = team_node.getNodeValue();
        else team_name = null;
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
      Map<String, GeometryBoundsManifest.ModelBoundsEntry> manifestModels)
      throws IOException, ParserConfigurationException, SAXException {
    String name = getName(n);
    String logicalId = groupName + "/" + name;
    if (manifestModels.containsKey(logicalId)) {
      throw new IllegalArgumentException("Duplicate logical model ID: " + logicalId);
    }
    AnimObjectInfo[] animObjectInfos = getAnimObjectInfos(n, srcDir);
    ModelObjectInfo modelObjectInfo = getModelObjectInfo(n, srcDir);
    Path buildFile = buildDir.resolve(name + ".binsprite");

    ObjectInfo skeletonInfo = getSkeletonObjectInfo(n, srcDir);
    float scale;
    Node scaleNode = n.getAttributes().getNamedItem("scale");
    if (scaleNode != null) {
      scale = Float.parseFloat(scaleNode.getNodeValue());
    } else {
      scale = 1f;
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
    List<GeometryBoundsManifest.AnimationBoundsEntry> animationBounds = computeAnimationBounds(spriteModel, animations);
    manifestModels.put(logicalId, new GeometryBoundsManifest.ModelBoundsEntry(animationBounds));
    write(new Object[] {spriteModel, animations, skeletonData}, buildFile);
  }

  private static List<GeometryBoundsManifest.AnimationBoundsEntry> computeAnimationBounds(
      SpriteInfo sprite, AnimationInfo[] animations) {
    List<GeometryBoundsManifest.AnimationBoundsEntry> result = new ArrayList<>(animations.length);
    Vector4f v = new Vector4f();
    Vector4f temp = new Vector4f();

    for (AnimationInfo animation : animations) {
      float minX = Float.POSITIVE_INFINITY;
      float maxX = Float.NEGATIVE_INFINITY;
      float minY = Float.POSITIVE_INFINITY;
      float maxY = Float.NEGATIVE_INFINITY;
      float minZ = Float.POSITIVE_INFINITY;
      float maxZ = Float.NEGATIVE_INFINITY;

      float[][] frames = animation.getFrames();
      for (float[] frame : frames) {
        int numBones = frame.length / 12;
        Matrix4f[] frameBones = new Matrix4f[numBones];
        for (int b = 0; b < numBones; b++) {
          int offset = b * 12;
          frameBones[b] =
              new Matrix4f()
                  .set(
                      frame[offset + 0],
                      frame[offset + 4],
                      frame[offset + 8],
                      0.0f,
                      frame[offset + 1],
                      frame[offset + 5],
                      frame[offset + 9],
                      0.0f,
                      frame[offset + 2],
                      frame[offset + 6],
                      frame[offset + 10],
                      0.0f,
                      frame[offset + 3],
                      frame[offset + 7],
                      frame[offset + 11],
                      1.0f);
        }

        float[] vertices = sprite.getVertices();
        byte[][] skinNames = sprite.getSkinNames();
        float[][] skinWeights = sprite.getSkinWeights();
        int numVertices = vertices.length / 3;

        for (int vert = 0; vert < numVertices; vert++) {
          float vx = vertices[vert * 3 + 0];
          float vy = vertices[vert * 3 + 1];
          float vz = vertices[vert * 3 + 2];
          v.set(vx, vy, vz, 1.0f);

          byte[] vertSkinNames = skinNames[vert];
          float[] vertSkinWeights = skinWeights[vert];

          float rx = 0f;
          float ry = 0f;
          float rz = 0f;

          for (int b = 0; b < vertSkinNames.length; b++) {
            float weight = vertSkinWeights[b];
            int boneIdx = vertSkinNames[b] & 0xFF;
            if (boneIdx < frameBones.length) {
              frameBones[boneIdx].transform(v, temp);
              rx += temp.x * weight;
              ry += temp.y * weight;
              rz += temp.z * weight;
            } else {
              rx += vx * weight;
              ry += vy * weight;
              rz += vz * weight;
            }
          }

          if (rx < minX) minX = rx;
          if (rx > maxX) maxX = rx;
          if (ry < minY) minY = ry;
          if (ry > maxY) maxY = ry;
          if (rz < minZ) minZ = rz;
          if (rz > maxZ) maxZ = rz;
        }
      }
      // Matches BoundingBox.maximizeXYPlane() so rotated world bounds enclose every orientation.
      float longestX = Math.max(maxX, -minX);
      float longestY = Math.max(maxY, -minY);
      float xyRadius = (float) Math.sqrt(longestX * longestX + longestY * longestY);
      result.add(
          new GeometryBoundsManifest.AnimationBoundsEntry(
              animation.getName(),
              animation.getType(),
              animation.getWPC(),
              List.of(-xyRadius, -xyRadius, minZ),
              List.of(xyRadius, xyRadius, maxZ)));
    }
    return result;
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

  private static int getInt(Node n, String key) {
    String string = n.getAttributes().getNamedItem(key).getNodeValue();
    return Integer.parseInt(string);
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
