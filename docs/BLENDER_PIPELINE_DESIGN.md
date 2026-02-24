# Blender Asset Pipeline Design

## Overview

This document outlines the design of the asset pipeline between Blender and the Tribal Trouble game engine. The goal is
to replace the legacy 3ds Max pipeline with a modern Blender-based workflow for editing static meshes, skinned
characters, and high-fidelity animations.

**Target Platform**: This pipeline is strictly designed for **Blender 4.5+**. All shader node logic and data API calls
assume features and standardized naming conventions introduced in Blender 4.0 through 4.5.

It is a goal of this effort to incrementally convert as much of the pipeline
as possible to glTF 2.0 and eventually make Blender or glTF assets the base source-of-truth.

## Architecture

The pipeline consists of a single, comprehensive component:

* **Blender Add-on (`tt_io.py`)**: A Python script running inside Blender that handles the import and export of the
  game's custom XML formats.

### Mandatory Operational Procedures

To ensure bit-perfect synchronization and long-term stability, the following procedures are **mandatory**:

1. **High-Fidelity Logging**: Every successful I/O operation (Mesh, Skeleton, Animation, Texture, Manifest) MUST be
   logged to the console with the `[TT]` prefix.
2. **Logical Assertions**: All critical assumptions (e.g., bone counts, matrix validity, manifest existence) MUST be
   protected by assertions or explicit error traps that abort the operation rather than producing corrupt data.
3. **Strict Invariant Enforcement**: The mathematical and logical invariants defined in this document are non-negotiable
   and MUST be enforced at every stage of the pipeline.
4. **Stable Alphabetical Sorting**: To ensure deterministic XML output and minimize Git diff noise, all top-level
   manifest elements (`<group>`, `<sprite>`, `<animation>`) and skeletal elements (`<bone>`) MUST be sorted
   alphabetically during export.
5. **Blender API Invariants**: Post-condition checks MUST be performed after critical Blender API calls. For example,
   verify that `obj.mode == 'EDIT'` after a mode switch and that objects are correctly linked to the intended
   collection.
6. **Exhaustive Error Trapping**: All filesystem operations, XML parsing, and Blender API operations MUST be wrapped in
   error traps to provide meaningful feedback to the user via the Blender UI and console.

### File Formats & Evolution

The game uses a custom XML-based format. The specification is evolved incrementally to support new engine features.

| Game Asset    | XML Element   | Blender Concept   | Primary Invariants                                                                                                   |
|:--------------|:--------------|:------------------|:---------------------------------------------------------------------------------------------------------------------|
| **Mesh**      | `<mesh>`      | `Mesh` Object     | Mandatory attr order: `x, y, z, r, g, b, a, nx, ny, nz, u, v, u2, v2`; Strict Triangulation (3 vertices per polygon) |
| **Skeleton**  | `<skeleton>`  | `Armature` Object | Row-Major attribute mapping; 1:1 hierarchy match; Alphabetical `<bone>` sort                                         |
| **Animation** | `<animation>` | `Action`          | Frame-by-frame absolute matrix sampling                                                                              |
| **Sprite**    | `<sprite>`    | Collection/Object | Links manifest to modular XMLs; Tiered model sorting                                                                 |

#### Default Omission Strategy

To minimize Git noise and prevent spurious diffs in binary/text assets, the pipeline employs a "Default Omission"
strategy:

1. **DTD Defaults**: The asset DTDs define default values for common attributes.
2. **Explicit Requirements**: Attributes like `vertex r, g, b, a` and `sprite scale` MUST NOT be omitted; they are
   `#REQUIRED` by the conversion tool and must always be explicitly exported.
3. **Implied Attributes**: Unused or optional attributes like `vertex u2, v2` and `texture normal` are `#IMPLIED` in the
   DTD and may be omitted if not present.
4. **Export Omission**: The exporter SHOULD NOT write an attribute to the XML if it is optional and matches the
   project's implicit defaults.
5. **Precision Handling**: For the purposes of omission, values are compared using a Git-safe epsilon ($10^{-9}$).

#### Tiered Model Sorting

Within a `<sprite>` definition, models must be exported in a specific order to ensure the engine prioritizes
high-fidelity assets:

1. **High-Poly Priority**: Standard meshes (high-poly) MUST appear before low-poly versions.
2. **Identification**: Low-poly meshes are identified by strings like `_lo`, `_low`, or `low_poly` in their file paths.
3. **Deterministic Fallback**: Within the same tier, models are sorted alphabetically by their path.

