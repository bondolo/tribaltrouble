"""Idiomatic Khronos glTF 2.0 (+Z-forward) exporter and lossless preview/round-trip importer."""

from __future__ import annotations

import contextlib
import json
import os
import struct
import tempfile
from typing import Any, Dict, Iterator, List, Optional, Set, Tuple

import bpy
from bpy_extras.io_utils import ImportHelper
from mathutils import Matrix, Vector

from .coords import (
    DEFAULT_EMISSIVE_STRENGTH,
    GLTF_OCCLUSION_GROUP_NAME,
    PROCEDURAL_FALLBACK_PBR,
    _collect_sprite_collections,
    _resolve_sprite_animations,
    clean_blender_name,
    get_assets_dir,
)
from .materials import (
    _extract_material_texture_spec,
    _resolve_diffuse_texture_name,
    create_material,
    find_texture,
)

def _ensure_gltf_variants_registered() -> None:
    if "io_scene_gltf2" in bpy.context.preferences.addons:
        prefs = bpy.context.preferences.addons["io_scene_gltf2"].preferences
        if not prefs.KHR_materials_variants_ui:
            prefs.KHR_materials_variants_ui = True
    if not hasattr(bpy.types.Scene, "gltf2_KHR_materials_variants_variants"):
        from io_scene_gltf2.blender.com import gltf2_blender_ui

        with contextlib.suppress(Exception):
            gltf2_blender_ui.register()


def _infer_variant_label(tex_name: str, index: int) -> str:
    lower = tex_name.lower()
    if lower.startswith("generator:"):
        return tex_name.split(":", 1)[1].strip().lower()
    for token in ("rock", "iron", "rubber"):
        if lower.endswith(f"_{token}") or f"_{token}_" in lower:
            return token
    return tex_name or f"variant_{index}"


@contextlib.contextmanager
def _canonical_gltf_materials(materials: List[bpy.types.Material]) -> Iterator[None]:
    """Temporarily connect pure glTF 2.0 Principled BSDF sockets (preserving KHR_materials_emissive_strength)."""
    saved_states: List[
        Tuple[
            bpy.types.NodeTree,
            List[Tuple[bpy.types.NodeSocket, bpy.types.NodeSocket]],
            Tuple[float, float, float, float],
            float,
            float,
            float,
        ]
    ] = []
    try:
        for mat in materials:
            if mat is None or not mat.use_nodes or mat.node_tree is None:
                continue
            nt = mat.node_tree
            links_snapshot = [(lnk.from_socket, lnk.to_socket) for lnk in nt.links]
            shader = next((n for n in nt.nodes if n.type == "BSDF_PRINCIPLED"), None)
            if shader is None:
                continue
            prev_base = tuple(float(c) for c in shader.inputs["Base Color"].default_value)
            prev_rough = float(shader.inputs["Roughness"].default_value)
            prev_metal = float(shader.inputs["Metallic"].default_value)
            prev_emis_strength = float(shader.inputs["Emission Strength"].default_value)
            saved_states.append((nt, links_snapshot, prev_base, prev_rough, prev_metal, prev_emis_strength))

            main_tex = next((n for n in nt.nodes if n.type == "TEX_IMAGE" and n.label == "Main Texture"), None)
            orm_sep = next((n for n in nt.nodes if n.type == "SEPARATE_COLOR" and n.label == "Separate ORM"), None)
            gltf_occ = next(
                (n for n in nt.nodes if n.type == "GROUP" and n.node_tree and n.node_tree.name == GLTF_OCCLUSION_GROUP_NAME),
                None,
            )
            norm_map = next((n for n in nt.nodes if n.type == "NORMAL_MAP"), None)
            emis_tex = next((n for n in nt.nodes if n.type == "TEX_IMAGE" and n.label == "Emissive Map"), None)
            alpha_cutout = next((n for n in nt.nodes if n.type == "MATH" and n.label == "Alpha Cutout"), None)
            output = next((n for n in nt.nodes if n.type == "OUTPUT_MATERIAL"), None)

            nt.links.clear()
            if output is not None:
                nt.links.new(shader.outputs["BSDF"], output.inputs["Surface"])

            tex_name = str(mat.get("tt_texture_name") or "")
            if tex_name.startswith("Generator:"):
                gen_kind = tex_name.split(":", 1)[1].strip()
                base_rgba, rough_val, metal_val = PROCEDURAL_FALLBACK_PBR.get(
                    gen_kind,
                    ((0.5, 0.5, 0.5, 1.0), 0.85, 0.0),
                )
                shader.inputs["Base Color"].default_value = base_rgba
                shader.inputs["Roughness"].default_value = rough_val
                shader.inputs["Metallic"].default_value = metal_val
            elif main_tex is not None and main_tex.image is not None:
                nt.links.new(main_tex.outputs["Color"], shader.inputs["Base Color"])
                if alpha_cutout is not None:
                    nt.links.new(main_tex.outputs["Alpha"], alpha_cutout.inputs[0])
                    nt.links.new(alpha_cutout.outputs["Value"], shader.inputs["Alpha"])

            if orm_sep is not None:
                orm_tex = next((n for n in nt.nodes if n.type == "TEX_IMAGE" and n.label == "ORM Map"), None)
                if orm_tex is not None and orm_tex.image is not None:
                    nt.links.new(orm_tex.outputs["Color"], orm_sep.inputs["Color"])
                    nt.links.new(orm_sep.outputs["Green"], shader.inputs["Roughness"])
                    nt.links.new(orm_sep.outputs["Blue"], shader.inputs["Metallic"])
                    if gltf_occ is not None:
                        nt.links.new(orm_sep.outputs["Red"], gltf_occ.inputs["Occlusion"])

            if norm_map is not None:
                norm_tex = next((n for n in nt.nodes if n.type == "TEX_IMAGE" and n.label == "Normal Map"), None)
                if norm_tex is not None and norm_tex.image is not None:
                    nt.links.new(norm_tex.outputs["Color"], norm_map.inputs["Color"])
                    nt.links.new(norm_map.outputs["Normal"], shader.inputs["Normal"])

            if emis_tex is not None and emis_tex.image is not None:
                nt.links.new(emis_tex.outputs["Color"], shader.inputs["Emission Color"])
                # Keep Emission Strength (e.g. 2.0) so io_scene_gltf2 emits KHR_materials_emissive_strength.
                shader.inputs["Emission Strength"].default_value = (
                    prev_emis_strength if prev_emis_strength > 0.0 else DEFAULT_EMISSIVE_STRENGTH
                )
        yield
    finally:
        for nt, links_snapshot, prev_base, prev_rough, prev_metal, prev_emis_strength in saved_states:
            nt.links.clear()
            for from_sock, to_sock in links_snapshot:
                nt.links.new(from_sock, to_sock)
            shader = next((n for n in nt.nodes if n.type == "BSDF_PRINCIPLED"), None)
            if shader is not None:
                shader.inputs["Base Color"].default_value = prev_base
                shader.inputs["Roughness"].default_value = prev_rough
                shader.inputs["Metallic"].default_value = prev_metal
                shader.inputs["Emission Strength"].default_value = prev_emis_strength


