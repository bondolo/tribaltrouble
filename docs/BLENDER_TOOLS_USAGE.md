# Blender Tools Usage Guide

This guide explains how to use the Blender tools for editing Tribal Trouble assets.

## Blender Add-on

The Blender Add-on provides a pipeline for editing meshes, skeletons, and animations.

### Installation

1.  Open Blender (4.5 LTS or later).
2.  Go to **Edit > Preferences**.
3.  Select the **Add-ons** tab.
4.  Click **Install...** at the top right.
5.  Navigate to your project folder and select `tools/blender/tt_io.py`.
6.  Check the box next to **Import-Export: Tribal Trouble I/O** to enable it.

### Importing Assets

1.  Go to **File > Import > Tribal Trouble (.xml)**.
2.  **Selection**: Select the root `assets/` directory to automatically load the main game manifest.
    *   *Alternatively, you can select a specific `.xml` file (e.g., `geometry.xml` or `warrior_mesh.xml`) to import specific components.*
3.  **Import Options** (Right sidebar):
    *   **Team Color**: Select a color (Gold, Blue, or Red) to tint the team decals in the Blender viewport.
4.  The importer will:
    *   Create a Collection hierarchy based on Game Groups and Sprites.
    *   Load all referenced Meshes, Textures, Skeletons and Animations
    *   Initialize the scene in **Pose Position** to support immediate animation playback.

### Editing

*   **Meshes**: Edit geometry normally. Vertex groups must match bone names for skinning to function. Every vertex must be assigned to at least one bone; the tool will default unassigned vertices to a `dummy_bone` on export.
*   **Skeletons**: Modify bone positions in Edit Mode. The tool uses a Root-to-Leaf sequence to maintain hierarchical stability.
*   **Animations**: 
    *   Animations are imported as Blender **Actions**.
    *   To edit an animation, select the Armature and choose the Action in the **Action Editor** (part of the Dope Sheet).
    *   The tool supports bit-perfect round-tripping of absolute bone matrices.
*   **Materials**: 
    *   Models with multiple `<texture>` variants in `geometry.xml` (such as warrior rock/iron/rubber variants) are imported with one material slot per variant.
    *   **Main Texture**: Assign images to nodes labeled "Main Texture".
    *   **Team Decals**: Assign decals to nodes labeled "Team Decal".
    *   **Normal Maps**: On import, `<diffuse>_normal.png` (or `_bump.png`) is automatically discovered from `assets/textures/models/` (or `assets/build/tree_normals/`), loaded as `Non-Color`, and wired through a tangent-space `Normal Map` node labeled `"Normal Map"`.

### Exporting Assets

#### Normal Maps
To export baked or authored tangent-space normal maps without modifying `geometry.xml`:
1.  Go to **File > Export > Tribal Trouble Normal Maps (.png)**.
2.  **Selection**: Select the `assets/` directory, `assets/textures/models/`, or a target output folder.
3.  Each material with a `"Normal Map"` image node (or a standard `Image Texture -> Normal Map -> Principled BSDF Normal` setup) exports as raw linear `Non-Color` `<diffuse>_normal.png` in `assets/textures/models/`.

#### Full Asset Synchronization (Recommended)
This is the standard workflow. It synchronizes the entire `geometry.xml` structure and all referenced files.

1.  Go to **File > Export > Tribal Trouble Assets**.
2.  **Selection**: Select the root `assets/` directory.
3.  The tool will automatically:
    *   **Update Manifest**: Write `assets/geometry/geometry.xml` with the current scene structure, sorted alphabetically.
    *   **Export Geometry**: Write all Mesh and Skeleton XMLs. 
        *   Some meshes may contain embedded skeletons (e.g., weapons), which are supported automatically.
    *   **Export Animations**: All Actions linked to Armatures via the `tt_animations` manifest metadata are sampled frame-by-frame and exported.
    *   **Synchronize Textures**: Any textures marked as "dirty" or "packed" in Blender, or those missing from the `assets/textures/models/` destination, are automatically saved during export.
    *   **Verify Invariants**: Assert bone counts and matrix precision before writing any data.

#### Individual Export
To export a standalone component without updating the manifest:
1.  Select the Mesh or Armature object.
2.  Use the standard Blender export flow, selecting only the target file path.