### Coordinate Systems & Matrices

* **Game Engine**: OpenGL (Right-handed, Z-up).
* **Blender**: Right-handed, Z-up.
* **Engine Standard**: Facing **+X** (Angle 0).
* **Normalization Pipeline**: To eliminate orientation variance in legacy assets, the importer MUST normalize all models
  to the Engine Standard (Z-Up, Facing +X) during I/O. This transform is applied permanently to meshes, bind poses, and
  animation frames.
* **Precision Invariant**: All values must be exported with **9 significant digits** (`{:.9g}`). Scientific notation
  must be preserved to prevent rounding drift.
* **OpenGL Matrix Format**: Matrices in the XML files are ALWAYS stored in the OpenGL layout and format used by the game
  engine.
* **Matrix Attribute Mapping**: Attributes use the Column-Major storage convention (`mCR` where `C`=Column, `R`=Row).
    * **Column 0**: `m00, m01, m02, m03`
    * **Column 1**: `m10, m11, m12, m13`
    * **Column 2**: `m20, m21, m22, m23`
    * **Column 3 (Translation)**: `m30, m31, m32, m33`
* **Script-Side Conversion**: Since Blender uses `m[row][col]` indexing, the plugin (`tt_io.py`) maps XML Column-Major
  attributes directly to Blender's internal representation:
    * **Mapping**: `Blender m[R][C] = XML mCR`.

#### Normalization Heuristic
The importer automatically calculates a **Unification Matrix** ($U$) to bring legacy assets into the Engine Standard:
1. **Up Axis Detection**: Calculate the average head position of all bones in the bind pose.
   * If $|Y| > |Z|$, the model is **Y-Up** authored: $U_{up} = Rotation(90^\circ, X)$.
   * If $|X| > |Z|$, the model is **X-Up** authored: $U_{up} = Rotation(-90^\circ, Y)$.
2. **Forward Alignment**: Apply $U_{up}$ to the root bone. Extract the resulting world-space forward vector ($V_{fwd}$) from the root's local Y-axis.
   * Calculate the angle $\theta$ between $V_{fwd}$ and the $+X$ target.
   * Final Unification: $U = Rotation(-\theta, Z) \times U_{up}$.

## Data Integrity & Invariants

To achieve bit-perfect round-tripping and prevent skeletal "folding" or distortion, the following invariants are
enforced:

### Logical Assertions

1. **State Synchronization**: Exporters must assert `len(bones) > 0` before serialization.
2. **Strict Dependency Validation**: If any named asset (Mesh, Skeleton, Animation, or Texture) is referenced in the
   manifest but cannot be found in the filesystem, the import MUST fail immediately with an explicit assertion error
   unless the user explicitly checks the "Ignore Missing Assets" toggle. All missing assets MUST be reported in the
   console log.
3. **Implicit Root Preservation**: Every bone must store its original parent name as string metadata (`tt_parent`). This
   preserves roots like `chickenBip Pelvis` which are not defined as bones.
4. **Required Vertex Attributes**: The conversion tool requires `r, g, b, a` on every `<vertex>`. The pipeline must
   ensure these are present, defaulting to `1` if missing.
5. **Enforced Skinning**: Every vertex MUST have at least one `<skin>` element. Vertices with no weights MUST be
   assigned to a `dummy_bone` with weight `1.0` to satisfy engine constraints.
6. **Armature Data Reuse Invariant**: To prevent Blender scene clutter and ensure hierarchical consistency, the importer
   MUST reuse existing `Armature` data blocks if the same skeleton XML is referenced by multiple sprites. New objects
   should be created for each sprite, but they must point to the shared data block.
7. **Image Data Reuse Invariant**: Importers MUST reuse `Image` data blocks for redundant files to prevent `.001`
   name-clashing and memory duplication.
8. **Action Data Reuse Invariant**: Importers MUST reuse `Action` data blocks when the same animation XML is referenced
   by multiple sprites using the same skeleton.
9. **Context-Aware Object Naming**: To avoid naming collisions in the Blender Outliner, skeleton objects MUST be
   prefixed with their group/tribe name (e.g., `vikings_warrior_skeleton`).