@contextlib.contextmanager
def _temporary_loop_closing_keyframes(actions: List[Tuple[bpy.types.Action, str]]) -> Iterator[None]:
    """Append frame N (frame 0 on LOOP, frame N-1 hold on PLAIN) so glTF clip duration N/fps aligns with k/N ratios."""
    modified: List[Tuple[bpy.types.FCurve, int]] = []
    try:
        for act, loop_type in actions:
            is_loop = loop_type.upper() == "LOOP"
            num_frames = int(act.get("tt_frame_count", 0))
            if num_frames <= 1:
                continue
            src_idx = 0 if is_loop else (num_frames - 1)
            quat_group: Dict[str, List[bpy.types.FCurve]] = {}
            for fc in act.fcurves:
                if len(fc.keyframe_points) != num_frames:
                    continue
                if fc.data_path.endswith(".rotation_quaternion"):
                    quat_group.setdefault(fc.data_path, []).append(fc)
                else:
                    end_val = float(fc.keyframe_points[src_idx].co[1])
                    kp = fc.keyframe_points.insert(float(num_frames), end_val, options={"FAST"})
                    kp.interpolation = "LINEAR"
                    fc.update()
                    modified.append((fc, num_frames))

            for _, q_fcs in quat_group.items():
                if len(q_fcs) != 4:
                    continue
                q_fcs_sorted = sorted(q_fcs, key=lambda c: c.array_index)
                q_end = [float(c.keyframe_points[src_idx].co[1]) for c in q_fcs_sorted]
                q_last = [float(c.keyframe_points[num_frames - 1].co[1]) for c in q_fcs_sorted]
                dot = sum(a * b for a, b in zip(q_end, q_last))
                if dot < 0.0:
                    q_end = [-v for v in q_end]
                for c, val in zip(q_fcs_sorted, q_end):
                    kp = c.keyframe_points.insert(float(num_frames), val, options={"FAST"})
                    kp.interpolation = "LINEAR"
                    c.update()
                    modified.append((c, num_frames))
        yield
    finally:
        for fc, target_frame in reversed(modified):
            for idx in range(len(fc.keyframe_points) - 1, -1, -1):
                if abs(fc.keyframe_points[idx].co[0] - float(target_frame)) < 1e-4:
                    fc.keyframe_points.remove(fc.keyframe_points[idx], fast=True)
                    break
            fc.update()


