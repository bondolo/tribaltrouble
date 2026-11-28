from __future__ import annotations
import importlib.util
import os
import sys
import tempfile
import bpy

local_script = os.path.join(os.getcwd(), "tools", "blender", "tt_io.py")
spec = importlib.util.spec_from_file_location("tt_io", local_script)
tt_io = importlib.util.module_from_spec(spec)
sys.modules["tt_io"] = tt_io
spec.loader.exec_module(tt_io)
tt_io.register()


def _save_test_png(path: str, rgba: tuple[float, float, float, float], *, is_data: bool = False) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img = bpy.data.images.new(os.path.basename(path), width=4, height=4, alpha=True)
    img.colorspace_settings.name = 'Non-Color' if is_data else 'sRGB'
    img.pixels.foreach_set(list(rgba) * 16)
    img.file_format = 'PNG'
    img.save(filepath=path, save_copy=True)
    bpy.data.images.remove(img)


def test_manifest_multi_variant_slots() -> None:
    print("\n[TEST] 1. Manifest import & multi-variant material slots...")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    manifest_path = os.path.join(os.getcwd(), "assets", "geometry", "geometry.xml")
    bpy.ops.import_scene.tt_xml(filepath=manifest_path, ignore_missing_assets=False)

    warrior = bpy.data.objects.get("warrior_mesh")
    assert warrior is not None, "warrior_mesh not found after manifest import"
    warrior_texs = [m.get("tt_texture_name") for m in warrior.data.materials if m]
    assert warrior_texs == [
        "viking_warrior_rock",
        "viking_warrior_iron",
        "viking_warrior_rubber",
    ], f"Unexpected warrior material slots: {warrior_texs}"
    for mat in warrior.data.materials:
        main_nodes = [n for n in mat.node_tree.nodes if n.type == 'TEX_IMAGE' and n.label == "Main Texture"]
        assert len(main_nodes) == 1 and main_nodes[0].image is not None, f"Missing Main Texture in {mat.name}"

    native_warrior = bpy.data.objects.get("native_warrior_mesh")
    assert native_warrior is not None, "native_warrior_mesh not found after manifest import"
    native_texs = [m.get("tt_texture_name") for m in native_warrior.data.materials if m]
    assert native_texs == [
        "native_warrior_rock",
        "native_warrior_iron",
        "native_warrior_rubber",
    ], f"Unexpected native warrior material slots: {native_texs}"
    print("[PASS] Multi-variant material slots verified.")


def test_normal_map_auto_discovery_and_nodes() -> None:
    print("\n[TEST] 2. Normal map auto-discovery (_normal and _bump) & node graph...")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    tt_io._texture_cache.clear()

    expected_rgba = (128 / 255.0, 192 / 255.0, 1.0, 1.0)
    with tempfile.TemporaryDirectory() as tmpdir:
        assets_dir = os.path.join(tmpdir, "assets")
        models_dir = os.path.join(assets_dir, "textures", "models")
        _save_test_png(os.path.join(models_dir, "test_prop.png"), (0.5, 0.5, 0.5, 1.0))
        _save_test_png(os.path.join(models_dir, "test_prop_normal.png"), expected_rgba, is_data=True)
        _save_test_png(os.path.join(models_dir, "test_bump_prop.png"), (0.5, 0.5, 0.5, 1.0))
        _save_test_png(os.path.join(models_dir, "test_bump_prop_bump.png"), expected_rgba, is_data=True)

        mat = tt_io.create_material("test_prop", None, None, assets_dir=assets_dir, team_rgba=(1.0, 1.0, 1.0, 1.0))
        nodes = mat.node_tree.nodes
        shader = next(n for n in nodes if n.type == 'BSDF_PRINCIPLED')
        norm_tex = next((n for n in nodes if n.type == 'TEX_IMAGE' and n.label == "Normal Map"), None)
        assert norm_tex is not None and norm_tex.image is not None, "Normal Map TEX_IMAGE node missing"
        assert norm_tex.image.colorspace_settings.name == 'Non-Color', "Normal Map image must be Non-Color"
        assert shader.inputs['Normal'].is_linked, "Principled BSDF Normal input not linked"
        norm_map_node = shader.inputs['Normal'].links[0].from_node
        assert norm_map_node.type == 'NORMAL_MAP' and norm_map_node.space == 'TANGENT', "Expected Tangent Normal Map node"
        assert norm_map_node.inputs['Color'].links[0].from_node == norm_tex, "Normal Map Color not linked from Normal Map texture"
        assert not shader.inputs['Specular IOR Level'].is_linked, "Specular IOR Level must remain unlinked"
        assert shader.inputs['Specular IOR Level'].default_value == 0.0, "Specular IOR Level must stay 0.0"

        bump_mat = tt_io.create_material("test_bump_prop", None, None, assets_dir=assets_dir, team_rgba=(1.0, 1.0, 1.0, 1.0))
        bump_tex = next((n for n in bump_mat.node_tree.nodes if n.type == 'TEX_IMAGE' and n.label == "Normal Map"), None)
        assert bump_tex is not None and bump_tex.image is not None, "_bump fallback normal node missing"
    print("[PASS] Normal map auto-discovery and shader graph verified.")


