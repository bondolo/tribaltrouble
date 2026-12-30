import com.oddlabs.buildlogic.ConvertGeometryTask
import com.oddlabs.buildlogic.ConvertSingleTextureTask
import com.oddlabs.buildlogic.ConvertTextureBatchTask
import com.oddlabs.buildlogic.GenerateTreeNormalTask
import com.oddlabs.buildlogic.RenderFontTask
import com.smushytaco.lwjgl_gradle.Module

plugins {
    alias(libs.plugins.lwjgl3)
    id("com.oddlabs.asset-pipeline")
}

val data = sourceSets.create("data")

java {
    registerFeature("data") {
        usingSourceSet(data)
    }
}

lwjgl {
    version = libs.versions.lwjgl.get()
    implementation(
        Module.CORE,
        Module.OPENGL,
        Module.STB)
}

// Configuration for running internal tools
val converter = configurations.create("converter")
dependencies {
    converter(project(":tools"))
}

assetPipeline {
    converterClasspath.from(converter)
}

// Helper for incremental, cacheable group texture conversion
fun convertBatch(name: String, pngDir: String, outSubdir: String, vararg convertArgs: String) =
    tasks.register<ConvertTextureBatchTask>(name) {
        group = "build"
        inputDir.set(layout.projectDirectory.dir(pngDir))
        outputDir.set(layout.buildDirectory.dir("textures/$outSubdir"))
        this.convertArgs.set(convertArgs.toList())
    }

// Helper for cacheable single texture conversion
fun convertTexture(name: String, png: Provider<RegularFile>, outSubdir: String, vararg convertArgs: String) =
    tasks.register<ConvertSingleTextureTask>(name) {
        group = "build"
        val formatIdx = convertArgs.indexOf("-format")
        val targetExt = if (formatIdx >= 0 && formatIdx + 1 < convertArgs.size) convertArgs[formatIdx + 1] else "dds"
        inputFile.set(png)
        outputFile.set(layout.buildDirectory.file(png.map { "textures/$outSubdir/${it.asFile.nameWithoutExtension}.$targetExt" }))
        this.convertArgs.set(convertArgs.toList())
    }

// 1. Model and decal textures
val convertExternalModels = convertBatch("convertExternalModels",
    "textures/models", "models",
    "-color", "-flip", "-mipmaps", "-format", "dds")

val convertExternalDecals = convertBatch("convertExternalDecals",
    "textures/teamdecals", "teamdecals",
    "-data", "-flip", "-mipmaps", "-format", "dds")

// 2. GUI Textures (lossless pre-flipped PNGs uploaded as GL_SRGB8_ALPHA8 to avoid 4x4 S3TC block artifacts on crisp UI)
val convertGui = convertBatch("convertGui", "textures/gui", "gui", "-color", "-flip", "-format", "png")
val convertPixelPerfect = convertBatch("convertPixelPerfect", "textures/pixelperfect", "pixelperfect", "-color", "-flip", "-format", "png")

// 3. Fonts
val fontInfoDir = layout.buildDirectory.dir("font_metadata")
val defaultFontTexClasspath = "/textures/font"

// Extra glyphs to bake into the font atlases beyond the base codepoint range.
// Encoded by RenderFontTask as ASCII hex codepoints rather than literal characters: command-line
// arguments are encoded through the JVM's sun.jnu.encoding, which is the legacy ANSI code page on
// Windows (e.g. Cp1252) and silently replaces non-Latin-1 glyphs like ∞ ← ⌘ with '?'.
val defaultExtraGlyphs = "…–—•°™©✔✖︎︎︎∞␡␈←↑→↓⏴⏵⏶⏷⌃⇧⌥⌘□"

val renderInterLightFont = tasks.register<RenderFontTask>("renderInterLightFont") {
    group = "build"
    description = "Renders Inter Light TTF font to PNG texture and font metadata."
    ttfFile.set(layout.projectDirectory.file("font/Inter-Light.ttf"))
    fontSize.set(13)
    maxWidth.set(2048)
    maxHeight.set(1200)
    supersample.set(2)
    fontTexClasspath.set(defaultFontTexClasspath)
    extraGlyphs.set(defaultExtraGlyphs)
    fontInfoFile.set(fontInfoDir.map { it.file("inter-light_13.font") })
    pngFile.set(layout.buildDirectory.file("font_png/light/inter-light_13.png"))
}

val convertInterLightFont = convertTexture("convertInterLightFont",
    renderInterLightFont.flatMap { it.pngFile }, "font", "-color", "-flip", "-format", "dds")

val renderInterTightBlackFont = tasks.register<RenderFontTask>("renderInterTightBlackFont") {
    group = "build"
    description = "Renders Inter Tight Black TTF font to PNG texture and font metadata."
    ttfFile.set(layout.projectDirectory.file("font/InterTight-Black.ttf"))
    fontSize.set(28)
    maxWidth.set(2048)
    maxHeight.set(1200)
    supersample.set(2)
    fontTexClasspath.set(defaultFontTexClasspath)
    extraGlyphs.set(defaultExtraGlyphs)
    fontInfoFile.set(fontInfoDir.map { it.file("intertight-black_28.font") })
    pngFile.set(layout.buildDirectory.file("font_png/black/intertight-black_28.png"))
}

