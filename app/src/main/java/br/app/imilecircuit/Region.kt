package br.app.imilecircuit

import android.content.Context

/**
 * CEPs que a pessoa faz. Parada fora deles sai da rota e vai para "Fora do meu CEP"; nada é apagado,
 * e dá para trazer de volta. Só separa com certeza: se algum CEP possível for da região, a parada fica.
 */
object Region {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)

    /** Prefixos de 5 a 8 números, como "05791". Vazio = sem filtro. */
    fun ceps(ctx: Context): List<String> = prefs(ctx).getStringSet("meus_ceps", emptySet())!!.sorted()

    /** Aceita "05791", "05791-070", "05791070"; devolve null se não for CEP. */
    fun clean(s: String): String? = s.filter(Char::isDigit).takeIf { it.length in 5..8 && s.all { c -> c.isDigit() || c in "-. " } }?.let { if (it.length == 8 && it.endsWith("000")) it.take(5) else it }

    fun add(ctx: Context, cep: String) = set(ctx, ceps(ctx).toSet() + cep)
    fun remove(ctx: Context, cep: String) = set(ctx, ceps(ctx).toSet() - cep)
    private fun set(ctx: Context, v: Set<String>) = prefs(ctx).edit().putStringSet("meus_ceps", v).apply()

    private fun kept(ctx: Context) = prefs(ctx).getStringSet("fora_do_cep_ok", emptySet())!!
    /** "Trazer de volta": essa parada fica na rota mesmo fora do CEP. */
    fun keep(ctx: Context, st: Organizer.Stop, on: Boolean) =
        prefs(ctx).edit().putStringSet("fora_do_cep_ok", if (on) kept(ctx) + st.id else kept(ctx) - st.id).apply()
    fun isKept(ctx: Context, st: Organizer.Stop) = st.id in kept(ctx)

    fun outside(st: Organizer.Stop, mine: List<String>): Boolean =
        mine.isNotEmpty() && st.ceps.isNotEmpty() && st.ceps.none { c -> "%08d".format(c).let { t -> mine.any { t.startsWith(it) } } }

    /** (na rota, fora do CEP) */
    fun split(ctx: Context, stops: List<Organizer.Stop>): Pair<List<Organizer.Stop>, List<Organizer.Stop>> {
        val mine = ceps(ctx); val keep = kept(ctx)
        return stops.partition { !(outside(it, mine) && it.id !in keep) }
    }

    /** Conferência: tudo o que foi lido está na rota ou em "fora do CEP", uma vez só. null = certo; senão, o que não bate. */
    fun check(items: List<Delivery>, route: List<Organizer.Stop>, out: List<Organizer.Stop>): String? {
        val got = (route + out).flatMap { s -> s.clients.map { Organizer.clientKey(it.first) } }.groupingBy { it }.eachCount()
        val want = items.groupingBy { Organizer.clientKey(it) }.eachCount()
        if (got != want) return "Paradas não batem com o que foi lido. Toque em ↻ na bolha e leia de novo."
        val a = items.sumOf { it.qty }; val b = (route + out).sumOf { it.packages }
        return if (a == b) null else "Pacotes não batem: $b nas paradas, $a lidos."
    }
}