def _finalize_exported_gltf(
    raw_glb_path: str,
    target_path: str,
    *,
    export_format: str,
    assets_dir: Optional[str],
    material_meta: Dict[str, Dict[str, Any]],
    animation_meta: Dict[str, Dict[str, Any]],
) -> str:
    """Normalize an exported GLB into either a 100% self-contained .glb or a standard .gltf + .bin pair."""
    with open(raw_glb_path, "rb") as f:
        raw_glb = f.read()

    magic, version, _ = struct.unpack_from("<III", raw_glb, 0)
    if magic != 0x46546C67 or version != 2:
        raise ValueError(f"Unexpected GLB header in '{raw_glb_path}'")

    offset = 12
    json_bytes = b""
    bin_bytes = b""
    while offset < len(raw_glb):
        chunk_len, chunk_type = struct.unpack_from("<II", raw_glb, offset)
        offset += 8
        chunk_data = raw_glb[offset : offset + chunk_len]
        offset += chunk_len
        if chunk_type == 0x4E4F534A:
            json_bytes = chunk_data
        elif chunk_type == 0x004E4942:
            bin_bytes = chunk_data

    gltf: Dict[str, Any] = json.loads(json_bytes.decode("utf-8"))
    target_dir = os.path.dirname(os.path.abspath(target_path))
    os.makedirs(target_dir, exist_ok=True)

    # Strip Blender .001 suffixes from socket_* nodes when multiple sprites share a scene.
    for node_entry in gltf.get("nodes", []):
        raw_node_name = str(node_entry.get("name") or "")
        cleaned_node = clean_blender_name(raw_node_name)
        if cleaned_node.lower().startswith("socket_"):
            node_entry["name"] = cleaned_node
        node_entry.pop("extras", None)

    for mesh_entry in gltf.get("meshes", []):
        mesh_entry.pop("extras", None)
    for skin_entry in gltf.get("skins", []):
        skin_entry.pop("extras", None)
        joints = skin_entry.get("joints") or []
        if joints and "skeleton" not in skin_entry:
            joint_set = {int(j) for j in joints}
            child_set: Set[int] = set()
            nodes_list = gltf.get("nodes", [])
            for j in joint_set:
                for ch in nodes_list[j].get("children", []):
                    if int(ch) in joint_set:
                        child_set.add(int(ch))
            root_joints = [int(j) for j in joints if int(j) not in child_set]
            if len(root_joints) == 1:
                skin_entry["skeleton"] = root_joints[0]
    for scene_entry in gltf.get("scenes", []):
        scene_entry.pop("extras", None)

    # Set clean canonical material names and vendor-namespaced extras.oddlabs (only when teamMask or generator exists).
    for mat_entry in gltf.get("materials", []):
        raw_m_name = str(mat_entry.get("name") or "")
        clean_m_name = clean_blender_name(raw_m_name)
        meta = material_meta.get(raw_m_name) or material_meta.get(clean_m_name)
        mat_entry.pop("extras", None)
        if meta:
            if meta.get("canonicalName"):
                mat_entry["name"] = meta["canonicalName"]
            oddlabs_mat: Dict[str, Any] = {}
            if meta.get("teamMask"):
                oddlabs_mat["teamMask"] = meta["teamMask"]
            if meta.get("generator"):
                oddlabs_mat["generator"] = meta["generator"]
            if oddlabs_mat:
                mat_entry["extras"] = {"oddlabs": oddlabs_mat}

    # Sort animations deterministically and stamp vendor-namespaced extras.oddlabs.{loop, worldUnitsPerCycle}.
    if "animations" in gltf:
        order_index = {name: idx for idx, name in enumerate(animation_meta.keys())}
        indexed_anims = list(enumerate(gltf["animations"]))
        indexed_anims.sort(
            key=lambda pair: (
                order_index.get(str(pair[1].get("name") or ""), len(order_index) + pair[0]),
                pair[0],
            )
        )
        gltf["animations"] = [pair[1] for pair in indexed_anims]
        for anim_entry in gltf["animations"]:
            a_name = str(anim_entry.get("name") or "")
            anim_entry.pop("extras", None)
            meta = animation_meta.get(a_name)
            if meta:
                anim_entry["extras"] = {
                    "oddlabs": {
                        "loop": bool(meta["loop"]),
                        "worldUnitsPerCycle": float(meta["worldUnitsPerCycle"]),
                    }
                }

    if export_format == "GLTF_SEPARATE":
        # Standard .gltf + .bin: strip embedded PNG bufferViews and emit clean external relative texture URIs
        # (never pointing into build/ directories).
        non_image_bvs: Set[int] = set()
        for acc in gltf.get("accessors", []):
            if "bufferView" in acc:
                non_image_bvs.add(int(acc["bufferView"]))
            sparse = acc.get("sparse")
            if sparse:
                if "indices" in sparse and "bufferView" in sparse["indices"]:
                    non_image_bvs.add(int(sparse["indices"]["bufferView"]))
                if "values" in sparse and "bufferView" in sparse["values"]:
                    non_image_bvs.add(int(sparse["values"]["bufferView"]))

        for img_entry in gltf.get("images", []):
            raw_name = str(img_entry.get("name") or "")
            stem = os.path.splitext(clean_blender_name(raw_name))[0].strip()
            disk_path = find_texture(assets_dir or "", stem, include_build=False) if assets_dir and stem else None
            if disk_path and os.path.isfile(disk_path):
                rel_uri = os.path.relpath(disk_path, target_dir).replace("\\", "/")
            elif assets_dir and stem:
                canonical_target = os.path.join(assets_dir, "textures", "models", f"{stem}.png")
                rel_uri = os.path.relpath(canonical_target, target_dir).replace("\\", "/")
            else:
                rel_uri = f"{stem}.png" if stem else "placeholder.png"
            img_entry.pop("bufferView", None)
            img_entry.pop("mimeType", None)
            img_entry["name"] = stem or raw_name
            img_entry["uri"] = rel_uri

        old_bvs = gltf.get("bufferViews", [])
        bv_remap: Dict[int, int] = {}
        new_bvs: List[Dict[str, Any]] = []
        new_bin = bytearray()

        for old_idx, bv in enumerate(old_bvs):
            if old_idx not in non_image_bvs:
                continue
            src_off = int(bv.get("byteOffset", 0))
            src_len = int(bv["byteLength"])
            while len(new_bin) % 4 != 0:
                new_bin.append(0)
            new_off = len(new_bin)
            new_bin.extend(bin_bytes[src_off : src_off + src_len])
            new_bv = dict(bv)
            new_bv["buffer"] = 0
            new_bv["byteOffset"] = new_off
            bv_remap[old_idx] = len(new_bvs)
            new_bvs.append(new_bv)

        while len(new_bin) % 4 != 0:
            new_bin.append(0)

        for acc in gltf.get("accessors", []):
            if "bufferView" in acc:
                acc["bufferView"] = bv_remap[int(acc["bufferView"])]
            sparse = acc.get("sparse")
            if sparse:
                if "indices" in sparse and "bufferView" in sparse["indices"]:
                    sparse["indices"]["bufferView"] = bv_remap[int(sparse["indices"]["bufferView"])]
                if "values" in sparse and "bufferView" in sparse["values"]:
                    sparse["values"]["bufferView"] = bv_remap[int(sparse["values"]["bufferView"])]

        gltf["bufferViews"] = new_bvs
        stem_base = os.path.splitext(os.path.basename(target_path))[0]
        bin_filename = f"{stem_base}.bin"
        bin_out_path = os.path.join(target_dir, bin_filename)
        if new_bin:
            with open(bin_out_path, "wb") as bf:
                bf.write(new_bin)
            gltf["buffers"] = [{"uri": bin_filename, "byteLength": len(new_bin)}]
        else:
            gltf.pop("buffers", None)

        with open(target_path, "w", encoding="utf-8") as gf:
            json.dump(gltf, gf, indent=2, sort_keys=True)
            gf.write("\n")
        return target_path

    # Self-contained GLB mode: keep embedded PNG bufferViews intact for 100% standalone ecosystem portability!
    for img_entry in gltf.get("images", []):
        raw_name = str(img_entry.get("name") or "")
        stem = os.path.splitext(clean_blender_name(raw_name))[0].strip()
        if stem:
            img_entry["name"] = stem

    padded_bin = bytearray(bin_bytes)
    while len(padded_bin) % 4 != 0:
        padded_bin.append(0)
    if padded_bin:
        gltf["buffers"] = [{"byteLength": len(padded_bin)}]
    else:
        gltf.pop("buffers", None)

    new_json_raw = json.dumps(gltf, separators=(",", ":"), sort_keys=True).encode("utf-8")
    json_pad = (4 - (len(new_json_raw) % 4)) % 4
    new_json_chunk = new_json_raw + (b" " * json_pad)

    total_len = 12 + 8 + len(new_json_chunk) + (8 + len(padded_bin) if padded_bin else 0)
    with open(target_path, "wb") as f:
        f.write(struct.pack("<III", 0x46546C67, 2, total_len))
        f.write(struct.pack("<II", len(new_json_chunk), 0x4E4F534A))
        f.write(new_json_chunk)
        if padded_bin:
            f.write(struct.pack("<II", len(padded_bin), 0x004E4942))
            f.write(padded_bin)
    return target_path


