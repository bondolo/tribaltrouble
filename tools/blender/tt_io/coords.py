"""Shared coordinate-frame constants, weapon grip offsets, caches, and collection helpers."""

from __future__ import annotations

import json
import os
import re
from typing import Any, Dict, Iterable, List, Optional, Set, Tuple

import bpy
from mathutils import Matrix

ADDON_VERSION = "2.1.0"


DEFAULT_EMISSIVE_STRENGTH = 2.0


TEAM_PAINT_ROUGHNESS_FLOOR = 0.85


ALPHA_CUTOUT_THRESHOLD = 0.5


GLTF_OCCLUSION_GROUP_NAME = "glTF Material Output"


DOUBLE_SIDED_SPRITE_TOKENS = ("crown", "plant")


DOUBLE_SIDED_TEXTURE_NAMES = frozenset({"plants", "viking_plants"})


MAX_BONE_INFLUENCES = 4


WELD_PRECISION_DIGITS = 6


MIN_BONE_LENGTH = 1e-4


MIN_PROP_SCALE = 1e-4


DEFAULT_BONE_LENGTH = 0.12


SYNTHETIC_ROOT_BONE_NAME = "root"


# Exact SO(3) axis rotations aligning Tribal Trouble gameplay +X forward / +Y left / +Z up
# with Blender Numpad-1 Front View (-Y forward / +X right / +Z up), which Blender's
# export_yup=True exports as Khronos-standard glTF 2.0 (+Z forward / +X left / +Y up).
XML_TO_BL = Matrix(
    (
        (0.0, 1.0, 0.0, 0.0),
        (-1.0, 0.0, 0.0, 0.0),
        (0.0, 0.0, 1.0, 0.0),
        (0.0, 0.0, 0.0, 1.0),
    )
)


BL_TO_XML = Matrix(
    (
        (0.0, -1.0, 0.0, 0.0),
        (1.0, 0.0, 0.0, 0.0),
        (0.0, 0.0, 1.0, 0.0),
        (0.0, 0.0, 0.0, 1.0),
    )
)


# Row-major 4x4 weapon grip offsets matching com.oddlabs.tt.client.render.WeaponSockets.
VIKING_AXE_LOCAL_XML = Matrix(
    (
        (-0.000430, 0.897271, -0.003478, 0.029143),
        (-0.969786, 0.025162, 0.067121, -0.393509),
        (0.000022, 0.000004, 0.999997, 0.923507),
        (0.000000, 0.000000, 0.000000, 1.000000),
    )
)


VIKING_AXE_HAND_LOCAL_XML = Matrix(
    (
        (0.965589, -0.106651, -0.045330, 0.598164),
        (0.089989, 0.877709, -0.180879, -0.031971),
        (-0.005100, 0.154857, 0.984754, 0.672150),
        (0.000000, 0.000000, 0.000000, 1.000000),
    )
)


NATIVE_SPEAR_LOCAL_XML = Matrix(
    (
        (-0.019580, 0.038799, -0.999036, -0.010216),
        (0.010967, 0.997411, 0.038902, 0.027513),
        (0.999797, -0.000292, -0.019998, 2.050380),
        (0.000000, 0.000000, 0.000000, 1.000000),
    )
)


PROCEDURAL_FALLBACK_PBR: Dict[str, Tuple[Tuple[float, float, float, float], float, float]] = {
    "Rock": ((0.45, 0.43, 0.40, 1.0), 0.90, 0.00),
    "Iron": ((0.36, 0.37, 0.39, 1.0), 0.45, 0.80),
}


_texture_cache: Dict[Tuple[str, str], str] = {}


_alpha_cutout_cache: Dict[str, bool] = {}


_armature_cache: Dict[Tuple[str, float], str] = {}


_action_cache: Dict[Tuple[str, str, str, str, float, float], str] = {}


def clean_blender_name(name: str) -> str:
    """Remove Blender's .001 suffixes while preserving base identifiers."""
    return re.sub(r"\.\d{3}$", "", name)


def _find_bone_by_suffix(bone_names: Iterable[str], suffix: str) -> Optional[str]:
    """Match an exact bone name or a space-delimited legacy Biped prefix (e.g. 'warrior  Prop1')."""
    names = list(bone_names)
    for name in names:
        if name == suffix:
            return name
    for name in names:
        if name.endswith(suffix) and len(name) > len(suffix) and name[len(name) - len(suffix) - 1] == " ":
            return name
    return None


