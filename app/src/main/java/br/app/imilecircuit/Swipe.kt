package br.app.imilecircuit

import kotlin.math.abs
import kotlin.math.sign

/** Deslizar entre guias: -1 volta, +1 avança, 0 fica. */
object Swipe {
    /** [dx] = quanto o dedo andou e [vx] = velocidade (px/s); para a esquerda é negativo. */
    fun step(dx: Float, vx: Float, width: Int, density: Float): Int {
        val fast = abs(vx) > 300 * density
        if (fast && sign(vx) != sign(dx)) return 0              // puxou e devolveu: fica onde está
        val go = abs(dx) > width * 0.25f || (fast && abs(dx) > 24 * density)
        return if (!go) 0 else if (dx < 0) 1 else -1
    }
}