10. **Skinning Summation**: Importers must use `ADD` mode for vertex weights to correctly accumulate multiple `<skin>`
    entries for the same bone on a single vertex.
11. **Degenerate Bone Safety**: Importers must ensure bones have a non-zero length (minimum `0.0001`) before switching
    modes to prevent the tool from discarding them.
12. **State Isolation**: After discovering and loading animations from a manifest, the plugin must explicitly set the
    Armature's active Action to `None`. This prevents animation data from overwriting the stable rest pose during the
    initial load.
13. **Embedded Skeleton Support**: The `<mesh>` DTD allows for an optional embedded `<skeleton>` element. The pipeline
    must support reading and writing these embedded blocks for self-contained rigged assets (e.g., weapons).

### Mathematical Invariants

1. **Bone Normalization**: To ensure consistent visualization and editing in Blender, bones are normalized during
   import:
    * **Length Axis**: Blender bones strictly use the Y-axis for length. The engine pose matrix ($M_{engine}$) is mapped to the unified world space: $M_{world} = U \times M_{engine}$.
    * **Child Pointing**: To avoid "nubs", Edit Bone tails are placed at the average world position of their children's heads.
    * **Local Correction**: A correction matrix $C$ is calculated to bridge the gap between the visual Blender bone orientation ($M_{edit}$) and the engine data: $C = M_{edit}^{-1} \times M_{world}$. This matrix is stored in the bone metadata.
2. **Animation Mapping**: During animation import, pose bones are transformed frame-by-frame:
   * Target Pose: $P_{blender} = (U \times P_{engine}) \times C^{-1}$.
   * Conversion: The resulting matrix is converted from world space to the bone's local space relative to its parent.
3. **Atomic Hierarchy Invariant**: Matrix assignments in Edit Mode and Pose Mode must occur in a strict **Root-to-Leaf**
   sequence. This ensures that parent transformations are mathematically locked before child world-space positions are
   calculated, preventing "jumping" or flipping.
4. **Timeline Synchronization Invariant**: During animation import, the Blender timeline must be synchronized to the
   target frame (`scene.frame_set(idx)`) before matrix assignment.
5. **Numerical Noise Scrubbing**: Components with a magnitude smaller than `1e-7` must be clamped to absolute `0`. This
   prevents microscopic shear from accumulating into visible mesh artifacts.

## Feature Specifications

### Gallery View (Chessboard Grid)
When importing a full `geometry.xml` manifest, the importer MUST organize assets into a square grid to prevent overlapping:
1. **Grid Size**: $S = \lceil\sqrt{N}\rceil$, where $N$ is the total number of sprites.
2. **Coordinates**: For sprite index $i$, the world-space offset is $X = (i \pmod S) \times Spacing, Y = (\lfloor i / S \rfloor) \times Spacing$.
3. **Local Integrity**: Offsets are applied to the world-space location of the Armature or Mesh object only. Data within the Mesh and Skeleton blocks remains relative to the object's local origin $(0,0,0)$ to ensure bit-perfect export.

### Animation & Action Mapping

* **Action Discovery**: Animations defined in `geometry.xml` are discovered and imported automatically as Blender
  Actions.
* **Metadata Round-Trip**: Animation links are preserved in the Blender Collection metadata (`tt_animations`) to ensure
  the `geometry.xml` manifest remains consistent during export.
* **Bit-Perfect Sampling**: On export, the plugin samples the Blender timeline frame-by-frame for any active Actions,
  applying the correction matrix ($C$) to each sampled pose to reconstruct engine-compliant absolute matrices: $P_{engine} = U^{-1} \times (P_{blender} \times C)$.

### Intelligent Texture Round-Trip

* **Procedural Generator Preservation**: Textures starting with `Generator:` (e.g., `GeneratorRock`) are engine-internal
  procedural shaders. The plugin MUST preserve these names as 1x1 placeholder image blocks in Blender to survive the
  manifest round-trip without corruption.
* **Multiple Texture Tag Support**: Exporters MUST preserve multiple `<texture>` entries per model by prioritizing
  `tt_textures` metadata over material node reconstruction. This is critical for resource models that use multiple
  generator tags.
* **Asset Discovery Hierarchy**: Texture lookups scan the assets tree in the following priority:
  1. `textures/models/`
  2. `textures/teamdecals/`
  3. Recursive `os.walk` search of `textures/`
