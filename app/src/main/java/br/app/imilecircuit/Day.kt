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
        fun stops(n: Int) = "$n " + if (n == 1) "parada" else "paradas"
        fun packs(n: Int) = "$n " + if (n == 1) "pacote" else "pacotes"
    }
}
