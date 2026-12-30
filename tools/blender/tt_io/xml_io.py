"""Legacy Tribal Trouble XML DTD serialization, importer, and exporter."""

from __future__ import annotations

import json
import math
import os
import xml.etree.ElementTree as ET
from typing import Any, Dict, Iterable, List, Optional, Set, Tuple

import bpy
from bpy_extras.io_utils import ImportHelper
from mathutils import Matrix, Quaternion, Vector

from .coords import (
    ADDON_VERSION,
    BL_TO_XML,
    DEFAULT_BONE_LENGTH,
    MAX_BONE_INFLUENCES,
    MIN_BONE_LENGTH,
    MIN_PROP_SCALE,
    NATIVE_SPEAR_LOCAL_XML,
    SYNTHETIC_ROOT_BONE_NAME,
    VIKING_AXE_HAND_LOCAL_XML,
    VIKING_AXE_LOCAL_XML,
    WELD_PRECISION_DIGITS,
    XML_TO_BL,
    _action_cache,
    _armature_cache,
    _collect_sprite_collections,
    _find_bone_by_suffix,
    _flatten_matrix,
    _resolve_sprite_animations,
    _topological_bone_order,
    _unflatten_matrix,
    get_assets_dir,
)
from .gltf_io import export_sprites_to_glb
from .materials import (
    _extract_material_texture_spec,
    _is_double_sided,
    create_material,
)

def find_geometry_manifest(mesh_filepath: str) -> Optional[str]:
    """Walk upward from a standalone *_mesh.xml path to locate an enclosing geometry.xml manifest."""
    if not mesh_filepath:
        return None
    curr = os.path.abspath(mesh_filepath)
    if os.path.isfile(curr):
        curr = os.path.dirname(curr)
    while True:
        direct = os.path.join(curr, "geometry.xml")
        if os.path.isfile(direct):
            return direct
        nested = os.path.join(curr, "geometry", "geometry.xml")
        if os.path.isfile(nested):
            return nested
        if os.path.basename(curr).lower() == "assets":
            break
        parent = os.path.dirname(curr)
        if parent == curr:
            break
        curr = parent
    return None


def lookup_sprite_for_mesh(
    manifest_path: str,
    mesh_filepath: str,
    sprite_id: str = "",
) -> Optional[Tuple[str, ET.Element, str]]:
    """Find matching (group_name, <sprite> element, manifest_dir) in geometry.xml for a standalone mesh XML."""
    if not manifest_path or not os.path.isfile(manifest_path):
        return None
    base_dir = os.path.dirname(os.path.abspath(manifest_path))
    target_abs = os.path.normcase(os.path.abspath(mesh_filepath))
    root = ET.parse(manifest_path).getroot()
    if root.tag != "geometry":
        return None

    requested = sprite_id.strip()
    matches: List[Tuple[str, ET.Element]] = []
    for group in root.findall("group"):
        g_name = group.get("name") or "group"
        for sprite in group.findall("sprite"):
            s_name = sprite.get("name") or ""
            logical_id = f"{g_name}/{s_name}"
            if requested and requested not in (logical_id, s_name):
                continue
            for m_node in sprite.findall("model"):
                m_rel = "".join(t for t in m_node.itertext()).strip()
                if not m_rel:
                    continue
                candidate_abs = os.path.normcase(os.path.abspath(os.path.join(base_dir, m_rel)))
                if candidate_abs == target_abs:
                    matches.append((g_name, sprite))
                    break

    if not matches:
        return None
    if len(matches) > 1:
        ids = [f"{g}/{s.get('name')}" for g, s in matches]
        print(f"[TT] Multiple sprites in geometry.xml reference '{os.path.basename(mesh_filepath)}': {ids}; using '{ids[0]}'")
    g_name, sprite_elem = matches[0]
    return g_name, sprite_elem, base_dir


def canonicalize_skin_influences(
    vertex_elem: ET.Element,
    *,
    is_skeletal: bool,
    valid_bones: Optional[Set[str]] = None,
) -> Tuple[Tuple[str, float], ...]:
    """Accumulate ADD weights, clamp to top 4 influences, and renormalize to match Optimizer.clampAndNormalizeSkin."""
    if not is_skeletal:
        return ()
    accum: Dict[str, float] = {}
    for skin in vertex_elem.findall("skin"):
        bone_name = skin.get("bone")
        if not bone_name:
            continue
        if valid_bones is not None and bone_name not in valid_bones:
            continue
        weight = float(skin.get("weight", 1.0))
        if weight > 0.0:
            accum[bone_name] = accum.get(bone_name, 0.0) + weight
    if not accum:
        return ()
    if len(accum) == 1:
        only_bone = next(iter(accum.keys()))
        return ((only_bone, 1.0),)
    ranked = sorted(accum.items(), key=lambda kv: (-kv[1], kv[0]))[:MAX_BONE_INFLUENCES]
    total = sum(w for _, w in ranked)
    if total > 0.0:
        inv_total = 1.0 / total
        return tuple((b, w * inv_total) for b, w in ranked)
    return ((ranked[0][0], 1.0),)


def parse_xml_matrix(node: ET.Element, scale: float = 1.0) -> Matrix:
    """Parse OpenGL column-major mCR XML attributes into a Blender row-major 4x4 Matrix."""
    m = Matrix.Identity(4)
    for col in range(4):
        for row in range(4):
            default_val = 1.0 if row == col else 0.0
            val = float(node.get(f"m{col}{row}", default_val))
            if col == 3 and row < 3:
                val *= scale
            m[row][col] = val
    return m


def _parse_skeleton_elem(skel_root: ET.Element, scale: float = 1.0) -> Tuple[Dict[str, str], Dict[str, Matrix]]:
    bones_node = skel_root.find("bones")
    init_node = skel_root.find("init_pose")
    if bones_node is None or init_node is None:
        raise ValueError("Invalid <skeleton>: missing <bones> or <init_pose>")
    bones_parent: Dict[str, str] = {}
    for b_elem in bones_node.findall("bone"):
        b_name = b_elem.get("name")
        if b_name:
            bones_parent[b_name] = b_elem.get("parent") or ""
    init_poses: Dict[str, Matrix] = {}
    for t_elem in init_node.findall("transform"):
        t_name = t_elem.get("name")
        if t_name:
            init_poses[t_name] = parse_xml_matrix(t_elem, scale=scale)
    if not bones_parent:
        raise ValueError("Skeleton contains zero <bone> definitions")
    return bones_parent, init_poses


def _skeleton_bind_faces_neg_y(init_poses: Dict[str, Matrix]) -> bool:
    """Return True when a 3ds Max Biped <init_pose> faces -Y in XML (Warriors and Peons) rather than +X."""
    pelvis_key = next((k for k in init_poses if "pelvis" in k.lower()), None)
    if pelvis_key is None:
        return False
    m = init_poses[pelvis_key]
    return float(m[1][1]) < -0.5 and abs(float(m[0][1])) < 0.5


def _clamp_degenerate_xml_bone_matrix(fm: Matrix, fallback_init: Matrix) -> Matrix:
    """Clamp [0, 0, 0] prop-hiding bone scales to MIN_PROP_SCALE so node determinants stay strictly positive."""
    col_lens = [
        math.sqrt(fm[0][c] * fm[0][c] + fm[1][c] * fm[1][c] + fm[2][c] * fm[2][c])
        for c in range(3)
    ]
    if all(length >= MIN_PROP_SCALE for length in col_lens):
        return fm

    clamped = fm.copy()
    for c in range(3):
        if col_lens[c] < MIN_PROP_SCALE:
            init_col = Vector((fallback_init[0][c], fallback_init[1][c], fallback_init[2][c]))
            axis = init_col.normalized() if init_col.length > 1e-6 else Vector((float(c == 0), float(c == 1), float(c == 2)))
            scaled = axis * MIN_PROP_SCALE
            clamped[0][c] = scaled.x
            clamped[1][c] = scaled.y
            clamped[2][c] = scaled.z

    det3 = clamped.to_3x3().determinant()
    if det3 < 0.0:
        clamped[0][2] = -clamped[0][2]
        clamped[1][2] = -clamped[1][2]
        clamped[2][2] = -clamped[2][2]
    return clamped


def _choose_bone_direction_and_length(
    b_name: str,
    head: Vector,
    m_target: Matrix,
    child_names: List[str],
    target_inits: Dict[str, Matrix],
    scale: float,
) -> Tuple[Vector, float]:
    """Orient EditBone +Y cleanly toward its primary child joint (or Biped bone-length +X axis on leaf joints)."""
    preferred_children = [c for c in child_names if "prop" not in c.lower()] or child_names
    best_vec: Optional[Vector] = None
    best_dist = 0.0
    for ch in preferred_children:
        ch_head = target_inits.get(ch, Matrix.Identity(4)).to_translation()
        delta = ch_head - head
        dist = delta.length
        if dist > 1e-3 * scale:
            if best_vec is None or ("spine" in ch.lower() or "neck" in ch.lower() or "forearm" in ch.lower() or "calf" in ch.lower()):
                best_vec = delta / dist
                best_dist = dist
                if "spine" in ch.lower() or "forearm" in ch.lower() or "calf" in ch.lower():
                    break

    if best_vec is not None:
        bone_len = max(0.05 * scale, min(0.8 * scale, best_dist))
        return best_vec, max(MIN_BONE_LENGTH, bone_len)

    # Leaf or coincident joint: use 3ds Max Biped +X bone-length column, falling back to +Y.
    x_col = Vector((m_target[0][0], m_target[1][0], m_target[2][0]))
    y_col = Vector((m_target[0][1], m_target[1][1], m_target[2][1]))
    direction = (
        x_col.normalized()
        if x_col.length > 1e-6
        else (y_col.normalized() if y_col.length > 1e-6 else Vector((0.0, 1.0, 0.0)))
    )
    return direction, max(MIN_BONE_LENGTH, DEFAULT_BONE_LENGTH * scale)