def test_export_normal_maps_operator() -> None:
    print("\n[TEST] 3. ExportTTNormalMaps operator (labeled, unlabeled, selected_only, overwrite)...")
    bpy.ops.wm.read_factory_settings(use_empty=True)

    target_rgba = (128 / 255.0, 192 / 255.0, 1.0, 1.0)
    alt_rgba = (64 / 255.0, 128 / 255.0, 1.0, 1.0)

    def make_mesh_obj(name: str, mat_name: str, diffuse_name: str, norm_img_name: str, rgba: tuple[float, float, float, float], *, labeled: bool) -> bpy.types.Object:
        mesh = bpy.data.meshes.new(name)
        mesh.from_pydata([(0, 0, 0), (1, 0, 0), (0, 1, 0)], [], [(0, 1, 2)])
        obj = bpy.data.objects.new(name, mesh)
        bpy.context.scene.collection.objects.link(obj)

        mat = bpy.data.materials.new(mat_name)
        mat.use_nodes = True
        nodes, links = mat.node_tree.nodes, mat.node_tree.links
        nodes.clear()
        shader = nodes.new('ShaderNodeBsdfPrincipled')
        out = nodes.new('ShaderNodeOutputMaterial')
        links.new(shader.outputs['BSDF'], out.inputs['Surface'])

        diff_img = bpy.data.images.new(f"{diffuse_name}.png", width=4, height=4, alpha=True)
        diff_node = nodes.new('ShaderNodeTexImage')
        diff_node.image = diff_img
        if labeled:
            mat["tt_texture_name"] = diffuse_name
            diff_node.label = "Main Texture"
        else:
            links.new(diff_node.outputs['Color'], shader.inputs['Base Color'])

        norm_img = bpy.data.images.new(norm_img_name, width=4, height=4, alpha=True)
        norm_img.colorspace_settings.name = 'Non-Color'
        norm_img.pixels.foreach_set(list(rgba) * 16)
        norm_node = nodes.new('ShaderNodeTexImage')
        norm_node.image = norm_img
        if labeled:
            norm_node.label = "Normal Map"
        norm_map = nodes.new('ShaderNodeNormalMap')
        links.new(norm_node.outputs['Color'], norm_map.inputs['Color'])
        links.new(norm_map.outputs['Normal'], shader.inputs['Normal'])
        mesh.materials.append(mat)
        return obj

    obj1 = make_mesh_obj("obj_labeled", "mat_labeled", "labeled_prop", "labeled_norm", target_rgba, labeled=True)
    obj2 = make_mesh_obj("obj_unlabeled", "mat_unlabeled", "unlabeled_prop", "unlabeled_norm", alt_rgba, labeled=False)

    with tempfile.TemporaryDirectory() as tmpdir:
        assets_dir = os.path.join(tmpdir, "assets")
        os.makedirs(assets_dir, exist_ok=True)

        bpy.ops.export_scene.tt_normal_maps(directory=assets_dir)
        out1 = os.path.join(assets_dir, "textures", "models", "labeled_prop_normal.png")
        out2 = os.path.join(assets_dir, "textures", "models", "unlabeled_prop_normal.png")
        assert os.path.exists(out1), f"Missing exported labeled normal map: {out1}"
        assert os.path.exists(out2), f"Missing exported unlabeled normal map: {out2}"
        assert not os.path.exists(os.path.join(assets_dir, "geometry", "geometry.xml")), "geometry.xml must not be created"

        reloaded = bpy.data.images.load(out1)
        reloaded.colorspace_settings.name = 'Non-Color'
        px = list(reloaded.pixels[:4])
        for i in range(3):
            assert abs(px[i] - target_rgba[i]) <= (1.0 / 255.0 + 1e-4), f"Channel {i} mismatch: {px[i]} vs {target_rgba[i]}"
        bpy.data.images.remove(reloaded)

        # Verify overwrite=False preserves existing file
        norm_node_1 = next(n for n in obj1.data.materials[0].node_tree.nodes if n.type == 'TEX_IMAGE' and n.label == "Normal Map")
        norm_node_1.image.pixels.foreach_set([0.0, 0.0, 1.0, 1.0] * 16)
        bpy.ops.export_scene.tt_normal_maps(directory=assets_dir, overwrite=False)
        reloaded2 = bpy.data.images.load(out1)
        reloaded2.colorspace_settings.name = 'Non-Color'
        assert abs(reloaded2.pixels[0] - target_rgba[0]) <= (1.0 / 255.0 + 1e-4), "overwrite=False should keep existing file"
        bpy.data.images.remove(reloaded2)

        # Verify selected_only=True exports only selected objects
        sel_dir = os.path.join(tmpdir, "selected_out", "assets")
        os.makedirs(sel_dir, exist_ok=True)
        bpy.ops.object.select_all(action='DESELECT')
        obj1.select_set(True)
        bpy.ops.export_scene.tt_normal_maps(directory=sel_dir, selected_only=True)
        assert os.path.exists(os.path.join(sel_dir, "textures", "models", "labeled_prop_normal.png"))
        assert not os.path.exists(os.path.join(sel_dir, "textures", "models", "unlabeled_prop_normal.png"))

    print("[PASS] ExportTTNormalMaps operator verified.")


if __name__ == "__main__":
    test_manifest_multi_variant_slots()
    test_normal_map_auto_discovery_and_nodes()
    test_export_normal_maps_operator()
    print("\n[SUCCESS] All normal map tests passed.")
