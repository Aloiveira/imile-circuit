"""Monta a lista de ruas do app a partir do CNEFE 2022 (IBGE). Uso: python ruas_ibge.py <pasta com ruas.pkl> <pasta de saida>
Só guarda rua, bairro, CEP e faixa de números; nenhum endereço individual nem complemento."""
import sys, os, gzip, pickle, collections, unicodedata, re, shutil
SRC, OUT = sys.argv[1], sys.argv[2]
SMALL = {'de', 'da', 'do', 'dos', 'das', 'e'}
TYPES = {'RUA': 'Rua', 'AVENIDA': 'Avenida', 'TRAVESSA': 'Travessa', 'VIELA': 'Viela', 'ESTRADA': 'Estrada', 'ALAMEDA': 'Alameda', 'PRACA': 'Praça',
         'PASSAGEM': 'Passagem', 'VIA': 'Via', 'BECO': 'Beco', 'LARGO': 'Largo', 'RODOVIA': 'Rodovia', 'LADEIRA': 'Ladeira', 'SERVIDAO': 'Servidão', 'PARQUE': 'Parque'}
plain = lambda s: ''.join(c for c in unicodedata.normalize('NFD', s) if unicodedata.category(c) != 'Mn').lower()
words = lambda s: [w for w in re.split(r'[^a-z0-9]+', plain(s)) if w]
def key(name):
    w = words(name); k = [x for x in w if x not in SMALL] or w
    return ''.join(k)
R = pickle.load(open(f'{SRC}/ruas.pkl', 'rb'))
G = collections.defaultdict(lambda: [0, collections.Counter(), collections.defaultdict(collections.Counter), collections.Counter()])
XY = collections.defaultdict(lambda: [0, 0.0, 0.0])
for (c, tp, ti, nm, loc, cep, num), (n, la, lo) in R.items():
    if n < 1: continue
    if tp not in TYPES or not nm or nm.startswith('SEM DENOM') or not cep.isdigit(): continue
    k = key(f'{ti} {nm}')
    if len(k) < 2: continue
    g = G[(k, c, tp)]; g[0] += n; g[1][' '.join(words(loc))] += n; g[3][f'{ti} {nm}'.strip()] += n
    if num.isdigit() and 0 < int(num) < 100000: g[2][int(cep)][int(num)] += n; v = XY[(k, c, tp, int(cep), int(num))]; v[0] += n; v[1] += la; v[2] += lo
