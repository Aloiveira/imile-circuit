package br.app.imilecircuit

import android.content.Context
import java.io.DataInputStream
import java.io.InputStream

/**
 * Desenho das ruas, rios e parques, guardado no próprio app em quadros de 0,02° (~2 km). Dados © colaboradores do OpenStreetMap (ODbL).
 * Gerado por ferramentas/mapa_osm.py.
 */
object MapTiles {
    const val FAST = 0; const val MAIN = 1; const val SECOND = 2; const val STREET = 3; const val WATER_LINE = 9; const val WATER = 10; const val PARK = 11
    const val SPAN = 0.02
    /** [xy] = longitude e latitude alternadas, de 0 a 1 dentro do quadro (latitude cresce para o norte). */
    class Shape(val kind: Int, val name: String?, val xy: FloatArray)
    class Tile(val lat0: Double, val lon0: Double, val span: Double, val shapes: List<Shape>)

    fun row(lat: Double) = Math.floor((lat + 90) / SPAN + 1e-9).toInt()
    fun col(lon: Double) = Math.floor((lon + 180) / SPAN + 1e-9).toInt()

    fun parse(i: InputStream): Tile = DataInputStream(i.buffered(32768)).use { d ->
        require(d.readInt() == 0x50524D31) { "arquivo de mapa inválido" }
        val la = d.readDouble(); val lo = d.readDouble(); val sp = d.readDouble()
        val names = Array(d.readUnsignedShort()) { d.readUTF() }
        val n = d.readInt()
        Tile(la, lo, sp, List(n) {
            val k = d.readUnsignedByte(); val nm = d.readUnsignedShort(); val p = d.readUnsignedShort()
            Shape(k, names.getOrNull(nm), FloatArray(p * 2) { d.readUnsignedShort() / 65535f })
        })
    }
    /** Quadro que não existe (fora das quatro cidades) ou estragado = sem desenho, nunca um erro. */
    fun load(ctx: Context, row: Int, col: Int): Tile? = runCatching { parse(ctx.assets.open("mapa/${row}_$col.bin")) }.getOrNull()
    /** Só as vias grandes da região inteira, para quando o mapa está muito afastado. */
    fun overview(ctx: Context): Tile? = runCatching { parse(ctx.assets.open("mapa/geral.bin")) }.getOrNull()
}
