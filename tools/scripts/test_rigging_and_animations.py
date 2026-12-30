from __future__ import annotations

import importlib.util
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


def _verify_vertex_weights(obj: bpy.types.Object) -> None:
    assert len(obj.vertex_groups) > 0, f"Rigged mesh '{obj.name}' has zero vertex groups"
    for v in obj.data.vertices:
        groups = [g for g in v.groups if g.weight > 0.0]
        assert 1 <= len(groups) <= 4, f"Vertex {v.index} on '{obj.name}' has {len(groups)} influences (expected 1..4)"
        w_sum = sum(g.weight for g in groups)
        assert abs(w_sum - 1.0) <= 1e-4, f"Vertex {v.index} on '{obj.name}' weight sum {w_sum} != 1.0"


def _expected_rigs() -> dict[str, tuple[list[str], set[str]]]:
    return {
        "vikings/warrior": (["idle", "run", "attack", "die"], {"socket_weapon_carry", "socket_weapon_hand"}),
        "vikings/chieftain": (["idle", "run", "attack", "die", "magic", "thor"], set()),
        "vikings/peon": (["idle", "run", "attack", "die"], {"socket_carry_resource"}),
        "natives/chieftain": (["idle", "run", "attack", "die", "magic"], set()),
        "natives/warrior": (["idle", "run", "attack", "die"], {"socket_weapon_carry"}),
        "natives/peon": (["idle", "run", "attack", "die"], {"socket_carry_resource"}),
        "misc/chicken": (["idle", "peck", "die", "run", "fly"], set()),
    }


def test_rigged_gltf_assets() -> None:
    models_root = os.path.join(os.getcwd(), "assets", "models")
    for rel_id, (expected_clips, expected_sockets) in _expected_rigs().items():
        path = os.path.join(models_root, *rel_id.split("/")) + ".gltf"
        print(f"\n[TEST] Verifying rig '{rel_id}'...")
        bpy.ops.wm.read_factory_settings(use_empty=True)
        bpy.ops.import_scene.tt_glb(filepath=path)

        arm_objs = [o for o in bpy.data.objects if o.type == "ARMATURE"]
        assert len(arm_objs) == 1, f"Expected 1 armature on '{rel_id}', got {len(arm_objs)}"
        arm_obj = arm_objs[0]

        root_bones = [b.name for b in arm_obj.data.bones if b.parent is None]
        assert len(root_bones) == 1, f"Expected single root bone on '{rel_id}', got {root_bones}"

        mesh_objs = [o for o in bpy.data.objects if o.type == "MESH" and o.parent == arm_obj]
        assert len(mesh_objs) == 1, f"Expected 1 skinned mesh on '{rel_id}', got {len(mesh_objs)}"
        _verify_vertex_weights(mesh_objs[0])

        assert arm_obj.animation_data is not None, f"Missing animation_data on '{rel_id}'"
        clip_names = [t.name for t in arm_obj.animation_data.nla_tracks]
        assert set(clip_names) == set(expected_clips), (
            f"Clip mismatch on '{rel_id}': expected {expected_clips}, got {clip_names}"
        )

        socket_names = {
            tt_io.clean_blender_name(o.name)
            for o in bpy.data.objects
            if o.type == "EMPTY" and tt_io.clean_blender_name(o.name).lower().startswith("socket_")
        }
        for req_sock in expected_sockets:
            assert req_sock in socket_names, f"Missing socket '{req_sock}' on '{rel_id}' (found {socket_names})"

        print(f"[PASS] '{rel_id}': root='{root_bones[0]}', clips={len(clip_names)}, sockets={sorted(socket_names)}")


def test_static_carried_resources() -> None:
    models_root = os.path.join(os.getcwd(), "assets", "models")
    for tribe in ("vikings", "natives"):
        for kind, expected_variants in (("rock", 2), ("wood", 1), ("rubber", 1)):
            rel_id = f"{tribe}/{kind}_resource"
            path = os.path.join(models_root, tribe, f"{kind}_resource.gltf")
            bpy.ops.wm.read_factory_settings(use_empty=True)
            bpy.ops.import_scene.tt_glb(filepath=path)
            arm_objs = [o for o in bpy.data.objects if o.type == "ARMATURE"]
            assert len(arm_objs) == 0, f"Expected static mesh (0 armatures) for '{rel_id}', got {len(arm_objs)}"
            assert len(bpy.data.actions) == 0, f"Expected 0 actions for '{rel_id}', got {len(bpy.data.actions)}"
            mesh_obj = next(o for o in bpy.data.objects if o.type == "MESH")
            assert len(mesh_obj.data.materials) == expected_variants, (
                f"Expected {expected_variants} variants for '{rel_id}', got {len(mesh_obj.data.materials)}"
            )
            print(f"[PASS] Static carried resource '{rel_id}' verified (variants={expected_variants}).")


if __name__ == "__main__":
    test_rigged_gltf_assets()
    test_static_carried_resources()
    print("\n[SUCCESS] All glTF rigging and animation tests passed.")
