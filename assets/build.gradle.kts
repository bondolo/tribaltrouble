import com.smushytaco.lwjgl_gradle.Module
import org.gradle.internal.os.OperatingSystem
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption

plugins {
    alias(libs.plugins.lwjgl3)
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

// Asset release coordinates
val assets = mapOf(
    "group" to "SimoGecko",
    "name" to "tribal_trouble_assets",
    "version" to "V2.0"
)

val downloadAssets = tasks.register("downloadAssets") {
    val outputDir = layout.buildDirectory.dir("external_source")
    val modelsZip = outputDir.get().file("models.zip")
    val texturesZip = outputDir.get().file("textures.zip")

    inputs.properties(assets)
    outputs.dir(outputDir)
    
    doLast {
        outputDir.get().asFile.mkdirs()
        val baseUrl = "https://github.com/${assets["group"]}/${assets["name"]}/releases/download/${assets["version"]}"
        
        if (!modelsZip.asFile.exists()) {
            println("Downloading assets ${assets["version"]}...")
            URI("${baseUrl}/models.zip").toURL().openStream().use {
                Files.copy(it, modelsZip.asFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        
        if (!texturesZip.asFile.exists()) {
            println("Downloading textures ${assets["version"]}...")
            URI("${baseUrl}/textures.zip").toURL().openStream().use { 
                Files.copy(it, texturesZip.asFile.toPath(), StandardCopyOption.REPLACE_EXISTING) 
            }
        }
        
        copy {
            from(zipTree(modelsZip))
            into(outputDir)
        }
        
        copy {
            from(zipTree(texturesZip))
            into(outputDir.get().dir("textures"))
        }
    }
}

// Find basisu executable on system path
val basisuPath: String? by lazy {
    val os = OperatingSystem.current()
    val cmd = if (os.isWindows) "basisu.exe" else "basisu"
    
    // Check project property first, then PATH
    project.findProperty("basisuPath")?.toString() ?: run {
        val pathDirs = System.getenv("PATH")?.split(File.pathSeparator) ?: emptyList()
        pathDirs.map { File(it, cmd) }.firstOrNull { it.isFile && it.canExecute() }?.absolutePath
    }
}

// Helper for group texture conversion (batch mode)
fun convertBatch(name: String, pngDir: Any, outSubdir: String, vararg convertArgs: String) =
    tasks.register<JavaExec>(name) {
        group = "build"
        mainClass.set("com.oddlabs.imageutil.Convert")
        classpath = converter
        
        val inDir = if (pngDir is Provider<*>) pngDir.get().toString() else pngDir.toString()
        val outDir = layout.buildDirectory.dir("textures/$outSubdir").get().asFile.absolutePath
        
        args(inDir, *convertArgs, outDir)
        jvmArgs("-esa", "-ea", "-Xmx4g", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED")
        if (basisuPath != null) {
            jvmArgs("-Dbasisu.path=$basisuPath")
        }
        
        inputs.dir(pngDir)
        outputs.dir(layout.buildDirectory.dir("textures/$outSubdir"))
    }

// Helper for specific single texture conversion
fun convertTexture(name: String, png: Any, outSubdir: String, vararg convertArgs: String) =
    tasks.register<JavaExec>(name) {
        group = "build"
        mainClass.set("com.oddlabs.imageutil.Convert")
        classpath = converter
        
        val inFile = if (png is Provider<*>) png.get().toString() else png.toString()
        val inFileName = if (png is Provider<*>) {
            val p = png as Provider<*>
            val f = p.get()
            if (f is RegularFile) f.asFile.nameWithoutExtension else (f as File).nameWithoutExtension
        } else {
            File(png.toString()).nameWithoutExtension
        }
        
        val outDir = layout.buildDirectory.dir("textures/$outSubdir").get().asFile
        val outFile = File(outDir, "$inFileName.dds")
        
        args(inFile, *convertArgs, outFile.absolutePath)
        jvmArgs("-esa", "-ea", "-Xmx4g", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED")
        if (basisuPath != null) {
            jvmArgs("-Dbasisu.path=$basisuPath")
        }
        
        inputs.file(png)
        outputs.file(outFile)
    }

// 1. Model and decal textures sourced from in-repo upscaled images.
// FIXME: Once an updated upstream asset release is published containing the upscaled images,
//        revert these two tasks to source from the downloaded external_source and remove
//        assets/textures/models and assets/textures/teamdecals from the repo.
val convertExternalModels = convertBatch("convertExternalModels",
    "textures/models", "models",
    "-color", "-flip", "-mipmaps", "-format", "dds")

val convertExternalDecals = convertBatch("convertExternalDecals",
    "textures/teamdecals", "teamdecals",
    "-color", "-half", "-flip", "-mipmaps", "-format", "dds")

// 2. GUI Textures
val convertGui = convertBatch("convertGui", "textures/gui", "gui", "-color", "-flip", "-stb", "-format", "dds")
val convertPixelPerfect = convertBatch("convertPixelPerfect", "textures/pixelperfect", "pixelperfect", "-color", "-flip", "-stb", "-format", "dds")

// 3. Fonts
val fontInfoDir = layout.buildDirectory.dir("font_metadata")
val fontTexClasspath = "/textures/font"

// Extra glyphs to bake into the font atlases beyond the base codepoint range.
// Passed to FontRenderer as ASCII hex codepoints rather than literal characters: command-line
// arguments are encoded through the JVM's sun.jnu.encoding, which is the legacy ANSI code page on
// Windows (e.g. Cp1252) and silently replaces non-Latin-1 glyphs like ∞ ← ⌘ with '?'. Hex is ASCII
// and survives the argv boundary identically on every platform.
val extraGlyphs = "…–—•°™©✔✖︎︎︎∞␡␈←↑→↓⏴⏵⏶⏷⌃⇧⌥⌘□"
val extraGlyphCodepoints = extraGlyphs.codePoints().toArray().joinToString(",") { Integer.toHexString(it) }

val renderInterLightFont = tasks.register<JavaExec>("renderInterLightFont") {
    group = "build"
    description = "Renders Inter Light TTF font to PNG texture and font metadata."
    mainClass.set("com.oddlabs.fontutil.FontRenderer")
    classpath = converter
    jvmArgs("-esa", "-ea", "-Xmx512m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED")
    
    val ttfFile = file("font/Inter-Light.ttf")
    val outDir = layout.buildDirectory.dir("font_png/light")
    
    inputs.file(ttfFile)
    inputs.property("glyphs", extraGlyphs)
    outputs.files(
        fontInfoDir.get().file("inter-light_13.font"),
        outDir.get().file("inter-light_13.png")
    )

    args = listOf(ttfFile.absolutePath, "13", "2048", "1200", "2", fontInfoDir.get().asFile.absolutePath, outDir.get().asFile.absolutePath, fontTexClasspath, extraGlyphCodepoints)
    onlyIf { ttfFile.exists() }
}

val convertInterLightFont = convertTexture("convertInterLightFont", 
    layout.buildDirectory.dir("font_png/light").map { it.file("inter-light_13.png") }, "font", "-color", "-flip", "-format", "dds")
convertInterLightFont.configure { dependsOn(renderInterLightFont) }

val renderInterTightBlackFont = tasks.register<JavaExec>("renderInterTightBlackFont") {
    group = "build"
    description = "Renders Inter Tight Black TTF font to PNG texture and font metadata."
    mainClass.set("com.oddlabs.fontutil.FontRenderer")
    classpath = converter
    jvmArgs("-esa", "-ea", "-Xmx512m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED")
    
    val ttfFile = file("font/InterTight-Black.ttf")
    val outDir = layout.buildDirectory.dir("font_png/black")
    
    inputs.file(ttfFile)
    inputs.property("glyphs", extraGlyphs)
    outputs.files(
        fontInfoDir.get().file("intertight-black_28.font"),
        outDir.get().file("intertight-black_28.png")
    )

    args = listOf(ttfFile.absolutePath, "28", "2048", "1200", "2", fontInfoDir.get().asFile.absolutePath, outDir.get().asFile.absolutePath, fontTexClasspath, extraGlyphCodepoints)
    onlyIf { ttfFile.exists() }
}

val convertInterTightBlackFont = convertTexture("convertInterTightBlackFont", 
    layout.buildDirectory.dir("font_png/black").map { it.file("intertight-black_28.png") }, "font", "-color", "-flip", "-format", "dds")
convertInterTightBlackFont.configure { dependsOn(renderInterTightBlackFont) }

// 4. Tree Normals & Materials
val treeNormalsDir = layout.buildDirectory.dir("tree_normals")

val generateTreeNormalMaps = tasks.register<JavaExec>("generateTreeNormalMaps") {
    group = "build"
    description = "Generates tangent normal maps with wood specular metadata for tree bark."
    mainClass.set("com.oddlabs.imageutil.TreeNormalMapGenerator")
    classpath = converter
    jvmArgs("-esa", "-ea", "-Xmx512m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED")

    val treesIn = file("textures/models/trees.png")
    val treesOut = treeNormalsDir.get().file("trees_normal.png").asFile
    val vikingTreesIn = file("textures/models/viking_trees.png")
    val vikingTreesOut = treeNormalsDir.get().file("viking_trees_normal.png").asFile

    inputs.files(treesIn, vikingTreesIn)
    outputs.files(treesOut, vikingTreesOut)

    args(treesIn.absolutePath, treesOut.absolutePath, "0.45",
         vikingTreesIn.absolutePath, vikingTreesOut.absolutePath, "2.5")
}

val convertTreesNormal = convertTexture("convertTreesNormal",
    treeNormalsDir.map { it.file("trees_normal.png") }, "models", "-normal", "-flip", "-mipmaps", "-format", "dds")
convertTreesNormal.configure { dependsOn(generateTreeNormalMaps) }

val convertVikingTreesNormal = convertTexture("convertVikingTreesNormal",
    treeNormalsDir.map { it.file("viking_trees_normal.png") }, "models", "-normal", "-flip", "-mipmaps", "-format", "dds")
convertVikingTreesNormal.configure { dependsOn(generateTreeNormalMaps) }

// 5. Geometry
val boundsFile = layout.buildDirectory.file("data/geometry-bounds.json")
val geometry = tasks.register<JavaExec>("geometry") {
    group = "build"
    description = "Converts XML geometry definitions to binary format and emits geometry-bounds.json."
    mainClass.set("com.oddlabs.converter.ConvertToBinary")
    classpath = converter
    val outDir = layout.buildDirectory.dir("geometry_bin")
    inputs.dir("geometry")
    outputs.dir(outDir)
    outputs.file(boundsFile)
    doFirst {
        delete(outDir)
    }
    args = listOf("geometry.xml", "geometry", outDir.get().asFile.absolutePath, boundsFile.get().asFile.absolutePath)
    jvmArgs("-esa", "-ea", "-Xmx512m", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED")
}

val textures = tasks.register("textures") {
    dependsOn(convertExternalModels, convertExternalDecals, 
              convertInterLightFont, convertInterTightBlackFont, 
              convertGui, convertPixelPerfect,
              convertTreesNormal, convertVikingTreesNormal)
}

tasks.named<Copy>("processDataResources") {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    dependsOn(geometry)
    from(layout.buildDirectory.dir("data")) { into("data") }
    from("data") { into("data") }
    from("schemas") { into("schemas") }
}

tasks.processResources {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    dependsOn(geometry, textures)
    
    from(layout.buildDirectory.dir("geometry_bin")) { into("geometry") }
    from(layout.buildDirectory.dir("data")) { into("data") }
    from("data") { into("data") }
    from(fontInfoDir) { into("font") }
    from(layout.buildDirectory.dir("textures/font")) { into("textures/font") }
    from(layout.buildDirectory.dir("textures/models")) { into("textures/models") }
    from(layout.buildDirectory.dir("textures/teamdecals")) { into("textures/models") }
    from(layout.buildDirectory.dir("textures/gui")) { into("textures/gui") }
    from(layout.buildDirectory.dir("textures/pixelperfect")) { into("textures/gui") }
    
    // RAW PNGs for Cursors (required by PointerInput)
    from("textures/pointer") { into("textures/gui") }
    
    // Essential static assets
    from("geometry") { into("geometry") }
    from("widget") { into("widget") }
    from("schemas") { into("schemas") }
    from("font") { into("font") }
    from("sfx") { into("sfx") }
    from("music") { into("music") }
    
    // Everything else from repo, excluding legacy model/decal/gui folders
    from("textures") {
        into("textures")
        exclude("models/**", "teamdecals/**", "gui/**", "pointer/**", "pixelperfect/**")
    }
}
