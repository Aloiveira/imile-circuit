import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.Inflater;

/**
 * Tira de um arquivo do OpenStreetMap (.osm.pbf) só as ruas, rios, água e parques de uma área, no mesmo JSON do Overpass (out tags geom),
 * que mapa_osm.py transforma nos quadros do app. Sem bibliotecas.
 * Uso: java RecortarOsm.java sudeste-latest.osm.pbf saida.json sul oeste norte leste
 */
public class RecortarOsm {
    static final Set<String> ROADS = Set.of("motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "living_street", "pedestrian",
        "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link");
    static double S, W, N, E;

    /** Leitor mínimo de protobuf. */
    static final class P {
        final byte[] b; int i; final int end; int tag;
        P(byte[] b, int i, int end) { this.b = b; this.i = i; this.end = end; }
        boolean next() { if (i >= end) return false; tag = (int) v(); return true; }
        int f() { return tag >>> 3; }
        long v() { long r = 0; int s = 0; while (true) { byte x = b[i++]; r |= (long) (x & 127) << s; if (x >= 0) return r; s += 7; } }
        long z() { long n = v(); return (n >>> 1) ^ -(n & 1); }
        P sub() { int n = (int) v(); P p = new P(b, i, i + n); i += n; return p; }
        void skip() { switch (tag & 7) { case 0: v(); break; case 1: i += 8; break; case 2: int n = (int) v(); i += n; break; case 5: i += 4; break; default: throw new IllegalStateException("protobuf"); } }
        boolean more() { return i < end; }
    }
    static final class Way { long id; long[] refs; Map<String, String> tags; }
    static final class Rel { long id; long[] ids; int[] roles; Map<String, String> tags; }      // só membros que são linhas; papel 1 = interno
    static final class Out { long[] ids = new long[0]; int[] la, lo; List<Way> ways = new ArrayList<>(); List<Rel> rels = new ArrayList<>(); }

    static byte[] blob(byte[] raw) throws Exception {
        P p = new P(raw, 0, raw.length); int size = 0; byte[] out = null;
        while (p.next()) {
            if (p.f() == 2) size = (int) p.v();
            else if (p.f() == 3) { P d = p.sub(); Inflater z = new Inflater(); z.setInput(raw, d.i, d.end - d.i); out = new byte[size]; int n = 0; while (n < size) { int k = z.inflate(out, n, size - n); if (k == 0) throw new IOException("bloco estragado"); n += k; } z.end(); }
            else if (p.f() == 1) { P d = p.sub(); out = Arrays.copyOfRange(raw, d.i, d.end); }
            else p.skip();
        }
        if (out == null) throw new IOException("compactação desconhecida"); return out;
    }

    static boolean area(Map<String, String> t) { return "water".equals(t.get("natural")) || "park".equals(t.get("leisure")); }
    static boolean want(Map<String, String> t) { String w = t.get("waterway"); return ROADS.contains(t.getOrDefault("highway", "")) || "river".equals(w) || "canal".equals(w) || area(t); }

    static Map<String, String> tags(String[] st, P k, P v) {
        if (k == null) return Map.of(); Map<String, String> m = null;
        while (k.more()) { String a = st[(int) k.v()]; String b = st[(int) v.v()]; if (a.equals("highway") || a.equals("waterway") || a.equals("natural") || a.equals("leisure") || a.equals("name") || a.equals("tunnel")) { if (m == null) m = new LinkedHashMap<>(); m.put(a, b); } }
        return m == null ? Map.of() : m;
    }