def build_armature_from_elem(
    skel_root: ET.Element,
    *,
    arm_name: str,
    obj_name: str,
    scale: float = 1.0,
    collection: Optional[bpy.types.Collection] = None,
    cache_key: Optional[Tuple[str, float]] = None,
) -> bpy.types.Object:
    """Create a single-root, FULL-scale-inheriting Armature aligned to Blender -Y Front / glTF +Z Forward."""
    target_coll = collection or bpy.context.collection
    arm_data: Optional[bpy.types.Armature] = None
    if cache_key is not None:
        cached_name = _armature_cache.get(cache_key)
        if cached_name:
            cand = bpy.data.armatures.get(cached_name)
            if cand is not None and cand.get("tt_cache_key") == str(cache_key):
                arm_data = cand
            else:
                _armature_cache.pop(cache_key, None)

    if arm_data is None:
        bones_parent, xml_inits = _parse_skeleton_elem(skel_root, scale=scale)
        bind_neg_y = _skeleton_bind_faces_neg_y(xml_inits)
        ordered_real = _topological_bone_order(bones_parent)

        target_inits: Dict[str, Matrix] = {}
        for b_name in ordered_real:
            raw_m = xml_inits.get(b_name, Matrix.Identity(4))
            # -Y-bind rigs already face Blender -Y (XML_TO_BL @ R_Z(+90°) == I_4); +X-bind rigs rotate by XML_TO_BL.
            target_inits[b_name] = raw_m.copy() if bind_neg_y else (XML_TO_BL @ raw_m)

        children_map: Dict[str, List[str]] = {}
        top_roots: List[str] = []
        has_phantom_parent = False
        for b_name in ordered_real:
            p_name = bones_parent.get(b_name, "")
            if p_name and p_name in bones_parent:
                children_map.setdefault(p_name, []).append(b_name)
            else:
                top_roots.append(b_name)
                if p_name and p_name.lower() != "none":
                    has_phantom_parent = True

        needs_synthetic_root = (
            (len(top_roots) > 1 or has_phantom_parent)
            and SYNTHETIC_ROOT_BONE_NAME not in bones_parent
        )
        all_ordered = ([SYNTHETIC_ROOT_BONE_NAME] + ordered_real) if needs_synthetic_root else list(ordered_real)

        arm_data = bpy.data.armatures.new(name=arm_name)
        arm_data["tt_scale"] = float(scale)
        arm_data["tt_bind_neg_y"] = bool(bind_neg_y)
        arm_data["tt_bone_order"] = json.dumps(all_ordered)

        arm_obj = bpy.data.objects.new(obj_name, arm_data)
        target_coll.objects.link(arm_obj)

        prev_active = bpy.context.view_layer.objects.active
        if prev_active is not None and prev_active.mode != "OBJECT":
            bpy.ops.object.mode_set(mode="OBJECT")
        bpy.context.view_layer.objects.active = arm_obj
        bpy.ops.object.mode_set(mode="EDIT")

        corrections: Dict[str, List[float]] = {}
        raw_xml_inits: Dict[str, List[float]] = {}
        try:
            if needs_synthetic_root:
                root_eb = arm_data.edit_bones.new(SYNTHETIC_ROOT_BONE_NAME)
                root_eb.use_connect = False
                root_eb.inherit_scale = "FULL"
                root_eb.head = Vector((0.0, 0.0, 0.0))
                root_eb.tail = Vector((0.0, max(MIN_BONE_LENGTH, DEFAULT_BONE_LENGTH * scale), 0.0))
                root_eb.align_roll(Vector((0.0, 0.0, 1.0)))
                corrections[SYNTHETIC_ROOT_BONE_NAME] = _flatten_matrix(root_eb.matrix.inverted())
                raw_xml_inits[SYNTHETIC_ROOT_BONE_NAME] = _flatten_matrix(Matrix.Identity(4))

            for b_name in ordered_real:
                m_target = target_inits[b_name]
                m_xml = xml_inits.get(b_name, Matrix.Identity(4))
                eb = arm_data.edit_bones.new(b_name)
                eb.use_connect = False
                eb.inherit_scale = "FULL"

                head = m_target.to_translation()
                bone_dir, bone_len = _choose_bone_direction_and_length(
                    b_name,
                    head,
                    m_target,
                    children_map.get(b_name, []),
                    target_inits,
                    scale,
                )
                z_col = Vector((m_target[0][2], m_target[1][2], m_target[2][2]))
                roll_hint = z_col.normalized() if z_col.length > 1e-6 else Vector((0.0, 0.0, 1.0))
                if abs(bone_dir.dot(roll_hint)) > 0.98:
                    roll_hint = Vector((1.0, 0.0, 0.0)) if abs(bone_dir.x) < 0.9 else Vector((0.0, 0.0, 1.0))

                eb.head = head
                eb.tail = head + bone_dir * bone_len
                eb.align_roll(roll_hint)

                raw_parent = bones_parent.get(b_name, "")
                if raw_parent and raw_parent in arm_data.edit_bones:
                    eb.parent = arm_data.edit_bones[raw_parent]
                elif needs_synthetic_root:
                    eb.parent = arm_data.edit_bones[SYNTHETIC_ROOT_BONE_NAME]

                corr = eb.matrix.inverted() @ m_target
                corrections[b_name] = _flatten_matrix(corr)
                raw_xml_inits[b_name] = _flatten_matrix(m_xml)
        finally:
            bpy.ops.object.mode_set(mode="OBJECT")
            if prev_active is not None and prev_active.name in bpy.data.objects:
                bpy.context.view_layer.objects.active = prev_active

        if needs_synthetic_root:
            syn_bone = arm_data.bones[SYNTHETIC_ROOT_BONE_NAME]
            syn_bone["tt_synthetic_root"] = True
            syn_bone["tt_parent"] = ""
            syn_bone["tt_bind_correction"] = corrections[SYNTHETIC_ROOT_BONE_NAME]
            syn_bone["tt_init_pose"] = raw_xml_inits[SYNTHETIC_ROOT_BONE_NAME]

        for b_name in ordered_real:
            bone = arm_data.bones[b_name]
            bone["tt_synthetic_root"] = False
            bone["tt_parent"] = bones_parent.get(b_name, "")
            bone["tt_bind_correction"] = corrections[b_name]
            bone["tt_init_pose"] = raw_xml_inits[b_name]

        if cache_key is not None:
            arm_data["tt_cache_key"] = str(cache_key)
            _armature_cache[cache_key] = arm_data.name
        print(
            f"[TT] Imported skeleton '{arm_name}' ({len(all_ordered)} bones, "
            f"bind_neg_y={bind_neg_y}, synthetic_root={needs_synthetic_root})"
        )
    else:
        arm_obj = bpy.data.objects.new(obj_name, arm_data)
        target_coll.objects.link(arm_obj)
        bpy.context.view_layer.update()
        print(f"[TT] Reused cached skeleton '{arm_data.name}' for '{obj_name}'")

    if arm_obj.pose is not None:
        for pb in arm_obj.pose.bones:
            pb.rotation_mode = "QUATERNION"
    return arm_obj


def import_skeleton(
    filepath: str,
    *,
    obj_name: Optional[str] = None,
    scale: float = 1.0,
    collection: Optional[bpy.types.Collection] = None,
) -> bpy.types.Object:
    abs_path = os.path.abspath(filepath)
    skel_root = ET.parse(abs_path).getroot()
    base_name = os.path.splitext(os.path.basename(abs_path))[0]
    cache_key = (abs_path, round(float(scale), 6))
    return build_armature_from_elem(
        skel_root,
        arm_name=base_name if abs(scale - 1.0) < 1e-6 else f"{base_name}_s{scale:g}",
        obj_name=obj_name or base_name,
        scale=scale,
        collection=collection,
        cache_key=cache_key,
    )


