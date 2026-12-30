from __future__ import annotations

import importlib.util
import os
import sys
import tempfile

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


def _save_test_png(path: str, rgba: tuple[float, float, float, float], *, is_data: bool = False) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img = bpy.data.images.new(os.path.basename(path), width=4, height=4, alpha=True)
    img.colorspace_settings.name = "Non-Color" if is_data else "sRGB"
    img.pixels.foreach_set(list(rgba) * 16)
    img.file_format = "PNG"
    img.save(filepath=path, save_copy=True)
    bpy.data.images.remove(img)


def test_manifest_variants_and_stage1_material_fixes() -> None:
    print("\n[TEST] 1. Manifest import, multi-variant slots, zero model_tint & cutout rules...")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    tt_io._texture_cache.clear()
    tt_io._alpha_cutout_cache.clear()

    manifest_path = os.path.join(os.getcwd(), "assets", "geometry", "geometry.xml")
    bpy.ops.import_scene.tt_xml(filepath=manifest_path, ignore_missing_assets=False)
    repo_root = os.getcwd()

    warrior = bpy.data.objects.get("warrior_mesh")
    assert warrior is not None, "warrior_mesh not found after manifest import"
    warrior_texs = [m.get("tt_texture_name") for m in warrior.data.materials if m]
    assert warrior_texs == [
        "viking_warrior_rock",
        "viking_warrior_iron",
        "viking_warrior_rubber",
    ], f"Unexpected warrior material slots: {warrior_texs}"
    assert "COLOR_0" not in warrior.data.color_attributes, "Uniform white COLOR_0 must be omitted"

    # Check Stage 1 & 2 rules on warrior material (team mask Non-Color, ORM roughness/metallic masking, DITHERED cutout)
    w_mat = warrior.data.materials[0]
    assert w_mat.surface_render_method == "DITHERED", f"Expected DITHERED, got {w_mat.surface_render_method}"
    assert w_mat.use_backface_culling is True
    team_nodes = [n for n in w_mat.node_tree.nodes if n.type == "TEX_IMAGE" and n.label == "Team Decal"]
    assert len(team_nodes) == 1 and team_nodes[0].image is not None, "Missing Team Decal node"
    assert team_nodes[0].image.colorspace_settings.name == "Non-Color", "Team Decal must be Non-Color"
    orm_nodes = [n for n in w_mat.node_tree.nodes if n.type == "TEX_IMAGE" and n.label == "ORM Map"]
    if os.path.isfile(os.path.join(repo_root, "assets", "textures", "models", "viking_warrior_rock_orm.png")):
        assert len(orm_nodes) == 1 and orm_nodes[0].image is not None, "Missing auto-discovered ORM Map on warrior"
        assert orm_nodes[0].image.colorspace_settings.name == "Non-Color", "ORM Map must be Non-Color"

    # Check oak_flat (<model r="0" g="0" b="0"/> in geometry.xml): must NOT multiply black model_tint into Base Color
    oak_crown = bpy.data.objects.get("oak_flat")
    assert oak_crown is not None, "oak_flat not found"
    assert list(oak_crown["tt_rgb"]) == [0, 0, 0], "Expected preserved tt_rgb metadata [0, 0, 0]"
    oak_mat = oak_crown.data.materials[0]
    assert oak_mat.use_backface_culling is False, "Tree crowns must disable backface culling (doubleSided)"
    multiply_rgbs = [
        n
        for n in oak_mat.node_tree.nodes
        if n.type == "RGB" and tuple(round(c, 3) for c in n.outputs[0].default_value[:3]) == (0.0, 0.0, 0.0)
    ]
    assert not multiply_rgbs, "Retired <model r='0' g='0' b='0'/> clear_color must not be wired into shader graph"
    alpha_gt = [n for n in oak_mat.node_tree.nodes if n.type == "MATH" and n.label == "Alpha Cutout"]
    assert len(alpha_gt) == 1 and alpha_gt[0].operation == "GREATER_THAN", "Expected GREATER_THAN cutout node on crown"

    # Check opaque rock_fragment_1: Alpha must stay unlinked (OPAQUE)
    rock = bpy.data.objects.get("rock_fragment_1")
    assert rock is not None
    rock_bsdf = next(n for n in rock.data.materials[0].node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    assert not rock_bsdf.inputs["Alpha"].is_linked, "Opaque rock_fragment_1 must not wire alpha cutout"

    # Check live emissive auto-discovery on native_chieftain_mesh (native_chieftain_emissive.png)
    native_chief = bpy.data.objects.get("native_chieftain_mesh")
    assert native_chief is not None
    nc_mat = native_chief.data.materials[0]
    nc_bsdf = next(n for n in nc_mat.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    if os.path.isfile(os.path.join(repo_root, "assets", "textures", "models", "native_chieftain_emissive.png")):
        emis_nodes = [n for n in nc_mat.node_tree.nodes if n.type == "TEX_IMAGE" and n.label == "Emissive Map"]
        assert len(emis_nodes) == 1 and emis_nodes[0].image is not None, "Missing Emissive Map on native_chieftain"
        assert emis_nodes[0].image.colorspace_settings.name == "sRGB", "Emissive Map must be sRGB"
        assert abs(nc_bsdf.inputs["Emission Strength"].default_value - 2.0) < 1e-6, "Expected Emission Strength 2.0"

    print("[PASS] Manifest variants, zero model_tint, cutout/opaque split, and live ORM/emissive verified.")


def test_pbr_auto_discovery_and_shader_graph() -> None:
    print("\n[TEST] 2. Normal (_normal/_bump), ORM, Emissive & Team-Mask shader graph...")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    tt_io._texture_cache.clear()
    tt_io._alpha_cutout_cache.clear()

    norm_rgba = (128 / 255.0, 192 / 255.0, 1.0, 1.0)
    orm_rgba = (220 / 255.0, 140 / 255.0, 200 / 255.0, 1.0)
    emis_rgba = (1.0, 0.4, 0.1, 1.0)
    with tempfile.TemporaryDirectory() as tmpdir:
        assets_dir = os.path.join(tmpdir, "assets")
        models_dir = os.path.join(assets_dir, "textures", "models")
        decals_dir = os.path.join(assets_dir, "textures", "teamdecals")
        _save_test_png(os.path.join(models_dir, "test_prop.png"), (0.5, 0.5, 0.5, 0.0))
        _save_test_png(os.path.join(models_dir, "test_prop_normal.png"), norm_rgba, is_data=True)
        _save_test_png(os.path.join(models_dir, "test_prop_orm.png"), orm_rgba, is_data=True)
        _save_test_png(os.path.join(models_dir, "test_prop_emissive.png"), emis_rgba, is_data=False)
        _save_test_png(os.path.join(decals_dir, "test_prop_team.png"), (0.5, 0.5, 0.5, 1.0), is_data=True)

        _save_test_png(os.path.join(models_dir, "test_matte.png"), (0.5, 0.5, 0.5, 1.0))
        _save_test_png(os.path.join(models_dir, "test_matte_bump.png"), norm_rgba, is_data=True)

        mat = tt_io.create_material(
            "test_prop",
            "test_prop_team",
            None,
            assets_dir=assets_dir,
            team_rgba=(1.0, 0.75, 0.0, 1.0),
        )
        nodes = mat.node_tree.nodes
        shader = next(n for n in nodes if n.type == "BSDF_PRINCIPLED")
        assert abs(shader.inputs["Specular IOR Level"].default_value - 0.5) < 1e-6
        assert shader.inputs["Alpha"].is_linked and shader.inputs["Alpha"].links[0].from_node.operation == "GREATER_THAN"
        assert shader.inputs["Roughness"].is_linked and shader.inputs["Roughness"].links[0].from_node.label == "Team Roughness Floor"
        assert shader.inputs["Metallic"].is_linked and shader.inputs["Metallic"].links[0].from_node.label == "Team Metallic Mask"
        assert shader.inputs["Emission Color"].is_linked
        assert abs(shader.inputs["Emission Strength"].default_value - 2.0) < 1e-6
        gltf_occ = next(
            (n for n in nodes if n.type == "GROUP" and n.node_tree and n.node_tree.name == "glTF Material Output"),
            None,
        )
        assert gltf_occ is not None and gltf_occ.inputs["Occlusion"].is_linked, "glTF Material Output Occlusion missing"

        # Matte fallback when _orm is absent: Specular IOR Level == 0.0, Roughness == 1.0, Metallic == 0.0
        bump_mat = tt_io.create_material("test_matte", None, None, assets_dir=assets_dir)
        bump_shader = next(n for n in bump_mat.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
        bump_tex = next((n for n in bump_mat.node_tree.nodes if n.type == "TEX_IMAGE" and n.label == "Normal Map"), None)
        assert bump_tex is not None and bump_tex.image is not None, "_bump fallback normal node missing"
        assert bump_shader.inputs["Specular IOR Level"].default_value == 0.0
        assert bump_shader.inputs["Roughness"].default_value == 1.0
        assert bump_shader.inputs["Metallic"].default_value == 0.0
        assert not bump_shader.inputs["Alpha"].is_linked, "Opaque test_matte must not wire Alpha cutout"

    print("[PASS] Stylized PBR shader graph & matte fallback verified.")


def test_export_pbr_maps_operator() -> None:
    print("\n[TEST] 3. ExportTTNormalMaps operator (_normal, _orm, _emissive, labeled/unlabeled, toggles)...")
    bpy.ops.wm.read_factory_settings(use_empty=True)

    norm_rgba = (128 / 255.0, 192 / 255.0, 1.0, 1.0)
    orm_rgba = (200 / 255.0, 150 / 255.0, 64 / 255.0, 1.0)
    emis_rgba = (220 / 255.0, 90 / 255.0, 30 / 255.0, 1.0)
    alt_norm = (64 / 255.0, 128 / 255.0, 1.0, 1.0)

    def make_pbr_obj(
        name: str,
        diffuse_name: str,
        n_rgba: tuple[float, float, float, float],
        *,
        with_orm_emis: bool,
        labeled: bool,
    ) -> bpy.types.Object:
        mesh = bpy.data.meshes.new(name)
        mesh.from_pydata([(0, 0, 0), (1, 0, 0), (0, 1, 0)], [], [(0, 1, 2)])
        obj = bpy.data.objects.new(name, mesh)
        bpy.context.scene.collection.objects.link(obj)

        mat = bpy.data.materials.new(f"mat_{name}")
        mat.use_nodes = True
        nodes, links = mat.node_tree.nodes, mat.node_tree.links
        nodes.clear()
        shader = nodes.new("ShaderNodeBsdfPrincipled")
        out = nodes.new("ShaderNodeOutputMaterial")
        links.new(shader.outputs["BSDF"], out.inputs["Surface"])

        diff_img = bpy.data.images.new(f"{diffuse_name}.png", width=4, height=4, alpha=True)
        diff_node = nodes.new("ShaderNodeTexImage")
        diff_node.image = diff_img
        if labeled:
            mat["tt_texture_name"] = diffuse_name
            diff_node.label = "Main Texture"
        else:
            links.new(diff_node.outputs["Color"], shader.inputs["Base Color"])

        norm_img = bpy.data.images.new(f"{name}_norm", width=4, height=4, alpha=True)
        norm_img.colorspace_settings.name = "Non-Color"
        norm_img.pixels.foreach_set(list(n_rgba) * 16)
        norm_node = nodes.new("ShaderNodeTexImage")
        norm_node.image = norm_img
        if labeled:
            norm_node.label = "Normal Map"
        norm_map = nodes.new("ShaderNodeNormalMap")
        links.new(norm_node.outputs["Color"], norm_map.inputs["Color"])
        links.new(norm_map.outputs["Normal"], shader.inputs["Normal"])

        if with_orm_emis:
            # Deliberately leave generated ORM in default sRGB to test safe temp-Non-Color copy path
            orm_img = bpy.data.images.new(f"{name}_orm", width=4, height=4, alpha=True)
            orm_img.pixels.foreach_set(list(orm_rgba) * 16)
            orm_node = nodes.new("ShaderNodeTexImage")
            orm_node.image = orm_img
            if labeled:
                orm_node.label = "ORM Map"
            sep = nodes.new("ShaderNodeSeparateColor")
            links.new(orm_node.outputs["Color"], sep.inputs["Color"])
            links.new(sep.outputs["Green"], shader.inputs["Roughness"])
            links.new(sep.outputs["Blue"], shader.inputs["Metallic"])

            emis_img = bpy.data.images.new(f"{name}_emis", width=4, height=4, alpha=True)
            emis_img.colorspace_settings.name = "sRGB"
            emis_img.pixels.foreach_set(list(emis_rgba) * 16)
            emis_node = nodes.new("ShaderNodeTexImage")
            emis_node.image = emis_img
            if labeled:
                emis_node.label = "Emissive Map"
            links.new(emis_node.outputs["Color"], shader.inputs["Emission Color"])

        mesh.materials.append(mat)
        return obj

    obj1 = make_pbr_obj("obj_labeled", "labeled_prop", norm_rgba, with_orm_emis=True, labeled=True)
    obj2 = make_pbr_obj("obj_unlabeled", "unlabeled_prop", alt_norm, with_orm_emis=True, labeled=False)

    with tempfile.TemporaryDirectory() as tmpdir:
        assets_dir = os.path.join(tmpdir, "assets")
        os.makedirs(assets_dir, exist_ok=True)

        bpy.ops.export_scene.tt_normal_maps(directory=assets_dir)
        models_out = os.path.join(assets_dir, "textures", "models")
        for base, expected_n in (("labeled_prop", norm_rgba), ("unlabeled_prop", alt_norm)):
            p_norm = os.path.join(models_out, f"{base}_normal.png")
            p_orm = os.path.join(models_out, f"{base}_orm.png")
            p_emis = os.path.join(models_out, f"{base}_emissive.png")
            assert os.path.exists(p_norm), f"Missing {p_norm}"
            assert os.path.exists(p_orm), f"Missing {p_orm}"
            assert os.path.exists(p_emis), f"Missing {p_emis}"

            for path, expected, cs in (
                (p_norm, expected_n, "Non-Color"),
                (p_orm, orm_rgba, "Non-Color"),
                (p_emis, emis_rgba, "sRGB"),
            ):
                reloaded = bpy.data.images.load(path)
                reloaded.colorspace_settings.name = cs
                px = list(reloaded.pixels[:4])
                for ch in range(3):
                    assert abs(px[ch] - expected[ch]) <= (1.0 / 255.0 + 1e-4), (
                        f"{os.path.basename(path)} ch {ch}: {px[ch]} vs {expected[ch]}"
                    )
                bpy.data.images.remove(reloaded)

        assert not os.path.exists(os.path.join(assets_dir, "geometry", "geometry.xml"))

        # Verify overwrite=False preserves existing file
        norm_node_1 = next(
            n for n in obj1.data.materials[0].node_tree.nodes if n.type == "TEX_IMAGE" and n.label == "Normal Map"
        )
        norm_node_1.image.pixels.foreach_set([0.0, 0.0, 1.0, 1.0] * 16)
        bpy.ops.export_scene.tt_normal_maps(directory=assets_dir, overwrite=False)
        reloaded2 = bpy.data.images.load(os.path.join(models_out, "labeled_prop_normal.png"))
        reloaded2.colorspace_settings.name = "Non-Color"
        assert abs(reloaded2.pixels[0] - norm_rgba[0]) <= (1.0 / 255.0 + 1e-4), "overwrite=False must keep existing file"
        bpy.data.images.remove(reloaded2)

        # Verify selected_only=True and per-map toggle filtering (ORM only)
        sel_dir = os.path.join(tmpdir, "selected_out", "assets")
        os.makedirs(sel_dir, exist_ok=True)
        bpy.ops.object.select_all(action="DESELECT")
        obj1.select_set(True)
        bpy.ops.export_scene.tt_normal_maps(
            directory=sel_dir,
            selected_only=True,
            export_normals=False,
            export_orm=True,
            export_emissive=False,
        )
        sel_models = os.path.join(sel_dir, "textures", "models")
        assert os.path.exists(os.path.join(sel_models, "labeled_prop_orm.png"))
        assert not os.path.exists(os.path.join(sel_models, "labeled_prop_normal.png"))
        assert not os.path.exists(os.path.join(sel_models, "labeled_prop_emissive.png"))
        assert not os.path.exists(os.path.join(sel_models, "unlabeled_prop_orm.png"))

        # Verify non-white COLOR_0 preservation on synthetic mesh XML
        vcol_xml = os.path.join(tmpdir, "colored_mesh.xml")
        with open(vcol_xml, "w", encoding="utf-8") as f:
            f.write(
                """<mesh>
  <polygons>
    <polygon>
      <vertex x="0" y="0" z="0" r="0.5" g="0.75" b="1" a="1" nx="0" ny="0" nz="1" u="0" v="0"><skin bone="b" weight="1"/></vertex>
      <vertex x="1" y="0" z="0" r="1" g="1" b="1" a="1" nx="0" ny="0" nz="1" u="1" v="0"><skin bone="b" weight="1"/></vertex>
      <vertex x="0" y="1" z="0" r="1" g="1" b="1" a="1" nx="0" ny="0" nz="1" u="0" v="1"><skin bone="b" weight="1"/></vertex>
    </polygon>
  </polygons>
</mesh>"""
            )
        vcol_obj = tt_io.import_mesh(vcol_xml)
        assert "COLOR_0" in vcol_obj.data.color_attributes, "Non-white vertex colors must create COLOR_0"

    print("[PASS] ExportTTNormalMaps (_normal, _orm, _emissive) & COLOR_0 handling verified.")


if __name__ == "__main__":
    test_manifest_variants_and_stage1_material_fixes()
    test_pbr_auto_discovery_and_shader_graph()
    test_export_pbr_maps_operator()
    print("\n[SUCCESS] All Stage 1 & 2 PBR material tests passed.")
