from __future__ import annotations
ADDON_VERSION = "1.0.27"
bl_info = {
    "name": "Tribal Trouble I/O",
    "author": "Tribal Trouble Contributors",
    "version": (1, 0, 27),
    "blender": (4, 5, 0),
    "location": "File > Import/Export > Tribal Trouble (.xml)",
    "description": "Import and Export Tribal Trouble Assets",
    "category": "Import-Export",
}

import bpy
import xml.etree.ElementTree as ET
import os
import json
import traceback
import re
import math
from typing import Optional, Dict, List, Tuple, Any, Set
from mathutils import Matrix, Vector
from bpy_extras.io_utils import ImportHelper, ExportHelper

# --- HELPER FUNCTIONS ---

_texture_cache: Dict[Tuple[str, str], str] = {}

def format_float(v: float) -> str:
    """Enforces 9 significant digits and scrubs numerical noise < 1e-7."""
    if abs(v) < 1e-7: return '0'
    s = "{:.9g}".format(v)
    return s

def find_texture(assets_dir: str, texture_name: str) -> Optional[str]:
    """Search for a texture by name in common asset directories."""
    if not assets_dir or not texture_name or texture_name.startswith("Generator:"): return None
    cache_key = (assets_dir, texture_name)
    if cache_key in _texture_cache: return _texture_cache[cache_key]
    filename = texture_name + ".png"
    for sub in ["textures/models", "textures/teamdecals", "textures", "build/tree_normals"]:
        dir_path = os.path.join(assets_dir, sub)
        if not os.path.exists(dir_path): continue
        try:
            for f in os.listdir(dir_path):
                if f.lower() == filename.lower():
                    res = os.path.join(dir_path, f); _texture_cache[cache_key] = res
                    return res
        except: continue
    return None

def find_normal_texture_name(assets_dir: str, texture_name: str, explicit_normal: Optional[str] = None) -> Optional[str]:
    """Resolve an explicit normal texture or auto-discover <texture_name>_normal / _bump."""
    if explicit_normal:
        return explicit_normal
    if not texture_name or texture_name.startswith("Generator:") or not assets_dir:
        return None
    for suffix in ("_normal", "_bump"):
        candidate = f"{texture_name}{suffix}"
        if find_texture(assets_dir, candidate):
            return candidate
    return None

def clean_blender_name(name: str) -> str:
    """Removes Blender's .001 suffixes while preserving Java class paths."""
    return re.sub(r"\.\d{3}$", "", name)

def parse_matrix(node: ET.Element, scale: float = 1.0) -> Matrix:
    """Parses Column-Major attributes (mCR) into a 4x4 matrix."""
    m = Matrix.Identity(4)
    try:
        for r in range(4): # Column
            for c in range(4): # Row
                val = float(node.get(f'm{r}{c}', 0 if r != c else 1))
                if r != 3 or c != 3: val *= scale
                m[c][r] = val
    except (ValueError, TypeError):
        raise AssertionError(f"Invalid matrix in <{node.tag}>")
    return m

# --- DTD AWARE SERIALIZER ---

DTD_ATTR_ORDER: Dict[str, List[str]] = {
    'sprite': ['name', 'scale'], 'group': ['name'], 'model': ['r', 'g', 'b'],
    'texture': ['name', 'team', 'normal'], 'mesh': ['texture'],
    'vertex': ['x', 'y', 'z', 'r', 'g', 'b', 'a', 'nx', 'ny', 'nz', 'u', 'v', 'u2', 'v2'],
    'skin': ['bone', 'weight'],
    'transform': ['name', 'm00', 'm01', 'm02', 'm03', 'm10', 'm11', 'm12', 'm13', 'm20', 'm21', 'm22', 'm23', 'm30', 'm31', 'm32', 'm33'],
    'bone': ['name', 'parent'], 'frame': ['index'], 'animation': ['wpc', 'type']
}
DTD_EMPTY_TAGS: Set[str] = {'texture', 'skin', 'bone', 'transform'}

