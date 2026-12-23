package br.app.imilecircuit

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/** Telas do Android usadas pelo guia. O app só abre a tela; quem liga, libera ou recusa é a pessoa. */
object GuideScreens {
    fun boot(ctx: Context) = runCatching { Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, 0) }.getOrDefault(0)

    /** [destaca]: pede para a lista já abrir com o PackRota marcado; se o celular não conhecer o pedido, abre a lista comum. */
    fun abre(a: Activity, tela: Setup.Tela, destaca: Boolean = false): Boolean {
        val app = tela == Setup.Tela.LIBERAR || tela == Setup.Tela.PAGINA
        val comum = if (app) Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")) else Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        val marcado = if (app || !destaca) null else ComponentName(a, ReaderService::class.java).flattenToString().let { id ->
            Intent(comum).putExtra(":settings:fragment_args_key", id)
                .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", id) })
        }
        Setup.abriu(a, tela, SystemClock.elapsedRealtime(), boot(a))
        return listOfNotNull(marcado, comum, Intent(Settings.ACTION_SETTINGS)).any { i -> runCatching { a.startActivity(i) }.isSuccess }
    }

    /** Xiaomi: lista "Início automático". Sem ela, abre a página do app, que tem a mesma chave. */
    fun abreInicio(a: Activity) {
        val lista = Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        val pagina = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))
        listOf(lista, pagina).any { i -> runCatching { a.startActivity(i) }.isSuccess }
    }

    fun bateriaLivre(ctx: Context) = runCatching { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }.getOrDefault(true)
    fun pedeBateria(a: Activity) {
        runCatching { a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${a.packageName}"))) }
            .onFailure { runCatching { a.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
    }
}

/**
 * Volta para o guia quando a leitura liga, só se foi o guia que abriu as Configurações há pouco (uma vez por pedido).
 * Se o celular não deixar abrir a tela, mostra uma faixa para a pessoa tocar. Não mexe em nada das Configurações.
 */
object GuideReturn {
    private const val FAIXA_MS = 15_000L
    private var faixa: View? = null

    fun intent(ctx: Context) = Intent(ctx, GuideActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun ligou(s: Context, main: Handler) {
        if (!Setup.gastaVolta(s, SystemClock.elapsedRealtime(), GuideScreens.boot(s))) return
        main.postDelayed({
            if (GuideActivity.naTela) return@postDelayed
            runCatching { s.startActivity(intent(s)) }
            main.postDelayed({ if (!GuideActivity.naTela) mostra(s, main) }, 1100)
        }, 600)
    }

    private fun mostra(s: Context, main: Handler) {
        esconde(); C.dark = Theme.isDark(s)
        val v = s.label("PackRota ligado. TOQUE AQUI PARA VOLTAR", 18f, Color.WHITE, strong = true).apply {
            gravity = Gravity.CENTER; minHeight = s.dp(72); setPadding(s.dp(18), s.dp(14), s.dp(18), s.dp(14)); setLineSpacing(0f, 1.15f)
            background = s.touchable(s.rounded(C.fill, 16, Color.WHITE, 2)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setOnClickListener { esconde(); runCatching { s.startActivity(intent(s)) } }
        }
        val p = WindowManager.LayoutParams(Fit.floating(s, 32), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = s.dp(72); title = "PackRota voltar"
        }
        if (runCatching { s.getSystemService(WindowManager::class.java).addView(v, p) }.isFailure) return
        faixa = v
        main.postDelayed({ if (faixa === v) esconde() }, FAIXA_MS)
    }

    /** Ao tocar, ao voltar para o app ou quando o serviço desliga. */
    fun esconde() {
        val v = faixa ?: return; faixa = null
        runCatching { v.context.getSystemService(WindowManager::class.java).removeView(v) }
    }
}
