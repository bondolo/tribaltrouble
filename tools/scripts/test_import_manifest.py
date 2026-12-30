from __future__ import annotations

import importlib.util
import os
import sys
import tempfile

import bpy

pkg_dir = os.path.join(os.getcwd(), "tools", "blender", "tt_io")
for _mod_name in [k for k in sys.modules if k == "tt_io" or k.startswith("tt_io.")]:
    del sys.modules[_mod_name]
spec = importlib.util.spec_from_file_location(
    "tt_io", os.path.join(pkg_dir, "__init__.py"), submodule_search_locations=[pkg_dir]
)
assert spec is not None and spec.loader is not None
tt_io = importlib.util.module_from_spec(spec)
sys.modules["tt_io"] = tt_io
spec.loader.exec_module(tt_io)
tt_io.register()

assert os.path.isfile(os.path.join(pkg_dir, "blender_manifest.toml")), "Missing blender_manifest.toml"
for _sub in ("coords", "materials", "gltf_io", "xml_io"):
    assert hasattr(tt_io, _sub), f"Missing tt_io.{_sub} submodule"
assert tt_io._texture_cache is tt_io.coords._texture_cache
assert "xml_io" not in tt_io.gltf_io.__dict__, "gltf_io must not depend on legacy xml_io"


def test_manifest_import_and_welded_mesh_validity() -> None:
    print("\n[TEST] 1. Full 66-sprite manifest import & welded mesh topology validation...")
    bpy.ops.wm.read_factory_settings(use_empty=True)

    project_root = os.getcwd()
    manifest_path = os.path.join(project_root, "assets", "geometry", "geometry.xml")
    bpy.ops.import_scene.tt_xml(filepath=manifest_path, ignore_missing_assets=False)

    mesh_objs = [o for o in bpy.data.objects if o.type == "MESH"]
    assert len(mesh_objs) == 66, f"Expected 66 imported sprite meshes, got {len(mesh_objs)}"

    total_verts = 0
    total_tris = 0
    for obj in mesh_objs:
        poly_before = len(obj.data.polygons)
        had_invalid = obj.data.validate(verbose=True)
        assert not had_invalid, f"Blender mesh.validate() flagged corrupt topology on '{obj.name}'"
        assert len(obj.data.polygons) == poly_before, f"mesh.validate() dropped faces on '{obj.name}'"
        total_verts += len(obj.data.vertices)
        total_tris += len(obj.data.polygons)

    # Raw unwelded corner count across the 66 sprites is ~85,074; welded should be ~20,080 (< 25,000)
    assert total_verts < 25000, f"Expected welded vertex count < 25000, got {total_verts}"

    # Verify double-sided leaf cards on tree_flat deduplicate opposite-winding coplanar duplicates (208 raw -> 200 single-sided cards)
    tree_flat = bpy.data.objects.get("tree_flat")
    assert tree_flat is not None
    assert len(tree_flat.data.polygons) == 200, (
        f"Expected 200 deduplicated single-sided leaf cards on tree_flat, got {len(tree_flat.data.polygons)}"
    )

    # Verify single-sided buildings with distinct interior/exterior wall UVs preserve both faces (1908 tris)
    viking_quarters = bpy.data.objects.get("viking_main_build")
    assert viking_quarters is not None
    assert len(viking_quarters.data.polygons) == 1908, (
        f"Expected all 1908 interior/exterior tris on viking_main_build, got {len(viking_quarters.data.polygons)}"
    )

    # Verify exact coplanar duplicates were cleanly deduplicated on peon_mesh (499 raw -> 498 unique)
    peon_mesh = bpy.data.objects.get("peon_mesh")
    assert peon_mesh is not None
    assert len(peon_mesh.data.polygons) == 498, f"Expected 498 deduplicated tris on peon_mesh, got {len(peon_mesh.data.polygons)}"

    print(f"[PASS] All 66 meshes valid ({total_verts} welded verts, {total_tris} tris; 0 mesh.validate() errors).")