def tt_serialize_xml(elem: ET.Element, level: int = 0) -> str:
    indent = "\t" * level; tag = elem.tag; attrs = []
    order = DTD_ATTR_ORDER.get(tag, [])
    sorted_keys = [k for k in order if k in elem.attrib] + [k for k in elem.attrib if k not in order]
    for k in sorted_keys: attrs.append(f'{k}="{elem.attrib[k]}"')
    attr_str = " " + " ".join(attrs) if attrs else ""
    if not len(elem) and not elem.text: return f'{indent}<{tag}{attr_str}/>' if tag in DTD_EMPTY_TAGS else f'{indent}<{tag}{attr_str}></{tag}>'
    res = [f'{indent}<{tag}{attr_str}>']
    if elem.text and elem.text.strip(): res[-1] += elem.text.strip()
    for child in elem: res.append(tt_serialize_xml(child, level + 1))
    if len(elem): res.append(f'{indent}</{tag}>')
    else: res[-1] += f'</{tag}>'
    return "\n".join(res) if len(elem) else res[0]

def write_xml(root: ET.Element, filepath: str) -> None:
    os.makedirs(os.path.dirname(filepath), exist_ok=True)
    with open(filepath, 'w', encoding='utf-8') as f:
        f.write('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n\n')
        f.write(get_dtd(root.tag) + '\n\n')
        f.write(tt_serialize_xml(root))

def get_dtd(tag: str) -> str:
    if tag == 'geometry': return """<!DOCTYPE geometry [
	<!ELEMENT geometry  (group+)>
	<!ELEMENT group	 (sprite*)*>
	<!ELEMENT sprite	(skeleton?, model+, animation*)>
	<!ELEMENT animation (#PCDATA)>
	<!ELEMENT model	 (#PCDATA | texture)*>
	<!ELEMENT skeleton  (#PCDATA)>
	<!ELEMENT texture  EMPTY>
	<!ATTLIST sprite name CDATA #REQUIRED>
	<!ATTLIST sprite scale CDATA #REQUIRED>
	<!ATTLIST group name CDATA #REQUIRED>
	<!ATTLIST model r CDATA #REQUIRED>
	<!ATTLIST model g CDATA #REQUIRED>
	<!ATTLIST model b CDATA #REQUIRED>
	<!ATTLIST animation wpc CDATA #REQUIRED>
	<!ATTLIST animation type CDATA #REQUIRED>
	<!ATTLIST texture name CDATA #REQUIRED>
	<!ATTLIST texture team CDATA #IMPLIED>
	<!ATTLIST texture normal CDATA #IMPLIED>
]>"""
    elif tag == 'mesh': return """<!DOCTYPE mesh [
	<!ELEMENT mesh       (polygons, skeleton?)>
	<!ELEMENT polygons   (polygon+)>
	<!ELEMENT polygon    (vertex, vertex, vertex)>
	<!ELEMENT vertex     (skin+)>
	<!ELEMENT skin        EMPTY>
	<!ELEMENT skeleton   (bones, init_pose)>
	<!ELEMENT bones      (bone+)>
	<!ELEMENT init_pose  (transform+)>
	<!ELEMENT bone        EMPTY>
	<!ELEMENT transform   EMPTY>
	<!ATTLIST mesh texture CDATA #IMPLIED>
	<!ATTLIST vertex x CDATA #REQUIRED>
	<!ATTLIST vertex y CDATA #REQUIRED>
	<!ATTLIST vertex z CDATA #REQUIRED>
	<!ATTLIST vertex r CDATA #REQUIRED>
	<!ATTLIST vertex g CDATA #REQUIRED>
	<!ATTLIST vertex b CDATA #REQUIRED>
	<!ATTLIST vertex a CDATA #REQUIRED>
	<!ATTLIST vertex nx CDATA #REQUIRED>
	<!ATTLIST vertex ny CDATA #REQUIRED>
	<!ATTLIST vertex nz CDATA #REQUIRED>
	<!ATTLIST vertex u CDATA #REQUIRED>
	<!ATTLIST vertex v CDATA #REQUIRED>
	<!ATTLIST vertex u2 CDATA #IMPLIED>
	<!ATTLIST vertex v2 CDATA #IMPLIED>
	<!ATTLIST skin bone CDATA #REQUIRED>
	<!ATTLIST skin weight CDATA #REQUIRED>
	<!ATTLIST transform name CDATA #REQUIRED>
	<!ATTLIST transform m00 CDATA #REQUIRED>
	<!ATTLIST transform m01 CDATA #REQUIRED>
	<!ATTLIST transform m02 CDATA #REQUIRED>
	<!ATTLIST transform m03 CDATA #REQUIRED>
	<!ATTLIST transform m10 CDATA #REQUIRED>
	<!ATTLIST transform m11 CDATA #REQUIRED>
	<!ATTLIST transform m12 CDATA #REQUIRED>
	<!ATTLIST transform m13 CDATA #REQUIRED>
	<!ATTLIST transform m20 CDATA #REQUIRED>
	<!ATTLIST transform m21 CDATA #REQUIRED>
	<!ATTLIST transform m22 CDATA #REQUIRED>
	<!ATTLIST transform m23 CDATA #REQUIRED>
	<!ATTLIST transform m30 CDATA #REQUIRED>
	<!ATTLIST transform m31 CDATA #REQUIRED>
	<!ATTLIST transform m32 CDATA #REQUIRED>
	<!ATTLIST transform m33 CDATA #REQUIRED>
	<!ATTLIST bone name CDATA #REQUIRED>
	<!ATTLIST bone parent CDATA #REQUIRED>
]>"""
    return ""

