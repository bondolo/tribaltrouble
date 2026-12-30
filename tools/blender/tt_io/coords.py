"""Shared material constants, caches, and collection helpers."""

from __future__ import annotations

import json
import os
import re
from typing import Any, Dict, List, Optional, Set, Tuple

import bpy

ADDON_VERSION = "2.2.0"

DEFAULT_EMISSIVE_STRENGTH = 2.0

TEAM_PAINT_ROUGHNESS_FLOOR = 0.85

ALPHA_CUTOUT_THRESHOLD = 0.5

GLTF_OCCLUSION_GROUP_NAME = "glTF Material Output"

DOUBLE_SIDED_SPRITE_TOKENS = ("crown", "plant")

DOUBLE_SIDED_TEXTURE_NAMES = frozenset({"plants", "viking_plants"})

PROCEDURAL_FALLBACK_PBR: Dict[str, Tuple[Tuple[float, float, float, float], float, float]] = {
    "Rock": ((0.45, 0.43, 0.40, 1.0), 0.90, 0.00),
    "Iron": ((0.36, 0.37, 0.39, 1.0), 0.45, 0.80),
}

_texture_cache: Dict[Tuple[str, str], str] = {}

_alpha_cutout_cache: Dict[str, bool] = {}


def clean_blender_name(name: str) -> str:
    """Remove Blender's .001 suffixes while preserving base identifiers."""
    return re.sub(r"\.\d{3}$", "", name)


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
                        "action": act,
                    }
                )
    return records