val convertInterTightBlackFont = convertTexture("convertInterTightBlackFont",
    renderInterTightBlackFont.flatMap { it.pngFile }, "font", "-color", "-flip", "-format", "dds")

// 4. Tree Normals & Materials
val treeNormalsDir = layout.buildDirectory.dir("tree_normals")

val generateTreesNormalMap = tasks.register<GenerateTreeNormalTask>("generateTreesNormalMap") {
    group = "build"
    description = "Generates tangent normal map with wood specular metadata for tropical tree bark."
    inputFile.set(layout.projectDirectory.file("textures/models/trees.png"))
    strength.set("0.45")
    normalOutput.set(treeNormalsDir.map { it.file("trees_normal.png") })
}

val generateVikingTreesNormalMap = tasks.register<GenerateTreeNormalTask>("generateVikingTreesNormalMap") {
    group = "build"
    description = "Generates tangent normal map with wood specular metadata for Viking tree bark."
    inputFile.set(layout.projectDirectory.file("textures/models/viking_trees.png"))
    strength.set("2.5")
    normalOutput.set(treeNormalsDir.map { it.file("viking_trees_normal.png") })
}

val generateTreeNormalMaps = tasks.register("generateTreeNormalMaps") {
    group = "build"
    description = "Generates tangent normal maps with wood specular metadata for all tree sheets."
    dependsOn(generateTreesNormalMap, generateVikingTreesNormalMap)
}

val convertTreesNormal = convertTexture("convertTreesNormal",
    generateTreesNormalMap.flatMap { it.normalOutput }, "models", "-normal", "-flip", "-mipmaps", "-format", "dds")

val convertVikingTreesNormal = convertTexture("convertVikingTreesNormal",
    generateVikingTreesNormalMap.flatMap { it.normalOutput }, "models", "-normal", "-flip", "-mipmaps", "-format", "dds")

// 5. Geometry
val geometryDirectory = layout.projectDirectory.dir("geometry")
val modelsDirectory = layout.projectDirectory.dir("models")
val geometry = tasks.register<ConvertGeometryTask>("geometry") {
    group = "build"
    description = "Converts XML and glTF (.glb / .gltf) geometry definitions and emits geometry-bounds.json."
    if (geometryDirectory.asFile.isDirectory) {
        sourceDir.set(geometryDirectory)
    }
    if (modelsDirectory.asFile.isDirectory) {
        modelsDir.set(modelsDirectory)
    }
    xmlFileName.set("geometry.xml")
    outputDir.set(layout.buildDirectory.dir("geometry_bin"))
    boundsFile.set(layout.buildDirectory.file("data/geometry-bounds.json"))
}

val textures = tasks.register("textures") {
    dependsOn(convertExternalModels, convertExternalDecals,
              convertInterLightFont, convertInterTightBlackFont,
              convertGui, convertPixelPerfect,
              convertTreesNormal, convertVikingTreesNormal)
}

tasks.named<Copy>("processDataResources") {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(geometry.flatMap { it.boundsFile }) { into("data") }
    from("data") { into("data") }
    from("schemas") { into("schemas") }
}

tasks.processResources {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    from(geometry.flatMap { it.outputDir }) { into("geometry") }
    from(geometry.flatMap { it.boundsFile }) { into("data") }
    from("data") { into("data") }
    from(renderInterLightFont.flatMap { it.fontInfoFile }) { into("font") }
    from(renderInterTightBlackFont.flatMap { it.fontInfoFile }) { into("font") }
    from(convertInterLightFont.flatMap { it.outputFile }) { into("textures/font") }
    from(convertInterTightBlackFont.flatMap { it.outputFile }) { into("textures/font") }
    from(convertExternalModels.flatMap { it.outputDir }) { into("textures/models") }
    from(convertTreesNormal.flatMap { it.outputFile }) { into("textures/models") }
    from(convertVikingTreesNormal.flatMap { it.outputFile }) { into("textures/models") }
    from(convertExternalDecals.flatMap { it.outputDir }) { into("textures/models") }
    from(convertGui.flatMap { it.outputDir }) { into("textures/gui") }
    from(convertPixelPerfect.flatMap { it.outputDir }) { into("textures/gui") }

    // RAW PNGs for Cursors (required by PointerInput)
    from("textures/pointer") { into("textures/gui") }

    // Essential static assets (raw authoring XMLs under geometry/ are excluded from runtime JAR)
    from("widget") { into("widget") }
    from("schemas") { into("schemas") }
    from("font") { into("font") }
    from("sfx") { into("sfx") }
    from("music") { into("music") }

    // Everything else from repo, excluding legacy model/decal/gui and authoring-only original folders
    from("textures") {
        into("textures")
        exclude("models/**", "teamdecals/**", "gui/**", "pointer/**", "pixelperfect/**", "originals/**")
    }
}
