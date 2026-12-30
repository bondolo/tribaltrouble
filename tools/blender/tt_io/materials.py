"""Texture lookup, 5-slot Stylized PBR + Team Decal materials, and Non-Color PNG export."""

from __future__ import annotations

import os
import struct
from typing import Dict, List, Optional, Set, Tuple

import bpy

from .coords import (
    ALPHA_CUTOUT_THRESHOLD,
    DEFAULT_EMISSIVE_STRENGTH,
    DOUBLE_SIDED_SPRITE_TOKENS,
    DOUBLE_SIDED_TEXTURE_NAMES,
    GLTF_OCCLUSION_GROUP_NAME,
    PROCEDURAL_FALLBACK_PBR,
    TEAM_PAINT_ROUGHNESS_FLOOR,
    _alpha_cutout_cache,
    _texture_cache,
    clean_blender_name,
)

def find_texture(assets_dir: str, texture_name: str, *, include_build: bool = True) -> Optional[str]:
    """Search for a texture PNG by logical stem across standard asset directories."""
    if not assets_dir or not texture_name or texture_name.startswith("Generator:"):
        return None
    cache_key = (f"{assets_dir}|b={int(include_build)}", texture_name)
    if cache_key in _texture_cache:
        cached = _texture_cache[cache_key]
        if os.path.exists(cached):
            return cached
        del _texture_cache[cache_key]
    filename = texture_name + ".png"
    subdirs: Tuple[str, ...] = (
        ("textures/models", "textures/teamdecals", "textures", "build/tree_normals")
        if include_build
        else ("textures/models", "textures/teamdecals", "textures")
    )
    for sub in subdirs:
        dir_path = os.path.join(assets_dir, sub)
        if not os.path.exists(dir_path):
            continue
        try:
            for entry in os.listdir(dir_path):
                if entry.lower() == filename.lower():
                    resolved = os.path.join(dir_path, entry)
                    _texture_cache[cache_key] = resolved
                    return resolved
        except OSError:
            continue
    return None


def _find_loaded_image(stem: str) -> Optional[bpy.types.Image]:
    """Find an already-loaded image (including embedded GLB images) matching logical stem."""
    if not stem:
        return None
    direct = bpy.data.images.get(stem)
    if direct is not None and direct.size[0] > 0:
        return direct
    for img in bpy.data.images:
        if img.size[0] == 0:
            continue
        if os.path.splitext(clean_blender_name(img.name))[0] == stem:
            return img
    return None


def find_normal_texture_name(
    assets_dir: str,
    texture_name: str,
    explicit_normal: Optional[str] = None,
) -> Optional[str]:
    """Resolve an explicit normal texture or auto-discover <texture_name>_normal / _bump."""
    if explicit_normal:
        return explicit_normal
    if not texture_name or texture_name.startswith("Generator:"):
        return None
    for suffix in ("_normal", "_bump"):
        candidate = f"{texture_name}{suffix}"
        if _find_loaded_image(candidate) is not None or (assets_dir and find_texture(assets_dir, candidate)):
            return candidate
    return None


def find_orm_texture_name(
    assets_dir: str,
    texture_name: str,
    explicit_orm: Optional[str] = None,
) -> Optional[str]:
    """Resolve an explicit ORM texture or auto-discover <texture_name>_orm."""
    if explicit_orm:
        return explicit_orm
    if not texture_name or texture_name.startswith("Generator:"):
        return None
    candidate = f"{texture_name}_orm"
    if _find_loaded_image(candidate) is not None or (assets_dir and find_texture(assets_dir, candidate)):
        return candidate
    return None


def find_emissive_texture_name(
    assets_dir: str,
    texture_name: str,
    explicit_emissive: Optional[str] = None,
) -> Optional[str]:
    """Resolve an explicit emissive texture or auto-discover <texture_name>_emissive."""
    if explicit_emissive:
        return explicit_emissive
    if not texture_name or texture_name.startswith("Generator:"):
        return None
    candidate = f"{texture_name}_emissive"
    if _find_loaded_image(candidate) is not None or (assets_dir and find_texture(assets_dir, candidate)):
        return candidate
    return None


