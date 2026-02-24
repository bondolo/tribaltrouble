from __future__ import annotations
import bpy
import sys
import os
import importlib.util

# 1. Path to local dev version
local_script = os.path.join(os.getcwd(), "tools", "blender", "tt_io.py")

# 2. Force inject it as the 'tt_io' module
spec = importlib.util.spec_from_file_location("tt_io", local_script)
tt_io = importlib.util.module_from_spec(spec)
sys.modules["tt_io"] = tt_io
spec.loader.exec_module(tt_io)

# 3. Manually register classes from the INJECTED module
# This ensures operators like bpy.ops.import_scene.tt_xml use the new code.
tt_io.register()

def test_manifest_import():
    print("\n[TEST] Starting Full Manifest Import Test (Forced Local)...")
    
    bpy.ops.wm.read_factory_settings(use_empty=True)
    
    project_root = os.getcwd()
    manifest_path = os.path.join(project_root, "assets", "geometry", "geometry.xml")
    
    try:
        # Firing the operator which now points to v1.0.8 logic
        bpy.ops.import_scene.tt_xml(filepath=manifest_path, ignore_missing_assets=False)
        print("[PASS] Manifest import succeeded.")
    except Exception as e:
        print(f"[FAIL] Manifest import failed: {e}")
        # Print actual error details
        import traceback
        traceback.print_exc()
        sys.exit(1)

    # Verify some objects were created
    if len(bpy.data.objects) > 0:
        print(f"[PASS] Created {len(bpy.data.objects)} objects.")
    else:
        print("[FAIL] No objects created.")
        sys.exit(1)

    print("[SUCCESS] All import tests passed.")

if __name__ == "__main__":
    test_manifest_import()