def test_single_mesh_geometry_manifest_lookup() -> None:
    print("\n[TEST] 2. Standalone *_mesh.xml import with automatic geometry.xml lookup...")
    bpy.ops.wm.read_factory_settings(use_empty=True)

    # 2a. warrior_mesh.xml -> should resolve 3 rock/iron/rubber variant materials WITH team masks
    warrior_path = os.path.join(os.getcwd(), "assets", "geometry", "vikings", "warrior", "warrior_mesh.xml")
    bpy.ops.import_scene.tt_xml(filepath=warrior_path, ignore_missing_assets=False)
    warrior = bpy.data.objects.get("warrior_mesh")
    assert warrior is not None
    mat_slots = [(m.get("tt_texture_name"), m.get("tt_team_texture_name")) for m in warrior.data.materials if m]
    assert mat_slots == [
        ("viking_warrior_rock", "viking_warrior_rock_team"),
        ("viking_warrior_iron", "viking_warrior_iron_team"),
        ("viking_warrior_rubber", "viking_warrior_rubber_team"),
    ], f"Standalone warrior_mesh.xml failed to resolve geometry.xml variant/team slots: {mat_slots}"

    # 2b. rock_fragment_1.xml -> geometry.xml specifies scale="5" and Generator:Rock + Generator:Iron
    bpy.ops.wm.read_factory_settings(use_empty=True)
    rock_path = os.path.join(os.getcwd(), "assets", "geometry", "misc", "rock_fragment_1.xml")
    bpy.ops.import_scene.tt_xml(filepath=rock_path, ignore_missing_assets=False)
    rock = bpy.data.objects.get("rock_fragment_1")
    assert rock is not None
    assert abs(float(rock["tt_scale"]) - 5.0) < 1e-6, f"Expected scale=5.0 from geometry.xml, got {rock.get('tt_scale')}"
    rock_mats = [m.get("tt_texture_name") for m in rock.data.materials if m]
    assert rock_mats == ["Generator:Rock", "Generator:Iron"], f"Unexpected rock materials: {rock_mats}"

    # 2c. Multi-sprite shared mesh fallback + sprite_id filter in synthetic manifest
    with tempfile.TemporaryDirectory() as tmpdir:
        geom_dir = os.path.join(tmpdir, "assets", "geometry")
        os.makedirs(geom_dir, exist_ok=True)
        shared_mesh = os.path.join(geom_dir, "shared_mesh.xml")
        with open(shared_mesh, "w", encoding="utf-8") as f:
            f.write(
                """<mesh>
  <polygons>
    <polygon>
      <vertex x="0" y="0" z="0" r="1" g="1" b="1" a="1" nx="0" ny="0" nz="1" u="0" v="0"><skin bone="b" weight="1"/></vertex>
      <vertex x="1" y="0" z="0" r="1" g="1" b="1" a="1" nx="0" ny="0" nz="1" u="1" v="0"><skin bone="b" weight="1"/></vertex>
      <vertex x="0" y="1" z="0" r="1" g="1" b="1" a="1" nx="0" ny="0" nz="1" u="0" v="1"><skin bone="b" weight="1"/></vertex>
    </polygon>
  </polygons>
</mesh>"""
            )
        with open(os.path.join(geom_dir, "geometry.xml"), "w", encoding="utf-8") as f:
            f.write(
                """<geometry>
  <group name="props">
    <sprite name="small_statue" scale="1.5">
      <model r="90" g="60" b="30">shared_mesh.xml<texture name="Generator:Rock"/></model>
    </sprite>
    <sprite name="giant_statue" scale="4.0">
      <model r="90" g="60" b="30">shared_mesh.xml<texture name="Generator:Iron"/></model>
    </sprite>
  </group>
</geometry>"""
            )
        bpy.ops.wm.read_factory_settings(use_empty=True)
        bpy.ops.import_scene.tt_xml(filepath=shared_mesh, sprite_id="props/giant_statue")
        statue = bpy.data.objects.get("shared_mesh")
        assert statue is not None
        assert abs(float(statue["tt_scale"]) - 4.0) < 1e-6
        assert [m.get("tt_texture_name") for m in statue.data.materials] == ["Generator:Iron"]

    print("[PASS] Standalone *_mesh.xml geometry.xml lookup verified.")


if __name__ == "__main__":
    test_manifest_import_and_welded_mesh_validity()
    test_single_mesh_geometry_manifest_lookup()
    print("\n[SUCCESS] All Stage 3 manifest & welding tests passed.")