def get_assets_dir(base_path: str) -> Optional[str]:
    if not base_path: return None
    curr = os.path.abspath(base_path)
    if os.path.isfile(curr): curr = os.path.dirname(curr)
    while True:
        if os.path.basename(curr).lower() == "assets": return curr
        test = os.path.join(curr, "assets"); 
        if os.path.exists(test) and os.path.isdir(test): return test
        parent = os.path.dirname(curr)
        if parent == curr: break
        curr = parent
    return None

# --- IMPORTER ---

def get_or_load_img(name: str, *, assets_dir: str, ignore_flag: bool = False, is_data: bool = False) -> Optional[bpy.types.Image]:
    if not name: return None
    names = [n.strip() for n in name.split(",")]
    for n in names:
        img = bpy.data.images.get(n)
        if img and img.size[0] == 0 and not n.startswith("Generator:"):
            bpy.data.images.remove(img); img = None
        if not img:
            if n.startswith("Generator:"): img = bpy.data.images.new(n, width=1, height=1); img.generated_type = 'BLANK'
            else:
                path = find_texture(assets_dir, n)
                if path:
                    try: 
                        img = bpy.data.images.load(path); img.name = n
                        if img.size[0] == 0: bpy.data.images.remove(img); img = None
                    except Exception as e:
                        if not ignore_flag: raise e
        if img:
            if is_data:
                img.colorspace_settings.name = 'Non-Color'
            return img
    return None

