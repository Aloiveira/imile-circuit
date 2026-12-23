package br.app.imilecircuit

import android.content.Context

/** O dia pronto para usar: o que foi lido, a rota na ordem, o que ficou fora do CEP e a conferência. Rode fora da tela. */
class Day(val items: List<Delivery>, val route: List<Organizer.Stop>, val out: List<Organizer.Stop>, val problem: String?) {
    val packages: Int get() = route.sumOf { it.packages }
    val outPackages: Int get() = out.sumOf { it.packages }

    companion object {
        fun load(ctx: Context): Day {
            val items = Store.all(ctx)
            val all = Organizer.stops(ctx, items)          // junta com a lista inteira e só depois separa por CEP
            val (mine, out) = Region.split(ctx, all)
            val route = Route.apply(mine, Route.load(ctx, Store.listId(ctx)))
            return Day(items, route, out, Region.check(items, route, out))
        }
        /** Valor digitado: aceita "2,70", "2.70", "R$ 2,70" e "1.234,50". */
        fun money(s: String?): Double {
            val t = s?.replace("R$", "")?.filterNot { it.isWhitespace() || it == '\u00A0' } ?: return 0.0
            return (if (',' in t) t.replace(".", "").replace(',', '.') else t).toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
        }
        fun count(n: Int, one: String, many: String) = "$n " + if (n == 1) one else many
        fun stops(n: Int) = count(n, "parada", "paradas")
        fun packs(n: Int) = count(n, "pacote", "pacotes")
    }
}
