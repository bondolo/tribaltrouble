from __future__ import annotations

import importlib.util
import json
import os
import struct
import sys
import tempfile
import xml.etree.ElementTree as ET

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


def _parse_glb(path: str) -> tuple[dict, bytes]:
    with open(path, "rb") as f:
        data = f.read()
    magic, version, total_len = struct.unpack_from("<III", data, 0)
    assert magic == 0x46546C67 and version == 2 and total_len == len(data)
    off = 12
    g_json = {}
    g_bin = b""
    while off < len(data):
        clen, ctype = struct.unpack_from("<II", data, off)
        off += 8
        chunk = data[off : off + clen]
        off += clen
        if ctype == 0x4E4F534A:
            g_json = json.loads(chunk.decode("utf-8"))
        elif ctype == 0x004E4942:
            g_bin = chunk
    return g_json, g_bin


def _assert_zero_leaked_extras(doc: dict, label: str) -> None:
    for section in ("scenes", "nodes", "meshes", "skins"):
        for idx, item in enumerate(doc.get(section, [])):
            assert "extras" not in item, f"Leaked extras on {label} {section}[{idx}]: {item.get('extras')}"
    for section in ("materials", "animations"):
        for idx, item in enumerate(doc.get(section, [])):
            extras = item.get("extras")
            if extras is not None:
                assert list(extras.keys()) == ["oddlabs"], (
                    f"Un-namespaced extras on {label} {section}[{idx}]: {extras}"
                )