def _attach_weapon_sockets(
    group_name: str,
    sprite_name: str,
    arm_obj: bpy.types.Object,
    coll: bpy.types.Collection,
    scale: float,
) -> None:
    """Create explicit socket_weapon_carry / socket_weapon_hand child nodes on warrior rigs."""
    logical_id = f"{group_name}/{sprite_name}"
    if logical_id == "vikings/warrior":
        specs: List[Tuple[str, str, Matrix]] = [
            ("socket_weapon_carry", "Prop1", VIKING_AXE_LOCAL_XML),
            ("socket_weapon_hand", "R Hand", VIKING_AXE_HAND_LOCAL_XML),
        ]
    elif logical_id == "natives/warrior":
        specs = [
            ("socket_weapon_carry", "Prop1", NATIVE_SPEAR_LOCAL_XML),
        ]
    else:
        return

    arm_data = arm_obj.data
    bind_neg_y = bool(arm_data.get("tt_bind_neg_y", False))
    real_bone_names = [b.name for b in arm_data.bones if not b.get("tt_synthetic_root")]

    for socket_name, parent_suffix, local_xml in specs:
        parent_bone_name = _find_bone_by_suffix(real_bone_names, parent_suffix)
        if parent_bone_name is None:
            continue
        bone = arm_data.bones[parent_bone_name]
        e_parent = bone.matrix_local.copy()
        m_xml_init = _unflatten_matrix(bone.get("tt_init_pose"))
        b_target = m_xml_init if bind_neg_y else (XML_TO_BL @ m_xml_init)

        scaled_local = local_xml.copy()
        scaled_local[0][3] *= scale
        scaled_local[1][3] *= scale
        scaled_local[2][3] *= scale

        # Parent-relative matrix L_B = E_p^{-1} * B_{target, p} * M_{local} * XML_TO_BL^{-1}
        # guarantees W_{B, p}(f) * L_B = XML_TO_BL * W_{xml, p}(f) * M_{local} * XML_TO_BL^{-1},
        # placing weapons at identity (0, 0, 0) in Blender, glTF viewers, and Tribal Trouble.
        local_bl = e_parent.inverted() @ b_target @ scaled_local @ BL_TO_XML
        loc, quat, sca = local_bl.decompose()

        empty = bpy.data.objects.new(socket_name, None)
        empty.empty_display_type = "ARROWS"
        empty.empty_display_size = 0.25 * scale
        empty["tt_socket_name"] = socket_name
        coll.objects.link(empty)

        empty.parent = arm_obj
        empty.parent_type = "BONE"
        empty.parent_bone = parent_bone_name
        empty.matrix_parent_inverse = Matrix.Translation((0.0, -bone.length, 0.0))
        empty.rotation_mode = "QUATERNION"
        empty.location = loc
        empty.rotation_quaternion = quat
        empty.scale = sca


def import_animation(
    filepath: str,
    arm_obj: bpy.types.Object,
    *,
    anim_name: str,
    loop_type: str = "LOOP",
    wpc: float = 1.0,
    scale: float = 1.0,
    rel_path: str = "",
) -> bpy.types.Action:
    """Import an <animation> XML into a hierarchical TRS Slotted Action and attach a muted NLA strip."""
    abs_path = os.path.abspath(filepath)
    arm_data = arm_obj.data
    norm_type = loop_type.strip().upper()
    cache_key = (arm_data.name, abs_path, anim_name, norm_type, round(float(wpc), 6), round(float(scale), 6))

    arm_obj.animation_data_create()
    cached_act: Optional[bpy.types.Action] = None
    cached_act_name = _action_cache.get(cache_key)
    if cached_act_name:
        cand_act = bpy.data.actions.get(cached_act_name)
        if cand_act is not None and cand_act.get("tt_cache_key") == str(cache_key):
            cached_act = cand_act
        else:
            _action_cache.pop(cache_key, None)

    if cached_act is None:
        anim_root = ET.parse(abs_path).getroot()
        frame_elems = sorted(
            anim_root.findall("frame"),
            key=lambda fe: int(fe.get("index", "0")),
        )
        if not frame_elems:
            raise ValueError(f"Animation '{filepath}' contains zero <frame> elements")

        ordered_bones: List[str] = (
            json.loads(arm_data["tt_bone_order"])
            if "tt_bone_order" in arm_data
            else [b.name for b in arm_data.bones]
        )
        synthetic_set: Set[str] = {
            b for b in ordered_bones if bool(arm_data.bones[b].get("tt_synthetic_root"))
        }
        rest_mat: Dict[str, Matrix] = {b: arm_data.bones[b].matrix_local.copy() for b in ordered_bones}
        rest_inv: Dict[str, Matrix] = {b: arm_data.bones[b].matrix_local.inverted() for b in ordered_bones}
        corr_inv: Dict[str, Matrix] = {
            b: _unflatten_matrix(arm_data.bones[b].get("tt_bind_correction")).inverted()
            for b in ordered_bones
        }
        xml_init_mat: Dict[str, Matrix] = {
            b: _unflatten_matrix(arm_data.bones[b].get("tt_init_pose"))
            for b in ordered_bones
        }
        parent_of: Dict[str, Optional[str]] = {
            b: (arm_data.bones[b].parent.name if arm_data.bones[b].parent is not None else None)
            for b in ordered_bones
        }

        num_frames = len(frame_elems)
        animated_bones = [b for b in ordered_bones if b not in synthetic_set]
        loc_tracks: Dict[str, List[List[float]]] = {b: [[], [], []] for b in animated_bones}
        rot_tracks: Dict[str, List[List[float]]] = {b: [[], [], [], []] for b in animated_bones}
        sca_tracks: Dict[str, List[List[float]]] = {b: [[], [], []] for b in animated_bones}
        prev_quat: Dict[str, Quaternion] = {}

        for frame_idx, f_elem in enumerate(frame_elems):
            raw_xml_transforms: Dict[str, Matrix] = {}
            for t_elem in f_elem.findall("transform"):
                t_name = t_elem.get("name")
                if t_name in rest_mat and t_name not in synthetic_set:
                    raw_xml_transforms[t_name] = parse_xml_matrix(t_elem, scale=scale)

            actual_world: Dict[str, Matrix] = {}
            f_time = float(frame_idx)

            for b in ordered_bones:
                if b in synthetic_set:
                    actual_world[b] = rest_mat[b]
                    continue

                raw_fm = raw_xml_transforms.get(b, xml_init_mat[b])
                clamped_fm = _clamp_degenerate_xml_bone_matrix(raw_fm, xml_init_mat[b])
                goal_world = (XML_TO_BL @ clamped_fm) @ corr_inv[b]

                p = parent_of[b]
                if p is not None:
                    pose_rest = actual_world[p] @ (rest_inv[p] @ rest_mat[b])
                else:
                    pose_rest = rest_mat[b]

                pose_rest_inv = pose_rest.inverted()
                raw_basis = pose_rest_inv @ goal_world
                _, quat, sca = raw_basis.decompose()
                quat.normalize()
                # Solve translation directly against actual parent world matrix so joint heads remain exact even when
                # an ancestor has non-uniform Biped segment scale (e.g. vikings/chieftain thor.xml).
                loc = pose_rest_inv @ goal_world.to_translation()
                sca = Vector(
                    (
                        max(MIN_PROP_SCALE, float(sca.x)),
                        max(MIN_PROP_SCALE, float(sca.y)),
                        max(MIN_PROP_SCALE, float(sca.z)),
                    )
                )

                prev = prev_quat.get(b)
                if prev is not None and prev.dot(quat) < 0.0:
                    quat.negate()
                prev_quat[b] = quat.copy()

                basis_trs = Matrix.LocRotScale(loc, quat, sca)
                actual_world[b] = pose_rest @ basis_trs

                for ch in range(3):
                    loc_tracks[b][ch].extend((f_time, float(loc[ch])))
                    sca_tracks[b][ch].extend((f_time, float(sca[ch])))
                for ch in range(4):
                    rot_tracks[b][ch].extend((f_time, float(quat[ch])))

        action_block_name = f"{arm_data.name}_{anim_name}"
        act = bpy.data.actions.new(name=action_block_name)
        act.use_fake_user = True
        act["tt_anim_name"] = anim_name
        act["tt_loop_type"] = norm_type
        act["tt_wpc"] = float(wpc)
        act["tt_frame_count"] = int(num_frames)
        if rel_path:
            act["tt_path"] = rel_path

        arm_obj.animation_data.action = act
        for b in animated_bones:
            escaped = b.replace("\\", "\\\\").replace('"', '\\"')
            base_dp = f'pose.bones["{escaped}"]'
            for ch in range(3):
                fc = act.fcurve_ensure_for_datablock(arm_obj, f"{base_dp}.location", index=ch)
                fc.keyframe_points.add(num_frames)
                fc.keyframe_points.foreach_set("co", loc_tracks[b][ch])
                for kp in fc.keyframe_points:
                    kp.interpolation = "LINEAR"
                fc.update()
            for ch in range(4):
                fc = act.fcurve_ensure_for_datablock(arm_obj, f"{base_dp}.rotation_quaternion", index=ch)
                fc.keyframe_points.add(num_frames)
                fc.keyframe_points.foreach_set("co", rot_tracks[b][ch])
                for kp in fc.keyframe_points:
                    kp.interpolation = "LINEAR"
                fc.update()
            for ch in range(3):
                fc = act.fcurve_ensure_for_datablock(arm_obj, f"{base_dp}.scale", index=ch)
                fc.keyframe_points.add(num_frames)
                fc.keyframe_points.foreach_set("co", sca_tracks[b][ch])
                for kp in fc.keyframe_points:
                    kp.interpolation = "LINEAR"
                fc.update()

        act["tt_cache_key"] = str(cache_key)
        _action_cache[cache_key] = act.name
        cached_act = act
        print(f"[TT] Imported animation '{anim_name}' ({num_frames} frames, type={norm_type}, wpc={wpc:g}) -> '{act.name}'")

    track = arm_obj.animation_data.nla_tracks.new()
    track.name = anim_name
    strip = track.strips.new(anim_name, 0, cached_act)
    strip.name = anim_name
    if len(cached_act.slots) > 0:
        strip.action_slot = cached_act.slots[0]
    track.mute = True

    arm_obj.animation_data.action = None
    for pb in arm_obj.pose.bones:
        pb.matrix_basis.identity()
    return cached_act