def _is_double_sided(texture_name: str, sprite_name: Optional[str] = None) -> bool:
    tex_lower = (texture_name or "").lower()
    if tex_lower in DOUBLE_SIDED_TEXTURE_NAMES:
        return True
    if sprite_name:
        sp_lower = sprite_name.lower()
        if any(tok in sp_lower for tok in DOUBLE_SIDED_SPRITE_TOKENS):
            return True
    return False


def _image_has_alpha_cutout(img: Optional[bpy.types.Image], texture_name: str) -> bool:
    if img is None or not texture_name or texture_name.startswith("Generator:"):
        return False
    if img.channels < 4 or img.size[0] == 0 or img.size[1] == 0:
        return False
    cache_key = f"{img.filepath_raw or img.name}:{img.size[0]}x{img.size[1]}"
    if cache_key in _alpha_cutout_cache:
        return _alpha_cutout_cache[cache_key]
    px = img.pixels[:]
    has_cutout = len(px) >= 4 and min(px[3::4]) < 0.999
    _alpha_cutout_cache[cache_key] = has_cutout
    return has_cutout


def _get_or_create_gltf_occlusion_group() -> bpy.types.NodeTree:
    group = bpy.data.node_groups.get(GLTF_OCCLUSION_GROUP_NAME)
    if group is None:
        group = bpy.data.node_groups.new(GLTF_OCCLUSION_GROUP_NAME, "ShaderNodeTree")
    has_occlusion = any(
        item.item_type == "SOCKET" and item.in_out == "INPUT" and item.name == "Occlusion"
        for item in group.interface.items_tree
    )
    if not has_occlusion:
        group.interface.new_socket("Occlusion", in_out="INPUT", socket_type="NodeSocketFloat")
    return group


def get_or_load_img(
    name: str,
    *,
    assets_dir: str,
    ignore_flag: bool = False,
    is_data: bool = False,
) -> Optional[bpy.types.Image]:
    if not name:
        return None
    target_colorspace = "Non-Color" if is_data else "sRGB"
    names = [n.strip() for n in name.split(",") if n.strip()]
    for candidate in names:
        img = bpy.data.images.get(candidate)
        if img and img.size[0] == 0 and not candidate.startswith("Generator:"):
            bpy.data.images.remove(img)
            img = None
        if not img:
            if candidate.startswith("Generator:"):
                img = bpy.data.images.new(candidate, width=1, height=1, alpha=False)
                img.generated_type = "BLANK"
                img.colorspace_settings.name = target_colorspace
            else:
                path = find_texture(assets_dir, candidate)
                if path:
                    try:
                        img = bpy.data.images.load(path)
                        img.name = candidate
                        if img.size[0] == 0:
                            bpy.data.images.remove(img)
                            img = None
                    except Exception:
                        if not ignore_flag:
                            raise
                if img is None:
                    img = _find_loaded_image(candidate)
        if img is not None:
            if img.source != "GENERATED":
                img.colorspace_settings.name = target_colorspace
            return img
    return None