def _resolve_glb_models_dir(directory: str) -> str:
    abs_dir = os.path.abspath(directory)
    base = os.path.basename(abs_dir).lower()
    if base == "models" and os.path.basename(os.path.dirname(abs_dir)).lower() != "textures":
        return abs_dir
    if base == "assets":
        return os.path.join(abs_dir, "models")
    sub_assets = os.path.join(abs_dir, "assets")
    if os.path.isdir(sub_assets):
        return os.path.join(sub_assets, "models")
    return abs_dir


def export_sprite_glb(
    group_name: str,
    sprite_name: str,
    coll: bpy.types.Collection,
    models_root: str,
    *,
    assets_dir: Optional[str] = None,
    export_format: str = "GLB",
) -> Optional[str]:
    norm_fmt = export_format.strip().upper()
    if norm_fmt not in ("GLB", "GLTF_SEPARATE"):
        raise ValueError(f"Unsupported glTF export_format '{export_format}' (expected 'GLB' or 'GLTF_SEPARATE')")

    mesh_objs = [o for o in coll.objects if o.type == "MESH"]
    if not mesh_objs:
        return None
    mesh_obj = mesh_objs[0]
    arm_objs = [o for o in coll.objects if o.type == "ARMATURE"]
    arm_obj = (
        arm_objs[0]
        if arm_objs
        else (mesh_obj.parent if mesh_obj.parent and mesh_obj.parent.type == "ARMATURE" else None)
    )
    socket_empties = [
        o for o in coll.objects if o.type == "EMPTY" and clean_blender_name(o.name).lower().startswith("socket_")
    ]

    ext = ".gltf" if norm_fmt == "GLTF_SEPARATE" else ".glb"
    target_path = os.path.join(models_root, group_name, f"{sprite_name}{ext}")
    os.makedirs(os.path.dirname(target_path), exist_ok=True)

    materials = [m for m in mesh_obj.data.materials if m is not None]
    material_meta: Dict[str, Dict[str, Any]] = {}
    for mat in materials:
        spec = _extract_material_texture_spec(mat)
        if spec is None:
            continue
        tex_name, team_name = spec
        meta: Dict[str, Any] = {}
        if tex_name.startswith("Generator:"):
            gen_kind = tex_name.split(":", 1)[1].strip()
            meta["generator"] = gen_kind
            meta["canonicalName"] = gen_kind
        else:
            meta["canonicalName"] = tex_name
        if team_name:
            meta["teamMask"] = team_name
        material_meta[mat.name] = meta
        material_meta[clean_blender_name(mat.name)] = meta

    anim_records: List[Dict[str, Any]] = []
    animation_meta: Dict[str, Dict[str, Any]] = {}
    actions_for_loop_pad: List[Tuple[bpy.types.Action, str]] = []

    if arm_obj is not None:
        anim_records = _resolve_sprite_animations(coll, arm_obj, group_name, sprite_name)
        for rec in anim_records:
            act = rec["action"]
            a_name = rec["name"]
            l_type = rec["type"].upper()
            wpc = float(rec["wpc"])
            animation_meta[a_name] = {
                "loop": l_type == "LOOP",
                "worldUnitsPerCycle": wpc,
            }
            actions_for_loop_pad.append((act, l_type))

    _ensure_gltf_variants_registered()
    scene = bpy.context.scene
    prev_fps = scene.render.fps
    prev_selected = list(bpy.context.selected_objects)
    prev_active = bpy.context.view_layer.objects.active
    root_obj = arm_obj if arm_obj is not None else mesh_obj
    prev_root_loc = root_obj.location.copy()
    prev_mesh_loc = mesh_obj.location.copy()

    other_arm_nla_states: List[Tuple[bpy.types.NlaTrack, bool]] = []
    target_nla_states: List[Tuple[bpy.types.NlaTrack, bool, float]] = []

    try:
        scene.render.fps = 30
        if hasattr(scene, "gltf2_KHR_materials_variants_variants"):
            scene.gltf2_KHR_materials_variants_variants.clear()
        if hasattr(mesh_obj.data, "gltf2_variant_mesh_data"):
            mesh_obj.data.gltf2_variant_mesh_data.clear()
        if hasattr(mesh_obj.data, "gltf2_variant_default_materials"):
            mesh_obj.data.gltf2_variant_default_materials.clear()

        if len(materials) > 1 and hasattr(scene, "gltf2_KHR_materials_variants_variants"):
            used_labels: Set[str] = set()
            for idx, mat in enumerate(materials):
                spec = _extract_material_texture_spec(mat)
                tex_name = spec[0] if spec else mat.name
                v_label = _infer_variant_label(tex_name, idx)
                if v_label in used_labels:
                    v_label = f"{v_label}_{idx}"
                used_labels.add(v_label)

                s_var = scene.gltf2_KHR_materials_variants_variants.add()
                s_var.name = v_label
                s_var.variant_idx = idx

                vmd = mesh_obj.data.gltf2_variant_mesh_data.add()
                vmd.material_slot_index = 0
                vmd.material = mat
                vv = vmd.variants.add()
                vv.variant.variant_idx = idx

        for obj in bpy.data.objects:
            if obj.type == "ARMATURE" and obj.animation_data is not None:
                if arm_obj is not None and obj.as_pointer() == arm_obj.as_pointer():
                    obj.animation_data.action = None
                    for pb in obj.pose.bones:
                        pb.matrix_basis.identity()
                    for track in obj.animation_data.nla_tracks:
                        strip_end = track.strips[0].frame_end if len(track.strips) > 0 else 0.0
                        target_nla_states.append((track, track.mute, strip_end))
                        track.mute = False
                else:
                    for track in obj.animation_data.nla_tracks:
                        other_arm_nla_states.append((track, track.mute))
                        track.mute = True

        root_obj.location = Vector((0.0, 0.0, 0.0))
        if arm_obj is not None:
            mesh_obj.location = Vector((0.0, 0.0, 0.0))
        bpy.context.view_layer.update()

        bpy.ops.object.select_all(action="DESELECT")
        mesh_obj.select_set(True)
        if arm_obj is not None:
            arm_obj.select_set(True)
        for sock in socket_empties:
            sock.select_set(True)
        bpy.context.view_layer.objects.active = root_obj

        fd, tmp_glb_path = tempfile.mkstemp(suffix=".glb", prefix="__tt_gltf_")
        os.close(fd)
        try:
            with _canonical_gltf_materials(materials), _temporary_loop_closing_keyframes(actions_for_loop_pad):
                if arm_obj is not None and arm_obj.animation_data is not None:
                    for track in arm_obj.animation_data.nla_tracks:
                        for strip in track.strips:
                            if strip.action is not None:
                                strip.action_frame_start = strip.action.frame_range[0]
                                strip.action_frame_end = strip.action.frame_range[1]
                                strip.frame_start = strip.action.frame_range[0]
                                strip.frame_end = strip.action.frame_range[1]

                bpy.ops.export_scene.gltf(
                    filepath=tmp_glb_path,
                    export_format="GLB",
                    use_selection=True,
                    export_yup=True,
                    export_tangents=True,
                    export_skins=arm_obj is not None,
                    export_animations=arm_obj is not None and len(anim_records) > 0,
                    export_animation_mode="NLA_TRACKS",
                    export_nla_strips=True,
                    export_force_sampling=True,
                    export_optimize_animation_size=True,
                    export_optimize_animation_keep_anim_armature=True,
                    export_hierarchy_flatten_bones=False,
                    export_rest_position_armature=True,
                    export_extras=False,
                )

            _finalize_exported_gltf(
                tmp_glb_path,
                target_path,
                export_format=norm_fmt,
                assets_dir=assets_dir,
                material_meta=material_meta,
                animation_meta=animation_meta,
            )
        finally:
            if os.path.exists(tmp_glb_path):
                os.remove(tmp_glb_path)

        print(
            f"[TT] Exported glTF 2.0 ({norm_fmt}): '{target_path}' "
            f"(variants={len(materials)}, clips={len(anim_records)})"
        )
        return target_path
    finally:
        root_obj.location = prev_root_loc
        mesh_obj.location = prev_mesh_loc
        for track, was_muted, prev_end in target_nla_states:
            track.mute = was_muted
            if len(track.strips) > 0 and prev_end > 0.0:
                track.strips[0].action_frame_end = prev_end
                track.strips[0].frame_end = prev_end
        for track, was_muted in other_arm_nla_states:
            track.mute = was_muted
        if hasattr(scene, "gltf2_KHR_materials_variants_variants"):
            scene.gltf2_KHR_materials_variants_variants.clear()
        if hasattr(mesh_obj.data, "gltf2_variant_mesh_data"):
            mesh_obj.data.gltf2_variant_mesh_data.clear()
        if hasattr(mesh_obj.data, "gltf2_variant_default_materials"):
            mesh_obj.data.gltf2_variant_default_materials.clear()
        scene.render.fps = prev_fps
        bpy.ops.object.select_all(action="DESELECT")
        for o in prev_selected:
            if o.name in bpy.data.objects:
                o.select_set(True)
        if prev_active is not None and prev_active.name in bpy.data.objects:
            bpy.context.view_layer.objects.active = prev_active
        bpy.context.view_layer.update()


