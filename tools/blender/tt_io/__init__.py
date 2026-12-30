"""Tribal Trouble Blender 4.5+ I/O add-on package."""

from __future__ import annotations

bl_info = {
    "name": "Tribal Trouble I/O",
    "author": "Tribal Trouble Contributors",
    "version": (2, 2, 0),
    "blender": (4, 5, 0),
    "location": "File > Import/Export > Tribal Trouble (.glb / .gltf / .png)",
    "description": "Import and Export Idiomatic Tribal Trouble glTF 2.0 Assets and Stylized PBR Maps",
    "category": "Import-Export",
}

import bpy

from . import coords, gltf_io, materials
from .coords import (
    ADDON_VERSION,
    _alpha_cutout_cache,
    _texture_cache,
    clean_blender_name,
    get_assets_dir,
)
from .gltf_io import (
    ExportTTGltf,
    ImportTTGltf,
    apply_tt_preview_to_imported_gltf,
    export_sprite_glb,
    export_sprites_to_glb,
)
from .materials import (
    ExportTTNormalMaps,
    create_material,
    find_texture,
)


def menu_func_import(self, context):
    self.layout.operator(ImportTTGltf.bl_idname, text="Tribal Trouble glTF 2.0 (.glb / .gltf)")


def menu_func_export_normals(self, context):
    self.layout.operator(ExportTTGltf.bl_idname, text="Tribal Trouble glTF 2.0 (.glb / .gltf)")
    self.layout.operator(ExportTTNormalMaps.bl_idname, text="Tribal Trouble PBR Maps (.png)")


def register():
    bpy.utils.register_class(ImportTTGltf)
    bpy.utils.register_class(ExportTTGltf)
    bpy.utils.register_class(ExportTTNormalMaps)
    bpy.types.TOPBAR_MT_file_import.append(menu_func_import)
    bpy.types.TOPBAR_MT_file_export.append(menu_func_export_normals)
    print(f"[TT] Tribal Trouble I/O v{ADDON_VERSION} initialized.")


def unregister():
    bpy.types.TOPBAR_MT_file_export.remove(menu_func_export_normals)
    bpy.types.TOPBAR_MT_file_import.remove(menu_func_import)
    bpy.utils.unregister_class(ExportTTNormalMaps)
    bpy.utils.unregister_class(ExportTTGltf)
    bpy.utils.unregister_class(ImportTTGltf)


if __name__ == "__main__":
    register()