def import_mesh(
    filepath: str,
    *,
    scale: float = 1.0,
    collection: Optional[bpy.types.Collection] = None,
    team_rgba: Tuple[float, float, float, float] = (1.0, 1.0, 1.0, 1.0),
    assets_dir: Optional[str] = None,
    ignore_flag: bool = False,
    sprite_name: Optional[str] = None,
    apply_default_material: bool = True,
    weld_vertices: bool = True,
    is_skeletal: bool = False,
    valid_bones: Optional[Set[str]] = None,
    bind_faces_neg_y: bool = False,
    double_sided_hint: Optional[bool] = None,
) -> bpy.types.Object:
    print(f"[TT][v{ADDON_VERSION}] import_mesh('{os.path.basename(filepath)}')")
    tree = ET.parse(filepath)
    root = tree.getroot()
    mesh_name = os.path.splitext(os.path.basename(filepath))[0]
    mesh = bpy.data.meshes.new(name=mesh_name)
    obj = bpy.data.objects.new(mesh.name, mesh)
    (collection or bpy.context.collection).objects.link(obj)
    obj["tt_scale"] = float(scale)
    obj["tt_bind_neg_y"] = bool(bind_faces_neg_y)

    tex_name = root.get("texture")
    first_tex = tex_name.split(",", 1)[0].strip() if tex_name else ""
    is_double_sided = (
        double_sided_hint
        if double_sided_hint is not None
        else _is_double_sided(first_tex, sprite_name)
    )

    verts: List[Vector] = []
    vert_skins: List[Tuple[Tuple[str, float], ...]] = []
    uvs: List[Tuple[float, float]] = []
    normals: List[Vector] = []
    colors: List[Tuple[float, float, float, float]] = []
    faces: List[List[int]] = []
    has_non_white_colors = False

    weld_map: Dict[Tuple[Tuple[float, float, float], Tuple[Tuple[str, float], ...]], int] = {}
    seen_exact_triangles: Set[Tuple] = set()
    seen_double_sided_cards: Set[Tuple] = set()
    used_unordered_triples: Set[Tuple[int, int, int]] = set()

    polygons = root.find("polygons")
    if polygons is not None:
        for polygon in polygons.findall("polygon"):
            v_elems = polygon.findall("vertex")
            if len(v_elems) < 3:
                continue

            corner_positions: List[Vector] = []
            corner_pos_keys: List[Tuple[float, float, float]] = []
            corner_uvs: List[Tuple[float, float]] = []
            corner_uv_keys: List[Tuple[float, float]] = []
            corner_normals: List[Vector] = []
            corner_norm_keys: List[Tuple[float, float, float]] = []
            corner_colors: List[Tuple[float, float, float, float]] = []
            corner_skins: List[Tuple[Tuple[str, float], ...]] = []
            corner_skin_keys: List[Tuple[Tuple[str, float], ...]] = []

            for vertex in v_elems:
                raw_x = float(vertex.get("x", 0.0))
                raw_y = float(vertex.get("y", 0.0))
                raw_z = float(vertex.get("z", 0.0))
                if bind_faces_neg_y:
                    pos = Vector((raw_x, raw_y, raw_z)) * scale
                else:
                    pos = Vector((raw_y, -raw_x, raw_z)) * scale
                pos_key = (
                    round(pos.x, WELD_PRECISION_DIGITS),
                    round(pos.y, WELD_PRECISION_DIGITS),
                    round(pos.z, WELD_PRECISION_DIGITS),
                )
                uv = (float(vertex.get("u", 0.0)), float(vertex.get("v", 0.0)))
                uv_key = (
                    round(uv[0], WELD_PRECISION_DIGITS),
                    round(uv[1], WELD_PRECISION_DIGITS),
                )
                raw_nx = float(vertex.get("nx", 0.0))
                raw_ny = float(vertex.get("ny", 0.0))
                raw_nz = float(vertex.get("nz", 1.0))
                n_vec = (
                    Vector((raw_nx, raw_ny, raw_nz))
                    if bind_faces_neg_y
                    else Vector((raw_ny, -raw_nx, raw_nz))
                )
                if n_vec.length_squared > 1e-12:
                    n_vec.normalize()
                else:
                    n_vec = Vector((0.0, 0.0, 1.0))
                norm_key = (
                    round(n_vec.x, WELD_PRECISION_DIGITS),
                    round(n_vec.y, WELD_PRECISION_DIGITS),
                    round(n_vec.z, WELD_PRECISION_DIGITS),
                )
                rgba = (
                    float(vertex.get("r", 1.0)),
                    float(vertex.get("g", 1.0)),
                    float(vertex.get("b", 1.0)),
                    float(vertex.get("a", 1.0)),
                )
                skin_tuple = canonicalize_skin_influences(
                    vertex,
                    is_skeletal=is_skeletal,
                    valid_bones=valid_bones,
                )
                skin_key = tuple((b, round(w, WELD_PRECISION_DIGITS)) for b, w in skin_tuple)

                corner_positions.append(pos)
                corner_pos_keys.append(pos_key)
                corner_uvs.append(uv)
                corner_uv_keys.append(uv_key)
                corner_normals.append(n_vec)
                corner_norm_keys.append(norm_key)
                corner_colors.append(rgba)
                corner_skins.append(skin_tuple)
                corner_skin_keys.append(skin_key)

            if weld_vertices:
                exact_sig = tuple(
                    (
                        corner_pos_keys[i],
                        corner_uv_keys[i],
                        corner_norm_keys[i],
                        tuple(round(c, 4) for c in corner_colors[i]),
                        corner_skin_keys[i],
                    )
                    for i in range(len(v_elems))
                )
                if exact_sig in seen_exact_triangles:
                    continue

                if is_double_sided:
                    card_sig = tuple(
                        sorted(
                            (corner_pos_keys[i], corner_uv_keys[i], corner_skin_keys[i])
                            for i in range(len(v_elems))
                        )
                    )
                    if card_sig in seen_double_sided_cards:
                        # Skip redundant opposite-winding coplanar card on doubleSided: true foliage/plants.
                        continue

                candidate_indices: List[int] = []
                for i in range(len(v_elems)):
                    w_key = (corner_pos_keys[i], corner_skin_keys[i])
                    idx = weld_map.get(w_key)
                    if idx is None:
                        idx = len(verts)
                        weld_map[w_key] = idx
                        verts.append(corner_positions[i])
                        vert_skins.append(corner_skins[i])
                    candidate_indices.append(idx)

                if len(set(candidate_indices)) < len(candidate_indices):
                    continue

                seen_exact_triangles.add(exact_sig)
                if is_double_sided:
                    seen_double_sided_cards.add(card_sig)

                unordered_triple = tuple(sorted(candidate_indices))
                if unordered_triple in used_unordered_triples:
                    # Single-sided thin wall with distinct interior/exterior UVs (e.g. viking_main_build.xml):
                    # allocate distinct vertex indices so Blender preserves both faces.
                    candidate_indices = []
                    for i in range(len(v_elems)):
                        idx = len(verts)
                        verts.append(corner_positions[i])
                        vert_skins.append(corner_skins[i])
                        candidate_indices.append(idx)
                    unordered_triple = tuple(sorted(candidate_indices))
                used_unordered_triples.add(unordered_triple)
                face_indices = candidate_indices
            else:
                face_indices = []
                for i in range(len(v_elems)):
                    idx = len(verts)
                    verts.append(corner_positions[i])
                    vert_skins.append(corner_skins[i])
                    face_indices.append(idx)

            for i in range(len(v_elems)):
                uvs.append(corner_uvs[i])
                normals.append(corner_normals[i])
                if any(abs(ch - 1.0) > 1e-6 for ch in corner_colors[i]):
                    has_non_white_colors = True
                colors.append(corner_colors[i])
            faces.append(face_indices)

    mesh.from_pydata(verts, [], faces)
    mesh.update()
    if uvs:
        uv_layer = mesh.uv_layers.new(name="TEXCOORD_0")
        for loop in mesh.loops:
            uv_layer.data[loop.index].uv = uvs[loop.index]
    if has_non_white_colors:
        col_layer = mesh.color_attributes.new(name="COLOR_0", type="FLOAT_COLOR", domain="CORNER")
        for loop in mesh.loops:
            col_layer.data[loop.index].color = colors[loop.index]
    if normals and len(mesh.loops) == len(normals):
        mesh.normals_split_custom_set([normals[loop.index] for loop in mesh.loops])

    if is_skeletal and vert_skins:
        fallback_bone = None
        if valid_bones:
            fallback_bone = sorted(valid_bones)[0]
        groups_by_name: Dict[str, bpy.types.VertexGroup] = {}
        for v_idx, influences in enumerate(vert_skins):
            effective = influences
            if not effective and fallback_bone is not None:
                effective = ((fallback_bone, 1.0),)
            for bone_name, weight in effective:
                vg = groups_by_name.get(bone_name)
                if vg is None:
                    vg = obj.vertex_groups.new(name=bone_name)
                    groups_by_name[bone_name] = vg
                vg.add([v_idx], weight, "ADD")

    if tex_name:
        obj["tt_texture_attr"] = tex_name
        if apply_default_material:
            mat = create_material(
                first_tex,
                None,
                None,
                assets_dir=assets_dir or "",
                team_rgba=team_rgba,
                ignore_flag=ignore_flag,
                has_vertex_colors=has_non_white_colors,
                double_sided=is_double_sided,
            )
            if mat is not None:
                mesh.materials.append(mat)
    print(f"[TT][v{ADDON_VERSION}] IMPORT SUCCESS: '{obj.name}' ({len(verts)} verts, {len(faces)} tris)")
    return obj