# CEP usado como "não sei" no censo: aparece em muitas ruas espalhadas pela cidade. Sai das ruas que têm outro CEP.
where = collections.defaultdict(lambda: collections.defaultdict(lambda: [0, 0.0, 0.0]))
for (k, c, tp, cep, num), (n, la, lo) in XY.items(): v = where[cep][(k, c, tp)]; v[0] += n; v[1] += la; v[2] += lo
def fake(streets):
    p = [(la / n, lo / n) for n, la, lo in streets.values()]
    if len(p) < 8: return False
    a, b = (sorted(x[i] for x in p)[len(p) // 2] for i in (0, 1))
    return sorted((((x - a) * 111.2) ** 2 + ((y - b) * 101.8) ** 2) ** .5 for x, y in p)[len(p) // 2] > 3      # km
FAKE = {cep for cep, v in where.items() if fake(v)}; print('CEPs falsos', len(FAKE))
for (k, c, tp), g in G.items():
    bad = [x for x in g[2] if x in FAKE]
    if len(bad) < len(g[2]) and sum(sum(g[2][x].values()) for x in bad) * 2 < sum(sum(v.values()) for v in g[2].values()):
        for x in bad: del g[2][x]
        continue
    for x in bad:                                            # sem outro CEP: guarda a posição com CEP 0 (desconhecido)
        for num, n in g[2].pop(x).items():
            g[2][0][num] += n; a = XY[(k, c, tp, 0, num)]; b = XY[(k, c, tp, x, num)]
            for q in range(3): a[q] += b[q]
total = collections.Counter()
for (k, c, tp), g in G.items(): total[(k, c)] += g[0]
TOL = 30      # metros
def points(q, cep, nums, most=14):
    # posições ao longo da rua (número, lat, lon): [most] espaçadas pelos números, para a zona de CEP. O app calcula o resto entre duas delas; onde a numeração é fora de ordem
    # essa conta erra, então entram pontos extras até nenhuma casa conhecida ficar a mais de TOL metros do lugar.
    v = sorted(nums); xy = []
    for x in v:
        n, la, lo = XY[(*q, cep, x)]; xy.append(((la / n + 24) * 1e5, (lo / n + 47) * 1e5))
    keep = set(range(len(v))) if len(v) <= most else {round(i * (len(v) - 1) / (most - 1)) for i in range(most)}
    o = sorted(keep); todo = list(zip(o, o[1:]))
    while todo:
        i, j = todo.pop(); worst = 0; at = None
        for m in range(i + 1, j):
            f = (v[m] - v[i]) / (v[j] - v[i]); y = xy[i][0] + (xy[j][0] - xy[i][0]) * f - xy[m][0]; x = (xy[i][1] + (xy[j][1] - xy[i][1]) * f - xy[m][1]) * .917
            e = y * y + x * x
            if e > worst: worst, at = e, m
        if at is not None and worst ** .5 * 1.112 > TOL: keep.add(at); todo += [(i, at), (at, j)]
    return [(v[i], round(xy[i][0]), round(xy[i][1])) for i in sorted(keep)]
def place(pts, num):
    b = [p for p in pts if p[0] <= num]; a = [p for p in pts if p[0] >= num]
    if not a or not b: return (a or b[::-1])[0][1:]
    (x, la, lo), (y, lb, lc) = b[-1], a[0]; f = 0 if x == y else (num - x) / (y - x); return la + (lb - la) * f, lo + (lc - lo) * f
P = {}
lines = collections.defaultdict(list); kept = {}
nice = lambda s: ' '.join(w.lower() if i and w.lower() in SMALL else w.capitalize() for i, w in enumerate(s.split()))
for (k, c, tp), (n, locs, ceps, names) in G.items():
    if n < max(3, total[(k, c)] * 0.02): continue            # tipo digitado errado no censo
    segs = []; street = sum(sum(v.values()) for v in ceps.values())
    for cep, nums in ceps.items():
        if sum(nums.values()) < max(2, street * 0.01): continue
        for par in (0, 1):
            v = sorted(x for x in nums.elements() if x % 2 == par)
            if v: segs.append((cep, par, v[int(len(v) * .01)], v[-1 - int(len(v) * .01)]))
    kept[(k, c, tp)] = segs; P[(k, c, tp)] = {cep: points((k, c, tp), cep, ceps[cep]) for cep in {x[0] for x in segs}}
    top = '|'.join(l for l, _ in locs.most_common(12) if l)
    lines[re.sub('[^a-z]', '0', k[:2])].append('\t'.join([k, c, TYPES[tp], top, ';'.join(f'{a}{"ip"[1 - p]}{x}-{y}' for a, p, x, y in sorted(segs)), ';'.join(f'{a}:' + ' '.join(f'{x},{y},{z}' for x, y, z in v) for a, v in sorted(P[(k, c, tp)].items())), nice(names.most_common(1)[0][0])]))
def cep_of(segs, num):
    if len({s[0] for s in segs}) == 1: return segs[0][0]
    hit = {s[0] for s in segs if s[1] == num % 2 and s[2] <= num <= s[3]}
    return hit.pop() if len(hit) == 1 else None
shutil.rmtree(OUT, ignore_errors=True); os.makedirs(OUT)
for sh, l in lines.items():
    with open(f'{OUT}/{sh}.bin', 'wb') as f, gzip.GzipFile(fileobj=f, mode='wb', compresslevel=9, mtime=0, filename='') as z: z.write('\n'.join(sorted(l)).encode())
ok = bad = none = 0
for q, g in G.items():
    if q not in kept or not kept[q]: continue
    for cep, nums in g[2].items():
        for num, n in nums.items():
            p = cep_of(kept[q], num); ok += n * (p == cep); bad += n * (p is not None and p != cep); none += n * (p is None)
s = ok + bad + none
amb = collections.Counter(len([1 for t in TYPES if (k, c, t) in kept]) for (k, c) in total)
print('ruas', len(kept), 'arquivos', len(lines), 'MB', round(sum(os.path.getsize(f'{OUT}/{f}') for f in os.listdir(OUT)) / 1e6, 2))
print(f'CEP certo {ok/s:.1%} errado {bad/s:.1%} em branco {none/s:.1%}'); print('tipos por nome', dict(amb))
for k in ('pirajussaravalovelho', 'atucupe', 'saojoao', 'franciscocaminhoa'): print(k, [(q[1], q[2], kept[q][:4]) for q in kept if q[0] == k])
err = []
for q, g in G.items():
    if q not in kept: continue
    for cep, nums in g[2].items():
        if cep in P[q]:
            for num in list(nums)[::7]:
                n, la, lo = XY[(*q, cep, num)]; y, x = place(P[q][cep], num); err.append((((la / n + 24) * 1e5 - y) ** 2 + (((lo / n + 47) * 1e5 - x) * .917) ** 2) ** .5 * 1.112)
err.sort(); print('erro de posicao em metros: metade ate', round(err[len(err) // 2]), '| 90% ate', round(err[int(len(err) * .9)]), '| 95% ate', round(err[int(len(err) * .95)]))
