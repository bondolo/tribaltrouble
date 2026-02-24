
import bpy
import os
import sys
import json
import subprocess

# Find project root (4 levels up from tools/src/test/blender/)
PROJECT_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../../.."))

# Add the directory containing tt_io.py to the BEGINNING of sys.path
local_path = os.path.join(PROJECT_ROOT, "tools/blender")
sys.path.insert(0, local_path)

# Force reload if already imported
if "tt_io" in sys.modules:
    del sys.modules["tt_io"]

import tt_io
print(f"[DEBUG] Using tt_io from: {tt_io.__file__}")

def run_full_roundtrip():
    print("[TEST] Starting FULL Pipeline Roundtrip...")
    
    # 1. Setup paths
    assets_root = os.path.join(PROJECT_ROOT, "assets")
    manifest_path = os.path.join(assets_root, "geometry", "geometry.xml")
    
    # Target export directory
    export_root = os.path.join(PROJECT_ROOT, "build/export_roundtrip/assets")
    os.makedirs(export_root, exist_ok=True)
    
    # 2. Clear Blender Scene
    bpy.ops.wm.read_factory_settings(use_empty=True)
    
    # 3. Import Everything
    print(f"[TEST] Importing manifest: {manifest_path}")
    tt_io.register()
    
    # Use the operator via bpy.ops
    bpy.ops.import_scene.tt_xml(filepath=manifest_path)
    
    # 4. Export Everything
    print(f"[TEST] Exporting to: {export_root}")
    bpy.ops.export_scene.tt_geometry(directory=export_root)
    
    print(f"[TEST] Roundtrip Complete. Exported assets in: {export_root}/geometry")
    
    # 5. Compare XMLs
    print("[TEST] Verifying Bit-Perfect Synchronization...")
    compare_script = os.path.join(PROJECT_ROOT, "tools/src/test/blender/compare_xml.py")
    
    # Compare geometry.xml
    orig_manifest = manifest_path
    new_manifest = os.path.join(export_root, "geometry", "geometry.xml")
    
    cmd = [sys.executable, compare_script, orig_manifest, new_manifest]
    result = subprocess.run(cmd, capture_output=True, text=True)
    print(result.stdout)
    if result.stderr: print(f"Errors: {result.stderr}")
    
    if result.returncode == 0:
        print("[TEST] SUCCESS: Manifests are bit-perfect!")
    else:
        print("[TEST] FAILURE: Manifests differ.")

if __name__ == "__main__":
    run_full_roundtrip()