class ImportTT(bpy.types.Operator, ImportHelper):
    bl_idname = "import_scene.tt_xml"
    bl_label = "Import TT Assets"
    filter_glob: bpy.props.StringProperty(default="*.xml", options={"HIDDEN"}, maxlen=255)
    team_color: bpy.props.EnumProperty(
        name="Team Color",
        items=[("GOLD", "Gold", ""), ("BLUE", "Blue", ""), ("RED", "Red", "")],
    )
    ignore_missing_assets: bpy.props.BoolProperty(name="Ignore Missing", default=False)
    grid_spacing: bpy.props.FloatProperty(name="Spacing", default=20.0)
    weld_vertices: bpy.props.BoolProperty(name="Weld Coincident Vertices", default=True)
    use_manifest_lookup: bpy.props.BoolProperty(name="Lookup geometry.xml Metadata", default=True)
    sprite_id: bpy.props.StringProperty(name="Sprite ID Filter", default="")

    def execute(self, context):
        path = self.filepath
        assets_dir = get_assets_dir(path)
        if os.path.isdir(path):
            manifest_path = os.path.join(path, "geometry", "geometry.xml")
            if not os.path.exists(manifest_path):
                manifest_path = os.path.join(path, "geometry.xml")
            path = manifest_path
            assets_dir = get_assets_dir(path)
        root = ET.parse(path).getroot()
        base_dir = os.path.dirname(path)
        team_rgba = {
            "GOLD": (1.0, 0.75, 0.0, 1.0),
            "BLUE": (0.0, 0.5, 1.0, 1.0),
            "RED": (1.0, 0.0, 0.25, 1.0),
        }.get(self.team_color, (1.0, 1.0, 1.0, 1.0))

        if root.tag == "geometry":
            main_coll = bpy.data.collections.new(os.path.splitext(os.path.basename(path))[0])
            bpy.context.scene.collection.children.link(main_coll)
            sprite_idx = 0
            grid_size = max(1, math.ceil(math.sqrt(len(root.findall(".//sprite")))))
            for group in root.findall("group"):
                g_name = group.get("name") or "group"
                g_coll = bpy.data.collections.new(g_name)
                main_coll.children.link(g_coll)
                g_coll["tt_group_name"] = g_name
                for sprite in group.findall("sprite"):
                    offset = Vector(
                        (
                            (sprite_idx % grid_size) * self.grid_spacing,
                            (sprite_idx // grid_size) * self.grid_spacing,
                            0.0,
                        )
                    )
                    self.import_sprite(
                        sprite,
                        base_dir,
                        g_coll,
                        team_rgba,
                        assets_dir or "",
                        offset=offset,
                        ignore_flag=self.ignore_missing_assets,
                        weld_vertices=self.weld_vertices,
                    )
                    sprite_idx += 1
        elif root.tag == "mesh":
            manifest_match = None
            if self.use_manifest_lookup:
                manifest_path = find_geometry_manifest(path)
                if manifest_path:
                    manifest_match = lookup_sprite_for_mesh(manifest_path, path, self.sprite_id)
            if manifest_match is not None:
                g_name, sprite_elem, manifest_dir = manifest_match
                resolved_assets_dir = get_assets_dir(manifest_dir) or assets_dir or ""
                g_coll = bpy.data.collections.get(g_name)
                if g_coll is None:
                    g_coll = bpy.data.collections.new(g_name)
                    bpy.context.scene.collection.children.link(g_coll)
                    g_coll["tt_group_name"] = g_name
                self.import_sprite(
                    sprite_elem,
                    manifest_dir,
                    g_coll,
                    team_rgba,
                    resolved_assets_dir,
                    offset=Vector((0.0, 0.0, 0.0)),
                    ignore_flag=self.ignore_missing_assets,
                    weld_vertices=self.weld_vertices,
                )
            else:
                embedded_skel = root.find("skeleton")
                arm_obj = None
                valid_bones = None
                bind_neg_y = False
                if embedded_skel is not None:
                    mesh_stem = os.path.splitext(os.path.basename(path))[0]
                    arm_obj = build_armature_from_elem(
                        embedded_skel,
                        arm_name=f"{mesh_stem}_skeleton",
                        obj_name=f"{mesh_stem}_armature",
                        scale=1.0,
                    )
                    valid_bones = {
                        b.name for b in arm_obj.data.bones if not b.get("tt_synthetic_root")
                    }
                    bind_neg_y = bool(arm_obj.data.get("tt_bind_neg_y", False))
                m_obj = import_mesh(
                    path,
                    team_rgba=team_rgba,
                    assets_dir=assets_dir,
                    ignore_flag=self.ignore_missing_assets,
                    weld_vertices=self.weld_vertices,
                    is_skeletal=arm_obj is not None,
                    valid_bones=valid_bones,
                    bind_faces_neg_y=bind_neg_y,
                )
                if arm_obj is not None:
                    m_obj.parent = arm_obj
                    mod = m_obj.modifiers.new(name="Armature", type="ARMATURE")
                    mod.object = arm_obj
        elif root.tag == "skeleton":
            import_skeleton(path)
        return {"FINISHED"}

    def import_sprite(
        self,
        node,
        base_dir,
        parent_coll,
        team_rgba,
        assets_dir,
        offset,
        ignore_flag,
        weld_vertices: bool = True,
    ):
        name = node.get("name") or "sprite"
        group_name = parent_coll.get("tt_group_name") or parent_coll.name
        coll = bpy.data.collections.new(name)
        parent_coll.children.link(coll)
        scale = float(node.get("scale", 1.0))
        coll["tt_sprite_name"] = name
        coll["tt_group_name"] = group_name
        coll["tt_scale"] = scale

        arm_obj: Optional[bpy.types.Object] = None
        valid_bones: Optional[Set[str]] = None
        bind_neg_y = False
        skel_elem = node.find("skeleton")
        skel_rel = (skel_elem.text or "").strip() if skel_elem is not None else ""
        if skel_rel:
            skel_file = os.path.join(base_dir, skel_rel)
            if os.path.exists(skel_file):
                arm_obj = import_skeleton(
                    skel_file,
                    obj_name=f"{group_name}_{name.replace('/', '_')}_armature",
                    scale=scale,
                    collection=coll,
                )
                arm_obj["tt_path"] = skel_rel
                arm_obj.location = offset
                coll["tt_skeleton_path"] = skel_rel
                valid_bones = {
                    b.name for b in arm_obj.data.bones if not b.get("tt_synthetic_root")
                }
                bind_neg_y = bool(arm_obj.data.get("tt_bind_neg_y", False))
                _attach_weapon_sockets(group_name, name, arm_obj, coll, scale)
            elif not ignore_flag:
                raise FileNotFoundError(f"Missing skeleton XML referenced by sprite '{group_name}/{name}': {skel_file}")

        for m_node in node.findall("model"):
            m_path = "".join(t for t in m_node.itertext()).strip()
            m_file = os.path.join(base_dir, m_path)
            if not os.path.exists(m_file):
                if not ignore_flag:
                    raise FileNotFoundError(f"Missing mesh XML referenced by sprite '{name}': {m_file}")
                continue
            tex_data = [
                {
                    "name": t.get("name"),
                    "team": t.get("team"),
                    "normal": t.get("normal"),
                    "orm": t.get("orm"),
                    "emissive": t.get("emissive"),
                }
                for t in m_node.findall("texture")
                if t.get("name")
            ]
            primary_tex_name = tex_data[0]["name"] if tex_data else ""
            is_double_sided = _is_double_sided(primary_tex_name, name)
            m_obj = import_mesh(
                m_file,
                scale=scale,
                collection=coll,
                team_rgba=team_rgba,
                assets_dir=assets_dir,
                ignore_flag=ignore_flag,
                sprite_name=name,
                apply_default_material=not bool(tex_data),
                weld_vertices=weld_vertices,
                is_skeletal=arm_obj is not None,
                valid_bones=valid_bones,
                bind_faces_neg_y=bind_neg_y,
                double_sided_hint=is_double_sided,
            )
            m_obj["tt_rgb"] = [
                int(m_node.get("r", "90")),
                int(m_node.get("g", "60")),
                int(m_node.get("b", "30")),
            ]
            m_obj["tt_path"] = m_path
            if arm_obj is not None:
                m_obj.parent = arm_obj
                m_obj.location = Vector((0.0, 0.0, 0.0))
                mod = m_obj.modifiers.new(name="Armature", type="ARMATURE")
                mod.object = arm_obj
            else:
                m_obj.location = offset

            if tex_data:
                m_obj.data.materials.clear()
                has_vcol = "COLOR_0" in m_obj.data.color_attributes
                for t in tex_data:
                    mat = create_material(
                        t["name"],
                        t["team"],
                        t["normal"],
                        orm_texture_name=t["orm"],
                        emissive_texture_name=t["emissive"],
                        assets_dir=assets_dir,
                        team_rgba=team_rgba,
                        ignore_flag=ignore_flag,
                        has_vertex_colors=has_vcol,
                        double_sided=_is_double_sided(t["name"], name),
                    )
                    if mat is not None:
                        m_obj.data.materials.append(mat)

        if arm_obj is not None:
            anim_records = []
            for a_node in node.findall("animation"):
                a_rel = (a_node.text or "").strip()
                a_name = a_node.get("name") or os.path.splitext(os.path.basename(a_rel))[0]
                a_type = (a_node.get("type") or "loop").upper()
                a_wpc = float(a_node.get("wpc", "1.0"))
                if not a_rel:
                    continue
                a_file = os.path.join(base_dir, a_rel)
                if not os.path.exists(a_file):
                    if not ignore_flag:
                        raise FileNotFoundError(
                            f"Missing animation XML referenced by sprite '{group_name}/{name}': {a_file}"
                        )
                    continue
                act = import_animation(
                    a_file,
                    arm_obj,
                    anim_name=a_name,
                    loop_type=a_type,
                    wpc=a_wpc,
                    scale=scale,
                    rel_path=a_rel,
                )
                anim_records.append(
                    {
                        "name": a_name,
                        "type": a_type,
                        "wpc": a_wpc,
                        "path": a_rel,
                        "action": act.name,
                    }
                )
            coll["tt_animations"] = json.dumps(anim_records)
            bpy.context.view_layer.update()


DTD_HEADERS: Dict[str, str] = {
    "geometry": """<!DOCTYPE geometry [
\t<!ELEMENT geometry  (group+)>
\t<!ELEMENT group\t (sprite*)*>
\t<!ELEMENT sprite\t(skeleton?, model, animation*)>
\t<!ELEMENT animation (#PCDATA)>
\t<!ELEMENT model\t (#PCDATA | texture)*>
\t<!ELEMENT skeleton  (#PCDATA)>
\t<!ELEMENT texture  EMPTY>

\t<!ATTLIST sprite name CDATA #REQUIRED>
\t<!ATTLIST sprite scale CDATA #IMPLIED>
\t<!ATTLIST group name CDATA #REQUIRED>
\t<!ATTLIST model r CDATA #REQUIRED>
\t<!ATTLIST model g CDATA #REQUIRED>
\t<!ATTLIST model b CDATA #REQUIRED>
\t<!ATTLIST animation name CDATA #REQUIRED>
\t<!ATTLIST animation wpc CDATA #REQUIRED>
\t<!ATTLIST animation type CDATA #REQUIRED>
\t<!ATTLIST texture name CDATA #REQUIRED>
\t<!ATTLIST texture team CDATA #IMPLIED>
]>""",
    "mesh": """<!DOCTYPE mesh [
\t<!ELEMENT mesh       (polygons, skeleton?)>
\t<!ELEMENT polygons   (polygon+)>
\t<!ELEMENT polygon    (vertex, vertex, vertex)>
\t<!ELEMENT vertex     (skin+)>
\t<!ELEMENT skin        EMPTY>
\t<!ELEMENT skeleton   (bones, init_pose)>
\t<!ELEMENT bones      (bone+)>
\t<!ELEMENT init_pose  (transform+)>
\t<!ELEMENT bone        EMPTY>
\t<!ELEMENT transform   EMPTY>
\t<!ATTLIST mesh texture CDATA #IMPLIED>
\t<!ATTLIST vertex x CDATA #REQUIRED>
\t<!ATTLIST vertex y CDATA #REQUIRED>
\t<!ATTLIST vertex z CDATA #REQUIRED>
\t<!ATTLIST vertex r CDATA #REQUIRED>
\t<!ATTLIST vertex g CDATA #REQUIRED>
\t<!ATTLIST vertex b CDATA #REQUIRED>
\t<!ATTLIST vertex a CDATA #REQUIRED>
\t<!ATTLIST vertex nx CDATA #REQUIRED>
\t<!ATTLIST vertex ny CDATA #REQUIRED>
\t<!ATTLIST vertex nz CDATA #REQUIRED>
\t<!ATTLIST vertex u CDATA #REQUIRED>
\t<!ATTLIST vertex v CDATA #REQUIRED>
\t<!ATTLIST vertex u2 CDATA #IMPLIED>
\t<!ATTLIST vertex v2 CDATA #IMPLIED>
\t<!ATTLIST skin bone CDATA #REQUIRED>
\t<!ATTLIST skin weight CDATA #REQUIRED>
\t<!ATTLIST transform name CDATA #REQUIRED>
\t<!ATTLIST transform m00 CDATA #REQUIRED>
\t<!ATTLIST transform m01 CDATA #REQUIRED>
\t<!ATTLIST transform m02 CDATA #REQUIRED>
\t<!ATTLIST transform m03 CDATA #REQUIRED>
\t<!ATTLIST transform m10 CDATA #REQUIRED>
\t<!ATTLIST transform m11 CDATA #REQUIRED>
\t<!ATTLIST transform m12 CDATA #REQUIRED>
\t<!ATTLIST transform m13 CDATA #REQUIRED>
\t<!ATTLIST transform m20 CDATA #REQUIRED>
\t<!ATTLIST transform m21 CDATA #REQUIRED>
\t<!ATTLIST transform m22 CDATA #REQUIRED>
\t<!ATTLIST transform m23 CDATA #REQUIRED>
\t<!ATTLIST transform m30 CDATA #REQUIRED>
\t<!ATTLIST transform m31 CDATA #REQUIRED>
\t<!ATTLIST transform m32 CDATA #REQUIRED>
\t<!ATTLIST transform m33 CDATA #REQUIRED>
\t<!ATTLIST bone name CDATA #REQUIRED>
\t<!ATTLIST bone parent CDATA #REQUIRED>
]>""",
    "skeleton": """<!DOCTYPE skeleton [
\t<!ELEMENT skeleton   (bones, init_pose)>
\t<!ELEMENT bones      (bone+)>
\t<!ELEMENT init_pose  (transform+)>
\t<!ELEMENT bone        EMPTY>
\t<!ELEMENT transform   EMPTY>
\t<!ATTLIST transform name CDATA #REQUIRED>
\t<!ATTLIST transform m00 CDATA #REQUIRED>
\t<!ATTLIST transform m01 CDATA #REQUIRED>
\t<!ATTLIST transform m02 CDATA #REQUIRED>
\t<!ATTLIST transform m03 CDATA #REQUIRED>
\t<!ATTLIST transform m10 CDATA #REQUIRED>
\t<!ATTLIST transform m11 CDATA #REQUIRED>
\t<!ATTLIST transform m12 CDATA #REQUIRED>
\t<!ATTLIST transform m13 CDATA #REQUIRED>
\t<!ATTLIST transform m20 CDATA #REQUIRED>
\t<!ATTLIST transform m21 CDATA #REQUIRED>
\t<!ATTLIST transform m22 CDATA #REQUIRED>
\t<!ATTLIST transform m23 CDATA #REQUIRED>
\t<!ATTLIST transform m30 CDATA #REQUIRED>
\t<!ATTLIST transform m31 CDATA #REQUIRED>
\t<!ATTLIST transform m32 CDATA #REQUIRED>
\t<!ATTLIST transform m33 CDATA #REQUIRED>
\t<!ATTLIST bone name CDATA #REQUIRED>
\t<!ATTLIST bone parent CDATA #REQUIRED>
]>""",
    "animation": """<!DOCTYPE animation [
\t<!ELEMENT animation  (frame+)>
\t<!ELEMENT frame      (transform+)>
\t<!ELEMENT transform   EMPTY>
\t<!ATTLIST frame index CDATA #REQUIRED>
\t<!ATTLIST transform name CDATA #REQUIRED>
\t<!ATTLIST transform m00 CDATA #REQUIRED>
\t<!ATTLIST transform m01 CDATA #REQUIRED>
\t<!ATTLIST transform m02 CDATA #REQUIRED>
\t<!ATTLIST transform m03 CDATA #REQUIRED>
\t<!ATTLIST transform m10 CDATA #REQUIRED>
\t<!ATTLIST transform m11 CDATA #REQUIRED>
\t<!ATTLIST transform m12 CDATA #REQUIRED>
\t<!ATTLIST transform m13 CDATA #REQUIRED>
\t<!ATTLIST transform m20 CDATA #REQUIRED>
\t<!ATTLIST transform m21 CDATA #REQUIRED>
\t<!ATTLIST transform m22 CDATA #REQUIRED>
\t<!ATTLIST transform m23 CDATA #REQUIRED>
\t<!ATTLIST transform m30 CDATA #REQUIRED>
\t<!ATTLIST transform m31 CDATA #REQUIRED>
\t<!ATTLIST transform m32 CDATA #REQUIRED>
\t<!ATTLIST transform m33 CDATA #REQUIRED>
]>""",
}


DTD_ATTR_ORDER: Dict[str, List[str]] = {
    "group": ["name"],
    "sprite": ["name", "scale"],
    "model": ["r", "g", "b"],
    "texture": ["name", "team"],
    "animation": ["name", "wpc", "type"],
    "mesh": ["texture"],
    "vertex": ["x", "y", "z", "r", "g", "b", "a", "nx", "ny", "nz", "u", "v", "u2", "v2"],
    "skin": ["bone", "weight"],
    "bone": ["name", "parent"],
    "frame": ["index"],
    "transform": [
        "name",
        "m00", "m01", "m02", "m03",
        "m10", "m11", "m12", "m13",
        "m20", "m21", "m22", "m23",
        "m30", "m31", "m32", "m33",
    ],
}


DTD_EMPTY_TAGS: Set[str] = {"texture", "skin", "bone", "transform"}


def format_xml_float(v: float) -> str:
    if abs(v) < 1e-7:
        return "0"
    if abs(v - round(v)) < 1e-7:
        return str(int(round(v)))
    return f"{v:.9g}"


def _serialize_tt_xml_elem(elem: ET.Element, level: int = 0) -> str:
    indent = "\t" * level
    tag = elem.tag
    order = DTD_ATTR_ORDER.get(tag, [])
    sorted_keys = [k for k in order if k in elem.attrib] + [k for k in elem.attrib if k not in order]
    attr_str = "".join(f' {k}="{elem.attrib[k]}"' for k in sorted_keys)
    text = (elem.text or "").strip()

    if len(elem) == 0 and not text:
        return f"{indent}<{tag}{attr_str}/>" if tag in DTD_EMPTY_TAGS else f"{indent}<{tag}{attr_str}></{tag}>"
    if len(elem) == 0:
        return f"{indent}<{tag}{attr_str}>{text}</{tag}>"

    lines = [f"{indent}<{tag}{attr_str}>"]
    if text:
        lines.append(f"{indent}\t{text}")
    for child in elem:
        lines.append(_serialize_tt_xml_elem(child, level + 1))
    lines.append(f"{indent}</{tag}>")
    return "\n".join(lines)


def write_tt_xml(root: ET.Element, filepath: str) -> None:
    parent_dir = os.path.dirname(os.path.abspath(filepath))
    if parent_dir:
        os.makedirs(parent_dir, exist_ok=True)
    dtd = DTD_HEADERS[root.tag]
    with open(filepath, "w", encoding="utf-8") as f:
        f.write('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n\n')
        f.write(dtd + "\n\n")
        f.write(_serialize_tt_xml_elem(root) + "\n")


def _matrix_to_transform_attrib(name: str, m: Matrix, inv_scale: float = 1.0) -> Dict[str, str]:
    attrib: Dict[str, str] = {"name": name}
    for col in range(4):
        for row in range(4):
            val = float(m[row][col])
            if col == 3 and row < 3:
                val *= inv_scale
            attrib[f"m{col}{row}"] = format_xml_float(val)
    return attrib


def export_mesh_xml(
    mesh_obj: bpy.types.Object,
    filepath: str,
    *,
    scale: float = 1.0,
    arm_obj: Optional[bpy.types.Object] = None,
) -> None:
    mesh = mesh_obj.data
    mesh.calc_loop_triangles()
    inv_scale = 1.0 / scale if abs(scale) > 1e-9 else 1.0
    bind_neg_y = bool(
        (arm_obj is not None and arm_obj.data.get("tt_bind_neg_y", False))
        or mesh_obj.get("tt_bind_neg_y", False)
    )

    mat_specs = [
        spec
        for mat in mesh.materials
        if mat is not None
        for spec in (_extract_material_texture_spec(mat),)
        if spec is not None
    ]
    non_gen_texs = [t for t, _ in mat_specs if not t.startswith("Generator:")]
    root_attrib: Dict[str, str] = {}
    if non_gen_texs:
        root_attrib["texture"] = ",".join(non_gen_texs)
    elif isinstance(mesh_obj.get("tt_texture_attr"), str) and mesh_obj["tt_texture_attr"].strip():
        root_attrib["texture"] = mesh_obj["tt_texture_attr"].strip()

    root = ET.Element("mesh", root_attrib)
    polys_elem = ET.SubElement(root, "polygons")

    uv_layer = mesh.uv_layers.get("TEXCOORD_0") or (mesh.uv_layers[0] if len(mesh.uv_layers) > 0 else None)
    uv2_layer = mesh.uv_layers.get("TEXCOORD_1")
    col_layer = mesh.color_attributes.get("COLOR_0")
    corner_normals = mesh.corner_normals

    valid_bones: Optional[Set[str]] = None
    fallback_bone = "dummy_bone"
    vg_names = {vg.index: vg.name for vg in mesh_obj.vertex_groups}
    if arm_obj is not None and arm_obj.type == "ARMATURE":
        valid_bones = {b.name for b in arm_obj.data.bones if not b.get("tt_synthetic_root")}
        roots = sorted(
            b.name
            for b in arm_obj.data.bones
            if not b.get("tt_synthetic_root") and (b.parent is None or b.parent.get("tt_synthetic_root"))
        )
        fallback_bone = roots[0] if roots else sorted(valid_bones)[0]

    if len(mesh.loop_triangles) == 0:
        raise ValueError(f"Mesh '{mesh_obj.name}' has zero triangles to export")

    for tri in mesh.loop_triangles:
        poly_elem = ET.SubElement(polys_elem, "polygon")
        for loop_idx in tri.loops:
            v_idx = mesh.loops[loop_idx].vertex_index
            vert = mesh.vertices[v_idx]
            bl_pos = vert.co * inv_scale
            bl_n = corner_normals[loop_idx].vector
            if bind_neg_y:
                xml_pos = bl_pos
                xml_n = bl_n
            else:
                xml_pos = Vector((-bl_pos.y, bl_pos.x, bl_pos.z))
                xml_n = Vector((-bl_n.y, bl_n.x, bl_n.z))
            uv = uv_layer.data[loop_idx].uv if uv_layer is not None else (0.0, 0.0)
            rgba = col_layer.data[loop_idx].color if col_layer is not None else (1.0, 1.0, 1.0, 1.0)

            v_attrib: Dict[str, str] = {
                "x": format_xml_float(xml_pos.x),
                "y": format_xml_float(xml_pos.y),
                "z": format_xml_float(xml_pos.z),
                "r": format_xml_float(rgba[0]),
                "g": format_xml_float(rgba[1]),
                "b": format_xml_float(rgba[2]),
                "a": format_xml_float(rgba[3]),
                "nx": format_xml_float(xml_n.x),
                "ny": format_xml_float(xml_n.y),
                "nz": format_xml_float(xml_n.z),
                "u": format_xml_float(uv[0]),
                "v": format_xml_float(uv[1]),
            }
            if uv2_layer is not None:
                uv2 = uv2_layer.data[loop_idx].uv
                if abs(uv2[0]) > 1e-7 or abs(uv2[1]) > 1e-7:
                    v_attrib["u2"] = format_xml_float(uv2[0])
                    v_attrib["v2"] = format_xml_float(uv2[1])

            v_elem = ET.SubElement(poly_elem, "vertex", v_attrib)

            if valid_bones is not None:
                raw_influences: List[Tuple[str, float]] = []
                for g in vert.groups:
                    b_name = vg_names.get(g.group)
                    if b_name and b_name in valid_bones and g.weight > 0.0:
                        raw_influences.append((b_name, float(g.weight)))
                if not raw_influences:
                    influences: List[Tuple[str, float]] = [(fallback_bone, 1.0)]
                else:
                    ranked = sorted(raw_influences, key=lambda kv: (-kv[1], kv[0]))[:MAX_BONE_INFLUENCES]
                    total = sum(w for _, w in ranked)
                    influences = (
                        [(b, w / total) for b, w in ranked] if total > 0.0 else [(ranked[0][0], 1.0)]
                    )
                for b_name, weight in influences:
                    ET.SubElement(v_elem, "skin", {"bone": b_name, "weight": format_xml_float(weight)})
            else:
                ET.SubElement(v_elem, "skin", {"bone": "dummy_bone", "weight": "1"})

    write_tt_xml(root, filepath)
    print(f"[TT] Exported mesh XML: '{filepath}' ({len(mesh.loop_triangles)} tris)")


def export_skeleton_xml(arm_obj: bpy.types.Object, filepath: str, *, scale: float = 1.0) -> None:
    arm_data = arm_obj.data
    real_bones = [b for b in arm_data.bones if not b.get("tt_synthetic_root")]
    if len(real_bones) == 0:
        raise ValueError(f"Armature '{arm_obj.name}' has zero exportable bones")
    inv_scale = 1.0 / scale if abs(scale) > 1e-9 else 1.0
    bind_neg_y = bool(arm_data.get("tt_bind_neg_y", False))

    root = ET.Element("skeleton")
    bones_elem = ET.SubElement(root, "bones")
    init_elem = ET.SubElement(root, "init_pose")

    sorted_bone_names = sorted(b.name for b in real_bones)
    for b_name in sorted_bone_names:
        bone = arm_data.bones[b_name]
        if "tt_parent" in bone:
            parent_name = str(bone["tt_parent"])
        elif bone.parent is not None and not bone.parent.get("tt_synthetic_root"):
            parent_name = bone.parent.name
        else:
            parent_name = ""
        ET.SubElement(bones_elem, "bone", {"name": b_name, "parent": parent_name})

    for b_name in sorted_bone_names:
        bone = arm_data.bones[b_name]
        corr = _unflatten_matrix(bone.get("tt_bind_correction"))
        m_target = bone.matrix_local.copy() @ corr
        m_xml = m_target if bind_neg_y else (BL_TO_XML @ m_target)
        ET.SubElement(init_elem, "transform", _matrix_to_transform_attrib(b_name, m_xml, inv_scale=inv_scale))

    write_tt_xml(root, filepath)
    print(f"[TT] Exported skeleton XML: '{filepath}' ({len(sorted_bone_names)} bones)")


def export_animation_xml(
    arm_obj: bpy.types.Object,
    action: bpy.types.Action,
    filepath: str,
    *,
    scale: float = 1.0,
) -> None:
    arm_data = arm_obj.data
    sorted_bone_names = sorted(b.name for b in arm_data.bones if not b.get("tt_synthetic_root"))
    corrs = {b: _unflatten_matrix(arm_data.bones[b].get("tt_bind_correction")) for b in sorted_bone_names}
    inv_scale = 1.0 / scale if abs(scale) > 1e-9 else 1.0

    if "tt_frame_count" in action:
        num_frames = max(1, int(action["tt_frame_count"]))
    else:
        f_start, f_end = action.frame_range
        num_frames = max(1, int(round(f_end - f_start)) + 1)

    arm_obj.animation_data_create()
    prev_action = arm_obj.animation_data.action
    prev_frame = bpy.context.scene.frame_current
    muted_states = [(t, t.mute) for t in arm_obj.animation_data.nla_tracks]

    root = ET.Element("animation")
    try:
        for t, _ in muted_states:
            t.mute = True
        arm_obj.animation_data.action = action
        if len(action.slots) > 0:
            arm_obj.animation_data.action_slot = action.slots[0]

        for frame_idx in range(num_frames):
            bpy.context.scene.frame_set(frame_idx)
            bpy.context.view_layer.update()
            f_elem = ET.SubElement(root, "frame", {"index": str(frame_idx)})
            for b_name in sorted_bone_names:
                m_target = arm_obj.pose.bones[b_name].matrix @ corrs[b_name]
                m_xml = BL_TO_XML @ m_target
                ET.SubElement(f_elem, "transform", _matrix_to_transform_attrib(b_name, m_xml, inv_scale=inv_scale))
    finally:
        for t, was_muted in muted_states:
            t.mute = was_muted
        arm_obj.animation_data.action = prev_action
        if prev_action is None:
            for pb in arm_obj.pose.bones:
                pb.matrix_basis.identity()
        bpy.context.scene.frame_set(prev_frame)
        bpy.context.view_layer.update()

    write_tt_xml(root, filepath)
    print(f"[TT] Exported animation XML: '{filepath}' ({num_frames} frames)")


def upsert_geometry_manifest(
    manifest_path: str,
    entries: List[Dict[str, Any]],
) -> None:
    """Surgically update or insert exported <group>/<sprite> entries in geometry.xml without disturbing untouched sprites."""
    if os.path.isfile(manifest_path):
        root = ET.parse(manifest_path).getroot()
    else:
        root = ET.Element("geometry")

    for entry in entries:
        group_name = entry["group"]
        sprite_name = entry["sprite"]
        scale = float(entry["scale"])

        group_elem = next((g for g in root.findall("group") if g.get("name") == group_name), None)
        if group_elem is None:
            group_elem = ET.SubElement(root, "group", {"name": group_name})

        sprite_elem = next((s for s in group_elem.findall("sprite") if s.get("name") == sprite_name), None)
        if sprite_elem is None:
            sprite_elem = ET.SubElement(group_elem, "sprite", {"name": sprite_name})
        else:
            sprite_elem.clear()
            sprite_elem.set("name", sprite_name)

        if abs(scale - 1.0) > 1e-6:
            sprite_elem.set("scale", format_xml_float(scale))

        skel_rel = entry.get("skeleton_path")
        if skel_rel:
            skel_node = ET.SubElement(sprite_elem, "skeleton")
            skel_node.text = skel_rel

        rgb = entry.get("rgb") or [90, 60, 30]
        model_node = ET.SubElement(
            sprite_elem,
            "model",
            {"r": str(int(rgb[0])), "g": str(int(rgb[1])), "b": str(int(rgb[2]))},
        )
        model_node.text = entry["mesh_path"]
        for tex_name, team_name in entry.get("textures", []):
            t_attrib = {"name": tex_name}
            if team_name:
                t_attrib["team"] = team_name
            ET.SubElement(model_node, "texture", t_attrib)

        for anim in entry.get("animations", []):
            a_node = ET.SubElement(
                sprite_elem,
                "animation",
                {
                    "name": anim["name"],
                    "wpc": format_xml_float(float(anim["wpc"])),
                    "type": str(anim["type"]).lower(),
                },
            )
            a_node.text = anim["path"]

    write_tt_xml(root, manifest_path)
    print(f"[TT] Updated geometry manifest: '{manifest_path}' ({len(entries)} sprite(s) upserted)")


def _resolve_geometry_export_dir(directory: str) -> str:
    abs_dir = os.path.abspath(directory)
    base = os.path.basename(abs_dir).lower()
    if base == "geometry":
        return abs_dir
    if base == "assets":
        return os.path.join(abs_dir, "geometry")
    sub_assets = os.path.join(abs_dir, "assets")
    if os.path.isdir(sub_assets):
        return os.path.join(sub_assets, "geometry")
    return abs_dir


def export_sprites_to_xml(
    directory: str,
    *,
    selected_only: bool = False,
    update_manifest: bool = False,
    also_export_glb: bool = False,
) -> int:
    geom_dir = _resolve_geometry_export_dir(directory)
    os.makedirs(geom_dir, exist_ok=True)
    sprite_colls = _collect_sprite_collections(selected_only)

    exported_skeletons: Set[str] = set()
    exported_animations: Set[str] = set()
    manifest_entries: List[Dict[str, Any]] = []

    for group_name, sprite_name, coll in sprite_colls:
        mesh_objs = [o for o in coll.objects if o.type == "MESH"]
        if not mesh_objs:
            continue
        mesh_obj = mesh_objs[0]
        arm_objs = [o for o in coll.objects if o.type == "ARMATURE"]
        arm_obj = (
            arm_objs[0]
            if arm_objs
            else (mesh_obj.parent if mesh_obj.parent and mesh_obj.parent.type == "ARMATURE" else None)
        )
        scale = float(coll.get("tt_scale", mesh_obj.get("tt_scale", 1.0)))

        safe_sprite = sprite_name.replace("/", "_")
        mesh_rel = str(mesh_obj.get("tt_path") or f"{group_name}/{sprite_name}/{safe_sprite}_mesh.xml").replace("\\", "/")
        mesh_out = os.path.join(geom_dir, mesh_rel)
        export_mesh_xml(mesh_obj, mesh_out, scale=scale, arm_obj=arm_obj)

        skel_rel: Optional[str] = None
        anim_manifest_list: List[Dict[str, Any]] = []
        if arm_obj is not None:
            skel_rel = str(
                coll.get("tt_skeleton_path")
                or arm_obj.get("tt_path")
                or f"{group_name}/{sprite_name}/{safe_sprite}_skeleton.xml"
            ).replace("\\", "/")
            skel_out = os.path.join(geom_dir, skel_rel)
            if skel_out not in exported_skeletons:
                export_skeleton_xml(arm_obj, skel_out, scale=scale)
                exported_skeletons.add(skel_out)

            for anim in _resolve_sprite_animations(coll, arm_obj, group_name, sprite_name):
                anim_rel = str(anim["path"]).replace("\\", "/")
                anim_out = os.path.join(geom_dir, anim_rel)
                if anim_out not in exported_animations:
                    export_animation_xml(arm_obj, anim["action"], anim_out, scale=scale)
                    exported_animations.add(anim_out)
                anim_manifest_list.append(
                    {
                        "name": anim["name"],
                        "type": anim["type"],
                        "wpc": anim["wpc"],
                        "path": anim_rel,
                    }
                )

        textures = [
            spec
            for mat in mesh_obj.data.materials
            if mat is not None
            for spec in (_extract_material_texture_spec(mat),)
            if spec is not None
        ]
        rgb = list(mesh_obj.get("tt_rgb", [90, 60, 30]))
        manifest_entries.append(
            {
                "group": group_name,
                "sprite": sprite_name,
                "scale": scale,
                "skeleton_path": skel_rel,
                "mesh_path": mesh_rel,
                "rgb": rgb,
                "textures": textures,
                "animations": anim_manifest_list,
            }
        )

    manifest_path = os.path.join(geom_dir, "geometry.xml")
    if manifest_entries and (update_manifest or not os.path.exists(manifest_path)):
        upsert_geometry_manifest(manifest_path, manifest_entries)

    if also_export_glb and manifest_entries:
        assets_root = get_assets_dir(geom_dir) or os.path.dirname(geom_dir)
        export_sprites_to_glb(os.path.join(assets_root, "models"), selected_only=selected_only)

    return len(manifest_entries)


class ExportTTXml(bpy.types.Operator):
    bl_idname = "export_scene.tt_xml"
    bl_label = "Export TT Legacy XML"
    bl_description = "Export Tribal Trouble *_mesh.xml, *_skeleton.xml, *_anim.xml, and optional geometry.xml entries"
    directory: bpy.props.StringProperty(subtype="DIR_PATH")
    selected_only: bpy.props.BoolProperty(name="Selected Sprites Only", default=False)
    update_manifest: bpy.props.BoolProperty(
        name="Update geometry.xml Manifest",
        description="Surgically upsert exported sprites in geometry.xml (automatically enabled if geometry.xml is absent)",
        default=False,
    )
    also_export_glb: bpy.props.BoolProperty(name="Also Export glTF (.glb)", default=False)

    def invoke(self, context, event):
        context.window_manager.fileselect_add(self)
        return {"RUNNING_MODAL"}

    def execute(self, context):
        count = export_sprites_to_xml(
            self.directory,
            selected_only=self.selected_only,
            update_manifest=self.update_manifest,
            also_export_glb=self.also_export_glb,
        )
        self.report({"INFO"}, f"Exported {count} Tribal Trouble XML sprite(s)")
        return {"FINISHED"}