def export_sprites_to_glb(
    directory: str,
    *,
    selected_only: bool = False,
    export_format: str = "GLB",
) -> List[str]:
    models_root = _resolve_glb_models_dir(directory)
    assets_dir = get_assets_dir(models_root) or get_assets_dir(directory)
    os.makedirs(models_root, exist_ok=True)
    exported: List[str] = []
    for group_name, sprite_name, coll in _collect_sprite_collections(selected_only):
        out_path = export_sprite_glb(
            group_name,
            sprite_name,
            coll,
            models_root,
            assets_dir=assets_dir,
            export_format=export_format,
        )
        if out_path:
            exported.append(out_path)
    return exported


def _read_gltf_document(filepath: str) -> Optional[Dict[str, Any]]:
    """Read the parsed glTF 2.0 JSON document from either a .gltf file or a .glb binary container."""
    if not filepath or not os.path.isfile(filepath):
        return None
    if filepath.lower().endswith(".gltf"):
        with open(filepath, "r", encoding="utf-8") as f:
            return json.load(f)
    with open(filepath, "rb") as f:
        raw = f.read()
    if len(raw) >= 20:
        magic, version, _ = struct.unpack_from("<III", raw, 0)
        if magic == 0x46546C67 and version == 2:
            off = 12
            while off + 8 <= len(raw):
                clen, ctype = struct.unpack_from("<II", raw, off)
                off += 8
                if ctype == 0x4E4F534A:
                    return json.loads(raw[off : off + clen].decode("utf-8"))
                off += clen
    return None