    /** [members] = null na 1ª volta (pontos e relações); na 2ª, as linhas pedidas pelas relações. */
    static Out block(byte[] raw, Set<Long> members) throws Exception {
        byte[] b = blob(raw); Out o = new Out(); P p = new P(b, 0, b.length); String[] st = null; List<P> groups = new ArrayList<>(); long gran = 100, la0 = 0, lo0 = 0;
        while (p.next()) switch (p.f()) {
            case 1: { P s = p.sub(); List<String> l = new ArrayList<>(); while (s.next()) { P q = s.sub(); l.add(new String(b, q.i, q.end - q.i, StandardCharsets.UTF_8)); } st = l.toArray(new String[0]); break; }
            case 2: groups.add(p.sub()); break; case 17: gran = p.v(); break; case 19: la0 = p.v(); break; case 20: lo0 = p.v(); break; default: p.skip();
        }
        for (P g : groups) while (g.next()) {
            if (g.f() == 2 && members == null) {
                P d = g.sub(), ids = null, la = null, lo = null; while (d.next()) { if (d.f() == 1) ids = d.sub(); else if (d.f() == 8) la = d.sub(); else if (d.f() == 9) lo = d.sub(); else d.skip(); }
                long[] ki = new long[9000]; int[] ka = new int[9000], ko = new int[9000]; int n = 0; long i = 0, a = 0, q = 0;
                while (ids.more()) {
                    i += ids.z(); a += la.z(); q += lo.z(); double y = 1e-9 * (la0 + gran * a), x = 1e-9 * (lo0 + gran * q);
                    if (y < S || y > N || x < W || x > E) continue;
                    if (n == ki.length) { ki = Arrays.copyOf(ki, n * 2); ka = Arrays.copyOf(ka, n * 2); ko = Arrays.copyOf(ko, n * 2); }
                    ki[n] = i; ka[n] = (int) Math.round(y * 1e7); ko[n++] = (int) Math.round(x * 1e7);
                }
                int m = o.ids.length; o.ids = Arrays.copyOf(o.ids, m + n); System.arraycopy(ki, 0, o.ids, m, n);
                o.la = o.la == null ? Arrays.copyOf(ka, n) : join(o.la, ka, n); o.lo = o.lo == null ? Arrays.copyOf(ko, n) : join(o.lo, ko, n);
            } else if (g.f() == 3 && members != null) {
                P d = g.sub(), k = null, v = null, r = null; Way w = new Way(); while (d.next()) { if (d.f() == 1) w.id = d.v(); else if (d.f() == 2) k = d.sub(); else if (d.f() == 3) v = d.sub(); else if (d.f() == 8) r = d.sub(); else d.skip(); }
                w.tags = tags(st, k, v); if (r == null || !(want(w.tags) || members.contains(w.id))) continue;
                long[] l = new long[64]; int n = 0; long x = 0; while (r.more()) { x += r.z(); if (n == l.length) l = Arrays.copyOf(l, n * 2); l[n++] = x; }
                w.refs = Arrays.copyOf(l, n); o.ways.add(w);
            } else if (g.f() == 4 && members == null) {
                P d = g.sub(), k = null, v = null, ro = null, me = null, ty = null; Rel w = new Rel(); while (d.next()) { switch (d.f()) { case 1: w.id = d.v(); break; case 2: k = d.sub(); break; case 3: v = d.sub(); break; case 8: ro = d.sub(); break; case 9: me = d.sub(); break; case 10: ty = d.sub(); break; default: d.skip(); } }
                w.tags = tags(st, k, v); if (me == null || !area(w.tags)) continue;
                List<Long> l = new ArrayList<>(); List<Integer> rr = new ArrayList<>(); long x = 0; while (me.more()) { x += me.z(); long t = ty.v(); String role = st[(int) ro.v()]; if (t == 1) { l.add(x); rr.add(role.equals("inner") ? 1 : 0); } }
                w.ids = l.stream().mapToLong(Long::longValue).toArray(); w.roles = rr.stream().mapToInt(Integer::intValue).toArray(); o.rels.add(w);
            } else g.skip();
        }
        return o;
    }
    static int[] join(int[] a, int[] b, int n) { int[] r = Arrays.copyOf(a, a.length + n); System.arraycopy(b, 0, r, a.length, n); return r; }