def test_legacy_xml_and_idiomatic_gltf_exporters() -> None:
    print("\n[TEST] 1. Import representative sprites & export Legacy XML, Self-Contained .glb, and .gltf + .bin...")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    tt_io._armature_cache.clear()
    tt_io._action_cache.clear()

    repo_root = os.getcwd()
    geom_root = os.path.join(repo_root, "assets", "geometry")

    for rel_mesh in (
        "vikings/warrior/warrior_mesh.xml",
        "vikings/chieftain/viking_chief.xml",
        "natives/chieftain/native_chieftain_mesh.xml",
        "misc/rock_fragment_1.xml",
        "misc/oak_flat.xml",
        "misc/chicken/chicken_mesh.xml",
    ):
        bpy.ops.import_scene.tt_xml(filepath=os.path.join(geom_root, rel_mesh), ignore_missing_assets=False)

    with tempfile.TemporaryDirectory() as tmpdir:
        out_assets = os.path.join(tmpdir, "assets")
        out_geom = os.path.join(out_assets, "geometry")
        out_glb_models = os.path.join(out_assets, "models")

        repo_sep_assets = os.path.join(tmpdir, "repo_sep", "assets")
        os.makedirs(repo_sep_assets, exist_ok=True)
        os.symlink(
            os.path.join(repo_root, "assets", "textures"),
            os.path.join(repo_sep_assets, "textures"),
        )
        out_sep_models = os.path.join(repo_sep_assets, "models")

        # 1a. Export Legacy XML (verifying synthetic 'root' omission and exact coordinate round-trip)
        bpy.ops.export_scene.tt_xml(
            directory=out_geom,
            selected_only=False,
            update_manifest=True,
            also_export_glb=False,
        )

        manifest_out = os.path.join(out_geom, "geometry.xml")
        assert os.path.isfile(manifest_out), "Exported geometry.xml missing"
        g_root = ET.parse(manifest_out).getroot()
        exported_ids = {
            f"{grp.get('name')}/{sp.get('name')}"
            for grp in g_root.findall("group")
            for sp in grp.findall("sprite")
        }
        assert exported_ids == {
            "vikings/warrior",
            "vikings/chieftain",
            "natives/chieftain",
            "misc/rock_1",
            "misc/oak_tree_crown",
            "misc/chicken",
        }, f"Unexpected exported XML manifest IDs: {exported_ids}"

        nc_skel_out = os.path.join(out_geom, "natives/chieftain/native_chieftain_skeleton.xml")
        nc_bones = {
            b.get("name"): b.get("parent")
            for b in ET.parse(nc_skel_out).getroot().find("bones").findall("bone")
        }
        assert "root" not in nc_bones, "Synthetic 'root' bone must not be written to legacy XML"

        chk_skel_out = os.path.join(out_geom, "misc/chicken/chicken_skeleton.xml")
        chk_bones = {
            b.get("name"): b.get("parent")
            for b in ET.parse(chk_skel_out).getroot().find("bones").findall("bone")
        }
        assert "root" not in chk_bones, "Synthetic 'root' bone must not be written to legacy XML"
        assert chk_bones["chicken Spine"] == ""

        schemas_dir = os.path.join(repo_root, "assets", "schemas")
        for xml_rel, rng_name in (
            ("geometry.xml", "geometry.rng"),
            ("vikings/warrior/warrior_mesh.xml", "mesh.rng"),
            ("vikings/warrior/warrior_skeleton.xml", "skeleton.rng"),
            ("vikings/warrior/warrior_idle.xml", "animation.rng"),
            ("misc/chicken/chicken_skeleton.xml", "skeleton.rng"),
            ("misc/chicken/chicken_idle.xml", "animation.rng"),
        ):
            assert validate_assets.validate_file(
                os.path.join(out_geom, xml_rel),
                os.path.join(schemas_dir, rng_name),
            ), f"Exported XML failed DTD/RelaxNG/attribute-order validation: {xml_rel}"

        orig_rock = ET.parse(os.path.join(geom_root, "misc/rock_fragment_1.xml")).getroot()
        exp_rock = ET.parse(os.path.join(out_geom, "misc/rock_fragment_1.xml")).getroot()
        orig_xs = [float(v.get("x")) for v in orig_rock.findall(".//vertex")]
        exp_xs = [float(v.get("x")) for v in exp_rock.findall(".//vertex")]
        orig_ys = [float(v.get("y")) for v in orig_rock.findall(".//vertex")]
        exp_ys = [float(v.get("y")) for v in exp_rock.findall(".//vertex")]
        assert abs(min(orig_xs) - min(exp_xs)) < 1e-4 and abs(max(orig_xs) - max(exp_xs)) < 1e-4
        assert abs(min(orig_ys) - min(exp_ys)) < 1e-4 and abs(max(orig_ys) - max(exp_ys)) < 1e-4

        # 1b. Export 100% Self-Contained .glb (export_format="GLB")
        bpy.ops.export_scene.tt_glb(directory=out_glb_models, selected_only=False, export_format="GLB")

        warrior_glb = os.path.join(out_glb_models, "vikings", "warrior.glb")
        chief_glb = os.path.join(out_glb_models, "vikings", "chieftain.glb")
        nchief_glb = os.path.join(out_glb_models, "natives", "chieftain.glb")
        rock_glb = os.path.join(out_glb_models, "misc", "rock_1.glb")
        oak_glb = os.path.join(out_glb_models, "misc", "oak_tree_crown.glb")

        for p in (warrior_glb, chief_glb, nchief_glb, rock_glb, oak_glb):
            assert os.path.isfile(p), f"Missing exported GLB: {p}"
            errs = validate_assets.validate_gltf_file(p, out_glb_models)
            assert not errs, f"validate_gltf_file failed on self-contained GLB {p}: {errs}"
            doc, _ = _parse_glb(p)
            _assert_zero_leaked_extras(doc, p)
            for img in doc.get("images", []):
                assert "bufferView" in img and img.get("mimeType") == "image/png", (
                    f"Self-contained GLB must embed PNG bufferViews, got: {img}"
                )
                assert "uri" not in img

        w_json, _ = _parse_glb(warrior_glb)
        assert "KHR_materials_variants" in w_json.get("extensionsUsed", [])
        v_names = [v["name"] for v in w_json["extensions"]["KHR_materials_variants"]["variants"]]
        assert v_names == ["rock", "iron", "rubber"]
        assert w_json["materials"][0]["name"] == "viking_warrior_rock"
        assert w_json["materials"][0]["extras"] == {"oddlabs": {"teamMask": "viking_warrior_rock_team"}}

        node_names = {n.get("name") for n in w_json.get("nodes", [])}
        assert "socket_weapon_carry" in node_names and "socket_weapon_hand" in node_names, (
            f"Expected explicit weapon socket nodes on vikings/warrior.glb, got {node_names}"
        )

        w_anims = {a["name"]: a["extras"]["oddlabs"] for a in w_json.get("animations", [])}
        assert w_anims["run"] == {"loop": True, "worldUnitsPerCycle": 5.0}
        assert w_anims["attack"] == {"loop": False, "worldUnitsPerCycle": 1.0}

        # Confirm vikings/chieftain 38-joint hierarchy is a connected unflattened tree (37 parent->child joint edges)
        vc_json, _ = _parse_glb(chief_glb)
        vc_joints = {int(j) for j in vc_json["skins"][0]["joints"]}
        vc_joint_edges = sum(
            1
            for j in vc_joints
            for ch in vc_json["nodes"][j].get("children", [])
            if int(ch) in vc_joints
        )
        assert vc_joint_edges == len(vc_joints) - 1 == 37, (
            f"Expected 37 parent-child joint edges on unflattened 38-bone chieftain rig, got {vc_joint_edges}"
        )

        # Confirm natives/chieftain emits KHR_materials_emissive_strength = 2.0 when emissive map is present
        nc_json, _ = _parse_glb(nchief_glb)
        if os.path.isfile(os.path.join(repo_root, "assets", "textures", "models", "native_chieftain_emissive.png")):
            assert "KHR_materials_emissive_strength" in nc_json.get("extensionsUsed", [])
            nc_emis_ext = nc_json["materials"][0]["extensions"]["KHR_materials_emissive_strength"]
            assert abs(float(nc_emis_ext["emissiveStrength"]) - 2.0) < 1e-6

        # Confirm procedural fallback PBR factors on rock_1.glb
        r_json, _ = _parse_glb(rock_glb)
        r_mats = {m["name"]: m for m in r_json["materials"]}
        assert r_mats["Rock"]["extras"] == {"oddlabs": {"generator": "Rock"}}
        assert r_mats["Iron"]["extras"] == {"oddlabs": {"generator": "Iron"}}
        assert abs(float(r_mats["Iron"]["pbrMetallicRoughness"]["metallicFactor"]) - 0.80) < 1e-5

        # Confirm pure Khronos material (zero extras!) on oak_tree_crown.glb
        oak_json, _ = _parse_glb(oak_glb)
        oak_mat = oak_json["materials"][0]
        assert "extras" not in oak_mat, f"Standard textured material without teamMask must have zero extras: {oak_mat}"
        assert oak_mat.get("doubleSided") is True and oak_mat.get("alphaMode") == "MASK"

        # 1c. Export Standard Multi-File .gltf + .bin (export_format="GLTF_SEPARATE")
        bpy.ops.export_scene.tt_glb(directory=out_sep_models, selected_only=False, export_format="GLTF_SEPARATE")
        sep_nchief = os.path.join(out_sep_models, "natives", "chieftain.gltf")
        sep_nchief_bin = os.path.join(out_sep_models, "natives", "chieftain.bin")
        assert os.path.isfile(sep_nchief) and os.path.isfile(sep_nchief_bin)
        sep_errs = validate_assets.validate_gltf_file(sep_nchief, out_sep_models)
        assert not sep_errs, f"validate_gltf_file failed on GLTF_SEPARATE {sep_nchief}: {sep_errs}"
        with open(sep_nchief, "r", encoding="utf-8") as f:
            sep_doc = json.load(f)
        _assert_zero_leaked_extras(sep_doc, sep_nchief)
        assert sep_doc["buffers"][0]["uri"] == "chieftain.bin"
        for img in sep_doc.get("images", []):
            assert "bufferView" not in img and img.get("uri", "").startswith("../../textures/")
            assert "/build/" not in img["uri"]

        # 1d. Lossless standalone glTF -> empty Blender scene -> glTF round-trip (zero XML involvement)
        for target_file in (nchief_glb, sep_nchief):
            bpy.ops.wm.read_factory_settings(use_empty=True)
            bpy.ops.import_scene.tt_glb(filepath=target_file, team_color="BLUE")
            reimported_chief = bpy.data.objects.get("native_chieftain_mesh")
            assert reimported_chief is not None and len(reimported_chief.data.materials) >= 1
            rebuilt_mat = reimported_chief.data.materials[0]
            assert rebuilt_mat.get("tt_texture_name") == "native_chieftain"
            assert rebuilt_mat.get("tt_team_texture_name") == "native_chieftain_team"

        bpy.ops.wm.read_factory_settings(use_empty=True)
        for standalone_src in (warrior_glb, sep_nchief, rock_glb):
            bpy.ops.import_scene.tt_glb(filepath=standalone_src, team_color="GOLD")

        roundtrip_models = os.path.join(tmpdir, "roundtrip_glb", "assets", "models")
        bpy.ops.export_scene.tt_glb(directory=roundtrip_models, selected_only=False, export_format="GLB")

        rt_warrior = os.path.join(roundtrip_models, "vikings", "warrior.glb")
        rt_nchief = os.path.join(roundtrip_models, "natives", "chieftain.glb")
        rt_rock = os.path.join(roundtrip_models, "misc", "rock_1.glb")
        for rt_path in (rt_warrior, rt_nchief, rt_rock):
            assert os.path.isfile(rt_path), f"Standalone glTF round-trip did not export {rt_path}"
            rt_errs = validate_assets.validate_gltf_file(rt_path, roundtrip_models)
            assert not rt_errs, f"Standalone glTF round-trip failed validation on {rt_path}: {rt_errs}"
            rt_doc, _ = _parse_glb(rt_path)
            _assert_zero_leaked_extras(rt_doc, rt_path)

        rt_w_doc, rt_w_bin = _parse_glb(rt_warrior)
        rt_v_names = [v["name"] for v in rt_w_doc["extensions"]["KHR_materials_variants"]["variants"]]
        assert rt_v_names == ["rock", "iron", "rubber"], f"Round-trip lost KHR_materials_variants: {rt_v_names}"
        assert [m["extras"]["oddlabs"]["teamMask"] for m in rt_w_doc["materials"]] == [
            "viking_warrior_rock_team",
            "viking_warrior_iron_team",
            "viking_warrior_rubber_team",
        ]
        rt_w_nodes = {n.get("name") for n in rt_w_doc.get("nodes", [])}
        assert "socket_weapon_carry" in rt_w_nodes and "socket_weapon_hand" in rt_w_nodes
        assert [a["name"] for a in rt_w_doc["animations"]] == ["idle", "run", "attack", "die"]
        rt_w_anims = {a["name"]: a["extras"]["oddlabs"] for a in rt_w_doc["animations"]}
        assert rt_w_anims["run"] == {"loop": True, "worldUnitsPerCycle": 5.0}
        assert rt_w_anims["attack"] == {"loop": False, "worldUnitsPerCycle": 1.0}

        # Confirm exact clip duration preservation (zero 24-FPS shrinkage and zero closing-frame inflation)
        def _max_clip_time(doc: dict, bin_blob: bytes, clip_name: str) -> float:
            anim = next(a for a in doc["animations"] if a["name"] == clip_name)
            max_t = 0.0
            for s in anim["samplers"]:
                acc = doc["accessors"][int(s["input"])]
                bv = doc["bufferViews"][int(acc["bufferView"])]
                off = int(bv.get("byteOffset", 0)) + int(acc.get("byteOffset", 0))
                cnt = int(acc["count"])
                last_t = struct.unpack_from("<f", bin_blob, off + (cnt - 1) * 4)[0]
                max_t = max(max_t, last_t)
            return max_t

        orig_idle_dur = _max_clip_time(*_parse_glb(warrior_glb), "idle")
        rt_idle_dur = _max_clip_time(rt_w_doc, rt_w_bin, "idle")
        orig_atk_dur = _max_clip_time(*_parse_glb(warrior_glb), "attack")
        rt_atk_dur = _max_clip_time(rt_w_doc, rt_w_bin, "attack")
        assert abs(rt_idle_dur - orig_idle_dur) < 1e-5, f"idle duration drifted: {orig_idle_dur} -> {rt_idle_dur}"
        assert abs(rt_atk_dur - orig_atk_dur) < 1e-5, f"attack duration drifted: {orig_atk_dur} -> {rt_atk_dur}"

        rt_nc_doc, _ = _parse_glb(rt_nchief)
        if os.path.isfile(os.path.join(repo_root, "assets", "textures", "models", "native_chieftain_emissive.png")):
            assert abs(
                float(rt_nc_doc["materials"][0]["extensions"]["KHR_materials_emissive_strength"]["emissiveStrength"]) - 2.0
            ) < 1e-6

        rt_r_doc, _ = _parse_glb(rt_rock)
        rt_r_mats = {m["name"]: m for m in rt_r_doc["materials"]}
        assert rt_r_mats["Rock"]["extras"] == {"oddlabs": {"generator": "Rock"}}
        assert rt_r_mats["Iron"]["extras"] == {"oddlabs": {"generator": "Iron"}}
        assert abs(float(rt_r_mats["Iron"]["pbrMetallicRoughness"]["metallicFactor"]) - 0.80) < 1e-5

    print("[PASS] Legacy XML, self-contained .glb, multi-file .gltf + .bin, and preview re-import verified.")


if __name__ == "__main__":
    test_legacy_xml_and_idiomatic_gltf_exporters()
    print("\n[SUCCESS] All Stage 5A & 5B exporter tests passed.")
