from __future__ import annotations

import importlib.util
import json
import os
import sys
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


def _verify_vertex_weights(obj: bpy.types.Object) -> None:
    assert len(obj.vertex_groups) > 0, f"Rigged mesh '{obj.name}' has zero vertex groups"
    for v in obj.data.vertices:
        groups = [g for g in v.groups if g.weight > 0.0]
        assert 1 <= len(groups) <= 4, f"Vertex {v.index} on '{obj.name}' has {len(groups)} influences (expected 1..4)"
        w_sum = sum(g.weight for g in groups)
        assert abs(w_sum - 1.0) <= 1e-4, f"Vertex {v.index} on '{obj.name}' weight sum {w_sum} != 1.0"


def _verify_pose_frame_matches_xml(
    arm_obj: bpy.types.Object,
    action_name: str,
    anim_xml_path: str,
    sample_frames: list[int],
    *,
    allow_desheared_rotation: bool = False,
) -> None:
    act = bpy.data.actions.get(action_name)
    assert act is not None, f"Missing Action '{action_name}'"
    anim_root = ET.parse(anim_xml_path).getroot()
    frames_by_idx = {int(f.get("index", "0")): f for f in anim_root.findall("frame")}

    arm_obj.animation_data.action = act
    if len(act.slots) > 0:
        arm_obj.animation_data.action_slot = act.slots[0]

    try:
        for f_idx in sample_frames:
            f_elem = frames_by_idx[f_idx]
            bpy.context.scene.frame_set(f_idx)
            bpy.context.view_layer.update()
            for t_elem in f_elem.findall("transform"):
                b_name = t_elem.get("name")
                if b_name not in arm_obj.pose.bones or arm_obj.data.bones[b_name].get("tt_synthetic_root"):
                    continue
                raw_expected = tt_io.parse_xml_matrix(t_elem, scale=1.0)
                init_xml = tt_io._unflatten_matrix(arm_obj.data.bones[b_name].get("tt_init_pose"))
                expected = tt_io._clamp_degenerate_xml_bone_matrix(raw_expected, init_xml)
                corr = tt_io._unflatten_matrix(arm_obj.data.bones[b_name].get("tt_bind_correction"))
                rebuilt_xml = tt_io.BL_TO_XML @ (arm_obj.pose.bones[b_name].matrix @ corr)

                trans_err = (rebuilt_xml.to_translation() - expected.to_translation()).length
                assert trans_err <= 3e-4, (
                    f"Joint head translation mismatch in '{action_name}' frame {f_idx} bone '{b_name}': {trans_err}"
                )
                if not allow_desheared_rotation:
                    max_err = max(abs(rebuilt_xml[r][c] - expected[r][c]) for r in range(4) for c in range(4))
                    assert max_err <= 5e-4, (
                        f"Pose mismatch in '{action_name}' frame {f_idx} bone '{b_name}': max_err={max_err}"
                    )
    finally:
        arm_obj.animation_data.action = None
        for pb in arm_obj.pose.bones:
            pb.matrix_basis.identity()
        bpy.context.view_layer.update()