def get_assets_dir(base_path: str) -> Optional[str]:
    """Locate the enclosing assets/ directory from an arbitrary file or directory path."""
    if not base_path:
        return None
    curr = os.path.abspath(base_path)
    if os.path.isfile(curr):
        curr = os.path.dirname(curr)
    while True:
        if os.path.basename(curr).lower() == "assets":
            return curr
        test = os.path.join(curr, "assets")
        if os.path.exists(test) and os.path.isdir(test):
            return test
        parent = os.path.dirname(curr)
        if parent == curr:
            break
        curr = parent
    return None


def _flatten_matrix(m: Matrix) -> List[float]:
    """Flatten a 4x4 Blender Matrix in row-major order for ID-property storage."""
    return [float(m[r][c]) for r in range(4) for c in range(4)]


def _unflatten_matrix(vals: Any) -> Matrix:
    m = Matrix.Identity(4)
    if vals is not None and len(vals) == 16:
        for r in range(4):
            for c in range(4):
                m[r][c] = float(vals[r * 4 + c])
    return m


def _topological_bone_order(bones_parent: Dict[str, str]) -> List[str]:
    ordered: List[str] = []
    visited: Set[str] = set()
    visiting: Set[str] = set()

    def visit(name: str) -> None:
        if name in visited:
            return
        if name in visiting:
            raise ValueError(f"Cycle detected in skeleton hierarchy at bone '{name}'")
        visiting.add(name)
        parent = bones_parent.get(name, "")
        if parent and parent in bones_parent:
            visit(parent)
        visiting.remove(name)
        visited.add(name)
        ordered.append(name)

    for b_name in sorted(bones_parent.keys()):
        visit(b_name)
    return ordered


def _collect_sprite_collections(selected_only: bool) -> List[Tuple[str, str, bpy.types.Collection]]:
    """Discover (group_name, sprite_name, collection) entries in deterministic order."""
    selected_ptrs = {o.as_pointer() for o in bpy.context.selected_objects} if selected_only else set()
    results: List[Tuple[str, str, bpy.types.Collection]] = []
    seen_colls: Set[int] = set()

    def scan_collection(coll: bpy.types.Collection, inherited_group: str = "") -> None:
        g_name = str(coll.get("tt_group_name") or inherited_group or "")
        if "tt_sprite_name" in coll and coll.as_pointer() not in seen_colls:
            s_name = str(coll["tt_sprite_name"])
            eff_group = g_name or "misc"
            if not selected_only or any(o.as_pointer() in selected_ptrs for o in coll.all_objects):
                seen_colls.add(coll.as_pointer())
                results.append((eff_group, s_name, coll))
            return
        for child in coll.children:
            scan_collection(child, g_name)

    scan_collection(bpy.context.scene.collection)
    return results


def _resolve_sprite_animations(
    coll: bpy.types.Collection,
    arm_obj: bpy.types.Object,
    group_name: str,
    sprite_name: str,
) -> List[Dict[str, Any]]:
    records: List[Dict[str, Any]] = []
    seen_names: Set[str] = set()
    if "tt_animations" in coll:
        for rec in json.loads(str(coll["tt_animations"])):
            act = bpy.data.actions.get(rec.get("action", ""))
            if act is not None:
                a_name = str(rec["name"])
                seen_names.add(a_name)
                records.append(
                    {
                        "name": a_name,
                        "type": str(rec.get("type", act.get("tt_loop_type", "LOOP"))).upper(),
                        "wpc": float(rec.get("wpc", act.get("tt_wpc", 1.0))),
                        "path": str(
                            rec.get("path")
                            or act.get("tt_path")
                            or f"{group_name}/{sprite_name}/{sprite_name.replace('/', '_')}_{a_name}.xml"
                        ),
                        "action": act,
                    }
                )
    if arm_obj.animation_data is not None:
        for track in arm_obj.animation_data.nla_tracks:
            for strip in track.strips:
                act = strip.action
                if act is None:
                    continue
                a_name = str(act.get("tt_anim_name") or track.name or clean_blender_name(act.name))
                if a_name in seen_names:
                    continue
                seen_names.add(a_name)
                records.append(
                    {
                        "name": a_name,
                        "type": str(act.get("tt_loop_type", "LOOP")).upper(),
                        "wpc": float(act.get("tt_wpc", 1.0)),
                        "path": str(
                            act.get("tt_path")
                            or f"{group_name}/{sprite_name}/{sprite_name.replace('/', '_')}_{a_name}.xml"
                        ),
                        "action": act,
                    }
                )
    return records