def _infer_group_and_sprite_from_gltf_path(filepath: str) -> Tuple[str, str]:
    """Derive (group_name, sprite_name) from assets/models/<group>/<sprite>.{glb,gltf} or fallback folder/stem."""
    abs_path = os.path.abspath(filepath).replace("\\", "/")
    no_ext = os.path.splitext(abs_path)[0]
    parts = [p for p in no_ext.split("/") if p]
    for idx in range(len(parts) - 3, -1, -1):
        if parts[idx].lower() == "models" and (idx == 0 or parts[idx - 1].lower() != "textures"):
            rel_parts = parts[idx + 1 :]
            if len(rel_parts) >= 2:
                return rel_parts[0], "/".join(rel_parts[1:])
    if len(parts) >= 2:
        return parts[-2], parts[-1]
    return "misc", (parts[-1] if parts else "sprite")


def _extract_gltf_material_metadata(doc: Optional[Dict[str, Any]]) -> Dict[str, Dict[str, Any]]:
    """Extract per-material extras.oddlabs, doubleSided, and KHR_materials_emissive_strength from a glTF document."""
    if not doc:
        return {}
    result: Dict[str, Dict[str, Any]] = {}
    for mat_def in doc.get("materials", []):
        m_name = str(mat_def.get("name") or "")
        if not m_name:
            continue
        oddlabs = (mat_def.get("extras") or {}).get("oddlabs")
        emis_ext = (mat_def.get("extensions") or {}).get("KHR_materials_emissive_strength") or {}
        entry: Dict[str, Any] = {
            "oddlabs": dict(oddlabs) if isinstance(oddlabs, dict) else {},
            "doubleSided": bool(mat_def.get("doubleSided", False)),
        }
        if "emissiveStrength" in emis_ext:
            entry["emissiveStrength"] = float(emis_ext["emissiveStrength"])
        result[m_name] = entry
    return result


def _upgrade_single_gltf_material(
    mat: bpy.types.Material,
    *,
    mat_info_by_name: Dict[str, Dict[str, Any]],
    assets_dir: str,
    team_rgba: Tuple[float, float, float, float],
    has_vcol: bool,
) -> Optional[bpy.types.Material]:
    base_mat_name = clean_blender_name(mat.name)
    info = mat_info_by_name.get(mat.name) or mat_info_by_name.get(base_mat_name) or {}
    oddlabs = info.get("oddlabs") or {}
    if not oddlabs and "oddlabs" in mat:
        with contextlib.suppress(Exception):
            oddlabs = dict(mat["oddlabs"])

    gen_name = oddlabs.get("generator")
    if isinstance(gen_name, str) and gen_name.strip():
        tex_name = f"Generator:{gen_name.strip()}"
    else:
        tex_name = _resolve_diffuse_texture_name(mat) or base_mat_name
    if not tex_name:
        return None
    team_name = oddlabs.get("teamMask")
    team_str = team_name.strip() if isinstance(team_name, str) and team_name.strip() else None
    is_double_sided = bool(info.get("doubleSided", not mat.use_backface_culling))
    preview_mat = create_material(
        tex_name,
        team_str,
        None,
        assets_dir=assets_dir,
        team_rgba=team_rgba,
        has_vertex_colors=has_vcol,
        double_sided=is_double_sided,
    )
    if preview_mat is not None and "emissiveStrength" in info and preview_mat.use_nodes and preview_mat.node_tree:
        shader = next((n for n in preview_mat.node_tree.nodes if n.type == "BSDF_PRINCIPLED"), None)
        if shader is not None:
            shader.inputs["Emission Strength"].default_value = float(info["emissiveStrength"])
    return preview_mat


