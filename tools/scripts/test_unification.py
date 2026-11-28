import xml.etree.ElementTree as ET
import math
import sys

class Vector:
    def __init__(self, x, y, z):
        self.x, self.y, self.z = x, y, z
    def __repr__(self): return f"({self.x:.3f}, {self.y:.3f}, {self.z:.3f})"
    def __add__(self, other): return Vector(self.x + other.x, self.y + other.y, self.z + other.z)
    def __sub__(self, other): return Vector(self.x - other.x, self.y - other.y, self.z - other.z)
    def __truediv__(self, other): return Vector(self.x / other, self.y / other, self.z / other)
    def length(self): return math.sqrt(self.x**2 + self.y**2 + self.z**2)

class Matrix:
    @staticmethod
    def Identity():
        return [[1,0,0,0],[0,1,0,0],[0,0,1,0],[0,0,0,1]]
    @staticmethod
    def Rotation(angle, axis):
        c, s = math.cos(angle), math.sin(angle)
        if axis == 'X': return [[1,0,0,0], [0,c,-s,0], [0,s,c,0], [0,0,0,1]]
        if axis == 'Y': return [[c,0,s,0], [0,1,0,0], [-s,0,c,0], [0,0,0,1]]
        if axis == 'Z': return [[c,-s,0,0], [s,c,0,0], [0,0,1,0], [0,0,0,1]]
    @staticmethod
    def Multiply(A, B):
        C = [[0]*4 for _ in range(4)]
        for i in range(4):
            for j in range(4):
                C[i][j] = sum(A[i][k] * B[k][j] for k in range(4))
        return C
    @staticmethod
    def Apply(M, V):
        return Vector(
            M[0][0]*V.x + M[0][1]*V.y + M[0][2]*V.z + M[0][3],
            M[1][0]*V.x + M[1][1]*V.y + M[1][2]*V.z + M[1][3],
            M[2][0]*V.x + M[2][1]*V.y + M[2][2]*V.z + M[2][3]
        )

def parse_matrix(node):
    m = Matrix.Identity()
    for r in range(4):
        for c in range(4):
            m[c][r] = float(node.get(f'm{r}{c}', 0 if r != c else 1))
    return m

def get_unification_matrix(bind_poses):
    heads = [Matrix.Apply(m, Vector(0,0,0)) for m in bind_poses.values()]
    avg_head = sum(heads, Vector(0,0,0)) / len(heads)
    abs_h = Vector(abs(avg_head.x), abs(avg_head.y), abs(avg_head.z))
    
    unify = Matrix.Identity()
    if abs_h.y > abs_h.z and abs_h.y > abs_h.x:
        print("Detected Y-Up authored model.")
        unify = Matrix.Rotation(math.radians(90), 'X')
    elif abs_h.x > abs_h.z:
        print("Detected X-Up authored model.")
        unify = Matrix.Rotation(math.radians(-90), 'Y')
    
    root_bone = next(iter(bind_poses))
    test_m = Matrix.Multiply(unify, bind_poses[root_bone])
    fwd = Vector(test_m[0][1], test_m[1][1], test_m[2][1])
    angle = math.atan2(fwd.y, fwd.x)
    print(f"Detected rotation offset: {math.degrees(angle):.1f} degrees.")
    rot_corr = Matrix.Rotation(-angle, 'Z')
    return Matrix.Multiply(rot_corr, unify)

def test_warrior():
    skel_path = "assets/geometry/vikings/warrior/warrior_skeleton.xml"
    tree = ET.parse(skel_path)
    bind_poses = {t.get('name'): parse_matrix(t) for t in tree.getroot().find('init_pose').findall('transform')}
    
    unify_m = get_unification_matrix(bind_poses)
    
    print("\nVerifying Head position of 'warrior  Head':")
    head_raw = Matrix.Apply(bind_poses['warrior  Head'], Vector(0,0,0))
    head_unified = Matrix.Apply(unify_m, head_raw)
    print(f"  Raw:     {head_raw}")
    print(f"  Unified: {head_unified}")
    
    if head_unified.z > head_unified.y and head_unified.z > head_unified.x:
        print("\nSUCCESS: Head is at the highest Z coordinate. Model is upright.")
    else:
        print("\nFAILURE: Model is still lying down.")
        sys.exit(1)

if __name__ == "__main__":
    test_warrior()
