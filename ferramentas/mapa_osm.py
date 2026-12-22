"""Gera app/src/main/assets/mapa/*.bin (ruas, rios e parques) a partir de respostas JSON do Overpass (out tags geom).
Uso: python mapa_osm.py PASTA_COM_JSON PASTA_DE_SAIDA      Dados © colaboradores do OpenStreetMap, ODbL.
Formato: ver MapTiles.kt."""
import glob, json, math, os, struct, sys
SPAN = 0.02
KIND = {'motorway': 0, 'trunk': 0, 'motorway_link': 0, 'trunk_link': 0, 'primary': 1, 'primary_link': 1, 'secondary': 1, 'secondary_link': 1,
        'tertiary': 2, 'tertiary_link': 2, 'unclassified': 3, 'residential': 3, 'living_street': 3, 'pedestrian': 3}
KX = 111195 * math.cos(math.radians(23.65)); KY = 111195

def thin(p, tol):
    """Tira pontos que não mudam o desenho (Douglas-Peucker), tolerância em metros."""
    keep = [False] * len(p); keep[0] = keep[-1] = True; st = [(0, len(p) - 1)]
    while st:
        a, b = st.pop(); ax, ay = p[a][0] * KX, p[a][1] * KY; dx, dy = p[b][0] * KX - ax, p[b][1] * KY - ay; L = math.hypot(dx, dy); best, at = tol, -1
        for i in range(a + 1, b):
            qx, qy = p[i][0] * KX - ax, p[i][1] * KY - ay
            d = abs(dx * qy - dy * qx) / L if L > .01 else math.hypot(qx, qy)
            if d > best: best, at = d, i
        if at > 0: keep[at] = True; st += [(a, at), (at, b)]
    return [q for q, k in zip(p, keep) if k]

def clip_line(p, x0, y0, x1, y1):
    out, cur = [], []
    for (ax, ay), (bx, by) in zip(p, p[1:]):
        t0, t1, dx, dy, ok = 0.0, 1.0, bx - ax, by - ay, True
        for d, q in ((-dx, ax - x0), (dx, x1 - ax), (-dy, ay - y0), (dy, y1 - ay)):
            if d == 0:
                if q < 0: ok = False; break
            else:
                r = q / d
                if d < 0: t0 = max(t0, r)
                else: t1 = min(t1, r)
        if not ok or t0 > t1:
            if len(cur) > 1: out.append(cur)
            cur = []; continue
        a = (ax + t0 * dx, ay + t0 * dy); b = (ax + t1 * dx, ay + t1 * dy)
        if not cur or t0 > 0:
            if len(cur) > 1: out.append(cur)
            cur = [a]
        cur.append(b)
        if t1 < 1: out.append(cur); cur = []
    if len(cur) > 1: out.append(cur)
    return out

def clip_poly(p, x0, y0, x1, y1):
    for ax, lim, up in ((0, x0, 1), (0, x1, 0), (1, y0, 1), (1, y1, 0)):
        ins = (lambda q: q[ax] >= lim) if up else (lambda q: q[ax] <= lim); r = []
        for i in range(len(p)):
            a, b = p[i - 1], p[i]
            if ins(a) != ins(b):
                t = (lim - a[ax]) / (b[ax] - a[ax]); r.append((a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])))
            if ins(b): r.append(b)
        p = r
        if len(p) < 3: return []
    return [p]

def write(path, lat0, lon0, span, shapes):
    names = sorted({n for _, n, _ in shapes if n}); at = {n: i for i, n in enumerate(names)}
    b = bytearray(struct.pack('>IdddH', 0x50524D31, lat0, lon0, span, len(names)))
    for n in names: e = n.encode('utf-8'); b += struct.pack('>H', len(e)) + e
    b += struct.pack('>i', len(shapes))
    for k, n, p in shapes:
        b += struct.pack('>BHH', k, at.get(n, 65535), len(p))
        for x, y in p: b += struct.pack('>HH', *(max(0, min(65535, round((v - o) / span * 65535))) for v, o in ((x, lon0), (y, lat0))))
    open(path, 'wb').write(b)

def rings(el):
    """Contornos externos de uma relação (represas grandes): emenda os pedaços."""
    parts = [[(g['lon'], g['lat']) for g in m['geometry']] for m in el.get('members', []) if m.get('role') != 'inner' and m.get('geometry')]
    out = []
    while parts:
        r = parts.pop()
        while r[0] != r[-1]:
            for i, q in enumerate(parts):
                if q[0] == r[-1]: r = r + q[1:]
                elif q[-1] == r[-1]: r = r + q[::-1][1:]
                else: continue
                parts.pop(i); break
            else: break
        if len(r) > 3: out.append(r)
    return out

def main(src, dst):
    seen, items = set(), []
    for f in glob.glob(os.path.join(src, '*.json')):
        for el in json.load(open(f, encoding='utf-8'))['elements']:
            key = (el['type'], el['id'])
            if key in seen: continue
            seen.add(key); t = el.get('tags', {}); area = t.get('natural') == 'water' or t.get('leisure') == 'park'
            if area:
                k = 10 if t.get('natural') == 'water' else 11
                for r in (rings(el) if el['type'] == 'relation' else [[(g['lon'], g['lat']) for g in el.get('geometry', [])]]):
                    if len(r) > 3: items.append((k, None, thin(r[:-1] if r[0] == r[-1] else r, 3)))
                continue
            k = 9 if 'waterway' in t else KIND.get(t.get('highway'))
            p = [(g['lon'], g['lat']) for g in el.get('geometry', [])]
            if k is not None and len(p) > 1 and t.get('tunnel') != 'yes': items.append((k, t.get('name') if k < 9 else None, thin(p, 1.2)))
    tiles = {}
    for k, n, p in items:
        xs = [q[0] for q in p]; ys = [q[1] for q in p]
        for r in range(math.floor((min(ys) + 90) / SPAN + 1e-9), math.floor((max(ys) + 90) / SPAN + 1e-9) + 1):
            for c in range(math.floor((min(xs) + 180) / SPAN + 1e-9), math.floor((max(xs) + 180) / SPAN + 1e-9) + 1):
                la, lo = r * SPAN - 90, c * SPAN - 180
                for q in (clip_poly if k >= 10 else clip_line)(p, lo, la, lo + SPAN, la + SPAN): tiles.setdefault((r, c), []).append((k, n, q))
    os.makedirs(dst, exist_ok=True); total = 0
    for (r, c), s in tiles.items():
        path = os.path.join(dst, f'{r}_{c}.bin'); write(path, r * SPAN - 90, c * SPAN - 180, SPAN, s); total += os.path.getsize(path)
    big = [(k, None, thin(p, 25)) for k, _, p in items if k <= 1 or k == 10 and len(p) > 12]
    la = min(q[1] for *_, p in items for q in p); lo = min(q[0] for *_, p in items for q in p)
    sp = max(max(q[1] for *_, p in items for q in p) - la, max(q[0] for *_, p in items for q in p) - lo)
    write(os.path.join(dst, 'geral.bin'), la, lo, sp, big)
    print(len(items), 'desenhos em', len(tiles), 'quadros,', total // 1024, 'KB; geral', os.path.getsize(os.path.join(dst, 'geral.bin')) // 1024, 'KB')

if __name__ == '__main__': main(sys.argv[1], sys.argv[2])
