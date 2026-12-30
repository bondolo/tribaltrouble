import base64
import json
import os
import re
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET

LOGICAL_ID_RE = re.compile(r'^[a-z0-9_]+(/[a-z0-9_]+)+$')

ATTR_ORDER = {
    'sprite': ['name', 'scale'],
    'group': ['name'],
    'model': ['r', 'g', 'b'],
    'texture': ['name', 'team', 'normal'],
    'mesh': ['texture'],
    'vertex': ['x', 'y', 'z', 'r', 'g', 'b', 'a', 'nx', 'ny', 'nz', 'u', 'v', 'u2', 'v2'],
    'skin': ['bone', 'weight'],
    'transform': ['name', 'm00', 'm01', 'm02', 'm03', 'm10', 'm11', 'm12', 'm13', 'm20', 'm21', 'm22', 'm23', 'm30', 'm31', 'm32', 'm33'],
    'bone': ['name', 'parent'],
    'frame': ['index'],
    'animation': ['name', 'wpc', 'type']
}


def check_attribute_order(filepath):
    """Custom check for attribute ordering as standard parsers ignore it."""
    with open(filepath, 'r', encoding='utf-8') as f:
        content = f.read()

    tag_pattern = re.compile(r'<(\w+)\s+([^>]+)>')
    attr_pattern = re.compile(r'(\w+)="[^"]*"')

    errors = []
    for match in tag_pattern.finditer(content):
        tag_name = match.group(1)
        if tag_name not in ATTR_ORDER:
            continue

        expected_order = ATTR_ORDER[tag_name]
        raw_attrs = attr_pattern.findall(match.group(2))
        filtered_expected = [a for a in expected_order if a in raw_attrs]

        if raw_attrs != filtered_expected:
            errors.append(
                f"Tag <{tag_name}> in {filepath}: Attribute order mismatch.\n"
                f"Found: {raw_attrs}\nExpected: {filtered_expected}"
            )

    return errors


def validate_mesh_integrity(filepath):
    """Deep check for vertex weights and normalization."""
    tree = ET.parse(filepath)
    root = tree.getroot()
    errors = []
    v_idx = 0
    polygons = root.find("polygons")
    if polygons is not None:
        for polygon in polygons.findall("polygon"):
            for vertex in polygon.findall("vertex"):
                skins = vertex.findall("skin")
                if not skins:
                    errors.append(f"Vertex {v_idx} has no skin weights.")
                else:
                    total_w = sum(float(s.get("weight", 0)) for s in skins)
                    if abs(total_w - 1.0) > 1e-5:
                        errors.append(f"Vertex {v_idx} weights do not sum to 1.0 (Sum: {total_w})")

                    has_dummy = any(s.get("bone") == "dummy_bone" for s in skins)
                    if len(skins) > 1 and has_dummy:
                        errors.append(f"Vertex {v_idx} mixes 'dummy_bone' with real bones.")
                v_idx += 1
    return errors


def validate_skeleton_integrity(filepath):
    """Check for hierarchy loops and deterministic sorting."""
    tree = ET.parse(filepath)
    root = tree.getroot()
    errors = []
    bones_node = root.find("bones")
    if bones_node is not None:
        bones = bones_node.findall("bone")
        bone_names = [b.get("name") for b in bones]

        if bone_names != sorted(bone_names):
            errors.append("Bones are not sorted alphabetically.")

        parent_map = {b.get("name"): b.get("parent") for b in bones}
        for bone in bone_names:
            visited = set()
            curr = bone
            while curr:
                if curr in visited:
                    errors.append(f"Circular dependency detected at bone '{curr}'")
                    break
                visited.add(curr)
                curr = parent_map.get(curr)
                if curr and curr not in parent_map:
                    errors.append(f"Bone '{bone}' has unknown parent '{curr}'")
                    break
    return errors


