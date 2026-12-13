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
        window.statusBarColor = C.primary
        window.navigationBarColor = C.bg
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.bg) }
        root.addView(buildHeader())

        adapter = DeliveryAdapter()
        val list = ListView(this).apply {
            divider = null; dividerHeight = 0; selector = GradientDrawable().apply { setColor(Color.TRANSPARENT) }
            clipToPadding = false; setPadding(0, 0, 0, dp(24))
            addHeaderView(buildActions(), null, false)
            addFooterView(buildEmpty(), null, false)
            this.adapter = this@MainActivity.adapter
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        Store.listener = { if (visibleNow) runOnUiThread { refresh() } }
    }

    private var visibleNow = false
    override fun onResume() { super.onResume(); visibleNow = true; refresh() }
    override fun onPause() { visibleNow = false; super.onPause() }

    // ---------------- cabeçalho ----------------
    private fun buildHeader(): View {
        val h = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
            background = gradient(C.primary, C.deep).apply {
                val r = dp(28).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        titles.addView(label("PackRota", 24f, Color.WHITE, true))
        titles.addView(label("Endereços do iMile direto na sua rota", 13f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(4), 0, 0) })
        top.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        h.addView(top)

        // status
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.argb(38, 255, 255, 255), 99)
            setPadding(dp(12), dp(7), dp(14), dp(7))
        }
        statusDot = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)) }
        statusText = label("", 13f, Color.WHITE, true).apply { setPadding(dp(8), 0, 0, 0) }
        chip.addView(statusDot); chip.addView(statusText)
        h.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })

        // números
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun stat(caption: String): TextView {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val num = label("0", 30f, Color.WHITE, true)
            col.addView(num)
            col.addView(label(caption, 12f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, dp(4), 0, 0) })
            stats.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return num
        }
        statDeliveries = stat("clientes")
        statPackages = stat("pacotes")
        statHoods = stat("paradas")
        h.addView(stats, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
        return h
    }

    // ---------------- ações ----------------
    private fun buildActions(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(6))
            layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        actionHolder = FrameLayout(this)
        box.addView(actionHolder)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(pill("Gerar Excel", R.drawable.ic_download, rounded(C.accent, 16), Color.WHITE) { export() }.apply { lift(2) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
        row.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = touchable(rounded(Color.WHITE, 16, C.line), Color.argb(30, 229, 72, 77))
            isClickable = true; contentDescription = "Limpar lista"
            addView(icon(R.drawable.ic_delete, C.danger, 22))
            setOnClickListener { confirmClear() }
        }, LinearLayout.LayoutParams(dp(56), dp(54)))
        box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        appLine = label("", 13f, C.mute).apply {
            setPadding(dp(4), dp(14), dp(4), dp(4))
            setOnClickListener { chooseDeliveryApp(openAfter = false) }
        }
        box.addView(appLine)

        val sec = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sec.addView(label("Paradas organizadas", 18f, C.ink, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        countChip = label("0", 13f, C.primary, true).apply {
            background = rounded(C.soft, 99); setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        sec.addView(countChip)
        box.addView(sec, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(26) })
        box.addView(label("Cada parada junta os clientes do mesmo prédio. Toque numa parada para juntar, separar ou remover.", 12f, C.mute).apply { setPadding(0, dp(6), 0, dp(4)) })
        return box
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
        val wrap = FrameLayout(this).apply {
            layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(22), dp(20), dp(20))
            background = rounded(Color.WHITE, 20); lift(1)
        }
        card.addView(FrameLayout(this).apply {
            background = rounded(C.soft, 99)
            addView(icon(R.drawable.ic_pin, C.primary, 30), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(60), dp(60)))
        card.addView(label("Nenhuma entrega ainda", 17f, C.ink, true).apply { setPadding(0, dp(14), 0, dp(14)) })
        val steps = listOf(
            "Toque em Ativar leitura (só na primeira vez).",
            "Toque em Abrir app de entregas e vá para a lista.",
            "Toque na bolha laranja: o PackRota rola a lista e lê tudo sozinho.",
            "Volte aqui e toque em Gerar Excel."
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
        override fun getCount() = stops.size
        override fun getItem(position: Int) = stops[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val st = stops[position]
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
            top.addView(label("${position + 1}", 13f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = rounded(C.primary, 99)
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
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
        val opts = arrayOf("Juntar com outra parada…", "Separar (cada número vira uma parada)", "Remover esta parada")
        AlertDialog.Builder(this).setTitle(st.title).setItems(opts) { _, which ->
            when (which) {
                0 -> chooseMerge(st)
                1 -> { Organizer.separate(this, st); refresh() }
                2 -> AlertDialog.Builder(this).setTitle("Remover parada?").setMessage("${st.title}\n${st.clients.size} cliente(s), ${st.packages} pacote(s)")
                    .setPositiveButton("Remover") { _, _ -> Store.removeAll(this, st.clients.map { it.first }); refresh() }
                    .setNegativeButton("Cancelar", null).show()
            }
        }.show()
    }

    /** Lista as outras paradas (as da mesma rua primeiro) para juntar. */
    private fun chooseMerge(st: Organizer.Stop) {
        val others = stops.filter { it !== st }.sortedBy { if (norm(it.street) == norm(st.street)) 0 else 1 }
        if (others.isEmpty()) return
        AlertDialog.Builder(this).setTitle("Juntar \"${st.title}\" com:")
            .setItems(others.map { "${it.title}  (${it.packages} pac.)" }.toTypedArray()) { _, i ->
                Organizer.merge(this, st, others[i]); refresh()
                Toast.makeText(this, "Paradas juntadas. O PackRota vai lembrar disso.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun refresh() {
        items = Store.all(this)
        stops = Organizer.stops(this, items)
        statDeliveries.text = items.size.toString()
        statPackages.text = items.sumOf { it.count.coerceAtLeast(1) }.toString()
        statHoods.text = stops.size.toString()
        countChip.text = stops.size.toString()
        val direct = ReaderService.isEnabled(this)
        statusDot.background = rounded(if (direct) Color.parseColor("#4ADE80") else Color.argb(150, 255, 255, 255), 99)
        statusText.text = if (direct) "Leitura ativa" else "Leitura desligada"
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        val appName = deliveryPkg()?.let { p -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull() }
        appLine.text = android.text.Html.fromHtml(
            "Ao iniciar, abre: <b>" + android.text.TextUtils.htmlEncode(appName ?: "escolher app") + "</b> &nbsp;<font color='#2F4BFF'>trocar</font>",
            android.text.Html.FROM_HTML_MODE_LEGACY)
        renderMainButton()
        adapter.notifyDataSetChanged()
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
        val apps = launcherApps()
        AlertDialog.Builder(this)
            .setTitle("Qual é o seu app de entregas?")
            .setItems(apps.map { it.label }.toTypedArray()) { _, i ->
                prefs.edit().putString("app_entregas", apps[i].pkg).apply()
                refresh()
                if (openAfter) openDeliveryApp(askIfUnknown = false)
                then?.invoke()
            }
            .setNegativeButton("Cancelar", null).show()
    }


    private fun confirmClear() {
        if (items.isEmpty()) return
        AlertDialog.Builder(this).setTitle("Limpar lista?").setMessage("Apagar as ${items.size} entregas capturadas.")
            .setPositiveButton("Apagar") { _, _ -> Store.clear(this); refresh() }
            .setNegativeButton("Cancelar", null).show()
    }

    // ---------------- Excel ----------------
    private fun export() {
        val all = Store.all(this)
        if (all.isEmpty()) { Toast.makeText(this, "Nenhuma entrega capturada ainda", Toast.LENGTH_SHORT).show(); return }
        val name = "circuit-paradas-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".xlsx"
        val mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        val rows = Xlsx.rows(Organizer.stops(this, all))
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