def create_material(
    texture_name: str,
    team_texture_name: Optional[str],
    normal_texture_name: Optional[str] = None,
    *,
    orm_texture_name: Optional[str] = None,
    emissive_texture_name: Optional[str] = None,
    assets_dir: str,
    team_rgba: Tuple[float, float, float, float] = (1.0, 1.0, 1.0, 1.0),
    ignore_flag: bool = False,
    has_vertex_colors: bool = False,
    double_sided: bool = False,
) -> bpy.types.Material:
    suffix_parts = [texture_name]
    if team_texture_name:
        suffix_parts.append(team_texture_name)
    if double_sided:
        suffix_parts.append("2s")
    if has_vertex_colors:
        suffix_parts.append("vc")
    mat_name = "_".join(suffix_parts)

    mat = bpy.data.materials.get(mat_name) or bpy.data.materials.new(name=mat_name)
    mat.use_nodes = True
    mat.surface_render_method = "DITHERED"
    mat.use_backface_culling = not double_sided
    mat["tt_texture_name"] = texture_name
    if team_texture_name:
        mat["tt_team_texture_name"] = team_texture_name
    elif "tt_team_texture_name" in mat:
        del mat["tt_team_texture_name"]
    if texture_name.startswith("Generator:"):
        mat["tt_generator"] = texture_name.split(":", 1)[1].strip()
    elif "tt_generator" in mat:
        del mat["tt_generator"]

    nodes = mat.node_tree.nodes
    links = mat.node_tree.links
    nodes.clear()

    shader = nodes.new(type="ShaderNodeBsdfPrincipled")
    shader.location = (350, 0)
    shader.inputs["Specular IOR Level"].default_value = 0.0
    shader.inputs["Roughness"].default_value = 1.0
    shader.inputs["Metallic"].default_value = 0.0
    shader.inputs["Emission Strength"].default_value = 0.0

    output = nodes.new(type="ShaderNodeOutputMaterial")
    output.location = (700, 0)
    links.new(shader.outputs["BSDF"], output.inputs["Surface"])

    if texture_name.startswith("Generator:"):
        gen_kind = texture_name.split(":", 1)[1].strip()
        base_rgba, rough_val, metal_val = PROCEDURAL_FALLBACK_PBR.get(
            gen_kind,
            ((0.5, 0.5, 0.5, 1.0), 0.85, 0.0),
        )
        shader.inputs["Base Color"].default_value = base_rgba
        shader.inputs["Specular IOR Level"].default_value = 0.5
        shader.inputs["Roughness"].default_value = rough_val
        shader.inputs["Metallic"].default_value = metal_val
        return mat

    tex_node = nodes.new(type="ShaderNodeTexImage")
    tex_node.label = "Main Texture"
    tex_node.location = (-950, 200)
    img = get_or_load_img(texture_name, assets_dir=assets_dir, ignore_flag=ignore_flag, is_data=False)
    tex_node.image = img
    base_color_socket = tex_node.outputs["Color"]

    if _image_has_alpha_cutout(img, texture_name):
        alpha_cutout = nodes.new(type="ShaderNodeMath")
        alpha_cutout.operation = "GREATER_THAN"
        alpha_cutout.label = "Alpha Cutout"
        alpha_cutout.location = (-500, 350)
        alpha_cutout.inputs[1].default_value = ALPHA_CUTOUT_THRESHOLD
        links.new(tex_node.outputs["Alpha"], alpha_cutout.inputs[0])
        links.new(alpha_cutout.outputs["Value"], shader.inputs["Alpha"])

    team_factor_socket = None
    if team_texture_name:
        team_img = get_or_load_img(
            team_texture_name,
            assets_dir=assets_dir,
            ignore_flag=ignore_flag,
            is_data=True,
        )
        if team_img is not None:
            team_node = nodes.new(type="ShaderNodeTexImage")
            team_node.image = team_img
            team_node.label = "Team Decal"
            team_node.location = (-950, -150)

            team_sep = nodes.new(type="ShaderNodeSeparateColor")
            team_sep.label = "Separate Team Mask"
            team_sep.location = (-730, -150)
            links.new(team_node.outputs["Color"], team_sep.inputs["Color"])

            max_rg = nodes.new(type="ShaderNodeMath")
            max_rg.operation = "MAXIMUM"
            max_rg.location = (-540, -120)
            links.new(team_sep.outputs["Red"], max_rg.inputs[0])
            links.new(team_sep.outputs["Green"], max_rg.inputs[1])

            team_factor = nodes.new(type="ShaderNodeMath")
            team_factor.operation = "MAXIMUM"
            team_factor.label = "Team Factor"
            team_factor.location = (-360, -150)
            links.new(max_rg.outputs["Value"], team_factor.inputs[0])
            links.new(team_sep.outputs["Blue"], team_factor.inputs[1])
            team_factor_socket = team_factor.outputs["Value"]

            rgb_team = nodes.new(type="ShaderNodeRGB")
            rgb_team.label = "Team Color"
            rgb_team.outputs[0].default_value = team_rgba
            rgb_team.location = (-540, 40)

            mix_team = nodes.new(type="ShaderNodeMix")
            mix_team.data_type = "RGBA"
            mix_team.blend_type = "MIX"
            mix_team.label = "Team Mix"
            mix_team.location = (-160, 180)
            links.new(team_factor_socket, mix_team.inputs["Factor"])
            links.new(base_color_socket, mix_team.inputs["A"])
            links.new(rgb_team.outputs[0], mix_team.inputs["B"])
            base_color_socket = mix_team.outputs["Result"]

    resolved_orm = find_orm_texture_name(assets_dir, texture_name, orm_texture_name)
    if resolved_orm:
        orm_img = get_or_load_img(resolved_orm, assets_dir=assets_dir, ignore_flag=ignore_flag, is_data=True)
        if orm_img is not None:
            shader.inputs["Specular IOR Level"].default_value = 0.5

            orm_node = nodes.new(type="ShaderNodeTexImage")
            orm_node.image = orm_img
            orm_node.label = "ORM Map"
            orm_node.location = (-950, -520)

            orm_sep = nodes.new(type="ShaderNodeSeparateColor")
            orm_sep.label = "Separate ORM"
            orm_sep.location = (-700, -520)
            links.new(orm_node.outputs["Color"], orm_sep.inputs["Color"])

            gltf_out = nodes.new(type="ShaderNodeGroup")
            gltf_out.node_tree = _get_or_create_gltf_occlusion_group()
            gltf_out.label = GLTF_OCCLUSION_GROUP_NAME
            gltf_out.location = (700, -240)
            links.new(orm_sep.outputs["Red"], gltf_out.inputs["Occlusion"])

            mix_ao = nodes.new(type="ShaderNodeMix")
            mix_ao.data_type = "RGBA"
            mix_ao.blend_type = "MULTIPLY"
            mix_ao.label = "AO Multiply"
            mix_ao.location = (40, 180)
            mix_ao.inputs["Factor"].default_value = 1.0
            links.new(base_color_socket, mix_ao.inputs["A"])
            links.new(orm_sep.outputs["Red"], mix_ao.inputs["B"])
            base_color_socket = mix_ao.outputs["Result"]

            if team_factor_socket is not None:
                rough_floor = nodes.new(type="ShaderNodeMath")
                rough_floor.operation = "MAXIMUM"
                rough_floor.label = "Paint Roughness Min"
                rough_floor.location = (-440, -450)
                rough_floor.inputs[1].default_value = TEAM_PAINT_ROUGHNESS_FLOOR
                links.new(orm_sep.outputs["Green"], rough_floor.inputs[0])

                rough_mix = nodes.new(type="ShaderNodeMix")
                rough_mix.data_type = "FLOAT"
                rough_mix.label = "Team Roughness Floor"
                rough_mix.location = (-160, -420)
                links.new(team_factor_socket, rough_mix.inputs["Factor"])
                links.new(orm_sep.outputs["Green"], rough_mix.inputs["A"])
                links.new(rough_floor.outputs["Value"], rough_mix.inputs["B"])
                links.new(rough_mix.outputs["Result"], shader.inputs["Roughness"])

                one_minus_team = nodes.new(type="ShaderNodeMath")
                one_minus_team.operation = "SUBTRACT"
                one_minus_team.label = "Dielectric Team Mask"
                one_minus_team.location = (-440, -640)
                one_minus_team.inputs[0].default_value = 1.0
                links.new(team_factor_socket, one_minus_team.inputs[1])

                metal_mask = nodes.new(type="ShaderNodeMath")
                metal_mask.operation = "MULTIPLY"
                metal_mask.label = "Team Metallic Mask"
                metal_mask.location = (-160, -640)
                links.new(orm_sep.outputs["Blue"], metal_mask.inputs[0])
                links.new(one_minus_team.outputs["Value"], metal_mask.inputs[1])
                links.new(metal_mask.outputs["Value"], shader.inputs["Metallic"])
            else:
                links.new(orm_sep.outputs["Green"], shader.inputs["Roughness"])
                links.new(orm_sep.outputs["Blue"], shader.inputs["Metallic"])
            print(f"[TT] Attached ORM map '{resolved_orm}' to material '{mat_name}'")

    if has_vertex_colors:
        attr_node = nodes.new(type="ShaderNodeAttribute")
        attr_node.attribute_name = "COLOR_0"
        attr_node.label = "Vertex Color"
        attr_node.location = (-160, 360)

        mix_vcol = nodes.new(type="ShaderNodeMix")
        mix_vcol.data_type = "RGBA"
        mix_vcol.blend_type = "MULTIPLY"
        mix_vcol.label = "Vertex Color Multiply"
        mix_vcol.location = (180, 260)
        mix_vcol.inputs["Factor"].default_value = 1.0
        links.new(base_color_socket, mix_vcol.inputs["A"])
        links.new(attr_node.outputs["Color"], mix_vcol.inputs["B"])
        base_color_socket = mix_vcol.outputs["Result"]

    links.new(base_color_socket, shader.inputs["Base Color"])

    resolved_normal = find_normal_texture_name(assets_dir, texture_name, normal_texture_name)
    if resolved_normal:
        normal_img = get_or_load_img(resolved_normal, assets_dir=assets_dir, ignore_flag=ignore_flag, is_data=True)
        if normal_img is not None:
            norm_tex = nodes.new(type="ShaderNodeTexImage")
            norm_tex.image = normal_img
            norm_tex.label = "Normal Map"
            norm_tex.location = (-950, -880)

            norm_map = nodes.new(type="ShaderNodeNormalMap")
            norm_map.space = "TANGENT"
            norm_map.location = (-600, -880)
            links.new(norm_tex.outputs["Color"], norm_map.inputs["Color"])
            links.new(norm_map.outputs["Normal"], shader.inputs["Normal"])
            print(f"[TT] Attached normal map '{resolved_normal}' to material '{mat_name}'")

    resolved_emissive = find_emissive_texture_name(assets_dir, texture_name, emissive_texture_name)
    if resolved_emissive:
        emissive_img = get_or_load_img(
            resolved_emissive,
            assets_dir=assets_dir,
            ignore_flag=ignore_flag,
            is_data=False,
        )
        if emissive_img is not None:
            emis_tex = nodes.new(type="ShaderNodeTexImage")
            emis_tex.image = emissive_img
            emis_tex.label = "Emissive Map"
            emis_tex.location = (-950, -1180)
            links.new(emis_tex.outputs["Color"], shader.inputs["Emission Color"])
            shader.inputs["Emission Strength"].default_value = DEFAULT_EMISSIVE_STRENGTH
            print(f"[TT] Attached emissive map '{resolved_emissive}' to material '{mat_name}'")

    return mat


