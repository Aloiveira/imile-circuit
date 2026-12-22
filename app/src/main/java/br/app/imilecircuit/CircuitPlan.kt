package br.app.imilecircuit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Um pedaço da tela do Circuit: texto, identificador e posição. */
class Piece(
    val id: String, val text: String, val l: Int, val t: Int, val r: Int, val b: Int,
    val click: Boolean = false, val edit: Boolean = false, val parent: Int = -1
) {
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
}

/** A tela do Circuit num instante. */
open class Screen(val all: List<Piece>) {
    fun byId(id: String) = all.indexOfFirst { it.id == id }
    fun has(text: String) = all.any { it.text.equals(text, true) }
    /** O pedaço [i] é o [root] ou está dentro dele? */
    fun under(i: Int, root: Int): Boolean { var k = i; while (k >= 0) { if (k == root) return true; k = all[k].parent }; return false }
    fun inside(root: Int): List<Int> = all.indices.filter { under(it, root) }
}

/**
 * O que foi para a planilha do Circuit e como reconhecer cada parada na lista dele.
 * Só regras, sem tocar na tela (quem toca é o CircuitRun).
 */
object CircuitPlan {
    const val PKG = "com.underwood.route_optimiser"
    private const val PREFS = "circuit"

    /** Uma parada exportada e a quantidade de pacotes que ela precisa ter. */
    class Want(val title: String, val district: String, val cep: String, val qty: Int) { val addr = addr(title) }
    class Addr(val key: String, val number: String, val kind: String?)

    // ---------------------------------------------------------------- guardar

    fun of(route: List<Organizer.Stop>) = route.map { Want(it.title, it.district, it.cepText, it.packages) }
    fun toJson(l: List<Want>): String = JSONArray().apply {
        l.forEach { put(JSONObject().put("t", it.title).put("b", it.district).put("c", it.cep).put("q", it.qty)) }
    }.toString()
    fun fromJson(s: String): List<Want> = JSONArray(s).let { a ->
        (0 until a.length()).map { k -> a.getJSONObject(k).let { Want(it.getString("t"), it.optString("b"), it.optString("c"), it.getInt("q")) } }
    }

    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Guarda, criptografado, o que acabou de ir para a planilha. Sem o cofre não guarda nada. */
    fun save(ctx: Context, route: List<Organizer.Stop>): Boolean = runCatching {
        prefs(ctx).edit().putString("plano", Vault.encrypt(toJson(of(route)))).putString("plano_id", today() + "|" + System.currentTimeMillis()).remove("dispensado").apply()
    }.onFailure { prefs(ctx).edit().clear().apply() }.isSuccess      // nunca deixa valendo o plano de uma planilha anterior

    /** Identificador do plano de hoje; null = nada exportado hoje. O de outro dia é apagado. */
    fun id(ctx: Context): String? {
        val id = prefs(ctx).getString("plano_id", null) ?: return null
        if (id.startsWith(today() + "|")) return id
        prefs(ctx).edit().clear().apply(); return null
    }
    fun load(ctx: Context): List<Want>? = if (id(ctx) == null) null else runCatching { fromJson(Vault.decrypt(prefs(ctx).getString("plano", null)!!)!!) }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** X da bolha: vale para esta planilha; a próxima, ou o botão da guia Paradas, traz de volta. */
    fun dismissed(ctx: Context) = prefs(ctx).getString("dispensado", null).let { it != null && it == id(ctx) }
    fun dismiss(ctx: Context, on: Boolean) { prefs(ctx).edit().putString("dispensado", if (on) id(ctx) else null).apply() }

    // ---------------------------------------------------------------- endereço