def test_full_manifest_rigging_and_animations() -> None:
    print("\n[TEST] 1. Single-root FULL-scale armatures, -Y Front alignment, weapon sockets & Slotted Actions...")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    tt_io._armature_cache.clear()
    tt_io._action_cache.clear()

    manifest_path = os.path.join(os.getcwd(), "assets", "geometry", "geometry.xml")
    bpy.ops.import_scene.tt_xml(filepath=manifest_path, ignore_missing_assets=False)

    arm_objs = [o for o in bpy.data.objects if o.type == "ARMATURE"]
    assert len(arm_objs) == 13, f"Expected 13 skeletal sprite armatures, got {len(arm_objs)}"
    assert len(bpy.data.armatures) == 7, f"Expected 7 shared Armature data blocks, got {len(bpy.data.armatures)}"
    assert len(bpy.data.actions) == 32, f"Expected 32 shared Action data blocks, got {len(bpy.data.actions)}"

    # Every armature must start in rest pose, have a single root bone, and use standard inherit_scale == 'FULL'
    for ao in arm_objs:
        assert ao.animation_data is not None
        assert ao.animation_data.action is None, f"Armature '{ao.name}' must start in rest pose (action=None)"
        roots = [b.name for b in ao.data.bones if b.parent is None]
        assert len(roots) == 1, f"Armature '{ao.name}' must have a single root bone, got {roots}"
        for b in ao.data.bones:
            assert b.inherit_scale == "FULL", f"Bone '{b.name}' on '{ao.name}' has inherit_scale={b.inherit_scale}"

    # Verify non-degenerate >= 1e-4 scales across every Action scale F-curve
    for act in bpy.data.actions:
        for fc in act.fcurves:
            if fc.data_path.endswith(".scale"):
                min_s = min(kp.co[1] for kp in fc.keyframe_points)
                assert min_s >= 9.9e-5, f"Degenerate near-zero scale {min_s} in action '{act.name}' ({fc.data_path})"

    # Verify vikings/axe remains static despite embedded <skeleton> inside warrior_axe.xml
    axe = bpy.data.objects.get("warrior_axe")
    assert axe is not None
    assert axe.parent is None and len(axe.modifiers) == 0, "vikings/axe must remain static unrigged"
    assert len(axe.vertex_groups) == 0, "Static vikings/axe must not create vertex groups"

    # Verify multi-root native_chieftain was unified under synthetic 'root' (1 + 41 = 42 bones)
    nc_arm = bpy.data.objects.get("natives_chieftain_armature")
    nc_mesh = bpy.data.objects.get("native_chieftain_mesh")
    assert nc_arm is not None and nc_mesh is not None
    assert len(nc_arm.data.bones) == 42
    assert [b.name for b in nc_arm.data.bones if b.parent is None] == ["root"]
    assert sorted(b.name for b in nc_arm.data.bones["root"].children) == ["Pelvis", "Prop1", "Prop2"]
    _verify_vertex_weights(nc_mesh)

    # Verify chicken rig is a clean single-root hierarchy with no phantom parent
    chk_arm = bpy.data.objects.get("misc_chicken_armature")
    chk_mesh = bpy.data.objects.get("chicken_mesh")
    assert chk_arm is not None and chk_mesh is not None
    assert [b.name for b in chk_arm.data.bones if b.parent is None] == ["chicken Spine"]
    assert chk_arm.data.bones["chicken Spine"]["tt_parent"] == ""
    _verify_vertex_weights(chk_mesh)

    # Verify explicit weapon socket empties on vikings/warrior and natives/warrior
    vw_coll = next(
        c for c in bpy.data.collections if c.get("tt_group_name") == "vikings" and c.get("tt_sprite_name") == "warrior"
    )
    vw_sockets = {tt_io.clean_blender_name(o.name): o for o in vw_coll.objects if o.type == "EMPTY"}
    assert set(vw_sockets.keys()) == {"socket_weapon_carry", "socket_weapon_hand"}, (
        f"Expected socket_weapon_carry & socket_weapon_hand on vikings/warrior, got {list(vw_sockets.keys())}"
    )
    assert vw_sockets["socket_weapon_carry"].parent_bone == "warrior  Prop1"
    assert vw_sockets["socket_weapon_hand"].parent_bone == "warrior  R Hand"

    nw_coll = next(
        c for c in bpy.data.collections if c.get("tt_group_name") == "natives" and c.get("tt_sprite_name") == "warrior"
    )
    nw_sockets = {tt_io.clean_blender_name(o.name): o for o in nw_coll.objects if o.type == "EMPTY"}
    assert set(nw_sockets.keys()) == {"socket_weapon_carry"}
    assert nw_sockets["socket_weapon_carry"].parent_bone == "Prop1"

    # Verify Viking warrior bind-pose alignment (zero 90° snap on idle frame 0!) and run pose accuracy
    vw_arm = bpy.data.objects.get("vikings_warrior_armature")
    vw_mesh = bpy.data.objects.get("warrior_mesh")
    assert vw_arm is not None and vw_mesh is not None
    assert bool(vw_arm.data.get("tt_bind_neg_y")) is True
    # T-pose arms span along ±X (wider in X than Y) facing -Y Front View
    xs = [v.co.x for v in vw_mesh.data.vertices]
    ys = [v.co.y for v in vw_mesh.data.vertices]
    assert (max(xs) - min(xs)) > (max(ys) - min(ys)), "Warrior bind T-pose arms should span ±X facing -Y"

    vw_anims = json.loads(vw_coll["tt_animations"])
    run_act_name = next(a["action"] for a in vw_anims if a["name"] == "run")
    _verify_pose_frame_matches_xml(
        vw_arm,
        run_act_name,
        os.path.join(os.getcwd(), "assets", "geometry", "vikings", "warrior", "warrior_run.xml"),
        [0, 10, 24],
    )

    # Verify clamped Prop1 frames on native_chieftain_magic
    nc_coll = next(
        c for c in bpy.data.collections if c.get("tt_group_name") == "natives" and c.get("tt_sprite_name") == "chieftain"
    )
    nc_anims = json.loads(nc_coll["tt_animations"])
    magic_act_name = next(a["action"] for a in nc_anims if a["name"] == "magic")
    _verify_pose_frame_matches_xml(
        nc_arm,
        magic_act_name,
        os.path.join(os.getcwd(), "assets", "geometry", "natives", "chieftain", "native_chieftain_magic.xml"),
        [0, 20, 45, 70],
    )

    # Verify hierarchical Thor animation on vikings/chieftain (exact joint head translations, unflattened tree)
    vc_arm = bpy.data.objects.get("vikings_chieftain_armature")
    assert vc_arm is not None
    vc_coll = next(
        c for c in bpy.data.collections if c.get("tt_group_name") == "vikings" and c.get("tt_sprite_name") == "chieftain"
    )
    vc_anims = json.loads(vc_coll["tt_animations"])
    idle_rec = next(a for a in vc_anims if a["name"] == "idle")
    _verify_pose_frame_matches_xml(
        vc_arm,
        idle_rec["action"],
        os.path.join(os.getcwd(), "assets", "geometry", idle_rec["path"]),
        [0, 20, 49],
    )
    thor_act_name = next(a["action"] for a in vc_anims if a["name"] == "thor")
    _verify_pose_frame_matches_xml(
        vc_arm,
        thor_act_name,
        os.path.join(os.getcwd(), "assets", "geometry", "vikings", "chieftain", "thor.xml"),
        [0, 35, 74],
        allow_desheared_rotation=True,
    )

    print("[PASS] All 13 single-root armatures, weapon sockets, clamped scales, and 32 Slotted Actions verified.")


if __name__ == "__main__":
    test_full_manifest_rigging_and_animations()
    print("\n[SUCCESS] All Stage 4 rigging & animation tests passed.")
