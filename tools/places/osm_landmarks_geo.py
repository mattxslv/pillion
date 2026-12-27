"""Small planar geometry helpers for osm_landmarks.py (local equirectangular metres; fine at property scale)."""
import math

M_PER_DEG = 111_195.0


def _xy(pts, lat0):
    k = math.cos(math.radians(lat0)) * M_PER_DEG
    return [(lo * k, la * M_PER_DEG) for la, lo in pts]


def simplify_ring(pts, tol_m):
    """Douglas-Peucker on a ring (closing point dropped in the result). Keeps >= 3 points when possible."""
    if len(pts) > 1 and pts[0] == pts[-1]:
        pts = pts[:-1]
    n = len(pts)
    if n <= 3 or tol_m <= 0:
        return list(pts)
    xy = _xy(pts, pts[0][0])
    # split the ring at the point farthest from point 0, simplify both halves
    far = max(range(n), key=lambda i: (xy[i][0] - xy[0][0]) ** 2 + (xy[i][1] - xy[0][1]) ** 2)
    keep = [False] * n
    keep[0] = keep[far] = True

    def dp(i, j):
        stack = [(i, j)]
        while stack:
            i, j = stack.pop()
            if j <= i + 1:
                continue
            ax, ay = xy[i]; bx, by = xy[j % n]
            dx, dy = bx - ax, by - ay; L = dx * dx + dy * dy
            best, bi = -1.0, -1
            for k in range(i + 1, j):
                px, py = xy[k]
                if L == 0:
                    d = math.hypot(px - ax, py - ay)
                else:
                    t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / L))
                    d = math.hypot(px - ax - t * dx, py - ay - t * dy)
                if d > best:
                    best, bi = d, k
            if best > tol_m:
                keep[bi] = True
                stack.append((i, bi)); stack.append((bi, j))
    dp(0, far); dp(far, n)
    out = [pts[i] for i in range(n) if keep[i]]
    if len(out) < 3:
        # tiny ring: keep the three points spanning the most area
        out = [pts[0], pts[n // 3], pts[(2 * n) // 3]]
    return out


def ring_area_m2(pts):
    if len(pts) < 3:
        return 0.0
    xy = _xy(pts, pts[0][0])
    s = 0.0
    for i in range(len(xy)):
        x1, y1 = xy[i]; x2, y2 = xy[(i + 1) % len(xy)]
        s += x1 * y2 - x2 * y1
    return abs(s) / 2


def point_in_poly(lat, lon, rings):
    """Even-odd over all rings (outer and inner), so holes are excluded."""
    inside = False
    for _, r in rings:
        n = len(r)
        j = n - 1
        for i in range(n):
            yi, xi = r[i]; yj, xj = r[j]
            if (yi > lat) != (yj > lat):
                x = xi + (lat - yi) * (xj - xi) / (yj - yi)
                if lon < x:
                    inside = not inside
            j = i
    return inside


def dist_to_poly_m(lat, lon, rings):
    """Distance from the point to the nearest outline edge, metres."""
    k = math.cos(math.radians(lat)) * M_PER_DEG
    best = float("inf")
    for _, r in rings:
        n = len(r)
        for i in range(n):
            ay, ax = r[i]; by, bx = r[(i + 1) % n]
            ax, ay, bx, by = (ax - lon) * k, (ay - lat) * M_PER_DEG, (bx - lon) * k, (by - lat) * M_PER_DEG
            dx, dy = bx - ax, by - ay; L = dx * dx + dy * dy
            t = 0.0 if L == 0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / L))
            d = math.hypot(ax + t * dx, ay + t * dy)
            if d < best:
                best = d
    return best


def rep_point(rings):
    """A point inside the polygon: the area centroid of the largest outer ring when inside, otherwise the middle
    of the widest inside stretch of the horizontal line through that centroid (or through the ring's middle)."""
    outers = [r for o, r in rings if o]
    big = max(outers, key=ring_area_m2)
    xy = big
    a = cx = cy = 0.0
    y0, x0 = xy[0]
    for i in range(len(xy)):
        y1, x1 = xy[i][0] - y0, xy[i][1] - x0
        y2, x2 = xy[(i + 1) % len(xy)][0] - y0, xy[(i + 1) % len(xy)][1] - x0
        c = x1 * y2 - x2 * y1
        a += c; cx += (x1 + x2) * c; cy += (y1 + y2) * c
    if abs(a) > 1e-14:
        clat, clon = y0 + cy / (3 * a), x0 + cx / (3 * a)
    else:
        clat = sum(p[0] for p in big) / len(big); clon = sum(p[1] for p in big) / len(big)
    if point_in_poly(clat, clon, rings):
        return (clat, clon)
    lats = sorted(p[0] for p in big)
    for lat in (clat, (lats[0] + lats[-1]) / 2, lats[len(lats) // 3], lats[(2 * len(lats)) // 3]):
        xs = []
        for _, r in rings:
            n = len(r)
            for i in range(n):
                (ya, xa), (yb, xb) = r[i], r[(i + 1) % n]
                if (ya > lat) != (yb > lat):
                    xs.append(xa + (lat - ya) * (xb - xa) / (yb - ya))
        xs.sort()
        best = None
        for i in range(0, len(xs) - 1, 2):
            if best is None or xs[i + 1] - xs[i] > best[1] - best[0]:
                best = (xs[i], xs[i + 1])
        if best:
            return (lat, (best[0] + best[1]) / 2)
    return (clat, clon)


class Grid:
    """Bucket grid of item boxes (degrees)."""

    def __init__(self, cell):
        self.c = cell; self.m = {}

    def add_box(self, i, y0, x0, y1, x1):
        c = self.c
        for gy in range(math.floor(y0 / c), math.floor(y1 / c) + 1):
            for gx in range(math.floor(x0 / c), math.floor(x1 / c) + 1):
                self.m.setdefault((gy, gx), []).append(i)

    def query(self, y, x):
        return self.m.get((math.floor(y / self.c), math.floor(x / self.c)), ())