def create_material(texture_name: str, team_texture_name: Optional[str], normal_texture_name: Optional[str], *, assets_dir: str, team_rgba: Tuple[float, float, float, float], model_tint: Tuple[float, float, float, float] = (1.0, 1.0, 1.0, 1.0), ignore_flag: bool = False, has_vertex_colors: bool = True) -> bpy.types.Material:
    mat_name = texture_name + (f"_{team_texture_name}" if team_texture_name else "")
    mat = bpy.data.materials.get(mat_name) or bpy.data.materials.new(name=mat_name); mat.use_nodes = True; mat.blend_method = 'CLIP'; mat.use_backface_culling = True
    mat["tt_texture_name"] = texture_name
    nodes, links = mat.node_tree.nodes, mat.node_tree.links; nodes.clear(); shader = nodes.new(type='ShaderNodeBsdfPrincipled')
    shader.inputs['Specular IOR Level'].default_value = 0.0; shader.inputs['Roughness'].default_value = 1.0; shader.inputs['Metallic'].default_value = 0.0
    output = nodes.new(type='ShaderNodeOutputMaterial'); output.location = (1000, 0); links.new(shader.outputs['BSDF'], output.inputs['Surface'])
    tex_node = nodes.new(type='ShaderNodeTexImage'); tex_node.label = "Main Texture"; tex_node.location = (-900, 0); img = get_or_load_img(texture_name, assets_dir=assets_dir, ignore_flag=ignore_flag)
    tex_node.image = img; final_socket = tex_node.outputs['Color']
    if img: links.new(tex_node.outputs['Alpha'], shader.inputs['Alpha'])
    if team_texture_name:
        team_img = get_or_load_img(team_texture_name, assets_dir=assets_dir, ignore_flag=ignore_flag)
        if team_img:
            team_node = nodes.new(type='ShaderNodeTexImage'); team_node.image, team_node.label = team_img, "Team Decal"; team_node.location = (-900, -300)
            mix_team = nodes.new(type='ShaderNodeMix'); mix_team.data_type = 'RGBA'; mix_team.blend_type = 'MIX'; mix_team.location = (-600, 0)
            rgb_team = nodes.new(type='ShaderNodeRGB'); rgb_team.outputs[0].default_value = team_rgba; rgb_team.location = (-900, -600)
            bw_node = nodes.new(type='ShaderNodeRGBToBW'); bw_node.location = (-750, -300)
            links.new(team_node.outputs['Color'], bw_node.inputs['Color']); links.new(bw_node.outputs['Val'], mix_team.inputs['Factor'])
            links.new(final_socket, mix_team.inputs['A']); links.new(rgb_team.outputs[0], mix_team.inputs['B']); final_socket = mix_team.outputs['Result']
    if model_tint != (1.0, 1.0, 1.0, 1.0):
        mix_tint = nodes.new(type='ShaderNodeMix'); mix_tint.data_type = 'RGBA'; mix_tint.blend_type = 'MULTIPLY'; mix_tint.inputs['Factor'].default_value = 1.0
        rgb_tint = nodes.new(type='ShaderNodeRGB'); rgb_tint.outputs[0].default_value = model_tint; links.new(final_socket, mix_tint.inputs['A']); links.new(rgb_tint.outputs[0], mix_tint.inputs['B']); final_socket = mix_tint.outputs['Result']
    if has_vertex_colors:
        attr_node = nodes.new(type='ShaderNodeAttribute'); attr_node.attribute_name = "COLOR_0"; mix_vcol = nodes.new(type='ShaderNodeMix')
        mix_vcol.data_type = 'RGBA'; mix_vcol.blend_type = 'MULTIPLY'; mix_vcol.inputs['Factor'].default_value = 1.0
        links.new(final_socket, mix_vcol.inputs['A']); links.new(attr_node.outputs['Color'], mix_vcol.inputs['B']); final_socket = mix_vcol.outputs['Result']
    links.new(final_socket, shader.inputs['Base Color'])
    resolved_normal = find_normal_texture_name(assets_dir, texture_name, normal_texture_name)
    if resolved_normal:
        normal_img = get_or_load_img(resolved_normal, assets_dir=assets_dir, ignore_flag=ignore_flag, is_data=True)
        if normal_img:
            norm_tex = nodes.new(type='ShaderNodeTexImage'); norm_tex.image = normal_img; norm_tex.label = "Normal Map"; norm_tex.location = (-900, -900)
            norm_map = nodes.new(type='ShaderNodeNormalMap'); norm_map.space = 'TANGENT'; norm_map.location = (-600, -900)
            links.new(norm_tex.outputs['Color'], norm_map.inputs['Color']); links.new(norm_map.outputs['Normal'], shader.inputs['Normal'])
            print(f"[TT] Attached normal map '{resolved_normal}' to material '{mat_name}'")
    return mat

