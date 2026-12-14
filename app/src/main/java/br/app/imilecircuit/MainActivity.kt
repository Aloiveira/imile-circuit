package br.app.imilecircuit

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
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
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#3557FF")
        window.navigationBarColor = Color.WHITE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        root.addView(buildHeader())
        content = FrameLayout(this)
        adapter = DeliveryAdapter()
        tabViews = listOf(buildColeta(), buildParadas(), buildBipagem(), buildResumo())
        tabViews.forEach { content.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(buildNav())
        setContentView(root)
        selectTab(prefs.getInt("guia", 0))
        Store.listener = { if (visibleNow) runOnUiThread { refresh() } }
    }

    // ---------------- guias ----------------
    private lateinit var content: FrameLayout
    private var tabViews: List<View> = emptyList()
    private val navItems = mutableListOf<Pair<ImageView, TextView>>()
    private var currentTab = 0
    private val tabs = listOf(
        Triple("Coleta", R.drawable.ic_download, "Ler a lista do app de entregas"),
        Triple("Paradas", R.drawable.ic_list, "Revisar e gerar o Excel"),
        Triple("Bipagem", R.drawable.ic_barcode, "Conferir pacotes com a câmera"),
        Triple("Resumo", R.drawable.ic_chart, "Números do dia e memória")
    )

    private fun buildNav(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.WHITE); elevation = dp(10).toFloat()
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        tabs.forEachIndexed { i, (name, iconRes, desc) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(6)); isClickable = true; contentDescription = "$name: $desc"
                background = touchable(rounded(Color.TRANSPARENT, 16), Color.argb(30, 47, 75, 255))
                setOnClickListener { selectTab(i) }
            }
            val ic = icon(iconRes, C.mute, 24)
            val tx = label(name, 12f, C.mute, true).apply { setPadding(0, dp(4), 0, 0) }
            item.addView(ic); item.addView(tx)
            navItems += ic to tx
            bar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return bar
    }

    private fun selectTab(i: Int) {
        currentTab = i.coerceIn(0, tabViews.size - 1)
        prefs.edit().putInt("guia", currentTab).apply()
        tabViews.forEachIndexed { k, v -> v.visibility = if (k == currentTab) View.VISIBLE else View.GONE }
        navItems.forEachIndexed { k, (ic, tx) ->
            val on = k == currentTab
            ic.imageTintList = android.content.res.ColorStateList.valueOf(if (on) C.primary else C.mute)
            tx.setTextColor(if (on) C.primary else C.mute)
            (ic.parent as View).background = touchable(rounded(if (on) C.soft else Color.TRANSPARENT, 16), Color.argb(30, 47, 75, 255))
        }
        if (visibleNow) render()
    }

    private fun section(title: String, sub: String? = null): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(22), dp(4), dp(8))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(View(context).apply { background = rounded(C.primary, 99) }, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
            addView(label(title, 18f, C.ink, true))
        })
        if (sub != null) addView(label(sub, 12.5f, C.mute).apply { setPadding(0, dp(5), 0, 0); setLineSpacing(0f, 1.2f) })
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = rounded(Color.WHITE, 20, Color.parseColor("#EDEFF5"), 1); lift(1)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun scrollPage(body: LinearLayout): View = android.widget.ScrollView(this).apply {
        isFillViewport = true; clipToPadding = false
        addView(body.apply { setPadding(dp(16), dp(14), dp(16), dp(28)) })
    }

    private var visibleNow = false
    override fun onResume() { super.onResume(); visibleNow = true; refresh() }
    override fun onPause() { visibleNow = false; super.onPause() }

    // ---------------- cabeçalho ----------------
    private lateinit var headerSub: TextView
    private lateinit var statusChip: View
    private lateinit var statsRow: View
    private lateinit var infoBox: LinearLayout

    private fun buildHeader(): View {
        val h = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(18))
            background = gradient(Color.parseColor("#3557FF"), Color.parseColor("#1B2A9E")).apply {
                val r = dp(28).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // ícone preenchendo o quadrado arredondado (sem sobras brancas)
        top.addView(FrameLayout(this).apply {
            background = getDrawable(R.drawable.ic_launcher_background)
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat()) }
            }
            clipToOutline = true; elevation = dp(4).toFloat()
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_launcher_foreground); scaleX = 1.5f; scaleY = 1.5f
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            layoutParams = LinearLayout.LayoutParams(dp(50), dp(50))
        })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titles.addView(label("PackRota", 24f, Color.WHITE, true))
        headerSub = label("Do app de entregas direto para a sua rota", 13f, Color.argb(200, 255, 255, 255)).apply { setPadding(0, dp(4), 0, 0) }
        titles.addView(headerSub)
        top.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        h.addView(top)

        // status da leitura (guia Coleta)
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.argb(38, 255, 255, 255), 99)
            setPadding(dp(12), dp(7), dp(14), dp(7))
        }
        statusDot = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)) }
        statusText = label("", 13f, Color.WHITE, true).apply { setPadding(dp(8), 0, 0, 0) }
        chip.addView(statusDot); chip.addView(statusText)
        statusChip = chip
        h.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        // números: só pacotes e paradas (guias Coleta e Resumo)
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun stat(caption: String): TextView {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val num = label("0", 28f, Color.WHITE, true)
            col.addView(num)
            col.addView(label(caption, 12.5f, Color.argb(180, 255, 255, 255)).apply { setPadding(0, dp(3), 0, 0) })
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
        infoBox.visibility = if (showStats) View.GONE else View.VISIBLE
        headerSub.text = when (currentTab) {
            1 -> "Revise e gere a planilha do Circuit"
            2 -> "Confira cada pacote com a câmera"
            3 -> "Seus números e ganhos"
            else -> "Do app de entregas direto para a sua rota"
        }
        infoBox.removeAllViews()
        fun big(t: String, sub: String) {
            infoBox.addView(label(t, 22f, Color.WHITE, true))
            infoBox.addView(label(sub, 13f, Color.argb(200, 255, 255, 255)).apply { setPadding(0, dp(4), 0, 0); setLineSpacing(0f, 1.15f) })
        }
        when (currentTab) {
            1 -> {
                val rev = stops.count { it.review != null }
                val sug = sugs.size
                big(if (stops.isEmpty()) "Nenhuma parada ainda" else if (rev + sug == 0) "Tudo pronto para o Circuit ✓" else "${rev + sug} para conferir",
                    if (stops.isEmpty()) "Leia a lista na guia Coleta" else "${stops.size} paradas · $rev com ⚠ · $sug possíveis junções")
            }
            2 -> {
                val total = items.sumOf { it.count.coerceAtLeast(1) }
                val done = ScanStore.totalScanned(this)
                big("$done de $total bipados", if (total == 0) "Leia a lista na guia Coleta" else if (done >= total) "Todos os pacotes conferidos ✓" else "Faltam ${total - done} pacotes")
                infoBox.addView(bar(if (total == 0) 0f else done.toFloat() / total, Color.parseColor("#4ADE80")).apply {
                    background = rounded(Color.argb(60, 255, 255, 255), 99)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(10) })
            }
        }
    }

    // ---------------- guia COLETA ----------------
    private fun buildColeta(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        actionHolder = FrameLayout(this)
        box.addView(actionHolder)
        appLine = label("", 13f, C.mute).apply {
            setPadding(dp(4), dp(14), dp(4), dp(4))
            setOnClickListener { chooseDeliveryApp(openAfter = false) }
        }
        box.addView(appLine)
        box.addView(pill("Começar lista nova", R.drawable.ic_delete, rounded(Color.WHITE, 16, C.line), C.danger) { confirmClear() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        box.addView(label("Apaga as entregas e a bipagem de hoje. A memória da região continua.", 12f, C.mute).apply { setPadding(dp(4), dp(6), dp(4), 0) })
        box.addView(section("Como usar"))
        box.addView(buildEmpty(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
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
    private fun renderSuggestions() {
        suggestBox.removeAllViews()
        val list = sugs
        if (list.isEmpty()) return
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(C.orangeSoft, 20, Color.parseColor("#FFD9B8"), 1)
            setPadding(dp(14), dp(12), dp(14), dp(10))
        }
        c.addView(label("Mesma parada?", 16f, C.orangeInk, true))
        c.addView(label("Estes pares parecem ser o mesmo lugar. Confirme para o Excel sair certo.", 12f, C.orangeInk).apply { setPadding(0, dp(3), 0, dp(6)) })
        list.forEach { sg ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = rounded(Color.WHITE, 14); setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            fun line(st: Organizer.Stop) = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(2), 0, dp(2))
                addView(label("${stopNo[st] ?: ""}", 11f, Color.WHITE, true).apply { gravity = Gravity.CENTER; background = rounded(C.primary, 99) }, LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(label(st.title, 14f, C.ink, true).apply { setPadding(dp(8), 0, 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(label("${st.packages} pac.", 12f, C.mute))
            }
            r.addView(line(sg.a)); r.addView(line(sg.b))
            r.addView(label(sg.why, 11.5f, C.mute).apply { setPadding(0, dp(4), 0, dp(8)) })
            val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btns.addView(label("Juntar", 14f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = touchable(rounded(C.primary, 12)); setPadding(0, dp(10), 0, dp(10)); isClickable = true
                setOnClickListener { Organizer.merge(this@MainActivity, sg.a, sg.b); refresh() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            btns.addView(label("Não", 14f, C.ink, true).apply {
                gravity = Gravity.CENTER; background = touchable(rounded(Color.WHITE, 12, C.line, 1), Color.argb(30, 0, 0, 0)); setPadding(0, dp(10), 0, dp(10)); isClickable = true
                setOnClickListener { Organizer.reject(this@MainActivity, sg.a, sg.b); refresh() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(btns)
            c.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        suggestBox.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    }

    private fun buildParadas(): View {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(4))
            layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        head.addView(pill("Gerar Excel para o Circuit", R.drawable.ic_download, gradient(C.orange, C.orangeDeep, radiusDp = 16, orientation = GradientDrawable.Orientation.LEFT_RIGHT), Color.WHITE) { export() }.apply { lift(3) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(16), 0, dp(4)) }
        chipAll = label("", 13f, C.ink, true).apply { setPadding(dp(14), dp(8), dp(14), dp(8)); setOnClickListener { onlyReview = false; render() } }
        chipReview = label("", 13f, C.ink, true).apply { setPadding(dp(14), dp(8), dp(14), dp(8)); setOnClickListener { onlyReview = true; render() } }
        chips.addView(chipAll); chips.addView(chipReview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        head.addView(chips)
        suggestBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        head.addView(suggestBox)
        head.addView(label("Toque numa parada para marcar como certa, corrigir o endereço, juntar, separar ou remover.", 12f, C.mute)
            .apply { setPadding(dp(2), dp(6), dp(2), dp(6)); setLineSpacing(0f, 1.2f) })
        paradasEmpty = label("Nenhuma parada ainda. Use a guia Coleta para ler a lista do app de entregas.", 14f, C.mute).apply {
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

    // ---------------- guia BIPAGEM ----------------
    private lateinit var scanBody: LinearLayout

    private fun buildBipagem(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(pill("Abrir câmera e bipar", R.drawable.ic_barcode,
            gradient(C.primary, Color.parseColor("#5B3BFF"), radiusDp = 16, orientation = GradientDrawable.Orientation.LEFT_RIGHT), Color.WHITE) {
            if (items.isEmpty()) Toast.makeText(this, "Leia a lista na guia Coleta primeiro", Toast.LENGTH_SHORT).show()
            else startActivity(Intent(this, ScanActivity::class.java))
        }.apply { lift(6); minimumHeight = dp(60) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(label("Bipe o código de barras de cada pacote: o app mostra a parada e o cliente. Na primeira vez, mostre a etiqueta inteira para o app aprender o código.", 12.5f, C.mute)
            .apply { setPadding(dp(4), dp(10), dp(4), 0); setLineSpacing(0f, 1.2f) })
        scanBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(scanBody)
        return scrollPage(box)
    }

    private fun renderBipagem() {
        scanBody.removeAllViews()
        val total = items.sumOf { it.count.coerceAtLeast(1) }
        val done = ScanStore.totalScanned(this)
        val c = card()
        c.addView(label("$done de $total pacotes bipados", 17f, C.ink, true))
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
            r.addView(label("$no", 12f, Color.WHITE, true).apply { gravity = Gravity.CENTER; background = rounded(C.primary, 99) }, LinearLayout.LayoutParams(dp(28), dp(28)))
            r.addView(label(st.title, 14f, C.ink).apply { setPadding(dp(10), 0, dp(8), 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(label("faltam $left", 12f, C.danger, true))
            scanBody.addView(r)
        }
        if (done > 0) scanBody.addView(link("Zerar bipagem desta lista") {
            AlertDialog.Builder(this).setTitle("Zerar bipagem?").setMessage("Os pacotes bipados voltam a zero. Os códigos aprendidos continuam.")
                .setPositiveButton("Zerar") { _, _ -> ScanStore.resetRound(this); refresh() }.setNegativeButton("Cancelar", null).show()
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

        box.addView(section("Valor por pacote", "Informe uma vez quanto você recebe por pacote. Fica salvo."))
        val pc = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = gradient(C.orange, C.orangeDeep, radiusDp = 22); lift(4)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("R$", 15f, C.orange, true).apply { gravity = Gravity.CENTER; background = rounded(Color.WHITE, 99) },
            LinearLayout.LayoutParams(dp(38), dp(38)))
        top.addView(label("Você recebe por pacote", 14f, Color.WHITE, true).apply { setPadding(dp(10), 0, 0, 0) })
        pc.addView(top)
        val field = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.WHITE, 16); setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        field.addView(label("R$", 26f, C.mute, true))
        priceInput = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(price().takeIf { it > 0 }?.let { String.format(Locale("pt", "BR"), "%.2f", it) } ?: ""); hint = "0,00"; textSize = 32f
            setTextColor(C.ink); setHintTextColor(Color.parseColor("#C2C6D6"))
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            background = null; setPadding(dp(10), dp(8), 0, dp(8)); setSelectAllOnFocus(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    prefs.edit().putString("valor_pacote", s?.toString() ?: "").apply()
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
        priceSummary = label("", 13.5f, Color.WHITE, true).apply { setPadding(dp(2), dp(12), dp(2), 0) }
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

    private fun hideKeyboard(v: View) {
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
    }
    private lateinit var historyBody: LinearLayout

    private fun price(): Double = prefs.getString("valor_pacote", "")!!.replace(',', '.').toDoubleOrNull() ?: 0.0
    private fun money(v: Double) = java.text.NumberFormat.getCurrencyInstance(Locale("pt", "BR")).format(v)

    // ---- Resumo: métricas escolhidas, períodos e calendário ----
    private val METRICS = listOf("pacotes", "paradas", "clientes", "prédios/condomínios", "bairros", "bipados")
    private fun chosenMetrics(): Set<String> =
        (prefs.getString("resumo_metricas", null) ?: "pacotes,paradas").split(',').filter { it in METRICS }.toSet()
    private var calMonth: java.util.Calendar = java.util.Calendar.getInstance()
    private var selDay: String? = null
    private val ymd get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun chooseMetrics() {
        val cur = chosenMetrics()
        val checked = METRICS.map { it in cur }.toBooleanArray()
        AlertDialog.Builder(this).setTitle("O que mostrar no resumo")
            .setMultiChoiceItems(METRICS.map { it.replaceFirstChar { c -> c.uppercase() } }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Pronto") { _, _ ->
                prefs.edit().putString("resumo_metricas", METRICS.filterIndexed { i, _ -> checked[i] }.joinToString(",")).apply()
                renderResumo()
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun chip(text: String, on: Boolean, onClick: () -> Unit) = label(text, 13f, if (on) Color.WHITE else C.ink, true).apply {
        gravity = Gravity.CENTER; setPadding(dp(12), dp(8), dp(12), dp(8))
        background = if (on) rounded(C.primary, 99) else rounded(Color.WHITE, 99, C.line, 1)
        setOnClickListener { onClick() }
    }

    private fun renderResumo() {
        resumoBody.removeAllViews()
        val pac = items.sumOf { it.count.coerceAtLeast(1) }
        val condos = stops.count { it.clients.size > 1 }
        val hoods = stops.groupBy { norm(it.district) }.filterKeys { it.isNotEmpty() }
        val scanned = ScanStore.totalScanned(this)
        val chosen = chosenMetrics()

        // cabeçalho da seção com o seletor
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(section("Hoje"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(label("Escolher ▾", 13f, C.primary, true).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7)); background = rounded(C.soft, 99); setOnClickListener { chooseMetrics() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        resumoBody.addView(head)

        val all = mapOf(
            "pacotes" to Triple("$pac", "pacotes", C.primary),
            "paradas" to Triple("${stops.size}", "paradas", C.deep),
            "clientes" to Triple("${items.size}", "clientes", C.ink),
            "prédios/condomínios" to Triple("$condos", "prédios/condomínios", C.ink),
            "bairros" to Triple("${hoods.size}", "bairros", C.ink),
            "bipados" to Triple("$scanned", "bipados", C.ok))
        val shown = METRICS.filter { it in chosen }.map { all.getValue(it) }
        fun tile(n: String, cap: String, color: Int) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(Color.WHITE, 18, Color.parseColor("#EDEFF5"), 1); lift(1); setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(label(n, 24f, color, true)); addView(label(cap, 12f, C.mute).apply { setPadding(0, dp(4), 0, 0) })
        }
        if (shown.isEmpty()) resumoBody.addView(label("Nada escolhido. Toque em “Escolher” para ver os números do dia.", 13f, C.mute).apply { setPadding(dp(4), 0, dp(4), dp(10)) })
        shown.chunked(2).forEach { pair ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(10)) }
            pair.forEachIndexed { k, (n, cap, col) ->
                r.addView(tile(n, cap, col), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (k == 0) marginEnd = dp(10) })
            }
            if (pair.size == 1) r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(10) })
            resumoBody.addView(r)
        }
        priceSummary.text = if (price() > 0) "Hoje: $pac pacotes × ${money(price())} = ${money(pac * price())}" else "Digite o valor para calcular o ganho do dia"

        if ("bairros" in chosen && hoods.isNotEmpty()) {
            resumoBody.addView(section("Pacotes por bairro"))
            val c = card()
            val list = hoods.map { (_, v) -> v[0].district to v.sumOf { it.packages } }.sortedByDescending { it.second }
            val max = list.first().second.coerceAtLeast(1)
            list.take(10).forEach { (name, n) ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
                val t = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                t.addView(label(name, 13f, C.ink).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                t.addView(label("$n", 13f, C.ink, true))
                r.addView(t)
                r.addView(bar(n.toFloat() / max, C.primary), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(7)).apply { topMargin = dp(5) })
                c.addView(r)
            }
            resumoBody.addView(c)
        }

        // memória
        memoriaBody.removeAllViews()
        val m = Memory.stats(this)
        val mc = card()
        mc.addView(label("${m.streets} ruas conhecidas · ${m.corrections} correções · ${m.merges} junções", 14f, C.ink, true))
        mc.addView(link("Apagar memória") {
            AlertDialog.Builder(this).setTitle("Apagar memória da região?")
                .setMessage("O app esquece ruas aprendidas, correções e junções feitas à mão.")
                .setPositiveButton("Apagar") { _, _ -> Memory.clear(this); refresh() }.setNegativeButton("Cancelar", null).show()
        })
        mc.addView(label("Backup com senha: guarda ruas, correções, junções e histórico de ganhos. Use para trocar de celular ou reinstalar.", 12.5f, C.mute).apply { setPadding(0, dp(12), 0, dp(6)) })
        val bk = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bk.addView(label("Salvar backup", 14f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(11), 0, dp(11)); background = rounded(C.primary, 14); setOnClickListener { askPassword(true) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        bk.addView(label("Restaurar", 14f, C.primary, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(11), 0, dp(11)); background = rounded(C.soft, 14); setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_RESTORE)
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        mc.addView(bk)
        memoriaBody.addView(mc)

        // histórico (guarda até ~1 ano; um valor por pacote só)
        val today = ymd.format(Date())
        val hist = org.json.JSONObject(prefs.getString("historico", "{}")!!)
        if (pac > 0) hist.put(today, org.json.JSONObject().put("pac", pac).put("paradas", stops.size))
        hist.keys().asSequence().sortedDescending().toList().drop(400).forEach { hist.remove(it) }
        prefs.edit().putString("historico", hist.toString()).apply()
        renderHistory(hist, today)
    }

    private fun renderHistory(hist: org.json.JSONObject, today: String) {
        historyBody.removeAllViews()
        val valor = price()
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
        var pk = 0; var ps = 0; var dias = 0
        hist.keys().forEach { k -> if (k in from..today) { val o = hist.getJSONObject(k); pk += o.optInt("pac"); ps += o.optInt("paradas"); dias++ } }
        val br = SimpleDateFormat("dd/MM", Locale.US)
        val range = if (per == "diário") "Hoje" else "${br.format(start.time)} até hoje"
        historyBody.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = gradient(Color.parseColor("#3557FF"), Color.parseColor("#1B2A9E"), radiusDp = 20); lift(3)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            addView(label(range, 12.5f, Color.parseColor("#C9D2FF"), true))
            addView(label(if (valor > 0) money(pk * valor) else "—", 30f, Color.WHITE, true).apply { setPadding(0, dp(4), 0, dp(2)) })
            addView(label("$pk pacotes · $ps paradas · $dias ${if (dias == 1) "dia" else "dias"}", 13.5f, Color.WHITE))
            if (valor <= 0) addView(label("Informe o valor por pacote acima para ver o ganho.", 12f, Color.parseColor("#C9D2FF")).apply { setPadding(0, dp(6), 0, 0) })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10); bottomMargin = dp(14) })

        // --- calendário ---
        val cal = card()
        val mf = SimpleDateFormat("MMMM 'de' yyyy", Locale("pt", "BR"))
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun arrow(t: String, d: Int) = label(t, 20f, C.primary, true).apply {
            gravity = Gravity.CENTER; background = rounded(C.soft, 99)
            setOnClickListener { calMonth.add(java.util.Calendar.MONTH, d); renderHistory(hist, today) }
        }
        nav.addView(arrow("‹", -1), LinearLayout.LayoutParams(dp(36), dp(36)))
        nav.addView(label(mf.format(calMonth.time).replaceFirstChar { it.uppercase() }, 15f, C.ink, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        nav.addView(arrow("›", 1), LinearLayout.LayoutParams(dp(36), dp(36)))
        cal.addView(nav)
        val wk = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, dp(4)) }
        listOf("S", "T", "Q", "Q", "S", "S", "D").forEach { wk.addView(label(it, 12f, C.mute, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        cal.addView(wk)
        val first = (calMonth.clone() as java.util.Calendar).apply { set(java.util.Calendar.DAY_OF_MONTH, 1) }
        val lead = (first.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7   // segunda = 0
        val nDays = first.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
        var row: LinearLayout? = null
        for (cell in 0 until ((lead + nDays + 6) / 7) * 7) {
            if (cell % 7 == 0) { row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }; cal.addView(row) }
            val dnum = cell - lead + 1
            val lp = LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            if (dnum < 1 || dnum > nDays) { row!!.addView(View(this), lp); continue }
            val k = ymd.format((first.clone() as java.util.Calendar).apply { set(java.util.Calendar.DAY_OF_MONTH, dnum) }.time)
            val has = day(k) != null
            val sel = k == selDay
            val v = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = when {
                    sel -> rounded(C.primary, 12)
                    k == today -> rounded(Color.WHITE, 12, C.primary, 2)
                    has -> rounded(Color.parseColor("#E8F7EF"), 12)
                    else -> null
                }
                addView(label("$dnum", 14f, if (sel) Color.WHITE else if (has) Color.parseColor("#0F7A4D") else C.ink, has || sel).apply { gravity = Gravity.CENTER })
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
                addView(label(nice, 13.5f, C.deep, true))
                if (o == null) addView(label("Sem entregas registradas neste dia.", 13f, C.mute).apply { setPadding(0, dp(4), 0, 0) })
                else {
                    val g = o.optInt("pac") * valor
                    addView(label(if (valor > 0) money(g) else "—", 24f, Color.parseColor("#0F7A4D"), true).apply { setPadding(0, dp(4), 0, 0) })
                    addView(label("${o.optInt("pac")} pacotes · ${o.optInt("paradas")} paradas", 13.5f, C.ink))
                }
            }
            cal.addView(d, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        } ?: cal.addView(label("Toque num dia para ver ganho, pacotes e paradas.", 12.5f, C.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
        if (hist.length() > 0) cal.addView(link("Limpar histórico") {
            AlertDialog.Builder(this).setTitle("Limpar histórico?")
                .setMessage("Apaga os pacotes, paradas e ganhos dos dias anteriores. As entregas de hoje e o valor por pacote continuam.")
                .setPositiveButton("Limpar") { _, _ -> prefs.edit().putString("historico", "{}").apply(); selDay = null; renderResumo() }
                .setNegativeButton("Cancelar", null).show()
        }.apply { setTextColor(C.danger) })
        historyBody.addView(cal)
    }

    // ---------------- backup com senha ----------------
    private val REQ_SAVE = 41
    private val REQ_RESTORE = 42
    private var backupPass: CharArray? = null

    /** save=true: pede a senha duas vezes e escolhe onde salvar; save=false: pede a senha do arquivo escolhido. */
    private fun askPassword(save: Boolean, uri: android.net.Uri? = null) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        fun field(h: String) = android.widget.EditText(this).apply {
            hint = h; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }.also { box.addView(it) }
        val p1 = field("Senha (mínimo 6 caracteres)")
        val p2 = if (save) field("Repita a senha") else null
        AlertDialog.Builder(this).setTitle(if (save) "Senha do backup" else "Senha do backup")
            .setMessage(if (save) "Guarde essa senha: sem ela o backup não abre em lugar nenhum." else "Digite a senha usada quando o backup foi salvo.")
            .setView(box)
            .setPositiveButton(if (save) "Continuar" else "Restaurar") { _, _ ->
                val a = p1.text.toString()
                when {
                    a.length < 6 -> Toast.makeText(this, "A senha precisa ter pelo menos 6 caracteres", Toast.LENGTH_LONG).show()
                    save && a != p2!!.text.toString() -> Toast.makeText(this, "As senhas não são iguais", Toast.LENGTH_LONG).show()
                    save -> {
                        backupPass = a.toCharArray()
                        val name = "packrota-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".packrota"
                        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, name), REQ_SAVE)
                    }
                    else -> runBackup(false, uri!!, a.toCharArray())
                }
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun runBackup(save: Boolean, uri: android.net.Uri, pass: CharArray) {
        Toast.makeText(this, if (save) "Salvando backup…" else "Restaurando…", Toast.LENGTH_SHORT).show()
        worker.execute {
            val msg = try {
                if (save) {
                    val text = Backup.export(this, pass)
                    contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    "Backup salvo ✓"
                } else {
                    val text = contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) }
                    Backup.import(this, text, pass)
                    "Backup restaurado ✓"
                }
            } catch (e: Backup.WrongPassword) { "Senha errada" }
            catch (e: Exception) { "Não deu certo: " + (e.message ?: "arquivo inválido") }
            finally { java.util.Arrays.fill(pass, ' ') }
            ui.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); refresh() }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        when (requestCode) {
            REQ_SAVE -> { val p = backupPass; backupPass = null; if (resultCode == RESULT_OK && uri != null && p != null) runBackup(true, uri, p) }
            REQ_RESTORE -> if (resultCode == RESULT_OK && uri != null) askPassword(false, uri)
        }
    }

    private fun renderMainButton() {
        actionHolder.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val full = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        val overlayOk = Settings.canDrawOverlays(this)
        val readerOk = ReaderService.isEnabled(this)

        // passo a passo de ativação
        if (!overlayOk || !readerOk) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = rounded(Color.WHITE, 18); lift(1)
                setPadding(dp(16), dp(14), dp(16), dp(8))
            }
            card.addView(label("Ativar o PackRota", 16f, C.ink, true).apply { setPadding(0, 0, 0, dp(6)) })
            card.addView(setupRow("1", "Sobreposição de tela", "mostra a bolha sobre o app de entregas", overlayOk) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
            card.addView(setupRow("2", "Leitura (acessibilidade)", "lê a lista e rola sozinho", readerOk) { explainDirect() })
            col.addView(card, full)
        }

        val ready = readerOk
        col.addView(pill("Abrir app de entregas", R.drawable.ic_scan,
            if (ready) gradient(C.primary, Color.parseColor("#5B3BFF"), radiusDp = 16, orientation = GradientDrawable.Orientation.LEFT_RIGHT)
            else rounded(Color.parseColor("#C9CDE0"), 16), Color.WHITE) {
            if (ready) openDeliveryApp(askIfUnknown = true)
            else Toast.makeText(this, "Ative a leitura primeiro (passo 2)", Toast.LENGTH_SHORT).show()
        }.apply { if (ready) lift(6); minimumHeight = dp(60) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(if (overlayOk && readerOk) 0 else 12) })
        if (ready) {
            col.addView(label("Na lista do app de entregas, toque na bolha laranja: o PackRota vai ao topo, desce a lista sozinho e lê cada entrega.", 13f, C.ok, true)
                .apply { setPadding(dp(4), dp(10), dp(4), 0); setLineSpacing(0f, 1.2f) })
            col.addView(link("Copiar diagnóstico") { copyDiagnostic() })
        }
        actionHolder.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** Uma linha do passo a passo: número, título, explicação e ✓ ou botão "Ativar". */
    private fun setupRow(n: String, title: String, sub: String, ok: Boolean, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(label(if (ok) "✓" else n, 13f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; background = rounded(if (ok) C.ok else C.primary, 99)
        }, LinearLayout.LayoutParams(dp(26), dp(26)))
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
        txt.addView(label(title, 15f, C.ink, true))
        txt.addView(label(if (ok) "Ativo" else sub, 12f, if (ok) C.ok else C.mute).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!ok) row.addView(label("Ativar", 14f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; background = touchable(rounded(C.primary, 99)); isClickable = true
            setPadding(dp(16), dp(10), dp(16), dp(10)); setOnClickListener { onClick() }
        })
        return row
    }

    private fun link(text: String, onClick: () -> Unit) = label(text, 14f, C.primary, true).apply {
        setPadding(dp(4), dp(10), dp(16), dp(10)); isClickable = true; setOnClickListener { onClick() }
    }

    /** Passo a passo para ligar a leitura direta (acessibilidade). */
    private fun explainDirect() {
        val restricted = Build.VERSION.SDK_INT >= 33
        val msg = buildString {
            append("O PackRota vai ler o texto da lista do seu app de entregas, como um leitor de tela.\n\n")
            if (restricted) {
                append("1. Como o app não veio da Play Store, o Android bloqueia isso no começo. Abra: Configurações → Apps → PackRota → menu ⋮ (canto de cima) → \"Permitir configurações restritas\".\n\n")
                append("2. Depois, em Acessibilidade → Apps instalados → \"PackRota – leitura de entregas\" → ativar.\n\n")
            } else {
                append("Em Acessibilidade → Apps instalados → \"PackRota – leitura de entregas\" → ativar.\n\n")
            }
            append("O Android vai mostrar um aviso forte — é padrão para esse tipo de recurso.")
        }
        val b = AlertDialog.Builder(this).setTitle("Ativar leitura").setMessage(msg)
            .setPositiveButton("Abrir Acessibilidade") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNegativeButton("Agora não", null)
        if (restricted) b.setNeutralButton("Abrir info do app") { _, _ ->
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        b.show()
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
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(22), dp(20), dp(20))
            background = rounded(Color.WHITE, 20); lift(1)
        }
        card.addView(FrameLayout(this).apply {
            background = rounded(C.soft, 99)
            addView(icon(R.drawable.ic_pin, C.primary, 30), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(60), dp(60)))
        card.addView(label("Passo a passo", 17f, C.ink, true).apply { setPadding(0, dp(14), 0, dp(14)) })
        val steps = listOf(
            "Toque em Ativar leitura (só na primeira vez).",
            "Toque em Abrir app de entregas e vá para a lista.",
            "Toque na bolha laranja: o PackRota rola a lista e lê tudo sozinho.",
            "Na guia Paradas, revise o que tem ⚠ e toque em Gerar Excel.",
            "Na guia Bipagem, confira os pacotes e escreva o número da parada em cada um."
        )
        steps.forEachIndexed { i, s ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(5), 0, dp(5)) }
            r.addView(label("${i + 1}", 13f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = rounded(C.primary, 99)
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            r.addView(label(s, 14f, C.mute).apply { setPadding(dp(12), dp(3), 0, 0); setLineSpacing(0f, 1.2f) },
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
                setPadding(dp(16), dp(6), dp(16), dp(6))
            }
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = touchable(rounded(Color.WHITE, 20), Color.argb(25, 47, 75, 255)); lift(1.5)
                setPadding(dp(14), dp(14), dp(12), dp(12))
                isClickable = true
                setOnClickListener { stopActions(st) }
            }
            // linha 1: nº da parada · endereço · pacotes
            val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(label("$no", 13f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = rounded(if (st.review != null) Color.parseColor("#F59E0B") else C.primary, 99)
            }, LinearLayout.LayoutParams(dp(32), dp(32)))
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
            head.addView(label(st.title, 16f, C.ink, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.1f) })
            val place = listOf(st.district, listOf(st.city, st.state).filter { it.isNotBlank() }.joinToString("/")).filter { it.isNotBlank() }.joinToString(" · ")
            if (place.isNotBlank()) head.addView(label(place, 12.5f, C.mute).apply { setPadding(0, dp(3), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            top.addView(head, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val red = Color.parseColor("#D92D20")
            val n = st.packages
            top.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = rounded(Color.parseColor("#FDECEC"), 99); setPadding(dp(8), dp(4), dp(10), dp(4))
                addView(icon(R.drawable.ic_box, red, 14))
                addView(label("$n", 13f, red, true).apply { setPadding(dp(5), 0, 0, 0) })
                contentDescription = "$n pacotes"
            })
            card.addView(top)

            // clientes desta parada
            val list = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(4))
                background = rounded(C.bg, 14)
            }
            st.clients.forEach { (d, nm) ->
                val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, dp(3)) }
                r.addView(icon(R.drawable.ic_person, C.mute, 14))
                val extra = listOf(nm.comp, if (nm.number.isNotEmpty() && nm.number != st.number) "nº ${nm.number}" else "").filter { it.isNotBlank() }.joinToString(" · ")
                r.addView(label(d.name.ifBlank { "—" } + if (extra.isNotBlank()) "  ·  $extra" else "", 13f, C.ink).apply {
                    setPadding(dp(6), 0, dp(6), 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(label("${d.count.coerceAtLeast(1)}", 12f, red, true))
                list.addView(r)
            }
            card.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

            // aviso do revisor
            st.review?.let {
                card.addView(label("⚠ $it", 12f, Color.parseColor("#B45309"), true).apply {
                    background = rounded(Color.parseColor("#FFF4E5"), 10); setPadding(dp(10), dp(6), dp(10), dp(6))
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
        sheet("Parada $no", st.review?.let { "⚠ $it" } ?: st.title, opts + listOf(
            SheetItem("Corrigir endereço", "Rua e número; o app lembra da correção", iconRes = R.drawable.ic_pin, tint = C.orange) { correctStop(st) },
            SheetItem("Juntar com outra parada", "Mesmo prédio ou condomínio", iconRes = R.drawable.ic_list, tint = C.primary) { chooseMerge(st) },
            SheetItem("Separar", "Cada número vira uma parada", iconRes = R.drawable.ic_scan, tint = C.primary) { Organizer.separate(this, st); refresh() },
            SheetItem("Remover esta parada", "${st.clients.size} cliente(s), ${st.packages} pacote(s)", iconRes = R.drawable.ic_delete, tint = C.danger, titleColor = C.danger) {
                AlertDialog.Builder(this).setTitle("Remover parada?").setMessage("${st.title}\n${st.clients.size} cliente(s), ${st.packages} pacote(s)")
                    .setPositiveButton("Remover") { _, _ -> Store.removeAll(this, st.clients.map { it.first }); refresh() }
                    .setNegativeButton("Cancelar", null).show()
            }
        ))
    }

    /** Corrige rua e número; o app lembra a correção nas próximas listas. */
    private fun correctStop(st: Organizer.Stop) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val street = android.widget.EditText(this).apply { setText(st.street); hint = "Rua"; inputType = android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS or android.text.InputType.TYPE_CLASS_TEXT }
        val number = android.widget.EditText(this).apply { setText(st.number); hint = "Número"; inputType = android.text.InputType.TYPE_CLASS_TEXT }
        box.addView(label("Rua", 12f, C.mute)); box.addView(street)
        box.addView(label("Número", 12f, C.mute).apply { setPadding(0, dp(10), 0, 0) }); box.addView(number)
        box.addView(label("Os complementos (bloco, apto, casa) de cada cliente são mantidos.", 12f, C.mute).apply { setPadding(0, dp(10), 0, 0) })
        AlertDialog.Builder(this).setTitle("Corrigir endereço").setView(box)
            .setPositiveButton("Salvar") { _, _ ->
                if (street.text.isNotBlank()) {
                    Organizer.correct(this, st, street.text.toString(), number.text.toString())
                    refresh()
                    Toast.makeText(this, "Corrigido. O PackRota vai lembrar.", Toast.LENGTH_SHORT).show()
                }
            }.setNegativeButton("Cancelar", null).show()
    }

    /** Lista as outras paradas (as da mesma rua primeiro) para juntar. */
    private fun chooseMerge(st: Organizer.Stop) {
        val sameStreet = { o: Organizer.Stop -> norm(o.street) == norm(st.street) }
        val others = stops.filter { it !== st }.sortedWith(compareBy({ if (sameStreet(it)) 0 else 1 }, { stopNo[it] ?: 0 }))
        if (others.isEmpty()) return
        sheet("Juntar com qual parada?", st.title, others.map { o ->
            SheetItem(o.title, listOf(o.district, "${o.packages} pac.", if (sameStreet(o)) "mesma rua" else "").filter { it.isNotBlank() }.joinToString(" · "),
                badge = "${stopNo[o] ?: ""}", badgeColor = if (sameStreet(o)) C.orange else C.primary) {
                Organizer.merge(this, st, o); refresh()
                Toast.makeText(this, "Paradas juntadas. O PackRota vai lembrar disso.", Toast.LENGTH_SHORT).show()
            }
        }, searchable = true)
    }

    // ---- cálculo em segundo plano: a tela nunca congela; toques seguidos viram um cálculo só
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private var sugs: List<Organizer.Suggestion> = emptyList()
    @Volatile private var pending = false
    @Volatile private var running = false

    private fun refresh() {
        pending = true
        if (running) return
        running = true
        worker.execute(::compute)
    }

    private fun compute() {
        while (pending) {
            pending = false
            val r = runCatching {
                val list = Store.all(this)
                val st = Organizer.stops(this, list)
                Triple(list, st, Organizer.suggestions(this, st))
            }.getOrNull()
            if (r != null && !pending) ui.post { if (!isFinishing && !isDestroyed) { items = r.first; stops = r.second; sugs = r.third; render() } }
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
        statPackages.text = items.sumOf { it.count.coerceAtLeast(1) }.toString()
        statHoods.text = stops.size.toString()
        val direct = ReaderService.isEnabled(this)
        statusDot.background = rounded(if (direct) Color.parseColor("#4ADE80") else Color.argb(150, 255, 255, 255), 99)
        statusText.text = if (direct) "Leitura ativa" else "Leitura desligada"
        val appName = deliveryPkg()?.let { p -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull() }
        appLine.text = android.text.Html.fromHtml(
            "Ao iniciar, abre: <b>" + android.text.TextUtils.htmlEncode(appName ?: "escolher app") + "</b> &nbsp;<font color='#2F4BFF'>trocar</font>",
            android.text.Html.FROM_HTML_MODE_LEGACY)
        renderMainButton()

        // guia Paradas: filtros
        chipAll.text = "Todas (${stops.size})"
        chipReview.text = "⚠ Revisar ($review)"
        chipAll.background = rounded(if (!onlyReview) C.primary else Color.WHITE, 99, if (!onlyReview) null else C.line)
        chipAll.setTextColor(if (!onlyReview) Color.WHITE else C.ink)
        chipReview.background = rounded(if (onlyReview) Color.parseColor("#F59E0B") else Color.WHITE, 99, if (onlyReview) null else C.line)
        chipReview.setTextColor(if (onlyReview) Color.WHITE else C.ink)
        paradasEmpty.text = if (onlyReview && stops.isNotEmpty()) "Nada para revisar. Tudo certo!" else "Nenhuma parada ainda. Use a guia Coleta para ler a lista do app de entregas."
        paradasEmpty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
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
        val badge: String? = null, val badgeColor: Int = C.primary, val titleColor: Int = C.ink, val check: Boolean = false,
        val onClick: () -> Unit
    )

    private fun sheet(title: String, subtitle: String?, items: List<SheetItem>, searchable: Boolean = false) {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val r = dp(26).toFloat()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            setPadding(dp(18), dp(10), dp(18), dp(18))
        }
        root.addView(View(this).apply { background = rounded(C.line, 99) },
            LinearLayout.LayoutParams(dp(40), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
        root.addView(label(title, 19f, C.ink, true))
        if (!subtitle.isNullOrBlank()) root.addView(label(subtitle, 13f, C.mute).apply { setPadding(0, dp(4), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun render(q: String) {
            listBox.removeAllViews()
            val nq = norm(q)
            items.filter { nq.isEmpty() || norm(it.title + " " + (it.sub ?: "") + " " + (it.badge ?: "")).contains(nq) }.forEach { it2 ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(10), dp(10), dp(10)); isClickable = true
                    background = touchable(rounded(if (it2.check) C.orangeSoft else Color.TRANSPARENT, 16), Color.argb(30, 255, 122, 26))
                    setOnClickListener { dialog.dismiss(); it2.onClick() }
                }
                when {
                    it2.icon != null -> row.addView(ImageView(this).apply { setImageDrawable(it2.icon) }, LinearLayout.LayoutParams(dp(40), dp(40)))
                    it2.badge != null -> row.addView(label(it2.badge, 13f, Color.WHITE, true).apply { gravity = Gravity.CENTER; background = rounded(it2.badgeColor, 99) }, LinearLayout.LayoutParams(dp(36), dp(36)))
                    it2.iconRes != 0 -> row.addView(FrameLayout(this).apply {
                        background = rounded(Color.argb(28, Color.red(it2.tint), Color.green(it2.tint), Color.blue(it2.tint)), 14)
                        addView(icon(it2.iconRes, it2.tint, 22), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(dp(42), dp(42)))
                }
                val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0) }
                tx.addView(label(it2.title, 15.5f, it2.titleColor, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                if (!it2.sub.isNullOrBlank()) tx.addView(label(it2.sub, 12.5f, C.mute).apply { setPadding(0, dp(3), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                row.addView(tx, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (it2.check) row.addView(icon(R.drawable.ic_check, C.orange, 22))
                listBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            }
            if (listBox.childCount == 0) listBox.addView(label("Nada encontrado.", 14f, C.mute).apply { setPadding(dp(10), dp(16), dp(10), dp(16)) })
        }
        if (searchable && items.size > 6) {
            root.addView(android.widget.EditText(this).apply {
                hint = "Buscar…"; textSize = 15f; setSingleLine()
                background = rounded(C.bg, 14); setPadding(dp(14), dp(12), dp(14), dp(12))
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
        root.addView(label("Cancelar", 15f, C.mute, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(4)); isClickable = true; setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.45f)
        }
        dialog.show()
    }


    private fun confirmClear() {
        if (items.isEmpty()) return
        AlertDialog.Builder(this).setTitle("Limpar lista?").setMessage("Apagar as ${items.size} entregas capturadas.")
            .setPositiveButton("Apagar") { _, _ -> Store.clear(this); ScanStore.resetRound(this); refresh() }
            .setNegativeButton("Cancelar", null).show()
    }

    // ---------------- Excel ----------------
    private fun export() {
        if (items.isEmpty()) { Toast.makeText(this, "Nenhuma entrega capturada ainda", Toast.LENGTH_SHORT).show(); return }
        val name = "circuit-paradas-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".xlsx"
        val mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        val rows = Xlsx.rows(stops)
        try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.let { uri ->
                contentResolver.openOutputStream(uri)?.use { Xlsx.write(it, rows) }
            }
            val dir = File(cacheDir, "export").apply { mkdirs() }
            val f = File(dir, name)
            f.outputStream().use { Xlsx.write(it, rows) }
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            Toast.makeText(this, "Salvo em Downloads: $name", Toast.LENGTH_LONG).show()
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Enviar planilha para…"))
        } catch (e: Exception) {
            Toast.makeText(this, "Erro ao gerar Excel: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