def _trace_upstream_tex_image(
    socket: bpy.types.NodeSocket,
    *,
    allowed_intermediate_types: Set[str],
    max_depth: int = 5,
) -> Optional[bpy.types.Image]:
    if max_depth <= 0 or not socket.is_linked:
        return None
    from_node = socket.links[0].from_node
    if from_node.type == "TEX_IMAGE" and from_node.image is not None:
        return from_node.image
    if from_node.type not in allowed_intermediate_types:
        return None
    for inp in from_node.inputs:
        if inp.is_linked:
            found = _trace_upstream_tex_image(
                inp,
                allowed_intermediate_types=allowed_intermediate_types,
                max_depth=max_depth - 1,
            )
            if found is not None:
                return found
    return None


def _find_normal_map_image(mat: bpy.types.Material) -> Optional[bpy.types.Image]:
    if not mat or not mat.use_nodes or not mat.node_tree:
        return None
    for node in mat.node_tree.nodes:
        if node.type == "TEX_IMAGE" and node.label == "Normal Map" and node.image is not None:
            return node.image
    for node in mat.node_tree.nodes:
        if node.type == "BSDF_PRINCIPLED" and node.inputs["Normal"].is_linked:
            from_node = node.inputs["Normal"].links[0].from_node
            if from_node.type == "NORMAL_MAP" and from_node.inputs["Color"].is_linked:
                tex_node = from_node.inputs["Color"].links[0].from_node
                if tex_node.type == "TEX_IMAGE" and tex_node.image is not None:
                    return tex_node.image
    return None


