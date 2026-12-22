package br.app.imilecircuit

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private var shownDark = false
    private var items: List<Delivery> = emptyList()
    private var stops: List<Organizer.Stop> = emptyList()

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var statDeliveries: TextView
    private lateinit var statPackages: TextView
    private lateinit var statHoods: TextView
    private lateinit var actionHolder: FrameLayout
    private lateinit var countChip: TextView
    private lateinit var appLine: TextView
    private lateinit var empty: View
    private lateinit var adapter: DeliveryAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        shownDark = Theme.apply(this)
        super.onCreate(savedInstanceState)
        Theme.bars(this, C.top, C.card)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        root.addView(buildHeader())
        content = SwipeFrame()
        adapter = DeliveryAdapter()
        tabViews = listOf(buildColeta(), buildParadas(), buildBipagem(), buildResumo())
        tabViews.forEach { content.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(buildNav())
        setContentView(root)
        selectTab(prefs.getInt("guia", 0))
        renderHeader()
        // só no pedido novo: tela refeita ou reaberta pelos recentes não abre o app de entregas de novo
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) pedido(intent)
        Store.listener = { if (visibleNow) runOnUiThread { refresh() } }
    }

    // ---------------- guias ----------------
    private lateinit var content: FrameLayout
    private var tabViews: List<View> = emptyList()
    private val navItems = mutableListOf<Pair<ImageView, TextView>>()
    private var currentTab = 0
    private val tabs = listOf(
        Triple("Painel", R.drawable.ic_download, "Início: ler a lista do app de entregas"),
        Triple("Paradas", R.drawable.ic_list, "Revisar e gerar o Excel"),
        Triple("Bipagem", R.drawable.ic_barcode, "Conferir pacotes com a câmera"),
        Triple("Resumo", R.drawable.ic_chart, "Números do dia e memória")
    )

    private fun buildNav(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(C.card)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        tabs.forEachIndexed { i, (name, iconRes, desc) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(6)); minimumHeight = dp(56); isClickable = true; contentDescription = "$name: $desc"
                background = touchable(rounded(Color.TRANSPARENT, 16), ripple(C.primary))
                setOnClickListener { (content as? SwipeFrame)?.finishSettle(); selectTab(i) }
            }
            val ic = icon(iconRes, C.mute, 24)
            val tx = label(name, 14f, C.mute, true, fit = true).apply {
                setPadding(0, dp(4), 0, 0); gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; maxLines = 1
            }
            item.addView(ic, LinearLayout.LayoutParams(dp(24), dp(24)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            item.addView(tx, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            navItems += ic to tx
            bar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(View(context).apply { setBackgroundColor(C.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun selectTab(i: Int, slide: Boolean = true) {
        val old = currentTab
        currentTab = i.coerceIn(0, tabViews.size - 1)
        prefs.edit().putInt("guia", currentTab).apply()
        val animate = slide && content.width > 0 && old != currentTab
        if (animate) {
            // a nova guia entra pelo lado para onde você foi; a antiga sai suave pelo outro
            val dir = if (currentTab > old) 1 else -1
            val w = content.width.toFloat()
            val out = tabViews[old]; val inn = tabViews[currentTab]
            tabViews.forEachIndexed { k, v -> if (k != old && k != currentTab) { v.animate().cancel(); v.visibility = View.GONE } }
            out.animate().cancel()
            out.animate().translationX(-dir * w * 0.22f).alpha(0f).setDuration(100)
                .setInterpolator(android.view.animation.AccelerateInterpolator(1.2f))
                .withEndAction { out.visibility = View.GONE; out.translationX = 0f; out.alpha = 1f }.start()
            inn.animate().cancel()
            if (inn.visibility != View.VISIBLE || inn.alpha == 1f && inn.translationX == 0f) { inn.translationX = dir * w * 0.22f; inn.alpha = 0f }
            inn.visibility = View.VISIBLE
            inn.animate().translationX(0f).alpha(1f).setDuration(200).setStartDelay(0)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        } else {
            tabViews.forEachIndexed { k, v -> v.animate().cancel(); v.translationX = 0f; v.alpha = 1f; v.visibility = if (k == currentTab) View.VISIBLE else View.GONE }
        }
        navItems.forEachIndexed { k, (ic, tx) ->
            val on = k == currentTab
            ic.imageTintList = android.content.res.ColorStateList.valueOf(if (on) C.primary else C.mute)
            tx.setTextColor(if (on) C.primary else C.mute)
            (ic.parent as View).background = touchable(rounded(if (on) C.soft else Color.TRANSPARENT, 16), ripple(C.primary))
            if (on && animate) {
                // pulinho no ícone da guia escolhida
                ic.animate().cancel(); ic.scaleX = 0.8f; ic.scaleY = 0.8f
                ic.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
            }
        }
        if (visibleNow) render()
    }

    /**
     * Área das guias que entende deslizar o dedo para os lados:
     * da direita para a esquerda vai para a próxima guia; da esquerda para a direita, volta.
     * Rolar a lista para cima e para baixo continua igual.
     */
    private inner class SwipeFrame : FrameLayout(this@MainActivity) {
        private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        private var sx = 0f; private var sy = 0f; private var x0 = 0f; private var dragging = false; private var side = 0; private var pid = 0
        private fun at(e: android.view.MotionEvent) = e.findPointerIndex(pid).let { if (it >= 0) it else 0 }
        private var vt: android.view.VelocityTracker? = null
        private var settle: android.animation.ValueAnimator? = null

        private fun sideways(e: android.view.MotionEvent): Boolean {
            val dx = kotlin.math.abs(e.getX(at(e)) - sx); val dy = kotlin.math.abs(e.getY(at(e)) - sy)
            if (dragging || e.pointerCount > 1 || dx <= slop || dx <= dy * 1.2f) return dragging
            dragging = true; x0 = e.getX(at(e)); parent?.requestDisallowInterceptTouchEvent(true)
            tabViews.forEach { it.animate().cancel() }
            return true
        }
        /** As duas guias andam juntas com o dedo, lado a lado. */
        private fun place(dx: Float) {
            val s = if (dx < 0) 1 else -1; val near = tabViews.getOrNull(currentTab + s)
            if (s != side) { tabViews.getOrNull(currentTab + side)?.takeIf { side != 0 }?.visibility = View.GONE; side = s; if (near != null) prepare(currentTab + s) }
            tabViews[currentTab].apply { alpha = 1f; translationX = if (near == null) dx * 0.15f else dx }
            near?.apply { alpha = 1f; visibility = View.VISIBLE; translationX = dx + s * this@SwipeFrame.width }
        }
        fun finishSettle() { settle?.end(); settle = null }

        override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { finishSettle(); pid = e.getPointerId(0); sx = e.x; sy = e.y; dragging = false; vt?.recycle(); vt = android.view.VelocityTracker.obtain(); vt?.addMovement(e) }
                android.view.MotionEvent.ACTION_MOVE -> { vt?.addMovement(e); return sideways(e) }
            }
            return false
        }

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            vt?.addMovement(e)
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_MOVE -> if (sideways(e)) place(e.getX(at(e)) - x0)
                android.view.MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(e.actionIndex) == pid) {      // o outro dedo continua de onde este parou
                    val i = if (e.actionIndex == 0) 1 else 0; x0 += e.getX(i) - e.getX(e.actionIndex); pid = e.getPointerId(i)
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    vt?.computeCurrentVelocity(1000); val vx = vt?.xVelocity ?: 0f; vt?.recycle(); vt = null
                    if (!dragging) return true
                    dragging = false
                    val dx = e.getX(at(e)) - x0; val step = if (e.actionMasked == android.view.MotionEvent.ACTION_CANCEL) 0 else Swipe.step(dx, vx, width, resources.displayMetrics.density)
                    val target = if (currentTab + step in tabViews.indices) currentTab + step else currentTab
                    val to = -(target - currentTab) * width.toFloat()
                    settle = android.animation.ValueAnimator.ofFloat(dx, to).apply {
                        duration = (120 + 120 * kotlin.math.abs(to - dx) / maxOf(1, width)).toLong().coerceIn(120, 240)
                        interpolator = android.view.animation.DecelerateInterpolator(1.6f)
                        addUpdateListener { if (side != 0) { val v = it.animatedValue as Float; tabViews[currentTab].translationX = if (tabViews.getOrNull(currentTab + side) == null) v * 0.15f else v; tabViews.getOrNull(currentTab + side)?.translationX = v + side * width } }
                        addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { side = 0; settle = null; selectTab(target, false) } })
                        start()
                    }
                }
            }
            return true
        }
    }
    /** Deixa a guia vizinha atualizada antes de ela aparecer pelo lado. */
    private fun prepare(i: Int) { when (i) { 1 -> renderSuggestions(); 2 -> renderBipagem(); 3 -> renderResumo() } }

    private fun section(title: String, sub: String? = null): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(24), dp(4), dp(8))
        addView(label(title, 18f, C.ink, true))
        if (sub != null) addView(label(sub, 14f, C.mute).apply { setPadding(0, dp(5), 0, 0); setLineSpacing(0f, 1.2f) })
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = softCard(20, 7)
        setPadding(dp(23), dp(21), dp(23), dp(21))
    }

    private fun scrollPage(body: LinearLayout): View = android.widget.ScrollView(this).apply {
        isFillViewport = true; clipToPadding = false
        addView(body.apply { setPadding(dp(16), dp(14), dp(16), dp(28)) })
    }

    private var visibleNow = false
    /** Veio do mapa para marcar os CEPs. */
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); pedido(i); if (i.getBooleanExtra("ceps", false)) { selectTab(1); ui.postDelayed({ if (!isFinishing) cepSheet() }, 350) } }

    override fun onResume() {
        super.onResume()
        if (Theme.isDark(this) != shownDark) { recreate(); return }
        visibleNow = true; GuideReturn.esconde(); refresh()
        if (abrirEntregas) { abrirEntregas = false; selectTab(0); openDeliveryApp(askIfUnknown = true); return }
        // primeira configuração deste aparelho, ou volta de uma tela que o guia abriu: mostra o guia no passo certo
        if (Setup.deveAbrir(this, ReaderService.isEnabled(this), android.os.SystemClock.elapsedRealtime(), GuideScreens.boot(this))) startActivity(GuideReturn.intent(this))
        else askDailyPrice()
    }
    companion object {
        /** Botão final do guia: abre o app de entregas (ou pergunta qual é). */
        const val ABRIR_ENTREGAS = "abrir_entregas"
        private var abrirEntregas = false       // vale uma vez, mesmo se a tela for refeita ao trocar de tema
    }
    private fun pedido(i: Intent) { if (i.getBooleanExtra(ABRIR_ENTREGAS, false)) { i.removeExtra(ABRIR_ENTREGAS); abrirEntregas = true } }
    private fun openGuide() { Setup.quis(this); startActivity(GuideReturn.intent(this)) }

    /** Chave ligada mas serviço parado: só avisa depois de alguns segundos, para não dar alarme falso ao abrir o app. */
    private var semServico = 0L
    private var leituraVista = Setup.Leitura.DESLIGADA
    private fun leitura(): Setup.Leitura {
        val on = ReaderService.isEnabled(this); val up = ReaderService.instance != null
        val now = android.os.SystemClock.elapsedRealtime()
        if (!on || up) semServico = 0L else if (semServico == 0L) semServico = now
        return Setup.leitura(on, up, if (semServico == 0L) 0 else now - semServico)
    }
    private val vigiaLeitura = object : Runnable {
        override fun run() { if (!visibleNow) return; if (leitura() != leituraVista) refresh() else ui.postDelayed(this, 700) }
    }
    override fun onPause() { visibleNow = false; semServico = 0L; ui.removeCallbacks(vigiaLeitura); super.onPause() }

    // memória que sobrevive à desinstalação: grava a cópia ao sair do app (só se mudou)
    override fun onStop() {
        super.onStop()
        val app = applicationContext
        worker.execute { runCatching { Persist.save(app) } }
    }

    // ---------------- cabeçalho ----------------
    private lateinit var headerTitle: TextView
    private lateinit var headerSub: TextView
    private lateinit var statusChip: View
    private lateinit var gearBtn: View
    private lateinit var statsRow: View
    private lateinit var infoBox: LinearLayout

    private fun buildHeader(): View {
        val h = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(18))
            background = GradientDrawable().apply {
                setColor(C.top); val r = dp(24).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // ícone preenchendo o quadrado arredondado (sem sobras brancas)
        top.addView(FrameLayout(this).apply {
            background = getDrawable(R.drawable.ic_launcher_background)
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(12).toFloat()) }
            }
            clipToOutline = true
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_launcher_foreground); scaleX = 1.5f; scaleY = 1.5f
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
        headerTitle = label("PackRota", 22f, Color.WHITE, strong = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.1f) }
        titles.addView(headerTitle)
        headerSub = label("Do app de entregas direto para a sua rota", 14f, C.topSub).apply { setPadding(0, dp(4), 0, 0); setLineSpacing(0f, 1.15f) }
        titles.addView(headerSub)
        top.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        gearBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_settings); setPadding(dp(12), dp(12), dp(12), dp(12))
            background = touchable(rounded(Color.argb(38, 255, 255, 255), 99)); contentDescription = "Ajustes"
            setOnClickListener { openSettings() }
        }
        top.addView(gearBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        h.addView(top)

        // status da leitura (guia Painel)
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.argb(38, 255, 255, 255), 99)
            setPadding(dp(12), dp(7), dp(14), dp(7))
        }
        statusDot = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)) }
        statusText = label("", 14f, Color.WHITE, true).apply { setPadding(dp(8), 0, 0, 0) }
        chip.addView(statusDot); chip.addView(statusText)
        statusChip = chip
        // ao lado do nome; com a letra do celular grande ou tela estreita, embaixo dele
        val wrap = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (resources.configuration.fontScale > 1f || resources.configuration.screenWidthDp < 360) titles.addView(chip, wrap.apply { topMargin = dp(6) }) else top.addView(chip, wrap)

        // números: só pacotes e paradas (guias Coleta e Resumo)
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun stat(caption: String): TextView {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val num = label("0", 34f, Color.WHITE, strong = true)
            col.addView(num)
            col.addView(label(caption, 14f, C.topSub).apply { setPadding(0, dp(3), 0, 0) })
            stats.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return num
        }
        statDeliveries = TextView(this)          // (clientes não aparece no topo)
        statPackages = stat("pacotes")
        statHoods = stat("paradas")
        statsRow = stats
        h.addView(stats, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        // informação própria das guias Paradas e Bipagem
        infoBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        h.addView(infoBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        return h
    }

    /** O topo muda conforme a guia: números em Coleta/Resumo, informação útil em Paradas e Bipagem. */
    private fun renderHeader() {
        val showStats = currentTab == 0 || currentTab == 3
        statsRow.visibility = if (showStats) View.VISIBLE else View.GONE
        statusChip.visibility = if (currentTab == 0) View.VISIBLE else View.GONE
        gearBtn.visibility = if (currentTab == 3) View.VISIBLE else View.GONE
        infoBox.visibility = if (currentTab == 2) View.VISIBLE else View.GONE
        infoBox.removeAllViews()
        fun big(t: String, sub: String) { headerTitle.text = t; headerSub.text = sub }
        headerSub.visibility = if (currentTab == 0) View.GONE else View.VISIBLE      // no Painel, a leitura fica ao lado do nome
        when (currentTab) {
            1 -> {
                val rev = stops.count { it.review != null }
                val sug = sugs.size
                big(if (stops.isEmpty()) "Nenhuma parada ainda" else if (rev + sug == 0) "Tudo pronto para o Circuit ✓" else "${rev + sug} para conferir",
                    if (stops.isEmpty()) "Leia a lista na guia Painel" else "${stops.size} paradas · $rev com ⚠ · $sug possíveis junções")
            }
            2 -> {
                val total = stops.sumOf { it.packages }
                val done = ScanStore.totalScanned(this)
                big("$done de $total bipados", if (total == 0) "Leia a lista na guia Painel" else if (done >= total) "Todos os pacotes conferidos ✓" else "Faltam ${total - done} pacotes")
                infoBox.addView(bar(if (total == 0) 0f else done.toFloat() / total, C.topOk).apply {
                    background = rounded(Color.argb(60, 255, 255, 255), 99)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)))
            }
            3 -> big("PackRota", "Seus números e ganhos")
            else -> big("PackRota", "")
        }
    }

    // ---------------- guia COLETA ----------------
    private fun buildColeta(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        actionHolder = FrameLayout(this)
        hallTop = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(hallTop)
        box.addView(actionHolder)
        hallShortcuts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(hallShortcuts)
        // "Ao iniciar, abre" fica nos Ajustes (engrenagem na guia Resumo); o texto continua sendo atualizado aqui
        appLine = label("", 14f, C.mute)
        howHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true
            setOnClickListener { howOpen = !(howOpen ?: items.isEmpty()); renderHall() }
        }
        howHead.addView(section("Como usar"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        howArrow = label("▾", 22f, C.mute, true).apply { gravity = Gravity.CENTER; minWidth = dp(48); setPadding(0, dp(16), 0, 0) }
        howHead.addView(howArrow)
        box.addView(howHead)
        howCard = buildEmpty()
        box.addView(howCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(pill("Começar lista nova", R.drawable.ic_delete, rounded(C.card, 16, C.outline), C.danger) { confirmClear() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(22) })
        box.addView(label("Apaga os pacotes e a bipagem de hoje. A memória da região continua.", 14f, C.mute).apply { setPadding(dp(4), dp(6), dp(4), dp(8)) })
        return scrollPage(box)
    }

    // ---------------- guia PARADAS (revisão + Excel) ----------------
    private var onlyReview = false
    private var shown: List<Organizer.Stop> = emptyList()
    private val stopNo = java.util.IdentityHashMap<Organizer.Stop, Int>()
    private lateinit var chipAll: TextView
    private lateinit var chipReview: TextView
    private lateinit var paradasEmpty: TextView
    private lateinit var suggestBox: LinearLayout

    /** Bloco "Mesma parada?": pares parecidos para você confirmar. */
    private var allPairs = false      // mostra um par por vez, para a lista não ficar lá embaixo
    private fun renderSuggestions() {
        suggestBox.removeAllViews()
        val list = sugs
        if (list.isEmpty()) return
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(C.orangeSoft, 20, C.orangeLine, 1)
            setPadding(dp(14), dp(12), dp(14), dp(10))
        }
        c.addView(label("Mesma parada?", 18f, C.orangeInk, true))
        c.addView(label("Estes pares parecem ser o mesmo lugar. Confirme para o Excel sair certo.", 14f, C.orangeInk).apply { setPadding(0, dp(3), 0, dp(6)) })
        (if (allPairs) list else list.take(1)).forEach { sg ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = rounded(C.card, 14); setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            fun line(st: Organizer.Stop) = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(2), 0, dp(2))
                addView(label("${stopNo[st] ?: ""}", 14f, Color.WHITE, strong = true, fit = true).apply { gravity = Gravity.CENTER; background = rounded(C.fill, 9) }, LinearLayout.LayoutParams(dp(30), dp(30)))
                addView(label(st.title, 16f, C.ink, true).apply { setPadding(dp(8), 0, 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(label("${st.packages} pac.", 14f, C.mute))
            }
            r.addView(line(sg.a)); r.addView(line(sg.b))
            r.addView(label(sg.why, 14f, C.mute).apply { setPadding(0, dp(4), 0, dp(8)) })
            val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btns.addView(label("Juntar", 16f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; minHeight = dp(52); background = touchable(rounded(C.fill, 16)); setPadding(0, dp(14), 0, dp(14)); isClickable = true
                setOnClickListener { Organizer.merge(this@MainActivity, sg.a, sg.b); refresh() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            btns.addView(label("Não", 16f, C.ink, true).apply {
                gravity = Gravity.CENTER; minHeight = dp(52); background = touchable(rounded(C.card, 16, C.outline, 1), ripple(C.ink)); setPadding(0, dp(14), 0, dp(14)); isClickable = true
                setOnClickListener { Organizer.reject(this@MainActivity, sg.a, sg.b); refresh() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(btns)
            c.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        if (list.size > 1) c.addView(label(if (allPairs) "Mostrar só um" else "Ver mais ${list.size - 1}", 16f, C.orangeInk, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(12)); setOnClickListener { allPairs = !allPairs; renderSuggestions() }
        })
        suggestBox.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    }

    private fun buildParadas(): View {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(4))
            layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        head.addView(pill("Gerar Excel para o Circuit", R.drawable.ic_download, rounded(C.fill, 16), Color.WHITE, 18f) { export() }.apply { minimumHeight = dp(60) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tool(text: String, ic: Int, act: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; minimumHeight = dp(52); setPadding(dp(8), dp(12), dp(8), dp(12)); isClickable = true
            background = touchable(rounded(C.soft, 16), ripple(C.primary)); setOnClickListener { act() }
            addView(icon(ic, C.primary, 20), LinearLayout.LayoutParams(dp(20), dp(20))); addView(label(text, 16f, C.primary, true, fit = true).apply { setPadding(dp(8), 0, 0, 0) })
        }
        tools.addView(tool("Mapa e rota", R.drawable.ic_pin) { if (stops.isEmpty()) Toast.makeText(this, "Leia a lista na guia Painel primeiro", Toast.LENGTH_SHORT).show() else startActivity(Intent(this, MapActivity::class.java)) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        tools.addView(tool("Meus CEPs", R.drawable.ic_list) { cepSheet() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        head.addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        checkLine = label("", 14f, C.ok, true).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(12), dp(4), 0); setLineSpacing(0f, 1.2f); setOnClickListener { if (day.out.isNotEmpty()) outSheet() } }
        head.addView(checkLine)
        circuitLine = label("", 14f, C.primary, true).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = dp(48); setPadding(dp(4), dp(8), dp(4), dp(8)); setLineSpacing(0f, 1.2f); setOnClickListener { toggleCircuit() } }
        head.addView(circuitLine); renderCircuitLine()
        head.addView(tool("Preencher pacotes no Circuit", R.drawable.ic_box) { fillCircuit() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        head.addView(label("Depois de importar a planilha: o PackRota põe a quantidade em cada parada", 14f, C.mute).apply { setPadding(dp(4), dp(6), dp(4), 0); setLineSpacing(0f, 1.2f) })
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(16), 0, dp(4)) }
        chipAll = label("", 14f, C.ink, true).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(8), dp(14), dp(8)); setOnClickListener { onlyReview = false; render() } }
        chipReview = label("", 14f, C.ink, true).apply { gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(8), dp(14), dp(8)); setOnClickListener { onlyReview = true; render() } }
        chips.addView(chipAll); chips.addView(chipReview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        chips.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        chips.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_search); imageTintList = android.content.res.ColorStateList.valueOf(C.primary)
            setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Pesquisar parada"
            background = touchable(rounded(C.soft, 99), ripple(C.primary)); setOnClickListener { searchStops() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        head.addView(chips)
        suggestBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        head.addView(suggestBox)
        head.addView(label("Toque numa parada para marcar como certa, corrigir o endereço, juntar, separar ou remover.", 14f, C.mute)
            .apply { setPadding(dp(2), dp(6), dp(2), dp(6)); setLineSpacing(0f, 1.2f) })
        paradasEmpty = label("Nenhuma parada ainda. Use a guia Painel para ler a lista do app de entregas.", 16f, C.mute).apply {
            setPadding(dp(24), dp(30), dp(24), dp(30)); gravity = Gravity.CENTER
            layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        return ListView(this).apply {
            divider = null; dividerHeight = 0; selector = GradientDrawable().apply { setColor(Color.TRANSPARENT) }
            clipToPadding = false; setPadding(0, 0, 0, dp(24))
            addHeaderView(head, null, false)
            addFooterView(paradasEmpty, null, false)
            this.adapter = this@MainActivity.adapter
        }
    }

    private lateinit var checkLine: TextView
    /** Conferência: paradas e pacotes na rota, o que ficou fora do CEP, e se tudo o que foi lido está em algum lugar. */
    private fun renderCheck() {
        val d = day
        checkLine.visibility = if (d.items.isEmpty()) View.GONE else View.VISIBLE
        checkLine.minHeight = if (d.out.isEmpty()) 0 else dp(48)
        checkLine.setTextColor(if (d.problem != null) C.danger else C.ok)
        checkLine.text = d.problem?.let { "⚠ $it" } ?: ("✓ Conferido: ${Day.stops(d.route.size)} · ${Day.packs(d.packages)} na rota" +
            if (d.out.isEmpty()) "" else "\n${Day.stops(d.out.size)} · ${Day.packs(d.outPackages)} fora do seu CEP · tocar para ver")
    }

    /** CEPs que a pessoa faz: um ou mais. Vazio = não separa nada. */
    private fun cepSheet() {
        val mine = Region.ceps(this)
        sheet("Meus CEPs", if (mine.isEmpty()) "Escreva o começo do CEP que você faz. O que for de outro CEP é separado da rota, sem apagar." else "Paradas de outros CEPs são separadas da rota, sem apagar.",
            listOf(SheetItem("Adicionar CEP", "Ex.: 05791 (vale para todos que começam assim)", iconRes = R.drawable.ic_pin, tint = C.primary) { askCep() }) +
            mine.map { c -> SheetItem((if (c.length > 5) c.take(5) + "-" + c.drop(5) else c) + " · eu faço", "Tocar para remover este CEP", iconRes = R.drawable.ic_delete, tint = C.danger) {
                Ask(this, Ask.Kind.DANGER, "Remover o CEP $c?", "As paradas desse CEP podem sair da rota.")
                    .danger("Remover") { Region.remove(this, c); refresh(); Toast.makeText(this, "CEP $c removido", Toast.LENGTH_SHORT).show(); ui.postDelayed({ quietSheet = true; cepSheet() }, 250) }.other("Cancelar").show() } } +
            (if (day.out.isEmpty()) emptyList() else listOf(SheetItem("Fora do meu CEP", "${Day.stops(day.out.size)} · ${Day.packs(day.outPackages)}", iconRes = R.drawable.ic_list, tint = C.orange) { outSheet() })) +
            suggestedCeps(mine).let { l -> if (l.isEmpty()) emptyList() else listOf(SheetItem("Escolher da lista de hoje", "${l.size} CEPs que você ainda não marcou", iconRes = R.drawable.ic_list, tint = C.mute) { suggestSheet() }) })
    }
    /** CEPs das paradas de hoje que a pessoa não marcou: (começo do CEP, paradas). */
    private fun suggestedCeps(mine: List<String>) = (day.route + day.out).mapNotNull { it.cep?.let { c -> "%08d".format(c).take(5) } }.groupingBy { it }.eachCount()
        .filterKeys { k -> mine.none { it.startsWith(k) || k.startsWith(it) } }.entries.sortedByDescending { it.value }.map { it.key to it.value }
    /** Tela separada: misturadas com os CEPs escolhidos, as sugestões pareciam CEPs que não saíam da lista. */
    private fun suggestSheet() = sheet("CEPs da lista de hoje", "Estes não estão marcados. Toque só no CEP que você faz.", suggestedCeps(Region.ceps(this)).map { (c, n) ->
        SheetItem("Adicionar $c", Day.stops(n), iconRes = R.drawable.ic_add, tint = C.primary) { Region.add(this, c); refresh(); ui.postDelayed({ quietSheet = true; cepSheet() }, 250) } })
    private fun askCep() {
        val e = android.widget.EditText(this).apply { inputType = android.text.InputType.TYPE_CLASS_PHONE; hint = "05791" }
        val ask = Ask(this, Ask.Kind.INFO, "Adicionar CEP", "De 5 a 8 números. Pode adicionar mais de um.", R.drawable.ic_pin).field(e)
        ask.main("Adicionar", { Region.clean(e.text.toString()) != null || ask.fail("CEP precisa ter de 5 a 8 números") }) {
                Region.clean(e.text.toString())?.let { c -> Region.add(this, c); refresh(); ui.postDelayed({ quietSheet = true; cepSheet() }, 250) }
            }.other("Cancelar").show()
    }
    private fun outSheet() = sheet("Fora do meu CEP", "Não vão para o Excel nem contam no ganho. Toque para trazer de volta.", day.out.map { st ->
        SheetItem(st.title, listOf(st.cepText.ifBlank { st.ceps.map { "%08d".format(it).take(5) }.distinct().joinToString("/") }, st.district, Day.packs(st.packages), st.clients.joinToString(", ") { it.first.name }).filter { it.isNotBlank() }.joinToString(" · "),
            iconRes = R.drawable.ic_pin, tint = C.orange) { Region.keep(this, st, true); refresh(); Toast.makeText(this, "Voltou para a rota", Toast.LENGTH_SHORT).show() }
    }, searchable = true)

    /** Aumentar ou diminuir os pacotes, por cliente. A quantidade lida fica guardada para poder voltar. */
    private fun quantitySheet(st: Organizer.Stop) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val now = st.clients.map { it.first.qty }.toMutableList()
        st.clients.forEachIndexed { i, (d, n) ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = rounded(C.bg, 18); setPadding(dp(14), dp(10), dp(8), dp(10)) }
            val num = label("${now[i]}", 22f, C.ink, strong = true).apply { gravity = Gravity.CENTER; maxLines = 1; minWidth = dp(46); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            fun step(t: String, by: Int) = label(t, 22f, C.primary, true).apply {
                gravity = Gravity.CENTER; background = touchable(rounded(C.soft, 99), ripple(C.primary)); contentDescription = (if (by > 0) "Aumentar" else "Diminuir") + " pacotes de ${d.name}"
                setOnClickListener { now[i] = (now[i] + by).coerceIn(1, 999); num.text = "${now[i]}" }
            }
            r.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(label(d.name, 16f, C.ink, true)); addView(label(listOf(n.comp, "lido: ${d.count.coerceAtLeast(1)}").filter { it.isNotBlank() }.joinToString(" · "), 14f, C.mute)) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(step("−", -1), LinearLayout.LayoutParams(dp(48), dp(48))); r.addView(num, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)); r.addView(step("+", 1), LinearLayout.LayoutParams(dp(48), dp(48)))
            box.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) topMargin = dp(8) })
        }
        Ask(this, Ask.Kind.INFO, "Pacotes desta parada", iconRes = R.drawable.ic_box).body(box)
            .main("Salvar") { st.clients.forEachIndexed { i, (d, _) -> if (now[i] != d.qty) Store.setManual(this, d, now[i]) }; refresh() }
            .other("Voltar ao lido") { st.clients.forEach { (d, _) -> Store.setManual(this, d, 0) }; refresh() }
            .other("Cancelar").show()
    }

    /** Lupa: procura em TODAS as paradas (rua, número, bairro, nome do cliente, complemento) e abre as opções. */
    private fun searchStops() {
        if (stops.isEmpty()) { Toast.makeText(this, "Nenhuma parada ainda", Toast.LENGTH_SHORT).show(); return }
        sheet("Pesquisar paradas", "Digite rua, número, bairro ou nome do cliente", stops.map { st ->
            val no = stopNo[st] ?: 0
            val who = st.clients.joinToString(", ") { it.first.name }
            SheetItem("$no · ${st.title}", listOf(st.district, who, "${st.packages} pac.").filter { it.isNotBlank() }.joinToString(" · ") +
                (st.review?.let { "  ⚠" } ?: "") + " " + st.clients.joinToString(" ") { it.second.comp },
                iconRes = R.drawable.ic_pin, tint = if (st.review != null) C.warn else C.primary) { stopActions(st) }
        }, searchable = true)
    }

    // ---------------- guia BIPAGEM ----------------
    private lateinit var scanBody: LinearLayout

    private fun buildBipagem(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(pill("Abrir câmera e bipar", R.drawable.ic_barcode,
            rounded(C.fill, 16), Color.WHITE, 18f) {
            if (items.isEmpty()) Toast.makeText(this, "Leia a lista na guia Painel primeiro", Toast.LENGTH_SHORT).show()
            else startActivity(Intent(this, ScanActivity::class.java))
        }.apply { minimumHeight = dp(60) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(label("Bipe o código de barras de cada pacote: o app mostra a parada e o cliente. Na primeira vez, mostre a etiqueta inteira para o app aprender o código.", 14f, C.mute)
            .apply { setPadding(dp(4), dp(10), dp(4), 0); setLineSpacing(0f, 1.2f) })
        scanBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(scanBody)
        return scrollPage(box)
    }

    private fun renderBipagem() {
        scanBody.removeAllViews()
        val total = stops.sumOf { it.packages }
        val done = ScanStore.totalScanned(this)
        val c = card()
        c.addView(label("$done de $total pacotes bipados", 18f, C.ink, true))
        c.addView(bar(if (total == 0) 0f else done.toFloat() / total, C.ok), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(10) })
        scanBody.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        val missing = stops.mapIndexedNotNull { i, st ->
            val need = st.packages
            val got = st.clients.sumOf { ScanStore.scannedFor(this, ScanStore.clientKey(it.first)) }
            if (got < need) Triple(i + 1, st, need - got) else null
        }
        scanBody.addView(section("Faltando bipar", if (missing.isEmpty() && total > 0) "Tudo conferido!" else "${missing.sumOf { it.third }} pacote(s) em ${missing.size} parada(s)"))
        missing.take(60).forEach { (no, st, left) ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(7), dp(4), dp(7)) }
            r.addView(label("$no", 14f, Color.WHITE, strong = true, fit = true).apply { gravity = Gravity.CENTER; background = rounded(C.fill, 9) }, LinearLayout.LayoutParams(dp(30), dp(30)))
            r.addView(label(st.title, 16f, C.ink).apply { setPadding(dp(10), 0, dp(8), 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(label("faltam $left", 14f, C.danger, true))
            scanBody.addView(r)
        }
        if (done > 0) scanBody.addView(link("Zerar bipagem desta lista") {
            Ask(this, Ask.Kind.DANGER, "Zerar bipagem?", "Os pacotes bipados voltam a zero. Os códigos aprendidos continuam.", R.drawable.ic_barcode)
                .danger("Zerar") { ScanStore.resetRound(this); refresh() }.other("Cancelar").show()
        })
    }

    private fun bar(frac: Float, color: Int): View = LinearLayout(this).apply {
        background = rounded(C.line, 99); clipToOutline = true
        addView(View(context).apply { background = rounded(color, 99) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, frac.coerceIn(0f, 1f)))
        addView(View(context), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - frac.coerceIn(0f, 1f)))
    }

    // ---------------- guia RESUMO ----------------
    private lateinit var resumoBody: LinearLayout
    private lateinit var priceInput: android.widget.EditText

    private fun buildResumo(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resumoBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(resumoBody)

        box.addView(section("Valor do pacote hoje", "O app pergunta todo dia: domingo e feriado podem pagar diferente."))
        val pc = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = softCard(20, 7)
            setPadding(dp(23), dp(21), dp(23), dp(21))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("R$", 16f, C.primary, true).apply { gravity = Gravity.CENTER; background = rounded(C.soft, 99) },
            LinearLayout.LayoutParams(dp(38), dp(38)))
        priceDay = label("Você recebe por pacote hoje", 16f, C.ink, true).apply { setPadding(dp(10), 0, 0, 0) }
        top.addView(priceDay)
        pc.addView(top)
        val field = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(C.bg, 16, C.outline, 1); setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        field.addView(label("R$", 28f, C.mute, true))
        priceInput = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(price().takeIf { it > 0 }?.let { String.format(Locale("pt", "BR"), "%.2f", it) } ?: ""); hint = "0,00"; textSize = 34f
            setTextColor(C.ink); setHintTextColor(C.hint)
            typeface = F.of(context, 700)
            background = null; setPadding(dp(10), dp(8), 0, dp(8)); setSelectAllOnFocus(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (settingPrice) return
                    setTodayPrice(s?.toString() ?: "")
                    renderResumo()
                }
            })
            // ao sair do campo: mostra bonito, "2,70"
            setOnFocusChangeListener { v, has ->
                if (!has) {
                    val p = price()
                    if (p > 0) (v as android.widget.EditText).setText(String.format(Locale("pt", "BR"), "%.2f", p))
                    hideKeyboard(v)
                }
            }
            setOnEditorActionListener { v, _, _ -> v.clearFocus(); hideKeyboard(v); true }
        }
        field.addView(priceInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        pc.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        priceSummary = label("", 14f, C.ink, true).apply { setPadding(dp(2), dp(12), dp(2), 0) }
        pc.addView(priceSummary)
        box.addView(pc)

        memoriaBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(section("Memória da região", "O PackRota aprende ruas, correções e condomínios que você junta. Fica só no seu celular."))
        box.addView(memoriaBody)
        historyBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(section("Ganhos e calendário", "Veja o período ou toque num dia do calendário."))
        box.addView(historyBody)
        return scrollPage(box)
    }

    private lateinit var memoriaBody: LinearLayout
    private lateinit var priceSummary: TextView
    private lateinit var priceDay: TextView

    private fun hideKeyboard(v: View) {
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
    }
    private lateinit var historyBody: LinearLayout

    // valor do pacote: um por dia (domingo e feriado podem pagar diferente)
    private fun todayKey() = ymd.format(Date())
    private fun prices() = runCatching { org.json.JSONObject(prefs.getString("precos", "{}")!!) }.getOrDefault(org.json.JSONObject())
    private fun parseMoney(s: String?) = s?.replace("R$", "")?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
    private fun priceOf(day: String): Double = parseMoney(prices().optString(day, ""))
    private fun price(): Double = priceOf(todayKey())
    private fun legacyPrice(): Double = parseMoney(prefs.getString("valor_pacote", ""))
    private fun setTodayPrice(s: String) {
        val p = prices()
        if (parseMoney(s) > 0) p.put(todayKey(), s) else p.remove(todayKey())
        prefs.edit().putString("precos", p.toString()).putString("valor_pacote", s).apply()
    }
    /** Valor usado num dia do histórico: o daquele dia; se não tiver, o último informado. */
    private fun dayValue(k: String, o: org.json.JSONObject?): Double =
        o?.optDouble("valor", 0.0)?.takeIf { it > 0 } ?: priceOf(k).takeIf { it > 0 } ?: legacyPrice()
    private fun fmt2(v: Double) = String.format(Locale("pt", "BR"), "%.2f", v)
    private var settingPrice = false

    /** Sugestão para hoje: o valor do último dia da mesma semana (ex.: domingo passado); senão, o último usado. */
    private fun suggestedPrice(): Double {
        val p = prices(); val keys = p.keys().asSequence().sortedDescending().toList()
        val dow = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK)
        val same = keys.firstOrNull { k -> runCatching { java.util.Calendar.getInstance().apply { time = ymd.parse(k)!! }.get(java.util.Calendar.DAY_OF_WEEK) == dow }.getOrDefault(false) }
        return parseMoney(same?.let { p.optString(it) }) .takeIf { it > 0 } ?: keys.firstOrNull()?.let { parseMoney(p.optString(it)) }?.takeIf { it > 0 } ?: legacyPrice()
    }

    /** Pergunta o valor do pacote uma vez por dia (só para quem já usou o valor antes). */
    private fun askDailyPrice(force: Boolean = false) {
        val today = todayKey()
        if (!force && (price() > 0 || prefs.getString("preco_perguntado", "") == today || legacyPrice() <= 0)) return
        prefs.edit().putString("preco_perguntado", today).apply()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val field = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(C.bg, 16, C.outline, 1); setPadding(dp(16), dp(2), dp(16), dp(2))
        }
        field.addView(label("R$", 28f, C.mute, true))
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(suggestedPrice().takeIf { it > 0 }?.let { fmt2(it) } ?: ""); hint = "0,00"; textSize = 34f
            setTextColor(C.ink); setHintTextColor(C.hint); background = null; setPadding(dp(10), dp(8), 0, dp(8)); setSelectAllOnFocus(true)
            typeface = F.of(context, 700)
        }
        field.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(field)
        // valores recentes, um toque
        val recent = prices().let { p -> p.keys().asSequence().sortedDescending().map { parseMoney(p.optString(it)) }.filter { it > 0 }.distinct().take(3).toList() }
        if (recent.size > 1) {
            body.addView(label("Valores recentes", 14f, C.mute, true).apply { setPadding(dp(2), dp(14), 0, dp(6)) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            recent.forEach { v ->
                row.addView(label("R$ ${fmt2(v)}", 16f, C.primary, true).apply {
                    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(10), dp(9), dp(10), dp(9)); background = rounded(C.soft, 99)
                    setOnClickListener { input.setText(fmt2(v)); input.setSelection(input.text.length) }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
            }
            body.addView(row)
        }
        val dayName = SimpleDateFormat("EEEE, d 'de' MMMM", Locale("pt", "BR")).format(Date()).replaceFirstChar { it.uppercase() }
        panel("Quanto vale o pacote hoje?", "$dayName · domingo e feriado podem pagar diferente", body, "Confirmar") {
            val v = parseMoney(input.text.toString())
            if (v > 0) { setTodayPrice(fmt2(v)); render() }
        }
    }

    /** Painel de baixo com título, conteúdo livre e botão principal. */
    private fun panel(title: String, subtitle: String?, body: View, button: String, onButton: () -> Unit): android.app.Dialog {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val r = dp(24).toFloat()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(C.cardHi); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            setPadding(dp(20), dp(10), dp(20), dp(18))
        }
        root.addView(View(this).apply { background = rounded(C.line, 99) },
            LinearLayout.LayoutParams(dp(40), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
        root.addView(label(title, 22f, C.ink, strong = true))
        if (!subtitle.isNullOrBlank()) root.addView(label(subtitle, 14f, C.mute).apply { setPadding(0, dp(4), 0, 0) })
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        root.addView(label(button, 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(54); setPadding(0, dp(15), 0, dp(15))
            background = touchable(rounded(C.fill, 16))
            setOnClickListener { dialog.dismiss(); onButton() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM); setDimAmount(0.45f)
        }
        dialog.show()
        return dialog
    }
    private fun money(v: Double) = java.text.NumberFormat.getCurrencyInstance(Locale("pt", "BR")).format(v)

    // ---- Resumo: métricas escolhidas, períodos e calendário ----
    private val METRICS = listOf("pacotes", "paradas", "clientes", "prédios/condomínios", "bairros", "bipados")
    private fun chosenMetrics(): Set<String> =
        (prefs.getString("resumo_metricas", null) ?: "pacotes,paradas").split(',').filter { it in METRICS }.toSet()
    private var calMonth: java.util.Calendar = java.util.Calendar.getInstance()
    private var selDay: String? = null
    private val ymd get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private var metricValues: Map<String, String> = emptyMap()

    /** Escolher o que aparece em "Hoje": cartões que você liga e desliga com um toque. */
    private fun chooseMetrics() {
        val chosen = chosenMetrics().toMutableSet()
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val icons = mapOf("pacotes" to R.drawable.ic_box, "paradas" to R.drawable.ic_pin, "clientes" to R.drawable.ic_person,
            "prédios/condomínios" to R.drawable.ic_list, "bairros" to R.drawable.ic_chart, "bipados" to R.drawable.ic_barcode)
        fun paint(tile: LinearLayout, k: String) {
            val on = k in chosen
            tile.background = if (on) rounded(C.soft, 18, C.primary, 2) else rounded(C.card, 18, C.outline, 1)
            (tile.getChildAt(0) as LinearLayout).getChildAt(2).let { chk ->
                (chk as TextView).text = if (on) "✓" else ""
                chk.background = if (on) rounded(C.fill, 99) else rounded(C.card, 99, C.outline, 2)
            }
        }
        METRICS.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(10)) }
            pair.forEachIndexed { i, k ->
                val tile = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(12), dp(14)) }
                val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                top.addView(FrameLayout(this).apply {
                    background = rounded(C.soft, 12)
                    addView(icon(icons[k] ?: R.drawable.ic_box, C.primary, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(34), dp(34)))
                top.addView(label("", 14f, Color.WHITE, true).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(0) })
                // espaço entre ícone e marcador
                top.addView(View(this), 1, LinearLayout.LayoutParams(0, 1, 1f))
                tile.addView(top)
                tile.addView(label(metricValues[k] ?: "0", 22f, C.ink, true).apply { setPadding(0, dp(10), 0, 0) })
                tile.addView(label(k.replaceFirstChar { it.uppercase() }, 14f, C.mute).apply { setPadding(0, dp(2), 0, 0) })
                tile.setOnClickListener { if (k in chosen) chosen -= k else chosen += k; paint(tile, k) }
                paint(tile, k)
                row.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i == 0) marginEnd = dp(10) })
            }
            grid.addView(row)
        }
        panel("O que mostrar em Hoje", "Toque para ligar ou desligar cada número.", grid, "Pronto") {
            prefs.edit().putString("resumo_metricas", METRICS.filter { it in chosen }.joinToString(",")).apply()
            renderResumo()
        }
    }

    private fun chip(text: String, on: Boolean, onClick: () -> Unit) = label(text, 14f, if (on) Color.WHITE else C.ink, true, fit = true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(5), dp(8), dp(5), dp(8))
        background = if (on) rounded(C.fill, 99) else rounded(C.card, 99, C.outline, 1)
        setOnClickListener { onClick() }
    }

    private fun renderResumo() {
        resumoBody.removeAllViews()
        val pac = stops.sumOf { it.packages }
        val pacToday = Gains.packages(this, todayKey())      // todas as rotas de hoje
        val condos = stops.count { it.clients.size > 1 }
        val hoods = stops.groupBy { norm(it.district) }.filterKeys { it.isNotEmpty() }
        val scanned = ScanStore.totalScanned(this)
        val chosen = chosenMetrics()

        // cabeçalho da seção com o seletor
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.isBaselineAligned = false
        head.addView(section("Hoje"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(label("Escolher", 14f, C.primary, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(7), dp(14), dp(7)); background = rounded(C.soft, 99); setOnClickListener { chooseMetrics() }
            setCompoundDrawablesRelativeWithIntrinsicBounds(getDrawable(R.drawable.ic_list)!!.mutate().apply { setTint(C.primary); setBounds(0, 0, dp(16), dp(16)) }, null, null, null)
            compoundDrawablePadding = dp(6)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14); gravity = Gravity.BOTTOM })
        resumoBody.addView(head)

        val all = mapOf(
            "pacotes" to Triple("$pac", "pacotes", C.primary),
            "paradas" to Triple("${stops.size}", "paradas", C.deep),
            "clientes" to Triple("${items.size}", "clientes", C.ink),
            "prédios/condomínios" to Triple("$condos", "prédios/condomínios", C.ink),
            "bairros" to Triple("${hoods.size}", "bairros", C.ink),
            "bipados" to Triple("$scanned", "bipados", C.ok))
        metricValues = all.mapValues { it.value.first }
        val shown = METRICS.filter { it in chosen }.map { all.getValue(it) }
        fun tile(n: String, cap: String, color: Int) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = softCard(18, 6); setPadding(dp(20), dp(18), dp(20), dp(18))
            addView(label(n, 28f, color, strong = true)); addView(label(cap, 14f, C.mute).apply { setPadding(0, dp(4), 0, 0) })
        }
        if (shown.isEmpty()) resumoBody.addView(label("Nada escolhido. Toque em “Escolher” para ver os números do dia.", 14f, C.mute).apply { setPadding(dp(4), 0, dp(4), dp(10)) })
        shown.chunked(2).forEach { pair ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(2)) }
            pair.forEachIndexed { k, (n, cap, col) ->
                val t = tile(n, cap, col)
                if (cap == "bairros") {
                    t.addView(label("Toque para juntar iguais", 14f, C.primary, true).apply { setPadding(0, dp(4), 0, 0) })
                    t.isClickable = true; t.setOnClickListener { districtsSheet() }
                }
                r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (k == 0) marginEnd = dp(2) })
            }
            if (pair.size == 1) r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(10) })
            resumoBody.addView(r)
        }
        if (!priceInput.hasFocus()) {
            val want = price().takeIf { it > 0 }?.let { fmt2(it) } ?: ""
            if (parseMoney(priceInput.text.toString()) != price()) { settingPrice = true; priceInput.setText(want); settingPrice = false }
        }
        priceDay.text = "Você recebe por pacote hoje (" + SimpleDateFormat("EEEE", Locale("pt", "BR")).format(Date()) + ")"
        priceSummary.text = if (price() > 0) "Hoje: $pacToday pacotes × ${money(price())} = ${money(pacToday * price())}" else "Digite o valor para calcular o ganho do dia"

        if ("bairros" in chosen && hoods.isNotEmpty()) {
            resumoBody.addView(section("Pacotes por bairro"))
            val c = card()
            val list = hoods.map { (_, v) -> v[0].district to v.sumOf { it.packages } }.sortedByDescending { it.second }
            val max = list.first().second.coerceAtLeast(1)
            list.take(10).forEach { (name, n) ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
                val t = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                t.addView(label(name, 14f, C.ink).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                t.addView(label("$n", 14f, C.ink, true))
                r.addView(t)
                r.addView(bar(n.toFloat() / max, C.primary), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(7)).apply { topMargin = dp(5) })
                c.addView(r)
            }
            resumoBody.addView(c)
        }

        // memória
        memoriaBody.removeAllViews()
        val m = Memory.stats(this)
        val mc = card().apply { isClickable = true; setOnClickListener { memoryMenu() } }
        val mrow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        listOf(Triple("${m.streets}", "ruas conhecidas", C.primary), Triple("${m.corrections}", "correções", C.deep), Triple("${m.merges}", "junções", C.ok)).forEach { (n, cap, col) ->
            mrow.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(n, 22f, col, strong = true)); addView(label(cap, 14f, C.mute).apply { setPadding(0, dp(2), 0, 0) })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        mrow.addView(label("›", 28f, C.mute, true))
        mc.addView(mrow)
        mc.addView(label("Toque para ver e conferir", 14f, C.primary, true).apply { setPadding(0, dp(10), 0, 0) })
        memoriaBody.addView(mc)

        // histórico (guarda até ~1 ano; um valor por pacote só)
        val today = ymd.format(Date())
        val hist = org.json.JSONObject(prefs.getString("historico", "{}")!!)
        if (price() > 0) hist.optJSONObject(today)?.put("valor", price())
        renderHistory(hist, today)
    }

    /** Bairros de hoje: toque num bairro para dizer que ele é o mesmo que outro (o app aprende). */
    private fun districtsSheet() {
        val hoods = stops.filter { it.district.isNotBlank() }.groupBy { it.district }
            .map { (d, v) -> Triple(d, v.size, v.sumOf { it.packages }) }.sortedByDescending { it.third }
        val merges = Organizer.districtMerges(this)
        val items = hoods.map { (d, n, p) ->
            SheetItem(d, "$n paradas · $p pacotes · tocar para juntar com outro", iconRes = R.drawable.ic_pin, tint = C.primary) { chooseSameDistrict(d, hoods.map { it.first }) }
        } + merges.map { (from, to) ->
            SheetItem("$from → $to", "Juntados por você · tocar para separar", iconRes = R.drawable.ic_list, tint = C.ok) {
                Ask(this, Ask.Kind.WARN, "Separar bairros?", "\"$from\" volta a contar como um bairro separado.")
                    .main("Separar") { Organizer.unmergeDistrict(this, from); refresh() }.other("Cancelar").show()
            }
        }
        sheet("Bairros de hoje", "${hoods.size} bairros · junte os que são o mesmo lugar", items, searchable = true)
    }

    private fun chooseSameDistrict(d: String, all: List<String>) {
        val others = all.filter { it != d }.sortedByDescending { Same.ratio(norm(it).replace(" ", ""), norm(d).replace(" ", "")) }
        sheet("\"$d\" é o mesmo que…", "Escolha o bairro que deve ficar. O app lembra nos próximos dias.",
            others.map { o -> SheetItem(o, null, iconRes = R.drawable.ic_pin, tint = C.primary) {
                Organizer.mergeDistrict(this, d, o); refresh()
                Toast.makeText(this, "Juntado: $d → $o", Toast.LENGTH_SHORT).show()
            } }, searchable = true)
    }

    /** Memória da região: submenu com ruas, correções e junções para conferir. */
    private fun memoryMenu() {
        val m = Memory.stats(this)
        sheet("Memória da região", "Tudo fica só no seu celular.", listOf(
            SheetItem("Ruas conhecidas", "${m.streets} ruas aprendidas pelo app", iconRes = R.drawable.ic_pin, tint = C.primary) { showStreets() },
            SheetItem("Correções", "${m.corrections} endereços que você corrigiu", iconRes = R.drawable.ic_check, tint = C.primary) { showCorrections() },
            SheetItem("Junções", "${m.merges} paradas que você juntou", iconRes = R.drawable.ic_list, tint = C.ok) { showMerges() },
            SheetItem("Salvar cópia agora", savedLine(), iconRes = R.drawable.ic_download, tint = C.primary) {
                worker.execute {
                    val ok = runCatching { Persist.save(applicationContext, force = true) }.getOrDefault(false)
                    ui.post { Toast.makeText(this, if (ok) "Cópia salva em Download/PackRota ✓" else "Nada para salvar ainda", Toast.LENGTH_LONG).show() }
                }
            },
            SheetItem("Restaurar de um arquivo", "Escolha packrota-memoria.json (Download/PackRota)", iconRes = R.drawable.ic_refresh, tint = C.primary) { pickRestore() },
            SheetItem("Apagar memória", "Esquece ruas, correções e junções", iconRes = R.drawable.ic_delete, tint = C.danger, titleColor = C.danger) {
                Ask(this, Ask.Kind.DANGER, "Apagar memória da região?", "O app esquece ruas aprendidas, correções e junções feitas à mão.")
                    .danger("Apagar") { Memory.clear(this); refresh() }.other("Cancelar").show()
            }
        ))
    }

    private val REQ_RESTORE = 42
    private fun savedLine(): String {
        val t = prefs.getLong("persist_em", 0L)
        return if (t == 0L) "Fica em Download/PackRota e volta mesmo se desinstalar o app"
        else "Última cópia: " + SimpleDateFormat("dd/MM 'às' HH:mm", Locale("pt", "BR")).format(Date(t)) + " · Download/PackRota"
    }
    private fun pickRestore() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        runCatching { i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI) }
        startActivityForResult(i, REQ_RESTORE)
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == REQ_RESTORE && resultCode == RESULT_OK && uri != null) {
            val saved = runCatching { Persist.savedAt(applicationContext, uri) }.getOrNull()
            if (saved == null) { Toast.makeText(this, "Esse arquivo não é a memória do PackRota", Toast.LENGTH_LONG).show(); return }
            val date = SimpleDateFormat("dd/MM/yyyy 'às' HH:mm", Locale("pt", "BR")).format(Date(saved))
            val now = Memory.stats(this)
            val losing = if (now.streets + now.corrections + now.merges == 0) "" else
                "\n\nO que está no app agora será trocado: ${now.streets} ruas, ${now.corrections} correções, ${now.merges} junções e os ganhos registrados."
            val ask = Ask(this, if (losing.isEmpty()) Ask.Kind.INFO else Ask.Kind.WARN, "Restaurar esta cópia?", "Cópia de $date.$losing", R.drawable.ic_refresh)
            (if (losing.isEmpty()) ask.main("Restaurar") { restoreFrom(uri) } else ask.danger("Restaurar") { restoreFrom(uri) }).other("Cancelar").show()
        }
    }
    private fun restoreFrom(uri: android.net.Uri) {
        run {
            worker.execute {
                val msg = runCatching { Persist.load(applicationContext, uri); "Memória restaurada ✓" }.getOrElse { "Não deu para restaurar: " + (it.message ?: "arquivo inválido") }
                ui.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); refresh() }
            }
        }
    }

    private fun showStreets() {
        val list = Memory.streetList(this)
        sheet("Ruas conhecidas", "${list.size} ruas", list.map { SheetItem(it, null, iconRes = R.drawable.ic_pin, tint = C.primary) { memoryMenu() } }, searchable = true)
    }

    private fun showCorrections() {
        val list = Memory.correctionList(this)
        sheet("Correções", if (list.isEmpty()) "Você ainda não corrigiu nenhum endereço." else "${list.size} correções — o app usa sempre a versão corrigida",
            list.map { (antes, agora) ->
                SheetItem(agora.split(',').firstOrNull()?.trim().orEmpty().ifBlank { agora }, "Lido antes: $antes", iconRes = R.drawable.ic_check, tint = C.primary) { memoryMenu() }
            }, searchable = true)
    }

    private fun showMerges() {
        val set = getSharedPreferences("organizador", MODE_PRIVATE).getStringSet("juntar", emptySet())!!
        // mostra o nome da rua da lista atual quando der; senão, o que foi guardado
        val names = HashMap<String, String>()
        stops.forEach { st -> st.clients.forEach { (_, n) -> names[n.place] = listOf(n.street, n.number).filter { it.isNotBlank() }.joinToString(", ") } }
        fun nice(place: String) = names[place] ?: place.split('|').let { p -> (p.getOrElse(2) { "" } + " " + p[0]).trim().replaceFirstChar { it.uppercase() } + ", " + p.getOrElse(1) { "" } }
        val list = set.mapNotNull { it.split('§').takeIf { p -> p.size == 2 } }.map { (a, b) -> nice(a) to nice(b) }.sortedBy { it.first }
        sheet("Junções", if (list.isEmpty()) "Você ainda não juntou nenhuma parada." else "${list.size} junções — viram uma parada só no Excel",
            list.map { (a, b) -> SheetItem(a, "junto com $b", iconRes = R.drawable.ic_list, tint = C.ok) { memoryMenu() } }, searchable = true)
    }

    private fun renderHistory(hist: org.json.JSONObject, today: String) {
        historyBody.removeAllViews()
        fun day(k: String) = hist.optJSONObject(k)

        // --- ganhos por período ---
        val per = prefs.getString("periodo", "semanal")!!
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("diário", "semanal", "quinzenal", "mensal").forEach { p ->
            chips.addView(chip(p.replaceFirstChar { it.uppercase() }, p == per) {
                prefs.edit().putString("periodo", p).apply(); renderHistory(hist, today)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        }
        historyBody.addView(chips)
        val now = java.util.Calendar.getInstance()
        val start = (now.clone() as java.util.Calendar).apply {
            when (per) {
                "semanal" -> { firstDayOfWeek = java.util.Calendar.MONDAY; set(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.MONDAY); if (after(now)) add(java.util.Calendar.DAY_OF_MONTH, -7) }
                "quinzenal" -> set(java.util.Calendar.DAY_OF_MONTH, if (now.get(java.util.Calendar.DAY_OF_MONTH) <= 15) 1 else 16)
                "mensal" -> set(java.util.Calendar.DAY_OF_MONTH, 1)
            }
        }
        val from = ymd.format(start.time)
        var pk = 0; var ps = 0; var dias = 0; var ganho = 0.0
        hist.keys().forEach { k -> if (k in from..today) { val o = hist.getJSONObject(k); pk += o.optInt("pac"); ps += o.optInt("paradas"); dias++; ganho += o.optInt("pac") * dayValue(k, o) } }
        val br = SimpleDateFormat("dd/MM", Locale.US)
        val range = if (per == "diário") "Hoje" else "${br.format(start.time)} até hoje"
        historyBody.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(C.top, 20)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            addView(label(range, 14f, Color.WHITE, true))
            addView(label(if (ganho > 0) money(ganho) else "—", 34f, Color.WHITE, strong = true, fit = true).apply { setPadding(0, dp(4), 0, dp(2)) })
            addView(label("$pk pacotes · $ps paradas · $dias ${if (dias == 1) "dia" else "dias"}", 14f, Color.WHITE))
            if (ganho <= 0 && pk > 0) addView(label("Informe o valor do pacote acima para ver o ganho.", 14f, Color.WHITE).apply { setPadding(0, dp(6), 0, 0) })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10); bottomMargin = dp(14) })

        // --- calendário ---
        val cal = card()
        val mf = SimpleDateFormat("MMMM 'de' yyyy", Locale("pt", "BR"))
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun arrow(t: String, d: Int) = label(t, 22f, C.primary, true).apply {
            gravity = Gravity.CENTER; background = rounded(C.soft, 99)
            setOnClickListener { calMonth.add(java.util.Calendar.MONTH, d); renderHistory(hist, today) }
        }
        nav.addView(arrow("‹", -1), LinearLayout.LayoutParams(dp(48), dp(48)))
        nav.addView(label(mf.format(calMonth.time).replaceFirstChar { it.uppercase() }, 16f, C.ink, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        nav.addView(arrow("›", 1), LinearLayout.LayoutParams(dp(48), dp(48)))
        cal.addView(nav)
        val wk = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, dp(4)) }
        listOf("S", "T", "Q", "Q", "S", "S", "D").forEach { wk.addView(label(it, 14f, C.mute, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        cal.addView(wk)
        val first = (calMonth.clone() as java.util.Calendar).apply { set(java.util.Calendar.DAY_OF_MONTH, 1) }
        val lead = (first.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7   // segunda = 0
        val nDays = first.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
        var row: LinearLayout? = null
        for (cell in 0 until ((lead + nDays + 6) / 7) * 7) {
            if (cell % 7 == 0) { row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }; cal.addView(row) }
            val dnum = cell - lead + 1
            val lp = LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            if (dnum < 1 || dnum > nDays) { row!!.addView(View(this), lp); continue }
            val k = ymd.format((first.clone() as java.util.Calendar).apply { set(java.util.Calendar.DAY_OF_MONTH, dnum) }.time)
            val has = day(k) != null
            val sel = k == selDay
            val v = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = when {
                    sel -> rounded(C.fill, 12)
                    k == today -> rounded(C.card, 12, C.primary, 2)
                    has -> rounded(C.okSoft, 12)
                    else -> null
                }
                addView(label("$dnum", 14f, if (sel) Color.WHITE else if (has) C.ok else C.ink, has || sel).apply { gravity = Gravity.CENTER })
                if (has) addView(View(this@MainActivity).apply { background = rounded(if (sel) Color.WHITE else C.ok, 99) },
                    LinearLayout.LayoutParams(dp(5), dp(5)).apply { topMargin = dp(2) })
                setOnClickListener { selDay = if (sel) null else k; renderHistory(hist, today) }
            }
            row!!.addView(v, lp)
        }
        // detalhe do dia tocado
        selDay?.let { k ->
            val o = day(k)
            val nice = runCatching { SimpleDateFormat("EEEE, dd 'de' MMMM", Locale("pt", "BR")).format(ymd.parse(k)!!) }.getOrDefault(k).replaceFirstChar { it.uppercase() }
            val d = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = rounded(C.soft, 16); setPadding(dp(14), dp(12), dp(14), dp(12))
                addView(label(nice, 14f, C.deep, true))
                if (o == null) addView(label("Sem pacotes registrados neste dia.", 14f, C.mute).apply { setPadding(0, dp(4), 0, 0) })
                else {
                    val v = dayValue(k, o); val g = o.optInt("pac") * v
                    addView(label(if (g > 0) money(g) else "—", 22f, C.ok, strong = true).apply { setPadding(0, dp(4), 0, 0) })
                    addView(label("${o.optInt("pac")} pacotes · ${o.optInt("paradas")} paradas" + (if (v > 0) " · R$ ${fmt2(v)} por pacote" else ""), 14f, C.ink))
                }
            }
            cal.addView(d, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        } ?: cal.addView(label("Toque num dia para ver ganho, pacotes e paradas.", 14f, C.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
        if (hist.length() > 0) cal.addView(link("Limpar histórico") {
            Ask(this, Ask.Kind.DANGER, "Limpar histórico?", "Apaga os pacotes, paradas e ganhos dos dias anteriores. Os pacotes de hoje e o valor por pacote continuam.")
                .danger("Limpar") {
                    val y = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_MONTH, -1) }.time
                    Gains.clearBefore(this, todayKey(), ymd.format(y)); selDay = null; refresh() }
                .other("Cancelar").show()
        }.apply { setTextColor(C.danger) })
        historyBody.addView(cal)
    }

    // ---------------- hall de entrada (primeira guia) ----------------
    private lateinit var hallTop: LinearLayout
    private lateinit var hallShortcuts: LinearLayout
    private lateinit var howHead: LinearLayout
    private lateinit var howArrow: TextView
    private lateinit var howCard: View
    private var howOpen: Boolean? = null     // null = aberto só quando ainda não tem lista

    private fun renderHall() {
        hallTop.removeAllViews(); hallShortcuts.removeAllViews()
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val hello = when { h < 12 -> "Bom dia"; h < 18 -> "Boa tarde"; else -> "Boa noite" }
        val date = SimpleDateFormat("EEEE, d 'de' MMMM", Locale("pt", "BR")).format(Date()).replaceFirstChar { it.uppercase() }
        val pac = stops.sumOf { it.packages }
        hallTop.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(2), dp(4), dp(16))
            addView(label("$hello! 👋", 22f, C.ink, strong = true))
            addView(label(date, 14f, C.mute).apply { setPadding(0, dp(4), 0, 0) })
            if (items.isEmpty()) addView(label("Pronto para a rota de hoje? Abra o app de entregas e toque na bolha do PackRota.", 16f, C.ink).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.25f) })
        })
        // reinstalou? oferece trazer a memória de volta
        if (!prefs.getBoolean("restaurado", false) && !prefs.getBoolean("restaurar_dispensado", false) && !Persist.hasMemory(this)) {
            hallTop.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = softCard(18, 6); setPadding(dp(20), dp(18), dp(20), dp(18))
                addView(label("Já usou o PackRota antes?", 16f, C.ink, true))
                addView(label("Traga de volta ruas, correções, junções e ganhos salvos em Download/PackRota.", 14f, C.mute).apply { setPadding(0, dp(4), 0, dp(10)) })
                val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(label("Restaurar memória", 16f, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(10), dp(14), dp(10)); background = rounded(C.fill, 16); setOnClickListener { pickRestore() }
                })
                row.addView(label("Agora não", 16f, C.mute, true).apply {
                    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), dp(10), dp(4), dp(10)); setOnClickListener { prefs.edit().putBoolean("restaurar_dispensado", true).apply(); renderHall() }
                })
                addView(row)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }
        if (items.isNotEmpty()) {
            hallShortcuts.addView(section("Atalhos"))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val rev = stops.count { it.review != null } + sugs.size
            val done = ScanStore.totalScanned(this)
            val ganho = Gains.packages(this, todayKey()) * price()
            fun tile(ic: Int, value: String, cap: String, col: Int, tab: Int, last: Boolean) {
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; background = softCard(18, 6, touchable(rounded(C.card, 18), ripple(C.primary)))
                    setPadding(dp(15), dp(18), dp(12), dp(18)); isClickable = true; setOnClickListener { selectTab(tab) }
                    addView(FrameLayout(this@MainActivity).apply {
                        background = rounded(Color.argb(28, Color.red(col), Color.green(col), Color.blue(col)), 12)
                        addView(icon(ic, col, 20), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(dp(36), dp(36)))
                    addView(label(value, 18f, C.ink, strong = true, fit = true).apply { setPadding(0, dp(10), 0, 0) })
                    addView(label(cap, 14f, C.mute).apply { setPadding(0, dp(2), 0, 0); maxLines = 2 })
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { if (!last) marginEnd = dp(0) })
            }
            tile(R.drawable.ic_list, if (rev == 0) "✓" else "$rev", if (rev == 0) "paradas prontas" else "para revisar", C.primary, 1, false)
            tile(R.drawable.ic_barcode, "$done/$pac", "bipados", C.ok, 2, false)
            tile(R.drawable.ic_chart, if (ganho > 0) money(ganho) else "—", "ganho de hoje", C.primary, 3, true)
            hallShortcuts.addView(row)
        }
        val open = howOpen ?: items.isEmpty()
        howCard.visibility = if (open) View.VISIBLE else View.GONE
        howArrow.text = if (open) "▴" else "▾"
    }

    private fun renderMainButton() {
        actionHolder.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val full = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = softCard(18, 6); setPadding(dp(22), dp(20), dp(22), dp(18)) }
        fun aviso(title: String, sub: String, button: String, act: () -> Unit) {
            card.addView(label(title, 20f, C.ink, strong = true))
            card.addView(label(sub, 16f, C.mute).apply { setPadding(0, dp(6), 0, dp(14)); setLineSpacing(0f, 1.25f) })
            card.addView(label(button, 18f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; minHeight = dp(60); setPadding(dp(14), dp(10), dp(14), dp(10)); background = touchable(rounded(C.fill, 16)); setOnClickListener { act() }
            }, full)
            col.addView(card, full)
        }
        when (leituraVista) {
            Setup.Leitura.DESLIGADA -> aviso("Falta ligar a leitura", "O PackRota mostra o que tocar, um passo por vez.", "CONTINUAR") { openGuide() }
            Setup.Leitura.PARADA -> aviso("A leitura parou.", "Reinicie o celular. Não voltou? Desligue e ligue a chave do PackRota.", "ABRIR A TELA") {
                if (!GuideScreens.abre(this, Setup.Tela.LISTA)) openGuide()
            }
            else -> col.addView(pill("Abrir app de entregas", R.drawable.ic_scan, rounded(C.fill, 16), Color.WHITE, 18f) { openDeliveryApp(askIfUnknown = true) }.apply { minimumHeight = dp(60) }, full)
        }
        // algumas marcas congelam o app em segundo plano e a bolha some: oferece só depois da primeira leitura
        if (leituraVista == Setup.Leitura.ATIVA && items.isNotEmpty() && !Setup.recusouBateria(this) && !GuideScreens.bateriaLivre(this)) {
            col.addView(label("Para a bolha não sumir: o celular pode fechar o PackRota para economizar bateria.", 16f, C.mute).apply { setPadding(dp(4), dp(12), dp(4), 0); setLineSpacing(0f, 1.2f) })
            col.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(link("Permitir") { GuideScreens.pedeBateria(this@MainActivity) })
                addView(link("Agora não") { Setup.semBateria(this@MainActivity); renderMainButton() })
            })
        }
        actionHolder.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun link(text: String, onClick: () -> Unit) = label(text, 16f, C.primary, true).apply {
        gravity = Gravity.CENTER_VERTICAL; minHeight = dp(48); setPadding(dp(4), dp(10), dp(16), dp(10)); isClickable = true; setOnClickListener { onClick() }
    }

    /** A bolha usa a janela da leitura; em algum celular pode precisar também desta permissão. */
    private fun bubbleHelp() {
        if (leitura() != Setup.Leitura.ATIVA) { openGuide(); return }   // sem a leitura não há bolha: o guia mostra o que falta
        if (Settings.canDrawOverlays(this)) {
            Ask(this, Ask.Kind.INFO, "A bolha não aparece?", "A permissão já está ligada. No Painel, toque em Abrir app de entregas. A bolha volta com a lista aberta.").main("Entendi").show(); return
        }
        Ask(this, Ask.Kind.INFO, "A bolha não aparece?", "Primeiro, no Painel, toque em Abrir app de entregas.\n\nNão apareceu? Toque em ABRIR A TELA, ache PackRota na lista e ligue a chave.")
            .main("ABRIR A TELA") {
                val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                runCatching { startActivity(Intent(i).setData(Uri.parse("package:$packageName"))) }.onFailure { runCatching { startActivity(i) } }
            }.other("Agora não").show()
    }

    /** Ajustes (engrenagem no topo): coisas que não precisam ficar na tela principal. */
    private fun openSettings() {
        val appName = deliveryPkg()?.let { p -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull() }
        sheet("Ajustes", null, listOf(
            SheetItem("App de entregas", "Ao iniciar, abre: ${appName ?: "escolher app"} · tocar para trocar", iconRes = R.drawable.ic_scan, tint = C.primary) {
                chooseDeliveryApp(openAfter = false)
            },
            SheetItem("Enviar direto ao Circuit", (if (sendToCircuit()) "Ligado" else "Desligado") + " · ao gerar o Excel, abre o Circuit (Spoke) sem passar pelo menu", iconRes = R.drawable.ic_download, tint = C.primary, check = sendToCircuit()) { toggleCircuit() },
            SheetItem("Aparência: " + when (Theme.choice(this)) { Theme.LIGHT -> "clara"; Theme.DARK -> "escura"; else -> "automática" }, "Clara, escura ou igual ao celular", iconRes = if (C.dark) R.drawable.ic_moon else R.drawable.ic_sun, tint = C.primary) { chooseTheme() },
            SheetItem("Guia de ativação", "Passo a passo para ligar a leitura", iconRes = R.drawable.ic_play, tint = C.primary) { openGuide() },
            SheetItem("A bolha não aparece?", "Veja o que fazer", iconRes = R.drawable.ic_info, tint = C.primary) { bubbleHelp() },
            SheetItem("Pedir ajuda", "Mostra um texto pronto; você escolhe para quem mandar", iconRes = R.drawable.ic_person, tint = C.primary) { startActivity(GuideReturn.intent(this).putExtra(GuideActivity.AJUDA, true)) },
            SheetItem("Copiar diagnóstico", "Avançado: só se o suporte pedir", iconRes = R.drawable.ic_list, tint = C.mute) { copyDiagnostic() }
        ))
    }

    private fun chooseTheme() {
        val now = Theme.choice(this)
        fun item(v: String, t: String, d: String, ic: Int) = SheetItem(t, d, iconRes = ic, tint = C.primary, check = now == v) { Theme.set(this, v); recreate() }
        sheet("Aparência", null, listOf(
            item(Theme.AUTO, "Automática", "Muda junto com o celular", R.drawable.ic_settings),
            item(Theme.LIGHT, "Clara", "Melhor de dia, no sol", R.drawable.ic_sun),
            item(Theme.DARK, "Escura", "Melhor à noite, cansa menos a vista", R.drawable.ic_moon)))
    }

    private fun copyDiagnostic() {
        val dump = ReaderService.lastDump
        if (dump.isBlank()) {
            Toast.makeText(this, "Abra a lista no app de entregas primeiro, depois volte aqui", Toast.LENGTH_LONG).show(); return
        }
        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText("diagnóstico PackRota", dump.take(20000))
        // marca como dado sensível: o Android não mostra a prévia do texto copiado
        clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        cm.setPrimaryClip(clip)
        Toast.makeText(this, "Diagnóstico copiado. Cole na conversa com o Claude.", Toast.LENGTH_LONG).show()
    }

    // ---------------- estado vazio ----------------
    private fun buildEmpty(): View {
        val wrap = FrameLayout(this)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(27), dp(29), dp(27), dp(27))
            background = softCard(20, 7)
        }
        card.addView(FrameLayout(this).apply {
            background = rounded(C.soft, 99)
            addView(icon(R.drawable.ic_pin, C.primary, 30), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(60), dp(60)))
        card.addView(label("Passo a passo", 18f, C.ink, true).apply { setPadding(0, dp(14), 0, dp(14)) })
        val steps = listOf(
            "Ative a leitura (só na primeira vez) — o guia mostra cada toque.",
            "Toque em Abrir app de entregas e vá para a lista.",
            "Na lista, toque na bolha do PackRota: ela vai ao topo, desce a lista sozinha e lê cada pacote.",
            "Na guia Paradas, revise o que tem ⚠ e toque em Gerar Excel.",
            "Na guia Bipagem, confira os pacotes e escreva o número da parada em cada um."
        )
        steps.forEachIndexed { i, s ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; setPadding(0, dp(5), 0, dp(5)) }
            r.addView(label("${i + 1}", 14f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = rounded(C.fill, 99)
            }, LinearLayout.LayoutParams(dp(28), dp(28)))
            r.addView(label(s, 16f, C.mute).apply { setPadding(dp(12), dp(3), 0, 0); setLineSpacing(0f, 1.2f) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(r)
        }
        wrap.addView(card)
        empty = card
        return wrap
    }

    // ---------------- lista (por parada) ----------------
    private inner class DeliveryAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val st = shown[position]
            val no = stopNo[st] ?: (position + 1)
            val ctx = this@MainActivity
            val wrap = FrameLayout(ctx).apply {
                layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(dp(9), dp(0), dp(9), dp(0))
            }
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = softCard(20, 7, touchable(rounded(C.card, 20), ripple(C.primary)))
                setPadding(dp(21), dp(21), dp(19), dp(19))
                isClickable = true
                setOnClickListener { stopActions(st) }
            }
            // linha 1: nº da parada · endereço · pacotes
            val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(label("$no", 18f, Color.WHITE, strong = true, fit = true).apply {
                gravity = Gravity.CENTER; setPadding(dp(3), 0, dp(3), 0); background = rounded(if (st.review != null) C.warnFill else C.fill, 12)
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
            head.addView(label(st.title, 18f, C.ink, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.1f) })
            val place = listOf(st.district, listOf(st.city, st.state).filter { it.isNotBlank() }.joinToString("/")).filter { it.isNotBlank() }.joinToString(" · ")
            if (place.isNotBlank()) head.addView(label(place, 14f, C.mute).apply { setPadding(0, dp(3), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            top.addView(head, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val n = st.packages
            top.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = rounded(C.soft, 99); setPadding(dp(9), dp(5), dp(11), dp(5))
                addView(icon(R.drawable.ic_box, C.primary, 18))
                addView(label("$n", 16f, C.primary, strong = true).apply { setPadding(dp(5), 0, 0, 0) })
                contentDescription = "$n pacotes"
            })
            card.addView(top)

            // clientes desta parada
            val list = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(View(ctx).apply { setBackgroundColor(C.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { bottomMargin = dp(6) })
            }
            st.clients.forEach { (d, nm) ->
                val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, dp(3)) }
                r.addView(icon(R.drawable.ic_person, C.mute, 18))
                val extra = listOf(nm.comp, if (nm.number.isNotEmpty() && nm.number != st.number) "nº ${nm.number}" else "").filter { it.isNotBlank() }.joinToString(" · ")
                r.addView(label(d.name.ifBlank { "—" } + if (extra.isNotBlank()) "  ·  $extra" else "", 16f, C.ink).apply {
                    setPadding(dp(8), 0, dp(8), 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(label("${d.qty}", 16f, C.ink, strong = true))
                list.addView(r)
            }
            card.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

            // aviso do revisor
            st.review?.let {
                card.addView(label("⚠ $it", 14f, C.warn, true).apply {
                    background = rounded(C.warnSoft, 12); setPadding(dp(10), dp(6), dp(10), dp(6))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            }
            wrap.addView(card)
            return wrap
        }
    }

    /** Ações da parada: juntar com outra, separar, remover. */
    private fun stopActions(st: Organizer.Stop) {
        val no = stopNo[st] ?: 0
        val opts = mutableListOf<SheetItem>()
        if (st.review != null) opts += SheetItem("Está certo", "Marcar como revisada (sai do ⚠ na hora)", iconRes = R.drawable.ic_check, tint = C.ok) {
            Organizer.markReviewed(this, st); refresh()
            Toast.makeText(this, "Parada revisada ✓", Toast.LENGTH_SHORT).show()
        }
        st.clients.firstOrNull { it.second.suggest.isNotEmpty() }?.second?.suggest?.split('|')?.let { sg ->
            val (rua, num) = sg[0] to sg.getOrElse(1) { "" }
            opts += SheetItem("Usar sugestão", "$rua, $num", iconRes = R.drawable.ic_check, tint = C.primary) {
                Organizer.correct(this, st, rua, num); refresh()
                Toast.makeText(this, "Corrigido. O PackRota vai lembrar.", Toast.LENGTH_SHORT).show()
            }
        }
        opts += SheetItem("Pacotes: ${st.packages}", "Aumentar ou diminuir a quantidade", iconRes = R.drawable.ic_box, tint = C.primary) { quantitySheet(st) }
        if (Region.isKept(this, st)) opts += SheetItem("Separar de novo", "Está fora do seu CEP e foi trazida de volta", iconRes = R.drawable.ic_list, tint = C.orange) { Region.keep(this, st, false); refresh() }
        sheet("Parada $no", st.review?.let { "⚠ $it" } ?: st.title, opts + listOf(
            SheetItem("Corrigir endereço", "Rua e número; o app lembra da correção", iconRes = R.drawable.ic_pin, tint = C.primary) { correctStop(st) },
            SheetItem("Juntar com outra parada", "Mesmo prédio ou condomínio", iconRes = R.drawable.ic_list, tint = C.primary) { chooseMerge(st) },
            SheetItem("Separar", "Cada número vira uma parada", iconRes = R.drawable.ic_scan, tint = C.primary) { Organizer.separate(this, st); refresh() },
            SheetItem("Remover esta parada", "${st.clients.size} cliente(s), ${st.packages} pacote(s)", iconRes = R.drawable.ic_delete, tint = C.danger, titleColor = C.danger) {
                Ask(this, Ask.Kind.DANGER, "Remover parada?", "${st.title}\n${st.clients.size} cliente(s), ${st.packages} pacote(s)")
                    .danger("Remover") { Store.removeAll(this, st.clients.map { it.first }); Gains.forget(this, st.clients.map { it.first }); ScanStore.forget(this, st.clients.map { ScanStore.clientKey(it.first) }); refresh() }
                    .other("Cancelar").show()
            }
        ))
    }

    /** Corrige rua e número; o app lembra a correção nas próximas listas. */
    private fun correctStop(st: Organizer.Stop) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val street = android.widget.EditText(this).apply { setText(st.street); hint = "Rua"; inputType = android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS or android.text.InputType.TYPE_CLASS_TEXT; id = View.generateViewId(); askStyle(); setSelection(length()) }
        val number = android.widget.EditText(this).apply { setText(st.number); hint = "Número"; inputType = android.text.InputType.TYPE_CLASS_TEXT; id = View.generateViewId(); askStyle(); setSelection(length()) }
        box.addView(label("Rua", 14f, C.mute, true).apply { labelFor = street.id; setPadding(dp(4), 0, 0, dp(6)) }); box.addView(street)
        box.addView(label("Número", 14f, C.mute, true).apply { labelFor = number.id; setPadding(dp(4), dp(14), 0, dp(6)) }); box.addView(number)
        box.addView(label("Os complementos (bloco, apto, casa) de cada cliente são mantidos.", 14f, C.mute).apply { setPadding(dp(4), dp(12), 0, 0); setLineSpacing(0f, 1.2f) })
        Ask(this, Ask.Kind.INFO, "Corrigir endereço", iconRes = R.drawable.ic_pin).body(box, street)
            .main("Salvar") {
                if (street.text.isNotBlank()) {
                    Organizer.correct(this, st, street.text.toString(), number.text.toString())
                    refresh()
                    Toast.makeText(this, "Corrigido. O PackRota vai lembrar.", Toast.LENGTH_SHORT).show()
                }
            }.other("Cancelar").show()
    }

    /** Lista as outras paradas (as da mesma rua primeiro) para juntar. */
    private fun chooseMerge(st: Organizer.Stop) {
        val sameStreet = { o: Organizer.Stop -> norm(o.street) == norm(st.street) }
        val others = stops.filter { it !== st }.sortedWith(compareBy({ if (sameStreet(it)) 0 else 1 }, { stopNo[it] ?: 0 }))
        if (others.isEmpty()) return
        sheet("Juntar com qual parada?", st.title, others.map { o ->
            SheetItem(o.title, listOf(o.district, "${o.packages} pac.", if (sameStreet(o)) "mesma rua" else "").filter { it.isNotBlank() }.joinToString(" · "),
                badge = "${stopNo[o] ?: ""}", badgeColor = if (sameStreet(o)) C.fill else C.offFill) {
                Organizer.merge(this, st, o); refresh()
                Toast.makeText(this, "Paradas juntadas. O PackRota vai lembrar disso.", Toast.LENGTH_SHORT).show()
            }
        }, searchable = true)
    }

    // ---- cálculo em segundo plano: a tela nunca congela; toques seguidos viram um cálculo só
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private var day = Day(emptyList(), emptyList(), emptyList(), null)
    private var sugs: List<Organizer.Suggestion> = emptyList()
    @Volatile private var pending = false
    @Volatile private var running = false

    private fun refresh() {
        pending = true
        if (running) return
        running = true
        runCatching { worker.execute(::compute) }      // a tela pode estar fechando
    }

    private fun compute() {
        while (pending) {
            pending = false
            val r = runCatching {
                val d = Day.load(this)
                if (d.out.isNotEmpty()) Gains.forget(this, d.out.flatMap { s -> s.clients.map { it.first } })      // fora do CEP não conta no ganho
                Gains.record(this, d.route, Store.listId(this))
                d to Organizer.suggestions(this, d.route)
            }.getOrNull()
            if (r != null && !pending) ui.post { if (!isFinishing && !isDestroyed) { day = r.first; items = r.first.items; stops = r.first.route; sugs = r.second; render() } }
        }
        running = false
        if (pending) refresh()
    }

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }

    private fun render() {
        stopNo.clear(); stops.forEachIndexed { i, st -> stopNo[st] = i + 1 }
        val review = stops.count { it.review != null }
        shown = if (onlyReview) stops.filter { it.review != null } else stops
        statDeliveries.text = items.size.toString()
        statPackages.text = stops.sumOf { it.packages }.toString()
        statHoods.text = stops.size.toString()
        leituraVista = leitura()
        statusDot.background = rounded(when (leituraVista) { Setup.Leitura.ATIVA -> C.topOk; Setup.Leitura.PARADA -> Color.parseColor("#FFB86B"); else -> Color.argb(150, 255, 255, 255) }, 99)
        statusText.text = when (leituraVista) { Setup.Leitura.ATIVA -> "Leitura ativa"; Setup.Leitura.PARADA -> "Leitura parada"; Setup.Leitura.CONFERINDO -> "Conferindo…"; else -> "Leitura desligada" }
        ui.removeCallbacks(vigiaLeitura); ui.postDelayed(vigiaLeitura, 700)
        val appName = deliveryPkg()?.let { p -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull() }
        appLine.text = android.text.Html.fromHtml(
            "Ao iniciar, abre: <b>" + android.text.TextUtils.htmlEncode(appName ?: "escolher app") + "</b> &nbsp;<font color='#${"%06X".format(C.primary and 0xFFFFFF)}'>trocar</font>",
            android.text.Html.FROM_HTML_MODE_LEGACY)
        renderMainButton()
        renderHall()

        // guia Paradas: filtros
        chipAll.text = "Todas (${stops.size})"
        chipReview.text = "⚠ Revisar ($review)"
        chipAll.background = rounded(if (!onlyReview) C.fill else C.card, 99, if (!onlyReview) null else C.outline)
        chipAll.setTextColor(if (!onlyReview) Color.WHITE else C.ink)
        chipReview.background = rounded(if (onlyReview) C.warnFill else C.card, 99, if (onlyReview) null else C.outline)
        chipReview.setTextColor(if (onlyReview) Color.WHITE else C.ink)
        paradasEmpty.text = if (onlyReview && stops.isNotEmpty()) "Nada para revisar. Tudo certo!" else "Nenhuma parada ainda. Use a guia Painel para ler a lista do app de entregas."
        paradasEmpty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        renderCheck()
        if (currentTab == 1) renderSuggestions()
        adapter.notifyDataSetChanged()

        if (currentTab == 2) renderBipagem()
        if (currentTab == 3) renderResumo()
        renderHeader()
    }

    // ---------------- app de entregas ----------------
    private val prefs by lazy { getSharedPreferences("config", MODE_PRIVATE) }

    private data class AppItem(val pkg: String, val label: String)

    private fun launcherApps(): List<AppItem> {
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(q, 0)
            .map { AppItem(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
            .filter { it.pkg != packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    /** O app escolhido, ou o que tiver "iMile" no nome. */
    private fun deliveryPkg(): String? {
        prefs.getString("app_entregas", null)?.let { p ->
            if (packageManager.getLaunchIntentForPackage(p) != null) return p
        }
        val found = launcherApps().firstOrNull { it.label.contains("imile", true) || it.pkg.contains("imile", true) }
        found?.let { prefs.edit().putString("app_entregas", it.pkg).apply() }
        return found?.pkg
    }

    private fun openDeliveryApp(askIfUnknown: Boolean) {
        val pkg = deliveryPkg()
        val launch = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            startActivity(launch)
            overridePendingTransition(0, 0)
            ReaderService.wakeUp()
        } else if (askIfUnknown) chooseDeliveryApp(openAfter = true)
    }

    private fun chooseDeliveryApp(openAfter: Boolean, then: (() -> Unit)? = null) {
        val current = prefs.getString("app_entregas", null)
        val apps = launcherApps().sortedBy { if (it.pkg == current) 0 else 1 }
        sheet("Qual é o seu app de entregas?", "O PackRota abre e lê este app", apps.map { a ->
            SheetItem(a.label, if (a.pkg == current) "Selecionado" else null,
                icon = runCatching { packageManager.getApplicationIcon(a.pkg) }.getOrNull(), check = a.pkg == current) {
                prefs.edit().putString("app_entregas", a.pkg).apply()
                refresh()
                if (openAfter) openDeliveryApp(askIfUnknown = false)
                then?.invoke()
            }
        }, searchable = true)
    }

    // ---------------- painel bonito (substitui as listas padrão do Android) ----------------
    private class SheetItem(
        val title: String, val sub: String? = null,
        val icon: android.graphics.drawable.Drawable? = null, val iconRes: Int = 0, val tint: Int = C.primary,
        val badge: String? = null, val badgeColor: Int = C.fill, val titleColor: Int = C.ink, val check: Boolean = false,
        val onClick: () -> Unit
    )

    private var quietSheet = false
    private fun sheet(title: String, subtitle: String?, items: List<SheetItem>, searchable: Boolean = false) {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val r = dp(24).toFloat()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(C.cardHi); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            setPadding(dp(18), dp(10), dp(18), dp(18))
        }
        root.addView(View(this).apply { background = rounded(C.line, 99) },
            LinearLayout.LayoutParams(dp(40), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
        root.addView(label(title, 22f, C.ink, strong = true))
        if (!subtitle.isNullOrBlank()) root.addView(label(subtitle, 14f, C.mute).apply { setPadding(0, dp(4), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun render(q: String) {
            listBox.removeAllViews()
            val nq = norm(q)
            items.filter { nq.isEmpty() || norm(it.title + " " + (it.sub ?: "") + " " + (it.badge ?: "")).contains(nq) }.forEach { it2 ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(10), dp(10), dp(10)); minimumHeight = dp(56); isClickable = true
                    background = touchable(rounded(if (it2.check) C.soft else Color.TRANSPARENT, 16), ripple(C.primary))
                    setOnClickListener { dialog.dismiss(); it2.onClick() }
                }
                when {
                    it2.icon != null -> row.addView(ImageView(this).apply { setImageDrawable(it2.icon) }, LinearLayout.LayoutParams(dp(40), dp(40)))
                    it2.badge != null -> row.addView(label(it2.badge, 14f, Color.WHITE, strong = true, fit = true).apply { gravity = Gravity.CENTER; background = rounded(it2.badgeColor, 99) }, LinearLayout.LayoutParams(dp(36), dp(36)))
                    it2.iconRes != 0 -> row.addView(FrameLayout(this).apply {
                        background = rounded(Color.argb(28, Color.red(it2.tint), Color.green(it2.tint), Color.blue(it2.tint)), 14)
                        addView(icon(it2.iconRes, it2.tint, 22), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(dp(42), dp(42)))
                }
                val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0) }
                tx.addView(label(it2.title, 16f, it2.titleColor, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                if (!it2.sub.isNullOrBlank()) tx.addView(label(it2.sub, 14f, C.mute).apply { setPadding(0, dp(3), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                row.addView(tx, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (it2.check) row.addView(icon(R.drawable.ic_check, C.primary, 22))
                listBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            }
            if (listBox.childCount == 0) listBox.addView(label("Nada encontrado.", 16f, C.mute).apply { setPadding(dp(10), dp(16), dp(10), dp(16)) })
        }
        if (searchable && items.size > 6) {
            root.addView(android.widget.EditText(this).apply {
                hint = "Buscar…"; textSize = 16f; typeface = F.of(context, 400); setTextColor(C.ink); setHintTextColor(C.hint); setSingleLine(); minimumHeight = dp(52)
                background = rounded(C.bg, 16, C.outline, 1); setPadding(dp(14), dp(12), dp(14), dp(12))
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(e: android.text.Editable?) { render(e?.toString() ?: "") }
                })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        }
        render("")
        val maxH = (resources.displayMetrics.heightPixels * 0.62f).toInt()
        root.addView(object : android.widget.ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
        }.apply { addView(listBox) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(label("Cancelar", 16f, C.mute, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(52); setPadding(0, dp(14), 0, dp(14)); isClickable = true; setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.45f)
        }
        // sobe de baixo; quando a mesma folha é refeita, só troca o conteúdo
        if (!quietSheet) dialog.window?.setWindowAnimations(android.R.style.Animation_InputMethod)
        quietSheet = false
        dialog.show()
    }


    private fun confirmClear() {
        if (items.isEmpty()) return
        Ask(this, Ask.Kind.DANGER, "Limpar lista?", "Apagar os ${items.sumOf { it.qty }} pacotes lidos.")
            .danger("Apagar") { Store.clear(this); Route.clear(this); ScanStore.resetRound(this); refresh() }
            .other("Cancelar").show()
    }

    // ---------------- Excel ----------------
    private val CIRCUIT = CircuitPlan.PKG
    /** Abre o Circuit com a bolha "Preencher pacotes"; quem começa é a pessoa, tocando nela com a rota aberta. */
    private fun fillCircuit() {
        val open = packageManager.getLaunchIntentForPackage(CIRCUIT)
        fun tell(title: String, msg: String, kind: Ask.Kind = Ask.Kind.WARN) { Ask(this, kind, title, msg).main("Entendi").show() }
        when {
            CircuitPlan.id(this) == null -> tell("Primeiro, a planilha", "Toque em Gerar Excel para o Circuit e importe lá. Depois volte aqui para preencher a quantidade de pacotes.", Ask.Kind.INFO)
            open == null -> tell("Circuit não encontrado", "Instale o Circuit (Spoke) neste celular e importe a planilha.")
            !ReaderService.isEnabled(this) -> { Toast.makeText(this, "Ligue a leitura para o PackRota preencher os pacotes", Toast.LENGTH_LONG).show(); openGuide() }
            else -> {
                CircuitPlan.dismiss(this, false)
                if (!ReaderService.wakeFiller()) { tell("A leitura parou", "Reinicie o celular. Não voltou? Desligue e ligue a chave do PackRota em Acessibilidade."); return }
                startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Toast.makeText(this, "Abra a rota importada e toque em Preencher pacotes", Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun sendToCircuit() = prefs.getBoolean("enviar_circuit", true)
    private fun toggleCircuit() {
        val on = !sendToCircuit()
        prefs.edit().putBoolean("enviar_circuit", on).apply(); renderCircuitLine()
        Toast.makeText(this, if (on) "Ligado: o Excel abre direto no Circuit" else "Desligado: você escolhe para onde enviar", Toast.LENGTH_LONG).show()
    }
    private lateinit var circuitLine: TextView
    private fun renderCircuitLine() {
        circuitLine.text = if (sendToCircuit()) "✓ Abre direto no Circuit (Spoke) · tocar para desligar\nLá, marque só Notes e toque em ⋮ → Pular otimização" else "Você escolhe para onde enviar · tocar para abrir direto no Circuit"
    }

    private fun export() {
        if (items.isEmpty()) { Toast.makeText(this, "Nenhum pacote lido ainda", Toast.LENGTH_SHORT).show(); return }
        val name = "circuit-paradas-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".xlsx"
        val mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        // confere de novo com a lista guardada: a da tela pode estar atrasada
        val now = Day.load(this)
        if (now.problem != null) { Ask(this, Ask.Kind.WARN, "Confira antes de enviar", now.problem).main("Entendi").show(); refresh(); return }
        val rows = Xlsx.rows(now.route)
        try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val saved = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.let { uri ->
                contentResolver.openOutputStream(uri)?.use { Xlsx.write(it, rows); true }
            } ?: false
            val dir = File(cacheDir, "export").apply { mkdirs() }
            val f = File(dir, name)
            f.outputStream().use { Xlsx.write(it, rows) }
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            CircuitPlan.save(this, now.route)      // para preencher a quantidade de pacotes no Circuit depois de importar
            Toast.makeText(this, if (saved) "${Day.stops(now.route.size)} · ${Day.packs(now.packages)}. Para manter esta ordem no Circuit: ⋮ → Pular otimização." else "Não deu para salvar em Downloads. Envie a planilha agora.", Toast.LENGTH_LONG).show()
            window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // direto no Circuit, se estiver ligado em Ajustes e ele aceitar; senão, o menu de sempre
            val direct = Intent(send).setPackage(CIRCUIT)
            if (sendToCircuit() && packageManager.resolveActivity(direct, 0) != null && runCatching { startActivity(direct) }.isSuccess) return
            startActivity(Intent.createChooser(send, "Enviar planilha para…"))
        } catch (e: Exception) {
            Toast.makeText(this, "Erro ao gerar Excel: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
