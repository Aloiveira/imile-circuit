package br.app.imilecircuit

import android.content.Context
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Lista oficial de ruas (IBGE, CNEFE 2022) de São Paulo, Taboão da Serra, Embu das Artes e Itapecerica da Serra.
 * Vai dentro do app: funciona sem internet. Gerada por ferramentas/ruas_ibge.py.
 */
object Streets {
    class Seg(val cep: Int, val odd: Boolean, val from: Int, val to: Int)
    class Pt(val number: Int, val lat: Double, val lon: Double)
    class Street(val key: String, val city: String, val type: String, val hoods: List<String>, val segs: List<Seg>, val name: String, val points: Map<Int, List<Pt>>) {
        /** A numeração existe nesta rua? (com folga, porque o censo não tem todas as casas) */
        fun plausible(n: Int) = segs.any { n <= it.to * 1.1 + 30 }
        /** CEPs possíveis para o número: um só quando dá para ter certeza. */
        fun ceps(n: Int?): Set<Int> {
            val all = segs.map { it.cep }.toSet()
            if (n == null || all.size <= 1) return all
            return segs.filter { it.odd == (n % 2 == 1) && n in it.from..it.to }.map { it.cep }.toSet().ifEmpty { all }
        }
        /** Distância, em números, até a casa conhecida mais próxima nesse CEP. */
        fun gap(cep: Int, n: Int?): Int = if (n == null) 0 else points[cep]?.minOfOrNull { kotlin.math.abs(it.number - n) } ?: Int.MAX_VALUE
        /** Posição aproximada da casa: entre os dois números conhecidos mais próximos. */
        fun place(cep: Int, n: Int?): Pair<Double, Double>? {
            val p = points[cep]?.takeIf { it.isNotEmpty() } ?: return null
            if (n == null) return p[p.size / 2].let { it.lat to it.lon }
            val a = p.lastOrNull { it.number <= n } ?: return p.first().let { it.lat to it.lon }
            val b = p.firstOrNull { it.number >= n } ?: return p.last().let { it.lat to it.lon }
            val f = if (a.number == b.number) 0.0 else (n - a.number).toDouble() / (b.number - a.number)
            return (a.lat + (b.lat - a.lat) * f) to (a.lon + (b.lon - a.lon) * f)
        }
    }

    private val CITIES = mapOf("sao paulo" to "SP", "taboao da serra" to "TS", "embu das artes" to "EM", "embu" to "EM", "itapecerica da serra" to "IT")
    fun cityCode(city: String): String? = CITIES[AddressParser.plain(city).trim()]

    /** Os arquivos são .bin porque o Android descompacta e renomeia os .gz ao montar o app. De onde ler; nos testes, da pasta do projeto. */
    var source: ((Context, String) -> InputStream?) = { ctx, name -> runCatching { ctx.assets.open("ruas/$name.bin") }.getOrNull() }
    private val shards = HashMap<String, Map<String, List<Street>>>()

    @Synchronized fun reset() = shards.clear()

    fun keyOf(skey: String) = skey.filter { it.isLetterOrDigit() }

    @Synchronized
    private fun shard(ctx: Context, key: String): Map<String, List<Street>> {
        val name = key.take(2).map { if (it in 'a'..'z') it else '0' }.joinToString("")
        return shards.getOrPut(name) {
            val out = HashMap<String, MutableList<Street>>()
            runCatching {
                source(ctx, name)?.let { s -> GZIPInputStream(s).bufferedReader().useLines { l -> l.forEach { parse(it)?.let { st -> out.getOrPut(st.key) { mutableListOf() } += st } } } }
            }
            out
        }
    }

    private fun parse(line: String): Street? {
        val f = line.split('\t'); if (f.size < 6) return null
        val segs = f[4].split(';').filter { it.isNotEmpty() }.map { s ->
            val i = s.indexOfFirst { !it.isDigit() }; val (a, b) = s.substring(i + 1).split('-'); Seg(s.substring(0, i).toInt(), s[i] == 'i', a.toInt(), b.toInt())
        }
        val pts = f[5].split(';').filter { it.isNotEmpty() }.associate { s ->
            s.substringBefore(':').toInt() to s.substringAfter(':').split(' ').map { p -> p.split(',').let { Pt(it[0].toInt(), it[1].toInt() / 1e5 - 24, it[2].toInt() / 1e5 - 47) } }
        }
        return Street(f[0], f[1], f[2], f[3].split('|').filter { it.isNotEmpty() }, segs, f.getOrElse(6) { "" }, pts)
    }

    fun find(ctx: Context, skey: String, city: String): List<Street> {
        val k = keyOf(skey); val c = cityCode(city) ?: return emptyList()
        return if (k.length < 2) emptyList() else shard(ctx, k)[k].orEmpty().filter { it.city == c }
    }

    /** Todas as ruas da região (para desenhar o fundo do mapa). Rode fora da tela. */
    fun all(ctx: Context, use: (Street) -> Unit) {
        val letters = ('a'..'z') + '0'
        for (a in letters) for (b in letters) runCatching {
            source(ctx, "$a$b")?.let { s -> GZIPInputStream(s).bufferedReader().useLines { l -> l.forEach { x -> parse(x)?.let(use) } } }
        }
    }

    /** Só o CEP e as posições de cada trecho, na ordem dos números (para as zonas de CEP). Rode fora da tela. */
    fun lines(ctx: Context, use: (Int, DoubleArray, DoubleArray) -> Unit) {
        val letters = ('a'..'z') + '0'
        for (a in letters) for (b in letters) runCatching {
            source(ctx, "$a$b")?.let { s -> GZIPInputStream(s).bufferedReader().useLines { l -> l.forEach { x ->
                val f = x.split('\t'); if (f.size > 5) for (t in f[5].split(';')) if (t.isNotEmpty()) {
                    val p = t.substringAfter(':').split(' ')
                    val lat = DoubleArray(p.size); val lon = DoubleArray(p.size)
                    p.forEachIndexed { i, q -> val c1 = q.indexOf(','); val c2 = q.indexOf(',', c1 + 1); lat[i] = q.substring(c1 + 1, c2).toInt() / 1e5 - 24; lon[i] = q.substring(c2 + 1).toInt() / 1e5 - 47 }
                    use(t.substringBefore(':').toInt(), lat, lon)
                }
            } } }
        }
    }

    /** Rua de nome quase igual que existe na lista ("Francisco Caminhão" -> "Francisco Caminhoa"); null se não houver uma só. */
    fun similar(ctx: Context, skey: String, city: String, number: Int?): Street? {
        val k = keyOf(skey); val c = cityCode(city) ?: return null
        if (k.length < 7) return null
        val near = shard(ctx, k).values.flatten().filter { it.city == c && kotlin.math.abs(it.key.length - k.length) <= 2 && (number == null || it.plausible(number)) && Same.ratio(it.key, k) >= 0.88 }
        return near.takeIf { n -> n.map { it.key }.distinct().size == 1 && n.map { it.type }.distinct().size == 1 }?.first()
    }
}
