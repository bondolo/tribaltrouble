import bpy
import sys
import os
import importlib.util

# Force load local tt_io.py to avoid collisions with installed addons
module_name = "tt_io"
file_path = os.path.join(os.getcwd(), "tools", "blender", "tt_io.py")
spec = importlib.util.spec_from_file_location(module_name, file_path)
tt_io = importlib.util.module_from_spec(spec)
sys.modules[module_name] = tt_io
spec.loader.exec_module(tt_io)

from mathutils import Matrix

def test_roundtrip():
    print("\n[TEST] Starting Blender Round-trip Test (Forced Local)...")
    
    bpy.ops.wm.read_factory_settings(use_empty=True)
    
    project_root = os.getcwd()
    assets_dir = os.path.join(project_root, "assets")
    skel_path = os.path.join(assets_dir, "geometry", "vikings", "warrior", "warrior_skeleton.xml")
    
    import xml.etree.ElementTree as ET
    temp_tree = ET.parse(skel_path)
    temp_poses = {t.get('name'): tt_io.parse_matrix(t, 1.0) for t in temp_tree.getroot().find('init_pose').findall('transform')}
    unify_m = tt_io.get_unification_matrix(temp_poses)
    
    arm_obj = tt_io.import_skeleton(skel_path, scale=1.0, unify_m=unify_m)
    
    head_bone = arm_obj.data.bones.get("warrior  Head")
    head_pos = head_bone.head_local
    print(f"[INFO] Head position: {head_pos}")
    
    if head_pos.z > head_pos.y:
        print("[PASS] Model is upright.")
    else:
        print("[FAIL] Model is not upright.")
        sys.exit(1)

    temp_export = os.path.join(project_root, "tools", "scripts", "warrior_skeleton_test.xml")
    tt_io.export_skeleton(arm_obj, temp_export, scale=1.0)
    
    bpy.ops.object.select_all(action='SELECT')
    bpy.ops.object.delete()
    
    arm_obj_v2 = tt_io.import_skeleton(temp_export, scale=1.0, unify_m=Matrix.Identity(4))
    head_pos_v2 = arm_obj_v2.data.bones.get("warrior  Head").head_local
    
    if (head_pos - head_pos_v2).length < 1e-5:
        print("[PASS] Round-trip idempotent.")
    else:
        print("[FAIL] Drift detected.")
        sys.exit(1)

    # Clean up
    if os.path.exists(temp_export): os.remove(temp_export)
    print("[SUCCESS] All tests passed.")

if __name__ == "__main__":
    test_roundtrip()