def _find_orm_map_image(mat: bpy.types.Material) -> Optional[bpy.types.Image]:
    if not mat or not mat.use_nodes or not mat.node_tree:
        return None
    for node in mat.node_tree.nodes:
        if node.type == "TEX_IMAGE" and node.label == "ORM Map" and node.image is not None:
            return node.image
    for node in mat.node_tree.nodes:
        if node.type == "GROUP" and node.node_tree and node.node_tree.name == GLTF_OCCLUSION_GROUP_NAME:
            occ_input = node.inputs.get("Occlusion")
            if occ_input is not None and occ_input.is_linked:
                found = _trace_upstream_tex_image(
                    occ_input,
                    allowed_intermediate_types={"SEPARATE_COLOR", "SEPXYZ", "SEPRGB"},
                )
                if found is not None:
                    return found
    for node in mat.node_tree.nodes:
        if node.type == "BSDF_PRINCIPLED":
            for sock_name in ("Roughness", "Metallic"):
                sock = node.inputs.get(sock_name)
                if sock is not None and sock.is_linked:
                    src = sock.links[0].from_node
                    if src.type in {"SEPARATE_COLOR", "SEPXYZ", "SEPRGB"}:
                        found = _trace_upstream_tex_image(
                            sock,
                            allowed_intermediate_types={"SEPARATE_COLOR", "SEPXYZ", "SEPRGB"},
                        )
                        if found is not None:
                            return found
    return None


