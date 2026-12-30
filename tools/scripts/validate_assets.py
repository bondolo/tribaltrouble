import base64
import json
import os
import re
import struct

LOGICAL_ID_RE = re.compile(r'^[a-z0-9_]+(/[a-z0-9_]+)+$')

BUILD_GENERATED_MODEL_MAPS = frozenset({
    "trees_normal.png",
    "trees_orm.png",
    "viking_trees_normal.png",
    "viking_trees_orm.png",
})


def _validate_extras_namespace(owner_label, extras, errors, *, allow_oddlabs=True):
    if not extras:
        return
    if not isinstance(extras, dict):
        errors.append(f"{owner_label} extras must be an object, got {type(extras).__name__}")
        return
    bad_keys = [k for k in extras.keys() if k != "oddlabs" or not allow_oddlabs]
    if bad_keys:
        errors.append(f"{owner_label} contains un-namespaced or disallowed extras keys: {bad_keys}")


def validate_gltf_file(filepath, models_root):
    """Validate an idiomatic Khronos glTF 2.0 asset (either self-contained .glb or .gltf + .bin)."""
    rel = os.path.relpath(filepath, models_root).replace('\\', '/')
    lower_rel = rel.lower()
    is_glb = lower_rel.endswith('.glb')
    logical_id = rel[:-4] if is_glb else (rel[:-5] if lower_rel.endswith('.gltf') else rel)
    errors = []
    if not LOGICAL_ID_RE.match(logical_id):
        errors.append(f"Invalid logical model ID '{logical_id}'")

    asset_dir = os.path.dirname(os.path.abspath(filepath))
    doc = None
    buffer_lengths = []

    if is_glb:
        with open(filepath, 'rb') as f:
            data = f.read()
        if len(data) < 20:
            errors.append("Truncated GLB header (< 20 bytes)")
            return errors

        magic, version, total_len = struct.unpack_from('<III', data, 0)
        if magic != 0x46546C67:
            errors.append(f"Invalid GLB magic 0x{magic:08x}")
        if version != 2:
            errors.append(f"Unsupported GLB version {version}")
        if total_len != len(data):
            errors.append(f"Declared GLB length {total_len} != actual {len(data)}")

        offset = 12
        bin_len = 0
        while offset + 8 <= len(data):
            clen, ctype = struct.unpack_from('<II', data, offset)
            offset += 8
            if offset + clen > len(data):
                errors.append(f"Chunk at offset {offset} exceeds container length")
                break
            if ctype == 0x4E4F534A:
                try:
                    doc = json.loads(data[offset : offset + clen].decode('utf-8'))
                except Exception as exc:
                    errors.append(f"Malformed JSON chunk: {exc}")
            elif ctype == 0x004E4942:
                bin_len = clen
            offset += clen
        buffer_lengths = [bin_len]
    else:
        try:
            with open(filepath, 'r', encoding='utf-8') as f:
                doc = json.load(f)
        except Exception as exc:
            errors.append(f"Malformed .gltf JSON: {exc}")
            return errors

        for b_idx, buf_def in enumerate(doc.get('buffers', [])):
            uri = buf_def.get('uri')
            declared = int(buf_def.get('byteLength', 0))
            if not uri:
                errors.append(f"buffers[{b_idx}] in .gltf missing external or data URI")
                buffer_lengths.append(0)
            elif uri.startswith('data:'):
                comma = uri.find(',')
                raw = base64.b64decode(uri[comma + 1 :]) if comma >= 0 else b''
                if len(raw) < declared:
                    errors.append(f"buffers[{b_idx}] data URI shorter than byteLength {declared}")
                buffer_lengths.append(len(raw))
            else:
                bin_path = os.path.normpath(os.path.join(asset_dir, uri))
                if not os.path.isfile(bin_path):
                    errors.append(f"buffers[{b_idx}] external binary not found: '{uri}'")
                    buffer_lengths.append(0)
                else:
                    actual_sz = os.path.getsize(bin_path)
                    if actual_sz < declared:
                        errors.append(f"buffers[{b_idx}] '{uri}' size {actual_sz} < declared {declared}")
                    buffer_lengths.append(actual_sz)

    if doc is None:
        errors.append("Missing JSON document")
        return errors

    if not doc.get('meshes'):
        errors.append("glTF defines zero meshes")

    for section, allow_oddlabs in (
        ('scenes', False),
        ('nodes', False),
        ('meshes', False),
        ('skins', False),
        ('materials', True),
        ('animations', True),
    ):
        for idx, item in enumerate(doc.get(section, [])):
            _validate_extras_namespace(f"{section}[{idx}]", item.get('extras'), errors, allow_oddlabs=allow_oddlabs)

    bvs = doc.get('bufferViews', [])
    for idx, bv in enumerate(bvs):
        buf_i = int(bv.get('buffer', 0))
        bv_off = int(bv.get('byteOffset', 0))
        bv_len = int(bv.get('byteLength', 0))
        avail = buffer_lengths[buf_i] if 0 <= buf_i < len(buffer_lengths) else 0
        if bv_off < 0 or bv_len < 0 or bv_off + bv_len > avail:
            errors.append(f"bufferViews[{idx}] [{bv_off}..+{bv_len}] exceeds buffer[{buf_i}] ({avail}B)")

    for idx, img in enumerate(doc.get('images', [])):
        has_bv = 'bufferView' in img
        uri = img.get('uri')
        if has_bv and uri:
            errors.append(f"images[{idx}] defines both bufferView and uri")
        elif has_bv:
            bv_i = int(img['bufferView'])
            if bv_i < 0 or bv_i >= len(bvs):
                errors.append(f"images[{idx}] bufferView {bv_i} out of range")
            if not img.get('mimeType'):
                errors.append(f"images[{idx}] with bufferView missing mimeType")
        elif uri:
            if not uri.startswith('data:'):
                norm_uri = uri.replace('\\', '/')
                if '/build/' in norm_uri or norm_uri.startswith('build/'):
                    errors.append(f"images[{idx}] URI leaks build directory path: '{uri}'")
                resolved_img = os.path.normpath(os.path.join(asset_dir, uri))
                if not os.path.isfile(resolved_img) and os.path.basename(resolved_img) not in BUILD_GENERATED_MODEL_MAPS:
                    errors.append(f"images[{idx}] external URI not found on disk: '{uri}'")
        else:
            errors.append(f"images[{idx}] missing both bufferView and uri")

    nodes = doc.get('nodes', [])
    for s_idx, skin in enumerate(doc.get('skins', [])):
        joints = [int(j) for j in skin.get('joints', [])]
        joint_set = set(joints)
        child_joints = set()
        for j in joints:
            for ch in nodes[j].get('children', []):
                if int(ch) in joint_set:
                    child_joints.add(int(ch))
        root_joints = [j for j in joints if j not in child_joints]
        if len(root_joints) != 1:
            errors.append(f"skins[{s_idx}] must have exactly 1 root joint, found {len(root_joints)}: {root_joints}")

    return errors


validate_glb_file = validate_gltf_file


def run_validation():
    models_dir = os.path.join(os.getcwd(), "assets", "models")
    if not os.path.isdir(models_dir):
        print(f"Models directory not found: {models_dir}")
        return False

    gltf_success_count = 0
    gltf_fail_count = 0

    print("Starting validation of all glTF 2.0 (.glb / .gltf) assets...")
    for root, _, files in os.walk(models_dir):
        for file in sorted(files):
            lower = file.lower()
            if not (lower.endswith(".glb") or lower.endswith(".gltf")):
                continue
            filepath = os.path.join(root, file)
            gltf_errors = validate_gltf_file(filepath, models_dir)
            if gltf_errors:
                for err in gltf_errors:
                    print(f"  [FAIL] {filepath}: {err}")
                gltf_fail_count += 1
            else:
                gltf_success_count += 1

    print(f"\nValidation Complete: {gltf_success_count} Passed, {gltf_fail_count} Failed.")
    return gltf_success_count > 0 and gltf_fail_count == 0


if __name__ == "__main__":
    raise SystemExit(0 if run_validation() else 1)
