from __future__ import annotations

import importlib.util
import json
import os
import struct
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

script_dir = os.path.join(os.getcwd(), "tools", "scripts")
if script_dir not in sys.path:
    sys.path.insert(0, script_dir)
import validate_assets


def _read_doc(path: str) -> dict:
    if path.lower().endswith(".gltf"):
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    with open(path, "rb") as f:
        data = f.read()
    magic, version, total_len = struct.unpack_from("<III", data, 0)
    assert magic == 0x46546C67 and version == 2 and total_len == len(data)
    off = 12
    while off < len(data):
        clen, ctype = struct.unpack_from("<II", data, off)
        off += 8
        if ctype == 0x4E4F534A:
            return json.loads(data[off : off + clen].decode("utf-8"))
        off += clen
    raise AssertionError(f"Missing JSON chunk in {path}")


def test_gltf_roundtrip_both_formats() -> None:
    models_root = os.path.join(os.getcwd(), "assets", "models")
    samples = [
        ("vikings/warrior", 3, 4, {"socket_weapon_carry", "socket_weapon_hand"}),
        ("natives/chieftain", 1, 5, set()),
        ("misc/rock_1", 2, 0, set()),
        ("misc/oak_tree_crown", 1, 0, set()),
        ("misc/chicken", 1, 5, set()),
    ]

    with tempfile.TemporaryDirectory() as tmpdir:
        for rel_id, exp_variants, exp_clips, exp_sockets in samples:
            src_path = os.path.join(models_root, *rel_id.split("/")) + ".gltf"
            bpy.ops.wm.read_factory_settings(use_empty=True)
            bpy.ops.import_scene.tt_glb(filepath=src_path)

            for fmt, ext in (("GLTF_SEPARATE", ".gltf"), ("GLB", ".glb")):
                out_models = os.path.join(tmpdir, fmt.lower(), "models")
                exported = tt_io.export_sprites_to_glb(out_models, selected_only=False, export_format=fmt)
                assert len(exported) == 1, f"Expected 1 exported file for '{rel_id}' ({fmt}), got {exported}"
                out_path = exported[0]
                assert out_path.endswith(ext)

                errs = validate_assets.validate_gltf_file(out_path, out_models)
                # For GLTF_SEPARATE exported into a temp dir, relative PNG URIs intentionally resolve against assets/
                real_errs = [e for e in errs if "external URI not found on disk" not in e]
                assert not real_errs, f"Validation failed for '{rel_id}' ({fmt}): {real_errs}"

                doc = _read_doc(out_path)
                assert len(doc.get("materials", [])) == exp_variants, (
                    f"Variant count mismatch on '{rel_id}' ({fmt}): {len(doc.get('materials', []))} != {exp_variants}"
                )
                assert len(doc.get("animations", [])) == exp_clips, (
                    f"Clip count mismatch on '{rel_id}' ({fmt}): {len(doc.get('animations', []))} != {exp_clips}"
                )
                node_names = {n.get("name", "") for n in doc.get("nodes", [])}
                for s in exp_sockets:
                    assert s in node_names, f"Missing socket '{s}' on '{rel_id}' ({fmt})"
                if exp_variants > 1:
                    assert "KHR_materials_variants" in doc.get("extensionsUsed", []), (
                        f"Missing KHR_materials_variants on '{rel_id}' ({fmt})"
                    )
            print(f"[PASS] Round-trip verified for '{rel_id}' (GLTF_SEPARATE & GLB).")


if __name__ == "__main__":
    test_gltf_roundtrip_both_formats()
    print("\n[SUCCESS] All glTF 2.0 round-trip tests passed.")