def apply_tt_preview_to_imported_gltf(
    objects: List[bpy.types.Object],
    *,
    assets_dir: str,
    team_rgba: Tuple[float, float, float, float] = (1.0, 0.75, 0.0, 1.0),
    source_filepath: str = "",
    gltf_doc: Optional[Dict[str, Any]] = None,
) -> int:
    """Upgrade canonical glTF materials (including KHR_materials_variants) into live TT viewport preview shaders."""
    doc = gltf_doc if gltf_doc is not None else (_read_gltf_document(source_filepath) if source_filepath else None)
    mat_info_by_name = _extract_gltf_material_metadata(doc)
    upgraded = 0
    upgraded_cache: Dict[int, bpy.types.Material] = {}

    for obj in objects:
        if obj.type != "MESH" or obj.data is None:
            continue
        has_vcol = "COLOR_0" in obj.data.color_attributes

        # If KHR_materials_variants was imported into gltf2_variant_mesh_data, populate all variant slots 0..V-1
        # on obj.data.materials in exact variant order so ExportTTGltf and ExportTTNormalMaps round-trip losslessly.
        if hasattr(obj.data, "gltf2_variant_mesh_data") and len(obj.data.gltf2_variant_mesh_data) > 0:
            variant_entries: List[Tuple[int, Any]] = []
            for idx, vmd in enumerate(obj.data.gltf2_variant_mesh_data):
                if vmd.material is None:
                    continue
                v_idx = int(vmd.variants[0].variant.variant_idx) if len(vmd.variants) > 0 else idx
                variant_entries.append((v_idx, vmd))
            if variant_entries:
                variant_entries.sort(key=lambda pair: pair[0])
                ordered_mats: List[bpy.types.Material] = []
                for _, vmd in variant_entries:
                    orig_mat = vmd.material
                    ptr = orig_mat.as_pointer()
                    preview_mat = upgraded_cache.get(ptr)
                    if preview_mat is None:
                        preview_mat = _upgrade_single_gltf_material(
                            orig_mat,
                            mat_info_by_name=mat_info_by_name,
                            assets_dir=assets_dir,
                            team_rgba=team_rgba,
                            has_vcol=has_vcol,
                        )
                        if preview_mat is not None:
                            upgraded_cache[ptr] = preview_mat
                            upgraded += 1
                    final_mat = preview_mat if preview_mat is not None else orig_mat
                    vmd.material = final_mat
                    ordered_mats.append(final_mat)
                obj.data.materials.clear()
                for m in ordered_mats:
                    obj.data.materials.append(m)
                for slot in obj.material_slots:
                    slot.link = "DATA"
                for dmat in getattr(obj.data, "gltf2_variant_default_materials", ()):
                    dmat.default_material = ordered_mats[0]
                continue

        for slot_idx, mat in enumerate(list(obj.data.materials)):
            if mat is None:
                continue
            ptr = mat.as_pointer()
            preview_mat = upgraded_cache.get(ptr)
            if preview_mat is None:
                preview_mat = _upgrade_single_gltf_material(
                    mat,
                    mat_info_by_name=mat_info_by_name,
                    assets_dir=assets_dir,
                    team_rgba=team_rgba,
                    has_vcol=has_vcol,
                )
                if preview_mat is not None:
                    upgraded_cache[ptr] = preview_mat
                    upgraded += 1
            if preview_mat is not None:
                obj.data.materials[slot_idx] = preview_mat
    return upgraded