def import_mesh(filepath: str, *, scale: float = 1.0, collection: Optional[bpy.types.Collection] = None, team_rgba: Tuple[float, float, float, float] = (1.0, 1.0, 1.0, 1.0), assets_dir: Optional[str] = None, ignore_flag: bool = False) -> bpy.types.Object:
    print(f"[TT][v{ADDON_VERSION}] import_mesh('{os.path.basename(filepath)}')")
    tree = ET.parse(filepath); root = tree.getroot(); mesh_name = os.path.splitext(os.path.basename(filepath))[0]
    mesh = bpy.data.meshes.new(name=mesh_name); obj = bpy.data.objects.new(mesh.name, mesh); (collection or bpy.context.collection).objects.link(obj)
    verts, uvs, normals, colors, faces = [], [], [], [], []
    polygons = root.find('polygons')
    if polygons is not None:
        v_idx = 0
        for polygon in polygons.findall('polygon'):
            face_indices = []
            for vertex in polygon.findall('vertex'):
                verts.append(Vector((float(vertex.get('x', 0)), float(vertex.get('y', 0)), float(vertex.get('z', 0)))) * scale)
                uvs.append((float(vertex.get('u', 0)), float(vertex.get('v', 0))))
                normals.append(Vector((float(vertex.get('nx', 0)), float(vertex.get('ny', 0)), float(vertex.get('nz', 1)))))
                colors.append((float(vertex.get('r', 1)), float(vertex.get('g', 1)), float(vertex.get('b', 1)), float(vertex.get('a', 1))))
                face_indices.append(v_idx); v_idx += 1
            faces.append(face_indices)
    mesh.from_pydata(verts, [], faces); mesh.update()
    if uvs:
        uv_l = mesh.uv_layers.new(name="TEXCOORD_0")
        for loop in mesh.loops: uv_l.data[loop.index].uv = uvs[loop.index]
    col_l = mesh.color_attributes.new(name="COLOR_0", type='FLOAT_COLOR', domain='CORNER')
    for loop in mesh.loops: col_l.data[loop.index].color = colors[loop.index]
    mesh.normals_split_custom_set([normals[loop.index] for loop in mesh.loops])
    tex_name = root.get('texture')
    if tex_name:
        obj["tt_texture_attr"] = tex_name; mat = create_material(tex_name, None, None, assets_dir=assets_dir or "", team_rgba=team_rgba, ignore_flag=ignore_flag, has_vertex_colors=True)
        if mat: mesh.materials.append(mat)
    print(f"[TT][v{ADDON_VERSION}] IMPORT SUCCESS: '{obj.name}'")
    return obj

