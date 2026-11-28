
import xml.etree.ElementTree as ET
import sys


def compare_elements(e1, e2, path="", threshold=1e-5):
    matched = True
    if e1.tag != e2.tag:
        print(f"Tag mismatch at {path}: {e1.tag} != {e2.tag}")
        return False

    # Compare attributes
    attrs1 = e1.attrib
    attrs2 = e2.attrib

    all_keys = set(attrs1.keys()) | set(attrs2.keys())
    for k in all_keys:
        v1 = attrs1.get(k)
        v2 = attrs2.get(k)
        if v1 != v2:
            try:
                f1 = float(v1)
                f2 = float(v2)
                if abs(f1 - f2) > threshold:
                    print(f"Value mismatch at {path}/@{k}: {v1} != {v2} (diff: {abs(f1-f2)})")
                    matched = False
            except (ValueError, TypeError):
                print(f"Attribute mismatch at {path}/@{k}: {v1} != {v2}")
                matched = False

    # Compare text
    t1 = (e1.text or "").strip()
    t2 = (e2.text or "").strip()
    if t1 != t2:
        try:
            f1 = float(t1)
            f2 = float(t2)
            if abs(f1 - f2) > threshold:
                print(f"Text mismatch at {path}: {t1} != {t2} (diff: {abs(f1-f2)})")
                matched = False
        except (ValueError, TypeError):
            print(f"Text mismatch at {path}: {t1} != {t2}")
            matched = False

    # Compare children
    children1 = list(e1)
    children2 = list(e2)

    if len(children1) != len(children2):
        print(f"Child count mismatch at {path}: {len(children1)} != {len(children2)}")
        tags1 = [c.tag for c in children1]
        tags2 = [c.tag for c in children2]
        print(f"  Tags 1: {tags1[:10]}")
        print(f"  Tags 2: {tags2[:10]}")
        return False

    for i, (c1, c2) in enumerate(zip(children1, children2)):
        if not compare_elements(c1, c2, path=f"{path}/{e1.tag}[{i}]", threshold=threshold):
            matched = False

    return matched


if __name__ == "__main__":
    file1 = sys.argv[1]
    file2 = sys.argv[2]
    threshold = 1e-5
    if len(sys.argv) > 3:
        threshold = float(sys.argv[3])

    tree1 = ET.parse(file1)
    tree2 = ET.parse(file2)

    sys.exit(0 if compare_elements(tree1.getroot(), tree2.getroot(), threshold=threshold) else 1)