def validate_animation_integrity(filepath):
    """Check for frame continuity and strict ordering."""
    tree = ET.parse(filepath)
    root = tree.getroot()
    errors = []
    frames = root.findall("frame")
    indices = [int(f.get("index")) for f in frames]
    if indices != sorted(indices):
        errors.append("Animation frames are not in strict numerical order.")
    if len(indices) > 1 and indices != list(range(indices[0], indices[-1] + 1)):
        errors.append("Animation frame sequence has gaps.")
    return errors


def validate_manifest_links(filepath):
    """Ensure all paths in geometry.xml are valid."""
    base_dir = os.path.dirname(filepath)
    tree = ET.parse(filepath)
    root = tree.getroot()
    errors = []

    for node in root.findall(".//skeleton") + root.findall(".//model") + root.findall(".//animation"):
        path = node.text.strip() if node.text else ""
        if path and not os.path.exists(os.path.join(base_dir, path)):
            errors.append(f"Broken link: '{path}' referenced by <{node.tag}>")
    return errors


def validate_file(filepath, schema_path):
    root_tag = ET.parse(filepath).getroot().tag

    try:
        subprocess.run(['xmllint', '--noout', '--valid', filepath], check=True, capture_output=True, text=True)
        subprocess.run(['xmllint', '--noout', '--relaxng', schema_path, filepath], check=True, capture_output=True, text=True)
    except subprocess.CalledProcessError as e:
        print(f"  [FAIL] Schema/DTD: {filepath}\n{e.stderr}")
        return False

    errors = []
    if root_tag == 'mesh':
        errors += validate_mesh_integrity(filepath)
    elif root_tag == 'skeleton':
        errors += validate_skeleton_integrity(filepath)
    elif root_tag == 'animation':
        errors += validate_animation_integrity(filepath)
    elif root_tag == 'geometry':
        errors += validate_manifest_links(filepath)

    errors += check_attribute_order(filepath)

    if errors:
        for err in errors:
            print(f"  [FAIL] {filepath}: {err}")
        return False
    return True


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


def run_validation(*, strict_xml=False):
    assets_dir = os.path.join(os.getcwd(), "assets")
    schemas_dir = os.path.join(assets_dir, "schemas")
    geom_dir = os.path.join(assets_dir, "geometry")
    models_dir = os.path.join(assets_dir, "models")

    xml_success_count = 0
    xml_fail_count = 0
    gltf_success_count = 0
    gltf_fail_count = 0

    if os.path.isdir(geom_dir):
        print("Starting validation of all XML assets...")
        for root, dirs, files in os.walk(geom_dir):
            for file in sorted(files):
                if not file.endswith(".xml"):
                    continue

                filepath = os.path.join(root, file)
                try:
                    tree = ET.parse(filepath)
                    root_tag = tree.getroot().tag
                except Exception:
                    print(f"Error parsing {filepath}")
                    xml_fail_count += 1
                    continue

                schema_file = f"{root_tag}.rng"
                schema_path = os.path.join(schemas_dir, schema_file)
                if not os.path.exists(schema_path):
                    print(f"No schema found for {root_tag} in {filepath}")
                    continue

                if validate_file(filepath, schema_path):
                    xml_success_count += 1
                else:
                    xml_fail_count += 1

    if os.path.isdir(models_dir):
        print("Starting validation of all glTF 2.0 (.glb / .gltf) assets...")
        for root, dirs, files in os.walk(models_dir):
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

    total_success = xml_success_count + gltf_success_count
    total_fail = xml_fail_count + gltf_fail_count
    print(
        f"\nValidation Complete: {total_success} Passed, {total_fail} Failed "
        f"(XML: {xml_success_count} passed / {xml_fail_count} failed; "
        f"glTF: {gltf_success_count} passed / {gltf_fail_count} failed)."
    )
    if gltf_fail_count > 0:
        return False
    if strict_xml and xml_fail_count > 0:
        return False
    return True


if __name__ == "__main__":
    raise SystemExit(0 if run_validation(strict_xml="--strict" in sys.argv[1:]) else 1)