class ImportTT(bpy.types.Operator, ImportHelper):
    bl_idname = "import_scene.tt_xml"; bl_label = "Import TT Assets"; filter_glob: bpy.props.StringProperty(default="*.xml", options={'HIDDEN'}, maxlen=255)
    team_color: bpy.props.EnumProperty(name="Team Color", items=[('GOLD', "Gold", ""), ('BLUE', "Blue", ""), ('RED', "Red", "")])
    ignore_missing_assets: bpy.props.BoolProperty(name="Ignore Missing", default=False); grid_spacing: bpy.props.FloatProperty(name="Spacing", default=20.0)
    def execute(self, context):
        path = self.filepath; assets_dir = get_assets_dir(path)
        if os.path.isdir(path):
            manifest_path = os.path.join(path, "geometry", "geometry.xml")
            if not os.path.exists(manifest_path): manifest_path = os.path.join(path, "geometry.xml")
            path = manifest_path; assets_dir = get_assets_dir(path)
        root = ET.parse(path).getroot(); base_dir = os.path.dirname(path); team_rgba = {'GOLD': (1.0, 0.75, 0.0, 1.0), 'BLUE': (0.0, 0.5, 1.0, 1.0), 'RED': (1.0, 0.0, 0.25, 1.0)}.get(self.team_color, (1,1,1,1))
        if root.tag == 'geometry':
            main_coll = bpy.data.collections.new(os.path.splitext(os.path.basename(path))[0]); bpy.context.scene.collection.children.link(main_coll)
            sprite_idx = 0; grid_size = math.ceil(math.sqrt(len(root.findall(".//sprite"))))
            for group in root.findall('group'):
                g_name = group.get('name'); g_coll = bpy.data.collections.new(g_name); main_coll.children.link(g_coll); g_coll["tt_group_name"] = g_name
                for sprite in group.findall('sprite'):
                    offset = Vector(((sprite_idx % grid_size) * self.grid_spacing, (sprite_idx // grid_size) * self.grid_spacing, 0))
                    self.import_sprite(sprite, base_dir, g_coll, team_rgba, assets_dir or "", offset=offset, ignore_flag=self.ignore_missing_assets)
                    sprite_idx += 1
        elif root.tag == 'mesh': import_mesh(path, team_rgba=team_rgba, assets_dir=assets_dir, ignore_flag=self.ignore_missing_assets)
        return {'FINISHED'}
    def import_sprite(self, node, base_dir, parent_coll, team_rgba, assets_dir, offset, ignore_flag):
        name = node.get('name'); coll = bpy.data.collections.new(name); parent_coll.children.link(coll); scale = float(node.get('scale', 1.0)); coll["tt_sprite_name"], coll["tt_scale"] = name, scale
        for m_node in node.findall('model'):
            m_path = m_node.text.strip() if m_node.text else ""; m_file = os.path.join(base_dir, m_path)
            if os.path.exists(m_file):
                m_obj = import_mesh(m_file, scale=scale, collection=coll, team_rgba=team_rgba, assets_dir=assets_dir, ignore_flag=ignore_flag)
                m_obj["tt_rgb"] = [int(m_node.get('r', '255')), int(m_node.get('g', '255')), int(m_node.get('b', '255'))]; m_obj["tt_path"] = m_path; m_obj.location = offset
                tex_data = [{"name": t.get('name'), "team": t.get('team'), "normal": t.get('normal')} for t in m_node.findall('texture')]
                if tex_data:
                    m_obj.data.materials.clear()
                    tint = (m_obj["tt_rgb"][0]/255, m_obj["tt_rgb"][1]/255, m_obj["tt_rgb"][2]/255, 1.0)
                    has_vcol = len(m_obj.data.color_attributes) > 0
                    for t in tex_data:
                        mat = create_material(t["name"], t["team"], t["normal"], assets_dir=assets_dir, team_rgba=team_rgba, model_tint=tint, ignore_flag=ignore_flag, has_vertex_colors=has_vcol)
                        if mat:
                            m_obj.data.materials.append(mat)

def _find_normal_map_image(mat: bpy.types.Material) -> Optional[bpy.types.Image]:
    if not mat or not mat.use_nodes or not mat.node_tree:
        return None
    for node in mat.node_tree.nodes:
        if node.type == 'TEX_IMAGE' and node.label == "Normal Map" and node.image is not None:
            return node.image
    for node in mat.node_tree.nodes:
        if node.type == 'BSDF_PRINCIPLED' and node.inputs['Normal'].is_linked:
            from_node = node.inputs['Normal'].links[0].from_node
            if from_node.type == 'NORMAL_MAP' and from_node.inputs['Color'].is_linked:
                tex_node = from_node.inputs['Color'].links[0].from_node
                if tex_node.type == 'TEX_IMAGE' and tex_node.image is not None:
                    return tex_node.image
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
            if node.type == 'TEX_IMAGE' and node.label == "Main Texture" and node.image is not None:
                img = node.image
                break
        if img is None:
            for node in mat.node_tree.nodes:
                if node.type == 'BSDF_PRINCIPLED' and node.inputs['Base Color'].is_linked:
                    src = node.inputs['Base Color'].links[0].from_node
                    if src.type == 'TEX_IMAGE' and src.image is not None:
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

class ExportTTNormalMaps(bpy.types.Operator):
    bl_idname = "export_scene.tt_normal_maps"
    bl_label = "Export TT Normal Maps"
    bl_description = "Export Normal Map textures to assets/textures/models/<diffuse>_normal.png without modifying geometry.xml"
    directory: bpy.props.StringProperty(subtype='DIR_PATH')
    selected_only: bpy.props.BoolProperty(name="Selected Objects Only", default=False)
    overwrite: bpy.props.BoolProperty(name="Overwrite Existing", default=True)

    def invoke(self, context, event):
        context.window_manager.fileselect_add(self)
        return {'RUNNING_MODAL'}

    def execute(self, context):
        out_dir = _resolve_normal_export_dir(self.directory)
        os.makedirs(out_dir, exist_ok=True)
        objects = context.selected_objects if self.selected_only else context.scene.objects
        seen_mats: List[bpy.types.Material] = []
        seen_mat_ptrs: Set[int] = set()
        for obj in objects:
            if obj.type != 'MESH':
                continue
            for mat in obj.data.materials:
                if mat and mat.as_pointer() not in seen_mat_ptrs:
                    seen_mat_ptrs.add(mat.as_pointer())
                    seen_mats.append(mat)

        exported_paths: Set[str] = set()
        for mat in seen_mats:
            norm_img = _find_normal_map_image(mat)
            if norm_img is None or norm_img.size[0] == 0 or norm_img.size[1] == 0:
                continue
            diffuse_name = _resolve_diffuse_texture_name(mat)
            if not diffuse_name:
                continue
            base_name = diffuse_name if diffuse_name.endswith("_normal") else f"{diffuse_name}_normal"
            target_path = os.path.join(out_dir, f"{base_name}.png")
            if target_path in exported_paths:
                continue
            if not self.overwrite and os.path.exists(target_path):
                print(f"[TT] Skipped existing normal map: '{target_path}'")
                continue
            prev_format = norm_img.file_format
            try:
                if norm_img.colorspace_settings.name == 'Non-Color':
                    norm_img.file_format = 'PNG'
                    norm_img.save(filepath=target_path, save_copy=True)
                else:
                    w, h = norm_img.size[0], norm_img.size[1]
                    has_alpha = norm_img.channels == 4
                    tmp_img = bpy.data.images.new("__tt_norm_export", width=w, height=h, alpha=has_alpha, float_buffer=norm_img.is_float)
                    try:
                        tmp_img.colorspace_settings.name = 'Non-Color'
                        tmp_img.pixels.foreach_set(norm_img.pixels[:])
                        tmp_img.file_format = 'PNG'
                        tmp_img.save(filepath=target_path, save_copy=True)
                    finally:
                        bpy.data.images.remove(tmp_img)
            finally:
                norm_img.file_format = prev_format
            exported_paths.add(target_path)
            print(f"[TT] Exported normal map: '{target_path}'")

        self.report({'INFO'}, f"Exported {len(exported_paths)} normal map(s) to {out_dir}")
        return {'FINISHED'}

class ExportTTGeometry(bpy.types.Operator):
    bl_idname = "export_scene.tt_geometry"; bl_label = "Export TT Assets"; directory: bpy.props.StringProperty(subtype='DIR_PATH')
    def invoke(self, context, event): context.window_manager.fileselect_add(self); return {'RUNNING_MODAL'}
    def execute(self, context):
        assets_dir = get_assets_dir(self.directory); root = ET.Element('geometry')
        for g_coll in [c for c in bpy.context.scene.collection.children if "tt_group_name" in c]:
            g_elem = ET.SubElement(root, 'group', name=g_coll["tt_group_name"])
            for s_coll in [c for c in g_coll.children if "tt_sprite_name" in c]:
                s_elem = ET.SubElement(g_elem, 'sprite', name=s_coll["tt_sprite_name"]); s_elem.set('scale', format_float(s_coll["tt_scale"]))
                for obj in [o for o in s_coll.objects if o.type == 'MESH']:
                    m_elem = ET.SubElement(s_elem, 'model', r=str(obj["tt_rgb"][0]), g=str(obj["tt_rgb"][1]), b=str(obj["tt_rgb"][2])); m_elem.text = obj["tt_path"]
        write_xml(root, os.path.join(assets_dir, "geometry", "geometry.xml")); return {'FINISHED'}

def menu_func_import(self, context): self.layout.operator(ImportTT.bl_idname, text="Tribal Trouble (.xml)")
def menu_func_export(self, context): self.layout.operator(ExportTTGeometry.bl_idname, text="Tribal Trouble Assets")
def menu_func_export_normals(self, context): self.layout.operator(ExportTTNormalMaps.bl_idname, text="Tribal Trouble Normal Maps (.png)")

def register():
    bpy.utils.register_class(ImportTT); bpy.utils.register_class(ExportTTGeometry); bpy.utils.register_class(ExportTTNormalMaps)
    bpy.types.TOPBAR_MT_file_import.append(menu_func_import); bpy.types.TOPBAR_MT_file_export.append(menu_func_export); bpy.types.TOPBAR_MT_file_export.append(menu_func_export_normals)
    print(f"[TT] Tribal Trouble I/O v{ADDON_VERSION} initialized.")

def unregister():
    bpy.types.TOPBAR_MT_file_export.remove(menu_func_export_normals); bpy.types.TOPBAR_MT_file_export.remove(menu_func_export); bpy.types.TOPBAR_MT_file_import.remove(menu_func_import)
    bpy.utils.unregister_class(ExportTTNormalMaps); bpy.utils.unregister_class(ExportTTGeometry); bpy.utils.unregister_class(ImportTT)

if __name__ == "__main__": register()
