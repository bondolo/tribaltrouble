import bpy
import sys
import os
import importlib.util
import xml.etree.ElementTree as ET
import math
from mathutils import Matrix, Vector

# Force load local tt_io.py
module_name = "tt_io"
file_path = os.path.join(os.getcwd(), "tools", "blender", "tt_io.py")
spec = importlib.util.spec_from_file_location(module_name, file_path)
tt_io = importlib.util.module_from_spec(spec)
sys.modules[module_name] = tt_io
spec.loader.exec_module(tt_io)

def get_bone_positions(arm_obj):
    return {b.name: b.head_local.copy() for b in arm_obj.data.bones}

def test_double_roundtrip():
    print("\n[TEST] Starting Double Round-trip Stability Test...")
    project_root = os.getcwd()
    source_skel = os.path.join(project_root, "assets", "geometry", "vikings", "warrior", "warrior_skeleton.xml")
    export_1 = os.path.join(project_root, "tools", "scripts", "rt_1.xml")
    export_2 = os.path.join(project_root, "tools", "scripts", "rt_2.xml")

    # --- PASS 1: SOURCE -> BLENDER -> EXPORT 1 ---
    bpy.ops.wm.read_factory_settings(use_empty=True)
    temp_tree = ET.parse(source_skel)
    temp_poses = {t.get('name'): tt_io.parse_matrix(t, 1.0) for t in temp_tree.getroot().find('init_pose').findall('transform')}
    unify_m = tt_io.get_unification_matrix(temp_poses)
    
    print(f"[INFO] Pass 1: Normalizing source asset...")
    arm_1 = tt_io.import_skeleton(source_skel, scale=1.0, unify_m=unify_m)
    pos_1 = get_bone_positions(arm_1)
    tt_io.export_skeleton(arm_1, export_1, scale=1.0)

    # --- PASS 2: EXPORT 1 -> BLENDER -> EXPORT 2 ---
    bpy.ops.object.select_all(action='SELECT')
    bpy.ops.object.delete()
    
    print(f"[INFO] Pass 2: Re-importing normalized asset...")
    # Re-import should use Identity unification as data is already normalized
    arm_2 = tt_io.import_skeleton(export_1, scale=1.0, unify_m=Matrix.Identity(4))
    pos_2 = get_bone_positions(arm_2)
    tt_io.export_skeleton(arm_2, export_2, scale=1.0)

    # --- VALIDATION ---
    print("\n[VALIDATION]")
    
    # 1. Check Idempotency (Export 1 vs Export 2)
    with open(export_1, 'r') as f1, open(export_2, 'r') as f2:
        if f1.read() == f2.read():
            print("[PASS] Bit-identical round-trip (Idempotency).")
        else:
            print("[FAIL] Round-trip drift detected between Export 1 and Export 2.")
            sys.exit(1)

    # 2. Check Spatial Integrity (Source relative distances vs Pass 1)
    # We check the distance between root 'warrior Pelvis' and 'warrior  Head'
    def get_raw_pos(name):
        t = next(node for node in temp_tree.getroot().find('init_pose').findall('transform') if node.get('name') == name)
        # Note: 3ds Max XML attributes are Column-Major. m30, m31, m32 is Column 3 (Translation).
        return Vector((float(t.get('m30')), float(t.get('m31')), float(t.get('m32'))))

    raw_dist = (get_raw_pos('warrior Pelvis') - get_raw_pos('warrior  Head')).length
    blender_dist = (pos_1['warrior Pelvis'] - pos_1['warrior  Head']).length
    
    print(f"[INFO] Distance (Pelvis -> Head): Source={raw_dist:.6f}, Blender={blender_dist:.6f}")
    if abs(raw_dist - blender_dist) < 1e-5:
        print("[PASS] Spatial relative offsets preserved.")
    else:
        print("[FAIL] Spatial integrity violation! Distance changed.")
        sys.exit(1)

    # Cleanup
    for f in [export_1, export_2]:
        if os.path.exists(f): os.remove(f)
    print("\n[SUCCESS] Double round-trip verified.")

if __name__ == "__main__":
    test_double_roundtrip()