def _find_emissive_map_image(mat: bpy.types.Material) -> Optional[bpy.types.Image]:
    if not mat or not mat.use_nodes or not mat.node_tree:
        return None
    for node in mat.node_tree.nodes:
        if node.type == "TEX_IMAGE" and node.label == "Emissive Map" and node.image is not None:
            return node.image
    for node in mat.node_tree.nodes:
        if node.type == "BSDF_PRINCIPLED":
            emis_sock = node.inputs.get("Emission Color")
            if emis_sock is not None and emis_sock.is_linked:
                found = _trace_upstream_tex_image(
                    emis_sock,
                    allowed_intermediate_types={"MIX", "MIX_RGB", "MATH", "VECT_MATH"},
                )
                if found is not None:
                    return found
    return None


def _resolve_diffuse_texture_name(mat: bpy.types.Material) -> Optional[str]:
    if not mat:
        return None
    tt_tex = mat.get("tt_texture_name")
    if isinstance(tt_tex, str):
        name = tt_tex.strip()
        if name:
            return None if name.startswith("Generator:") else name
    if mat.use_nodes and mat.node_tree:
        img = None
        for node in mat.node_tree.nodes:
            if node.type == "TEX_IMAGE" and node.label == "Main Texture" and node.image is not None:
                img = node.image
                break
        if img is None:
            for node in mat.node_tree.nodes:
                if node.type == "BSDF_PRINCIPLED" and node.inputs["Base Color"].is_linked:
                    src = node.inputs["Base Color"].links[0].from_node
                    if src.type == "TEX_IMAGE" and src.image is not None:
                        img = src.image
                        break
        if img is not None:
            base = os.path.splitext(clean_blender_name(img.name))[0].strip()
            if base and not base.startswith("Generator:"):
                return base
    return None


def _resolve_normal_export_dir(directory: str) -> str:
    abs_dir = os.path.abspath(directory)
    base = os.path.basename(abs_dir).lower()
    if base == "models":
        return abs_dir
    if base == "assets":
        return os.path.join(abs_dir, "textures", "models")
    sub_assets = os.path.join(abs_dir, "assets")
    if os.path.isdir(sub_assets):
        return os.path.join(sub_assets, "textures", "models")
    return abs_dir


def _save_image_png(img: bpy.types.Image, target_path: str, *, is_data: bool) -> None:
    """Save an image to PNG without mutating colorspace_settings on unsaved GENERATED buffers."""
    target_cs = "Non-Color" if is_data else "sRGB"
    prev_format = img.file_format
    try:
        if img.colorspace_settings.name == target_cs:
            img.file_format = "PNG"
            img.save(filepath=target_path, save_copy=True)
        else:
            w, h = img.size[0], img.size[1]
            has_alpha = img.channels == 4
            tmp_img = bpy.data.images.new(
                "__tt_map_export",
                width=w,
                height=h,
                alpha=has_alpha,
                float_buffer=img.is_float,
            )
            try:
                tmp_img.colorspace_settings.name = target_cs
                tmp_img.pixels.foreach_set(img.pixels[:])
                tmp_img.file_format = "PNG"
                tmp_img.save(filepath=target_path, save_copy=True)
            finally:
                bpy.data.images.remove(tmp_img)
    finally:
        img.file_format = prev_format