* **Asset Persistence Invariant**: Blender checks for the existence of all textures in the `assets/textures/models/`
  destination during export. If a texture is missing from the destination, or if it is marked as `is_dirty` or
  `packed_file`, it is automatically written to the target directory.
* **Version Control Optimization**: The selective export of textures is a mandatory optimization to prevent spurious
  binary diffs in Git. The pipeline MUST NOT overwrite existing binary files unless they have been modified or are
  missing from the destination directory.
* **Auto-Normal Mapping**: If a normal map node is present in the shader graph but undefined in the manifest, the
  filename is derived as `[diffuse]_normal.png`.
* **Manifest Integration**: Normal maps are handled as an implicit attribute of the `<texture>` element in
  `geometry.xml`.
* **Visual Parity**: The importer automatically reconstructs the engine's shader graph in Blender, including model
  tinting (Multiply node) and decal blending.

## Blender Add-on (`tools/blender/tt_io.py`)

### Directory-Aware I/O

* **Asset Directory Selection**: Operators primarily target the root `assets` directory. This allows the plugin to
  automatically synchronize meshes, skeletons, and textures across the project hierarchy.
* **Manifest Discovery**: Selecting the `assets` folder automatically targets `assets/geometry/geometry.xml`.
* **Texture Synchronization**: All exported textures are automatically routed to `assets/textures/models/`, and lookups
  scan the entire `assets/textures/` tree.
* **Auto-Pathing**: XML writer recursively creates parent directories to prevent `FileNotFoundError`.

### Features

* **Modular Entry**: Verifiable I/O for standalone `_mesh.xml`, `_skeleton.xml`, and `_animation.xml` files.
* **Production Hardening**: Refactored for idiomatic Python with exhaustive error trapping and state synchronization.

## glTF 2.0 Transition Standards

To prepare for an eventual migration to glTF 2.0 while maintaining bit-perfect compatibility with the current XML
formats, the pipeline enforces the following transition standards:

### Standardized Orientation

* **Coordinate System**: All assets are normalized to **Z-Up**.
* **Forward Direction**: All models are unified to face **+X** (Angle 0). This matches the Tribal Trouble engine's
  movement math and allows models to be dropped directly into modern glTF viewers.
* **Bone Axis**: All bones point along their **local Y-axis** (Blender standard) toward their children.

### glTF Naming Conventions

To ensure compatibility with the standard glTF 2.0 schema, Blender data blocks use specific naming:

1. **UV Layers**: Diffuse textures are mapped to `TEXCOORD_0`, and secondary maps (if any) to `TEXCOORD_1`.
2. **Vertex Colors**: Primary vertex color data is stored in `COLOR_0`.
3. **Materials**: Shader graphs are centered around the `ShaderNodeBsdfPrincipled` node.
4. **Team Decals**: To match the engine's `mix(finalColor, decalColor, mask)` behavior, decal textures are processed as
   **Grayscale Masks**. The RGB intensity of the decal texture directly drives the linear blend factor between the base
   texture and the team color in the Blender viewport.

### Parallel glTF Export
The Tribal Trouble exporter includes a **Parallel glTF Export** option (enabled by default). When synchronizing assets:
1.  The tool generates the standard modular XML files (`_mesh.xml`, `_skeleton.xml`, `_animation.xml`).
2.  Simultaneously, it generates a standalone **`.glb`** file for each sprite in `assets/models/gltf/`.
3.  This allows the engine development team to start building and testing glTF-based rendering paths using production-ready assets without breaking the legacy pipeline.

#### Custom vs. Standard glTF Export
While the pipeline utilizes the underlying Blender glTF 2.0 addon, the `tt_io.py` implementation adds critical automation layers for the Tribal Trouble workflow:

| Feature | Standard Blender glTF Export | Tribal Trouble Custom Export |
| :--- | :--- | :--- |
| **Granularity** | Single file for scene/selection | **Batch Export**: Standalone `.glb` per manifest sprite |
| **Organization** | Manual file naming/pathing | **Auto-Pathing**: Routed to `assets/models/gltf/` |
| **Visibility** | Requires visible selection | **Auto-Unhide**: Exports hidden sprites automatically |
| **Dependencies** | Requires manual object selection | **Dependency Tracking**: Auto-selects Mesh + Armature |
| **Configuration** | Manual preset management | **Engine Presets**: Hardcoded for TT-specific skinning/animations |

