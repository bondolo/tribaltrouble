from __future__ import annotations

import importlib.util
import json
import os
import sys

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
for _sub in ("coords", "materials", "gltf_io"):
    assert hasattr(tt_io, _sub), f"Missing tt_io.{_sub} submodule"
assert not hasattr(tt_io, "xml_io"), "Legacy xml_io must be removed"
assert tt_io._texture_cache is tt_io.coords._texture_cache
assert tt_io._alpha_cutout_cache is tt_io.coords._alpha_cutout_cache


def _discover_models() -> list[str]:
    models_root = os.path.join(os.getcwd(), "assets", "models")
    found: list[str] = []
    for root, _, files in os.walk(models_root):
        for fname in sorted(files):
            if fname.lower().endswith(".gltf"):
                found.append(os.path.join(root, fname))
    return sorted(found)


def test_all_66_gltf_models_import_cleanly() -> None:
    print("\n[TEST] 1. Full 66-model glTF 2.0 import & topology validation...")
    model_paths = _discover_models()
    assert len(model_paths) == 66, f"Expected 66 glTF models under assets/models/, got {len(model_paths)}"

    for path in model_paths:
        rel = os.path.relpath(path, os.path.join(os.getcwd(), "assets", "models")).replace("\\", "/")
        bpy.ops.wm.read_factory_settings(use_empty=True)
        tt_io._texture_cache.clear()
        tt_io._alpha_cutout_cache.clear()

        bpy.ops.import_scene.tt_glb(filepath=path)
        arm_objs = [o for o in bpy.data.objects if o.type == "ARMATURE"]
        mesh_objs = [o for o in bpy.data.objects if o.type == "MESH" and (o.parent is None or o.parent.type != "EMPTY")]
        assert len(mesh_objs) >= 1, f"'{rel}' imported zero meshes"
        primary_mesh = max(mesh_objs, key=lambda o: len(o.data.vertices))
        had_invalid = primary_mesh.data.validate(verbose=True)
        assert not had_invalid, f"Blender mesh.validate() flagged corrupt topology on '{rel}'"
        assert len(primary_mesh.data.polygons) > 0, f"'{rel}' has zero polygons"

        if rel == "vikings/warrior.gltf":
            assert len(primary_mesh.data.materials) == 3, (
                f"Expected 3 variant materials on vikings/warrior, got {len(primary_mesh.data.materials)}"
            )
            assert len(arm_objs) == 1
            with open(path, "r", encoding="utf-8") as f:
                doc = json.load(f)
            assert all(
                "teamMask" in (m.get("extras") or {}).get("oddlabs", {}) for m in doc.get("materials", [])
            ), "Missing extras.oddlabs.teamMask on vikings/warrior materials"
        elif rel == "misc/rock_1.gltf":
            assert len(primary_mesh.data.materials) == 2, (
                f"Expected 2 variant materials on misc/rock_1, got {len(primary_mesh.data.materials)}"
            )
            assert len(arm_objs) == 0

    print(f"[PASS] All {len(model_paths)} glTF 2.0 assets imported cleanly with valid topology.")


if __name__ == "__main__":
    test_all_66_gltf_models_import_cleanly()
    print("\n[SUCCESS] All glTF manifest import tests passed.")