class ExportTTNormalMaps(bpy.types.Operator):
    bl_idname = "export_scene.tt_normal_maps"
    bl_label = "Export TT PBR Maps"
    bl_description = (
        "Export Normal (*_normal.png), ORM (*_orm.png), and Emissive (*_emissive.png) maps "
        "to assets/textures/models/ without modifying geometry.xml"
    )
    directory: bpy.props.StringProperty(subtype="DIR_PATH")
    selected_only: bpy.props.BoolProperty(name="Selected Objects Only", default=False)
    overwrite: bpy.props.BoolProperty(name="Overwrite Existing", default=True)
    export_normals: bpy.props.BoolProperty(name="Export Normal Maps (*_normal.png)", default=True)
    export_orm: bpy.props.BoolProperty(name="Export ORM Maps (*_orm.png)", default=True)
    export_emissive: bpy.props.BoolProperty(name="Export Emissive Maps (*_emissive.png)", default=True)

    def invoke(self, context, event):
        context.window_manager.fileselect_add(self)
        return {"RUNNING_MODAL"}

    def execute(self, context):
        out_dir = _resolve_normal_export_dir(self.directory)
        os.makedirs(out_dir, exist_ok=True)
        objects = context.selected_objects if self.selected_only else context.scene.objects
        seen_mats: List[bpy.types.Material] = []
        seen_mat_ptrs: Set[int] = set()
        for obj in objects:
            if obj.type != "MESH":
                continue
            for mat in obj.data.materials:
                if mat and mat.as_pointer() not in seen_mat_ptrs:
                    seen_mat_ptrs.add(mat.as_pointer())
                    seen_mats.append(mat)

        exported_paths: Set[str] = set()
        for mat in seen_mats:
            diffuse_name = _resolve_diffuse_texture_name(mat)
            if not diffuse_name:
                continue
            candidates: List[Tuple[str, Optional[bpy.types.Image], bool]] = []
            if self.export_normals:
                candidates.append(("_normal", _find_normal_map_image(mat), True))
            if self.export_orm:
                candidates.append(("_orm", _find_orm_map_image(mat), True))
            if self.export_emissive:
                candidates.append(("_emissive", _find_emissive_map_image(mat), False))

            for suffix, map_img, is_data in candidates:
                if map_img is None or map_img.size[0] == 0 or map_img.size[1] == 0:
                    continue
                base_name = diffuse_name if diffuse_name.endswith(suffix) else f"{diffuse_name}{suffix}"
                target_path = os.path.join(out_dir, f"{base_name}.png")
                if target_path in exported_paths:
                    continue
                if not self.overwrite and os.path.exists(target_path):
                    print(f"[TT] Skipped existing map: '{target_path}'")
                    continue
                _save_image_png(map_img, target_path, is_data=is_data)
                exported_paths.add(target_path)
                print(f"[TT] Exported {suffix.lstrip('_')} map: '{target_path}'")

        self.report({"INFO"}, f"Exported {len(exported_paths)} PBR map(s) to {out_dir}")
        return {"FINISHED"}


def _extract_material_texture_spec(mat: bpy.types.Material) -> Optional[Tuple[str, Optional[str]]]:
    if mat is None:
        return None
    tt_tex = mat.get("tt_texture_name")
    if isinstance(tt_tex, str) and tt_tex.strip():
        tex_name = tt_tex.strip()
    elif isinstance(mat.get("tt_generator"), str) and mat.get("tt_generator").strip():
        tex_name = f"Generator:{mat['tt_generator'].strip()}"
    else:
        tex_name = _resolve_diffuse_texture_name(mat) or ""
    if not tex_name:
        return None
    team_name = mat.get("tt_team_texture_name")
    if isinstance(team_name, str) and team_name.strip():
        return tex_name, team_name.strip()
    if mat.use_nodes and mat.node_tree:
        for node in mat.node_tree.nodes:
            if node.type == "TEX_IMAGE" and node.label == "Team Decal" and node.image is not None:
                t_stem = os.path.splitext(clean_blender_name(node.image.name))[0].strip()
                if t_stem:
                    return tex_name, t_stem
    return tex_name, None