def _reconstruct_imported_gltf_sprite_collection(
    new_objs: List[bpy.types.Object],
    *,
    source_filepath: str,
    gltf_doc: Optional[Dict[str, Any]],
) -> Optional[bpy.types.Collection]:
    """Organize imported glTF objects into <group>/<sprite> collections and restore extras.oddlabs clip metadata."""
    custom_shape_ptrs = {
        pb.custom_shape.as_pointer()
        for o in new_objs
        if o.type == "ARMATURE" and o.pose is not None
        for pb in o.pose.bones
        if pb.custom_shape is not None
    }
    sprite_objs = [
        o
        for o in new_objs
        if o.as_pointer() not in custom_shape_ptrs and len(o.users_collection) > 0
    ]
    if not sprite_objs:
        return None

    group_name, sprite_name = _infer_group_and_sprite_from_gltf_path(source_filepath)
    g_coll = next(
        (c for c in bpy.context.scene.collection.children if c.get("tt_group_name") == group_name or c.name == group_name),
        None,
    )
    if g_coll is None:
        g_coll = bpy.data.collections.new(group_name)
        bpy.context.scene.collection.children.link(g_coll)
    g_coll["tt_group_name"] = group_name

    s_coll = bpy.data.collections.new(sprite_name)
    g_coll.children.link(s_coll)
    s_coll["tt_sprite_name"] = sprite_name
    s_coll["tt_group_name"] = group_name
    s_coll["tt_scale"] = 1.0

    for obj in sprite_objs:
        for old_coll in list(obj.users_collection):
            old_coll.objects.unlink(obj)
        s_coll.objects.link(obj)

    arm_obj = next((o for o in sprite_objs if o.type == "ARMATURE"), None)
    if arm_obj is not None and arm_obj.animation_data is not None:
        doc_anims = (gltf_doc or {}).get("animations") or []
        meta_by_name: Dict[str, Tuple[int, str, float]] = {}
        for idx, anim_def in enumerate(doc_anims):
            a_name = str(anim_def.get("name") or f"anim_{idx}")
            oddlabs = (anim_def.get("extras") or {}).get("oddlabs") or {}
            is_loop = bool(oddlabs.get("loop", True))
            wpc = float(oddlabs.get("worldUnitsPerCycle", 1.0))
            meta_by_name[a_name] = (idx, "LOOP" if is_loop else "PLAIN", wpc)

        track_records: List[Tuple[int, Dict[str, Any]]] = []
        for t_idx, track in enumerate(arm_obj.animation_data.nla_tracks):
            for strip in track.strips:
                act = strip.action
                if act is None:
                    continue
                raw_name = clean_blender_name(strip.name or track.name or act.name)
                if raw_name in meta_by_name:
                    order_idx, loop_type, wpc = meta_by_name[raw_name]
                    a_name = raw_name
                elif clean_blender_name(act.name) in meta_by_name:
                    a_name = clean_blender_name(act.name)
                    order_idx, loop_type, wpc = meta_by_name[a_name]
                else:
                    a_name = raw_name
                    order_idx, loop_type, wpc = len(meta_by_name) + t_idx, "LOOP", 1.0
                act.use_fake_user = True
                act["tt_anim_name"] = a_name
                act["tt_loop_type"] = loop_type
                act["tt_wpc"] = float(wpc)
                track.name = a_name
                strip.name = a_name
                track.mute = True
                track_records.append(
                    (
                        order_idx,
                        {
                            "name": a_name,
                            "type": loop_type,
                            "wpc": float(wpc),
                            "action": act.name,
                        },
                    )
                )

        track_records.sort(key=lambda pair: pair[0])
        if track_records:
            s_coll["tt_animations"] = json.dumps([rec for _, rec in track_records])

        arm_obj.animation_data.action = None
        if arm_obj.pose is not None:
            for pb in arm_obj.pose.bones:
                pb.matrix_basis.identity()
        bpy.context.view_layer.update()

    return s_coll


class ExportTTGltf(bpy.types.Operator):
    bl_idname = "export_scene.tt_glb"
    bl_label = "Export TT glTF 2.0 (.glb / .gltf)"
    bl_description = "Export Tribal Trouble sprites as self-contained .glb or standard .gltf + .bin files"
    directory: bpy.props.StringProperty(subtype="DIR_PATH")
    selected_only: bpy.props.BoolProperty(name="Selected Sprites Only", default=False)
    export_format: bpy.props.EnumProperty(
        name="Format",
        items=[
            ("GLB", "glTF Binary (.glb, Self-Contained)", "Single self-contained .glb file with embedded PNG textures"),
            ("GLTF_SEPARATE", "glTF Separate (.gltf + .bin)", "Standard .gltf JSON + .bin buffer with external relative PNG URIs"),
        ],
        default="GLB",
    )

    def invoke(self, context, event):
        context.window_manager.fileselect_add(self)
        return {"RUNNING_MODAL"}

    def execute(self, context):
        exported = export_sprites_to_glb(
            self.directory,
            selected_only=self.selected_only,
            export_format=self.export_format,
        )
        self.report({"INFO"}, f"Exported {len(exported)} glTF 2.0 ({self.export_format}) sprite(s)")
        return {"FINISHED"}


class ImportTTGltf(bpy.types.Operator, ImportHelper):
    bl_idname = "import_scene.tt_glb"
    bl_label = "Import TT glTF 2.0 (.glb / .gltf)"
    bl_description = "Import a Tribal Trouble .glb or .gltf file and reconstruct live Team Decal / Stylized PBR preview nodes"
    filter_glob: bpy.props.StringProperty(default="*.glb;*.gltf", options={"HIDDEN"}, maxlen=255)
    team_color: bpy.props.EnumProperty(
        name="Team Color",
        items=[("GOLD", "Gold", ""), ("BLUE", "Blue", ""), ("RED", "Red", "")],
    )

    def execute(self, context):
        _ensure_gltf_variants_registered()
        # Ensure 30-FPS timeline before glTF import so 1/30s keyframes land on exact integer frames and round-trip
        # without 24/30 duration scaling.
        context.scene.render.fps = 30
        gltf_doc = _read_gltf_document(self.filepath)
        before_ptrs = {o.as_pointer() for o in bpy.data.objects}
        bpy.ops.import_scene.gltf(filepath=self.filepath)
        new_objs = [o for o in bpy.data.objects if o.as_pointer() not in before_ptrs]
        assets_dir = get_assets_dir(self.filepath) or ""
        team_rgba = {
            "GOLD": (1.0, 0.75, 0.0, 1.0),
            "BLUE": (0.0, 0.5, 1.0, 1.0),
            "RED": (1.0, 0.0, 0.25, 1.0),
        }.get(self.team_color, (1.0, 0.75, 0.0, 1.0))
        apply_tt_preview_to_imported_gltf(
            new_objs,
            assets_dir=assets_dir,
            team_rgba=team_rgba,
            source_filepath=self.filepath,
            gltf_doc=gltf_doc,
        )
        _reconstruct_imported_gltf_sprite_collection(
            new_objs,
            source_filepath=self.filepath,
            gltf_doc=gltf_doc,
        )
        return {"FINISHED"}