    interface Use { void of(Out o); }
    static void read(String file, Set<Long> members, Use use) throws Exception {
        int cpu = Math.max(1, Runtime.getRuntime().availableProcessors() / 2); ExecutorService ex = Executors.newFixedThreadPool(cpu); ArrayDeque<Future<Out>> q = new ArrayDeque<>();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 1 << 20))) {
            while (true) {
                int n; try { n = in.readInt(); } catch (EOFException e) { break; }
                byte[] h = in.readNBytes(n); P p = new P(h, 0, n); String type = ""; int size = 0; while (p.next()) { if (p.f() == 1) { P s = p.sub(); type = new String(h, s.i, s.end - s.i, StandardCharsets.UTF_8); } else if (p.f() == 3) size = (int) p.v(); else p.skip(); }
                byte[] raw = in.readNBytes(size); if (raw.length < size) throw new IOException("arquivo incompleto"); if (!type.equals("OSMData")) continue;
                q.add(ex.submit(() -> block(raw, members))); if (q.size() > cpu * 4) use.of(q.poll().get());
            }
            while (!q.isEmpty()) use.of(q.poll().get());
        } finally { ex.shutdownNow(); }
    }

    static String js(String s) { StringBuilder b = new StringBuilder("\""); for (char c : s.toCharArray()) { if (c == '"' || c == '\\') b.append('\\').append(c); else if (c < 32) b.append(' '); else b.append(c); } return b.append('"').toString(); }
    static long[] ids; static int[] la, lo;
    static String geom(long[] refs) {      // pontos fora da área ficam de fora; a linha continua do lado de dentro
        StringBuilder b = new StringBuilder("["); int n = 0;
        for (long r : refs) { int k = Arrays.binarySearch(ids, r); if (k < 0) continue; if (n++ > 0) b.append(','); b.append(String.format(Locale.US, "{\"lat\":%.7f,\"lon\":%.7f}", la[k] / 1e7, lo[k] / 1e7)); }
        return n < 2 ? null : b.append(']').toString();
    }
    static String tagJs(Map<String, String> t) { StringJoiner j = new StringJoiner(",", "{", "}"); t.forEach((k, v) -> j.add(js(k) + ":" + js(v))); return j.toString(); }

    public static void main(String[] a) throws Exception {
        long t0 = System.currentTimeMillis(); S = Double.parseDouble(a[2]); W = Double.parseDouble(a[3]); N = Double.parseDouble(a[4]); E = Double.parseDouble(a[5]);
        List<Out> parts = new ArrayList<>(); List<Rel> rels = new ArrayList<>(); read(a[0], null, o -> { if (o.ids.length > 0) parts.add(o); rels.addAll(o.rels); });
        int n = parts.stream().mapToInt(o -> o.ids.length).sum(); ids = new long[n]; la = new int[n]; lo = new int[n]; int at = 0;
        for (Out o : parts) { System.arraycopy(o.ids, 0, ids, at, o.ids.length); System.arraycopy(o.la, 0, la, at, o.la.length); System.arraycopy(o.lo, 0, lo, at, o.lo.length); at += o.ids.length; }
        for (int i = 1; i < n; i++) if (ids[i] <= ids[i - 1]) throw new IOException("pontos fora de ordem");
        System.out.println(n + " pontos na área, " + rels.size() + " áreas grandes no arquivo, " + (System.currentTimeMillis() - t0) / 1000 + " s");
        Set<Long> need = new HashSet<>(); for (Rel r : rels) for (long x : r.ids) need.add(x);
        Map<Long, long[]> kept = new HashMap<>(); int[] count = new int[2];
        try (Writer w = Files.newBufferedWriter(Path.of(a[1]), StandardCharsets.UTF_8)) {
            w.write("{\"elements\":[\n{\"type\":\"node\",\"id\":0}");
            read(a[0], need, o -> { for (Way y : o.ways) { String g = geom(y.refs); if (g == null) continue; if (need.contains(y.id)) kept.put(y.id, y.refs); if (want(y.tags)) { count[0]++; try { w.write(",\n{\"type\":\"way\",\"id\":" + y.id + ",\"geometry\":" + g + ",\"tags\":" + tagJs(y.tags) + "}"); } catch (IOException e) { throw new UncheckedIOException(e); } } } });
            for (Rel r : rels) { StringJoiner m = new StringJoiner(","); int k = 0; for (int i = 0; i < r.ids.length; i++) { long[] f = kept.get(r.ids[i]); String g = f == null ? null : geom(f); if (g != null) { k++; m.add("{\"role\":\"" + (r.roles[i] == 1 ? "inner" : "outer") + "\",\"geometry\":" + g + "}"); } } if (k > 0) { count[1]++; w.write(",\n{\"type\":\"relation\",\"id\":" + r.id + ",\"members\":[" + m + "],\"tags\":" + tagJs(r.tags) + "}"); } }
            w.write("\n]}\n");
        }
        System.out.println(count[0] + " linhas e " + count[1] + " áreas grandes gravadas em " + (System.currentTimeMillis() - t0) / 1000 + " s");
    }
}