    private val SPACES = Regex("[\\s\\u00A0\\u2007\\u2009\\u202F]+")
    private val HIDDEN = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060\\u2066-\\u2069\\uFEFF]")
    fun clean(s: String) = s.replace(HIDDEN, "").replace(SPACES, " ").trim()

    private val CEP = Regex("(?<!\\d)(\\d{5})-?(\\d{3})(?!\\d)")
    fun cepOf(s: String) = CEP.find(s)?.let { it.groupValues[1] + it.groupValues[2] } ?: ""

    /** Rua (sem tipo, acento nem abreviação) e número, para comparar o que saiu daqui com o que o Circuit mostra. */
    fun addr(text: String): Addr? {
        val p = AddressParser.parse(clean(text))
        val w = p.street.map { AddressParser.plain(it).trim('.') }.filter { it.isNotEmpty() }
        val kind = w.firstOrNull()?.takeIf { w.size > 1 }?.let { AddressParser.TYPES[it] }?.let { AddressParser.plain(it) }
        val name = (if (kind != null) w.drop(1) else w).map { x -> Organizer.TITLES[x]?.let { AddressParser.plain(it) } ?: x }
        val key = Streets.keyOf(name.filter { it !in AddressParser.SMALL }.ifEmpty { name }.joinToString(""))
        return if (key.isEmpty()) null else Addr(key, p.number, kind)
    }

    /** Mesma rua e mesmo número; Rua e Avenida de mesmo nome são lugares diferentes. */
    fun same(a: Addr?, b: Addr?) = a != null && b != null && a.key == b.key && a.number == b.number && (a.kind == null || b.kind == null || a.kind == b.kind)

    // ---------------------------------------------------------------- linhas da lista

    /**
     * Uma linha da lista do Circuit. [shown] = quantidade que dá para afirmar olhando só a lista
     * (sem etiqueta = 1); null = não dá para ter certeza, precisa abrir a parada.
     */
    class Row(val index: Int, val title: String, val addr: Addr?, val district: String, val cep: String, val id: String, val shown: Int?, val street: Int)

    private const val NO_STOP = "-"      // partida, pausa, fim
    private val ROW = Regex("^stepListRow(\\d+)$")
    private val TIME = Regex("^\\d{1,2}:\\d{2}.*$")
    private val NUMBER = Regex("^\\d{1,4}$")
    private val LABEL = Regex("^(\\d{1,4})( pacotes?)?$", RegexOption.IGNORE_CASE)
    private val NOTE = Regex("^\\d+ ?;.*$")
    private val ID = Regex("^ID[ -]*(\\d+)$", RegexOption.IGNORE_CASE)
    private val NOT_STOP = Regex("^(sem pausa|pausa|adicionar pausa|intervalo|ponto de partida|ponto de chegada|ponto final|partida|chegada|fim da rota|final da rota|inicio da rota|ida e volta|sem destino|voltar ao).*$")

    /** Interpreta os textos de UMA linha. As posições dizem o que é cada número: posição, ID ou pacotes. */
    fun row(index: Int, s: Screen, parts: List<Int>): Row {
        val texts = parts.filter { s.all[it].text.isNotBlank() }.sortedWith(compareBy({ s.all[it].t }, { s.all[it].l }))
        fun tx(i: Int) = clean(s.all[i].text)
        val none = Row(index, "", null, "", "", "", null, -1)
        if (texts.any { NOT_STOP.matches(AddressParser.plain(tx(it))) }) return Row(index, NO_STOP, null, "", "", "", null, -1)
        val words = texts.filter { i -> tx(i).let { t -> t.count { it.isLetter() } >= 2 && !TIME.matches(t) && !t.equals("ID", true) && !ID.matches(t) && !NOTE.matches(t) && !LABEL.matches(t) } }
        val street = words.firstOrNull() ?: return none
        val place = words.drop(1).firstOrNull { s.all[it].t >= s.all[street].b - 6 }?.takeIf { tx(it).contains(',') }
        val box = s.all[street]
        // o número do ID: junto ("ID-3") ou logo à direita da palavra "ID"
        var idText = texts.firstNotNullOfOrNull { ID.find(tx(it))?.groupValues?.get(1) } ?: ""
        var idPiece = -1
        texts.firstOrNull { tx(it).equals("ID", true) }?.let { k ->
            val a = s.all[k]
            idPiece = texts.filter { NUMBER.matches(tx(it)) && s.all[it].l >= a.r - 6 && s.all[it].cy in a.t..a.b }.minByOrNull { s.all[it].l } ?: -1
            if (idPiece >= 0) idText = tx(idPiece)
            else return Row(index, tx(street), addr(tx(street)), placeDistrict(place?.let(::tx)), cepOf(place?.let(::tx) ?: ""), "", null, street)
        }
        // etiqueta de pacotes: número sozinho ABAIXO do endereço (a posição na rota fica à esquerda)
        val under = place?.let { s.all[it].b } ?: box.b
        val labels = texts.filter { it != idPiece && LABEL.matches(tx(it)) && s.all[it].t >= under - 6 && s.all[it].l >= box.l - 12 }
        val shown = when {
            labels.isEmpty() -> 1
            // sem ver a nota ("3;") à parte, o número pode ser a própria nota: confere abrindo
            labels.size == 1 && texts.any { NOTE.matches(tx(it)) } -> LABEL.find(tx(labels[0]))!!.groupValues[1].toInt()
            else -> null
        }
        return Row(index, tx(street), addr(tx(street)), placeDistrict(place?.let(::tx)), cepOf(place?.let(::tx) ?: ""), idText, shown, street)
    }
    /** "Jardim Exemplo, São Paulo, SP, 01000-210": é a linha do bairro, não a da rua. */
    private fun isPlace(t: String) = cepOf(t).isNotEmpty() || t.split(',').let { p -> p.size >= 3 && p[1].none { it.isDigit() } }
    private fun placeDistrict(p: String?) = p?.substringBefore(',')?.let { norm(it) } ?: ""

    /** Área da lista onde dá para ler e tocar: abaixo do cabeçalho e acima dos botões. null = a lista não está na tela. */
    fun area(s: Screen): IntArray? {
        val list = s.byId("stepList").takeIf { it >= 0 }?.let { s.all[it] } ?: return null
        val head = s.byId("stepListHeader").takeIf { it >= 0 }?.let { s.all[it] }
        val top = if (head != null && head.b in list.t..list.b) head.b else list.t
        var bottom = list.b
        for (i in s.all.indices) if (clean(s.all[i].text).lowercase() in BUTTONS) {
            val x = s.all[i]; var y = x.t - (x.b - x.t); var k = i
            while (k >= 0) { val p = s.all[k]; if (p.click) { if (p.b - p.t <= 5 * (x.b - x.t)) y = p.t; break }; k = p.parent }
            if (y in (top + 1) until bottom) bottom = y
        }
        return intArrayOf(top, bottom, list.l, list.r)
    }
    private val BUTTONS = setOf("refinar", "confirmar", "otimizar", "otimizar rota", "iniciar rota")

    /** Linhas inteiras na tela. [end] = a lista não anda mais: a última pode encostar na borda. */
    fun rows(s: Screen, end: Boolean = false): List<Row> {
        val a = area(s) ?: return emptyList()
        return s.all.indices.mapNotNull { i ->
            val n = ROW.find(s.all[i].id)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
            val p = s.all[i]
            if (if (end) p.b > a[1] else p.b >= a[1]) return@mapNotNull null
            val r = row(n, s, s.inside(i))
            // rua cortada ou já escondida sob o cabeçalho (sobrou só o bairro): ainda não vale
            if (p.b <= a[0] || (r.street < 0 && r.title != NO_STOP && p.t <= a[0]) || (r.street >= 0 && (s.all[r.street].t <= a[0] || isPlace(r.title)))) null else r
        }.sortedBy { it.index }
    }
    /** Números das linhas que aparecem, mesmo cortadas. */
    fun visible(s: Screen): List<Int> = s.all.mapNotNull { ROW.find(it.id)?.groupValues?.get(1)?.toInt() }.sorted()

    // ---------------------------------------------------------------- casar

    /** [row] = parada do plano -> linha da lista; [doubt] = repetidas que não dá para distinguir. O que sobra não está na lista. */
    class Match(val row: Map<Int, Row>, val doubt: Set<Int>)

    fun match(plan: List<Want>, rows: List<Row>): Match {
        val out = HashMap<Int, Row>(); val doubt = HashSet<Int>()
        val left = plan.indices.toMutableSet()
        while (left.isNotEmpty()) {
            // grupo: todas as paradas e linhas com a mesma rua e número (ligadas entre si)
            val ps = mutableSetOf(left.first()); val rs = LinkedHashSet<Row>()
            do {
                val n = ps.size + rs.size
                rows.filterTo(rs) { r -> ps.any { same(plan[it].addr, r.addr) } }
                left.filterTo(ps) { p -> rs.any { same(plan[p].addr, it.addr) } }
            } while (ps.size + rs.size != n)
            left -= ps
            if (rs.isEmpty()) continue
            if (ps.size == 1 && rs.size == 1) { out[ps.first()] = rs.first(); continue }
            // todas pedem a mesma quantidade: tanto faz qual é qual
            if (ps.size == rs.size && ps.map { plan[it].qty }.distinct().size == 1 && ps.all { p -> rs.all { same(plan[p].addr, it.addr) } }) {
                ps.sorted().zip(rs.sortedBy { it.index }).forEach { (p, r) -> out[p] = r }; continue
            }
            fun score(p: Int, r: Row): Int {
                val w = plan[p]; if (!same(w.addr, r.addr)) return -1
                return (if (w.cep.isNotEmpty() && cepOf(w.cep) == r.cep) 2 else 0) + (if (w.district.isNotEmpty() && norm(w.district) == r.district) 1 else 0)
            }
            for (p in ps) {
                val best = rs.maxByOrNull { score(p, it) }!!; val v = score(p, best)
                val clear = v > 0 && rs.none { it !== best && score(p, it) >= v } && ps.none { it != p && score(it, best) >= v }
                if (clear) out[p] = best else doubt += p
            }
        }
        return Match(out, doubt)
    }

    /** A rota aberta é a que saiu daqui? A maioria das paradas lidas precisa casar. */
    fun looksRight(plan: List<Want>, rows: List<Row>): Boolean {
        val stops = rows.filter { it.addr != null }
        return stops.isNotEmpty() && stops.count { r -> plan.any { same(it.addr, r.addr) } } * 2 > stops.size
    }

    // ---------------------------------------------------------------- tela da parada

    /** É mesmo a parada certa? Rua e número iguais e, quando os dois aparecem, o mesmo ID. */
    fun editing(s: Screen, w: Want, r: Row): Boolean {
        val list = s.byId("stepList")
        val own = s.all.indices.filter { !s.all[it].edit && (list < 0 || !s.under(it, list)) }.map { clean(s.all[it].text) }.filter { it.isNotEmpty() }
        val id = own.firstNotNullOfOrNull { ID.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        if (id != null && r.id.toIntOrNull().let { it != null && it != id }) return false
        return own.any { same(w.addr, addr(it)) }
    }
    /** Pedaço com o valor do contador "Pacotes"; -1 = não achei um só. */
    fun counter(s: Screen): Int {
        val box = s.byId("packageCountInput"); if (box < 0) return -1
        return s.inside(box).filter { !s.all[it].edit && NUMBER.matches(clean(s.all[it].text)) }.singleOrNull() ?: -1
    }
    fun count(s: Screen): Int? = counter(s).takeIf { it >= 0 }?.let { clean(s.all[it].text).toInt() }

    /** Como terminou. "Pronto" só quando todas foram conferidas. */
    class Result(val total: Int, val ok: Int, val left: List<Pair<String, String>>, val stopped: String? = null) {
        val all get() = ok == total && total > 0 && left.isEmpty()
        val title: String get() = when {
            all -> "Pronto! $ok de $total ${if (total == 1) "parada" else "paradas"} com a quantidade certa ✓"
            stopped != null && ok == 0 -> stopped
            else -> "$ok de $total ${if (total == 1) "parada" else "paradas"} com a quantidade certa"
        }
        val body: String get() = if (all) "" else buildString {
            if (stopped != null && ok > 0) append(stopped).append("\n\n")
            if (left.isNotEmpty()) {
                append(if (left.size == 1) "Falta conferir 1:\n" else "Falta conferir ${left.size}:\n")
                left.forEach { (t, why) -> append("• ").append(t).append(" — ").append(why).append('\n') }
            }
        }.trim()
    }
}
