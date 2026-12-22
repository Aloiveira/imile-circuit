package br.app.imilecircuit

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

/**
 * PackRota — leitor de entregas.
 *
 * Como lê cada entrega:
 *  1. Pela ACESSIBILIDADE pega, sem erro, o nome do cliente com a quantidade de pacotes ("Maria (1)")
 *     e a posição de cada card na tela (do nome até as etiquetas LM / D2D / No Task).
 *  2. Tira uma foto da tela (sem gravar a tela) e lê com OCR SÓ a área do endereço de cada card.
 *  3. Só aceita card inteiro na tela e endereço completo (até "Cidade,Estado").
 *
 * Varredura: volta ao topo e desce MEIA tela por vez (cada card aparece inteiro ao menos uma vez),
 * esperando a lista parar de mexer antes de ler. Para sozinho no fim da lista.
 */
class ReaderService : AccessibilityService() {

    companion object {
        @Volatile var running = false
        @Volatile var instance: ReaderService? = null
        /** Chamado ao abrir o app de entregas pelo PackRota: procura a janela por alguns segundos e mostra a bolha. */
        /** Chamado ao tocar em "Abrir app de entregas": a bolha volta, mesmo que tenha sido fechada no X. */
        fun wakeUp() { instance?.let { s -> s.closed(false); s.main.post { s.wake(0) } } }
        /** Botão "Preencher pacotes no Circuit": mostra a bolha dele. false = a leitura não está ligada agora. */
        fun wakeFiller(): Boolean = instance?.let { it.filler.wake(); true } ?: false
        @Volatile var lastDump = ""

        fun isEnabled(ctx: Context): Boolean {
            val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val cn = ComponentName(ctx, ReaderService::class.java)
            return on.split(':').any { it.equals(cn.flattenToString(), true) || it.equals(cn.flattenToShortString(), true) }
        }

        private val BIDI = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")
        private val NAME = Regex("^(.+?)\\s*[(（]\\s*(\\d{1,4})\\s*[)）]\\s*$")
        private val INLINE = Regex("^(.+?)\\s*[(（]\\s*(\\d{1,4})\\s*[)）]\\s+(.+,.+)$")
        private val NOT_NAME = Regex("^((excedendo\\s+)?sla\\b|todos|pendente|entregue|conclu|falh|m[aã]o sobre|pedido|anormal|insucesso)", RegexOption.IGNORE_CASE)
        private val TAG = Regex("^(LM|D2D|No\\s*Task|Notas|(Excedendo\\s+)?SLA|COD|\\d+([.,]\\d+)?\\s*km)\\b", RegexOption.IGNORE_CASE)
        private val WATERMARK = Regex("^(D?\\d{5,}|v?\\d+\\.\\d+(\\.\\d+)?|\\d{2,4}-\\d{1,2}(-\\d{1,2})?)$", RegexOption.IGNORE_CASE)
        private val ICON = Regex("^[(\\[{].{0,2}[)\\]}]?$|^.{0,2}[)\\]}]$|^[^\\p{L}\\d]+$")   // alfinete lido como "(e)", "(2", "©"...
        private val TOTAL = Regex("Total\\s*:?\\s*(\\d{1,5})", RegexOption.IGNORE_CASE)
        /** Tela "Todos(88)": total de ENTREGAS (cards), não de pacotes. */
        private val CARDS_TOTAL = Regex("^Todos\\s*[(（]\\s*(\\d{1,5})\\s*[)）]$", RegexOption.IGNORE_CASE)
    }

    private data class TextNode(val text: String, val r: Rect)
    private data class Card(val name: String, val count: Int, val box: Rect, val nameTop: Int, val complete: Boolean, val next: String) {
        /** Identifica o card mesmo com dois clientes de mesmo nome: inclui o nome do card seguinte. */
        val key: String get() = norm(name) + "#" + count + "#" + norm(next)
    }
    private data class Word(val text: String, val r: Rect)

    /** Handler que nunca derruba o serviço: um erro numa tarefa não pode desligar a leitura nem a bolha. */
    private class SafeHandler(l: Looper, val onError: () -> Unit = {}) : Handler(l) {
        override fun dispatchMessage(msg: android.os.Message) {
            try { super.dispatchMessage(msg) } catch (t: Throwable) { lastDump = "erro: $t\n" + lastDump.take(4000); runCatching(onError) }
        }
    }
    private val main: Handler = SafeHandler(Looper.getMainLooper())
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var deliveryPkg: String? = null

    // estado da leitura
    // todo o trabalho pesado roda numa linha separada: a bolha nunca trava
    private val workerThread = android.os.HandlerThread("packrota-leitor").apply { start() }
    private val worker: Handler = SafeHandler(workerThread.looper) { stopScan("Leitura parada por erro — toque para reler") }
    @Volatile private var busy = false
    @Volatile private var scanning = false
    /** Muda a cada leitura iniciada ou parada: um gesto ou espera da leitura antiga não continua dentro da nova. */
    @Volatile private var scanId = 0
    private fun alive(id: Int) = scanning && id == scanId
    private var photos = 0
    /**
     * Comando de rolar do próprio app: anda 80% da lista na hora, sem animação (o gesto leva ~270 ms).
     * Fica desligado até o fim da leitura se o app não aceitar ou se pular algum card.
     */
    private var commandScroll = true
    private var justScrolled = false
    /** Avisos sem atraso durante a leitura: a posição da lista chega na hora e a tela lida nunca é a anterior. */
    private fun fastEvents(on: Boolean) = runCatching { serviceInfo = serviceInfo.apply { notificationTimeout = if (on) 0 else 200 } }
    private fun freshScreen() { if (android.os.Build.VERSION.SDK_INT >= 33) runCatching { clearCache() } }
    /** Medição (só números, sem dados de clientes): adb logcat -s PackRota */
    private fun trace(m: String) { android.util.Log.d("PackRota", "+${SystemClock.uptimeMillis() - scanStart}ms $m") }
    private var steps = 0
    private var sameCount = 0
    private var lastSig = ""
    private var pageRetry = 1
    private var prevSigSet: Set<String> = emptySet()
    private var recovering = false
    private var rereads = 0
    private var overlapFixes = 0
    private var scanStart = 0L
    private var attempt = 1          // 1ª leitura; 2ª e 3ª são releituras automáticas (mais devagar)
    private var passSeen = 0         // entregas já vistas quando a tentativa começou
    @Volatile private var scanDay: Int? = null    // "Tarefas de Hoje" no começo da leitura
    private var actionScrollWorks = false
    @Volatile private var total: Int? = null
    @Volatile private var lastScrollAt = 0L
    private val passive = Runnable {
        val before = Store.packages(this)
        if (!scanning && overlay != null) capture(allowOcr = false) {
            val n = Store.packages(this) - before
            if (n > 0) ui { bubble?.flash(); say("+$n " + if (n == 1) "pacote" else "pacotes") }
        }
    }

    private fun ui(block: () -> Unit) { main.post(block) }

    // bolha
    private var overlay: View? = null
    private var overlayAt = 0L
    private var bubble: BubbleView? = null
    private var feedback: TextView? = null
    private val hideFeedback = Runnable { feedback?.animate()?.alpha(0f)?.setDuration(250)?.withEndAction { feedback?.visibility = View.GONE }?.start() }

    private fun wake(i: Int) {
        if (!running || scanning) return
        runCatching { checkVisibility() }.onFailure { android.util.Log.w("PackRota", "bolha: $it") }
        if (overlay == null && i < 16) main.postDelayed({ wake(i + 1) }, 250)
    }

    /** "Preencher pacotes" no Circuit: tem bolha, linha e estado próprios; não mexe na leitura. */
    private val filler by lazy { CircuitFiller(this) }
    internal val reading get() = scanning
    internal fun quickEvents(on: Boolean) { if (!scanning) fastEvents(on) }

    override fun onServiceConnected() {
        running = true; instance = this
        filler.begin()
        deliveryPkg = prefsPkg()
        main.postDelayed(watchdog, 700)
        if (rootInActiveWindow?.packageName?.toString() == deliveryPkg && deliveryPkg != null && !isClosed()) showOverlay()
        GuideReturn.ligou(this, main)       // ligou pelo guia: volta para ele (uma vez)
    }

    private fun prefsPkg() = getSharedPreferences("config", MODE_PRIVATE).getString("app_entregas", null)

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        val pkg = e.packageName?.toString() ?: return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            deliveryPkg = prefsPkg() ?: deliveryPkg
            main.removeCallbacks(visibility); main.postDelayed(visibility, 450)
        }
        val target = deliveryPkg ?: return
        if (pkg != target) return
        if (overlay == null) { main.removeCallbacks(visibility); main.postDelayed(visibility, 150) }
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            lastScrollAt = SystemClock.uptimeMillis()
            // teste: o app de entregas informa a posição da lista? (índices dos cards e quantos existem)
            if (e.itemCount > 0 || e.toIndex > 0 || e.maxScrollY > 0) {
                scrollInfo = "itens ${e.fromIndex}–${e.toIndex} de ${e.itemCount} · scrollY ${e.scrollY}/${e.maxScrollY} · ${e.className}"
                posFrom = e.fromIndex; posTo = e.toIndex; posCount = e.itemCount; posY = e.scrollY; posMaxY = e.maxScrollY
                posAt = SystemClock.uptimeMillis()
            }
        }
        if (!scanning && (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED || e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) {
            worker.removeCallbacks(passive); worker.postDelayed(passive, 500)
        }
    }

    /**
     * Decide pela janela que está realmente aberta (não pelo app que mandou o evento):
     * notificação do WhatsApp, teclado ou barra do sistema não fazem a bolha sumir.
     */
    private val visibility = Runnable { checkVisibility() }

    /**
     * Mostra a bolha sempre que o app de entregas estiver na tela, e esconde fora dele.
     * Olha a janela de APLICATIVO ativa (ignora a própria bolha, notificações, teclado e barra do sistema).
     */
    private var lastActive: String? = ""
    private fun checkVisibility() {
        val target = prefsPkg()?.also { deliveryPkg = it } ?: deliveryPkg ?: return
        // a bolha pode ter sido tirada pelo sistema: recria
        if (overlay != null && overlay?.isAttachedToWindow == false && SystemClock.uptimeMillis() - overlayAt > 2000) { overlay = null; bubble = null; feedback = null; countView = null }
        val active = activeAppPackage() 
        if (active != lastActive) { lastActive = active; android.util.Log.d("PackRota", "tela: $active, bolha ${if (overlay != null) "aberta" else "fechada"}, X ${isClosed()}") }
        if (active == null) return
        when {
            active == target -> if (overlay == null && !isClosed()) showOverlay()
            active == packageName -> { stopScan(null); hideOverlay() }
            active.startsWith("com.android.systemui") || active.contains("inputmethod") || active.contains("keyboard") -> {}
            else -> { stopScan(null); hideOverlay() }
        }
    }

    // X da bolha: fica fechada até você abrir o app de entregas pelo PackRota
    private fun isClosed() = getSharedPreferences("config", MODE_PRIVATE).getBoolean("bolha_fechada", false)
    private fun closed(on: Boolean) = getSharedPreferences("config", MODE_PRIVATE).edit().putBoolean("bolha_fechada", on).apply()

    private fun activeAppPackage(): String? {
        val app = runCatching {
            windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
                ?: windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
        }.getOrNull()
        return runCatching { app?.root?.packageName?.toString() }.getOrNull() ?: runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
    }

    /** Vigia leve: confere a tela a cada 0,7 s. Garante a bolha toda vez que você volta ao app de entregas. */
    private val watchdog = object : Runnable {
        override fun run() {
            if (!running) return
            if (!scanning && !filler.busy) runCatching { checkVisibility() }.onFailure { android.util.Log.w("PackRota", "bolha: $it") }     // nunca para de vigiar, mesmo com erro
            main.postDelayed(this, 700)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false; if (instance === this) instance = null
        filler.end()
        scanning = false; Store.endRead(this)
        main.removeCallbacksAndMessages(null)
        worker.removeCallbacksAndMessages(null)
        workerThread.quitSafely()
        hideOverlay(); GuideReturn.esconde()
        super.onDestroy()
    }

    // ======================= estrutura da tela (acessibilidade) =======================

    /**
     * Todos os textos visíveis, com posição. Inclui o texto do próprio bloco do card mesmo quando ele tem
     * partes dentro (no app de entregas, nome + endereço vêm no bloco do card, e as etiquetas nas partes de dentro).
     * Mantém as quebras de linha.
     */
    private fun textNodes(root: AccessibilityNodeInfo): List<TextNode> {
        val out = mutableListOf<TextNode>()
        val seen = HashSet<String>()
        var hidden = 0; val hiddenEx = mutableListOf<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40) return
            if (!n.isVisibleToUser) {
                // teste: cards fora da tela continuam na árvore? (só conta, não lê)
                val t = (n.text ?: n.contentDescription)?.toString()?.replace(BIDI, "")?.trim().orEmpty()
                if (t.isNotEmpty() && NAME.containsMatchIn(t.substringBefore('\n'))) { hidden++; if (hiddenEx.size < 3) hiddenEx += t.replace('\n', '⏎').take(70) }
            }
            if (n.isVisibleToUser) {
                val t = (n.text ?: n.contentDescription)?.toString()?.replace(BIDI, "")?.trim().orEmpty()
                if (t.isNotEmpty()) {
                    val r = Rect(); n.getBoundsInScreen(r)
                    if (r.height() > 0 && seen.add("$t@${r.top}")) out += TextNode(t, r)
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        hiddenInfo = "$hidden cards" + if (hiddenEx.isNotEmpty()) " (ex.: ${hiddenEx.joinToString(" | ")})" else ""
        return out
    }
    @Volatile private var hiddenInfo = "?"
    @Volatile private var scrollInfo = "nenhum evento com posição"

    /**
     * Leitura DIRETA: blocos com "Nome (n)" seguido do endereço, em texto exato do app.
     * Aceita com quebra de linha ("Nome (1)\nRua X 10,Bairro,Cidade,Estado") ou tudo numa linha.
     */
    /**
     * Formato novo da tela "Todos": o card chega em pedaços — o endereço inteiro é o texto do card (que "envolve"
     * a área toda) e o nome "Fulano (1)" vem num pedaço separado dentro dele. Junta cada nome ao endereço do card.
     */
    private fun paired(nodes: List<TextNode>): List<Delivery> {
        val addrs = nodes.mapNotNull { n -> CardText.address(n.text)?.let { TextNode(it, n.r) } }
        if (addrs.isEmpty()) return emptyList()
        val out = mutableListOf<Delivery>()
        for (n in nodes) {
            if (n.text.contains('\n')) continue
            val m = NAME.find(n.text) ?: continue
            if (NOT_NAME.containsMatchIn(n.text)) continue
            val box = addrs.filter { a -> a.r.top <= n.r.top && a.r.bottom >= n.r.bottom && a.r.left <= n.r.left + 4 && a.r.right >= n.r.left }
                .minByOrNull { it.r.height() } ?: continue
            val name = m.groupValues[1].trim(); val count = m.groupValues[2].toInt()
            out += Address.split(box.text, name, count) ?: Address.loose(box.text, name, count)
        }
        return out.distinctBy { norm(it.name) + "|" + norm(it.raw) }
    }

    /** Endereço incompleto (sem estado, por exemplo): durante a leitura, guarda marcado para conferir em vez de descartar. */
    private fun keep(addr: String, name: String, count: Int): Delivery? = Address.split(addr, name, count)
        ?: if (scanning && addr.any { it.isDigit() } && addr.count { it.isLetter() } >= 8) Address.loose(addr, name, count) else null

    private fun direct(nodes: List<TextNode>): List<Delivery> {
        val out = mutableListOf<Delivery>()
        for (n in nodes) {
            val lines = n.text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size == 1) {
                val m = INLINE.find(lines[0]) ?: continue
                if (NOT_NAME.containsMatchIn(lines[0])) continue
                keep(m.groupValues[3], m.groupValues[1].trim(), m.groupValues[2].toInt())?.let { out += it }
                continue
            }
            var i = 0
            while (i < lines.size) {
                val m = NAME.find(lines[i])
                if (m == null || NOT_NAME.containsMatchIn(lines[i])) { i++; continue }
                val addr = mutableListOf<String>()
                var j = i + 1
                while (j < lines.size && !TAG.containsMatchIn(lines[j]) && NAME.find(lines[j]) == null) { addr += lines[j]; j++ }
                keep(addr.joinToString(" "), m.groupValues[1].trim(), m.groupValues[2].toInt())?.let { out += it }
                i = maxOf(j, i + 1)
            }
        }
        return out.distinctBy { norm(it.name) + "|" + norm(it.raw) }
    }

    /** Área da lista (abaixo do cabeçalho fixo). */
    private fun listRect(root: AccessibilityNodeInfo): Rect? =
        biggestScrollable(root)?.let { node -> Rect().also { node.getBoundsInScreen(it) } }

    /** Cards inteiros na tela: nome (n) ... até a primeira etiqueta antes do próximo nome. */
    private fun cards(nodes: List<TextNode>, list: Rect?): List<Card> {
        val w = resources.displayMetrics.widthPixels
        val names = nodes.mapNotNull { n ->
            if (NOT_NAME.containsMatchIn(n.text)) return@mapNotNull null
            val m = NAME.find(n.text) ?: return@mapNotNull null
            Triple(m.groupValues[1].trim(), m.groupValues[2].toInt(), n.r)
        }.filter { list == null || it.third.top >= list.top }      // nome escondido sob o cabeçalho não conta
            .sortedBy { it.third.top }
        val tags = nodes.filter { TAG.containsMatchIn(it.text) }
        val out = mutableListOf<Card>()
        names.forEachIndexed { i, t ->
            val r = t.third
            val nextTop = names.getOrNull(i + 1)?.third?.top
            val tag = tags.filter { it.r.top >= r.bottom - 4 && (nextTop == null || it.r.top < nextTop) }.minByOrNull { it.r.top }
            // card cortado embaixo: lê até o fim da lista; se o endereço não estiver inteiro, a validação recusa
            var bottom = tag?.r?.top ?: nextTop ?: list?.bottom ?: return@forEachIndexed
            if (list != null) bottom = minOf(bottom, list.bottom)
            if (bottom - r.bottom < 20) return@forEachIndexed
            val complete = tag != null && (list == null || tag.r.bottom <= list.bottom)
            out += Card(t.first, t.second, Rect(r.left - 10, r.bottom, w, bottom), r.top, complete, names.getOrNull(i + 1)?.first ?: "")
        }
        return out
    }

    private fun signature(nodes: List<TextNode>) = nodes.flatMap { it.text.split('\n') }
        .map { it.trim() }
        .filter { (NAME.containsMatchIn(it) || INLINE.containsMatchIn(it)) && !NOT_NAME.containsMatchIn(it) }
        .distinct().joinToString("|")

    // ======================= foto da tela + OCR do endereço =======================

    /**
     * Lê a tela atual (no worker). Chama done(entregas novas) no worker.
     * Usa o texto direto do app; foto + OCR só se algum card não trouxer o endereço.
     */
    private fun capture(allowOcr: Boolean = true, done: (Int) -> Unit) {
        if (busy) { done(0); return }
        val root = if (scanning) targetRoot() else rootInActiveWindow
        if (root == null || root.packageName?.toString() != deliveryPkg) { done(0); return }
        val nodes = textNodes(root)
        // aba Coleta: são retiradas, não entregas
        if (nodes.any { norm(it.text).startsWith("busca de retirada") }) { if (scanning) stopScan("Leitura parada: abra a aba Entrega") else done(0); return }
        lastPageSig = signature(nodes)
        val pageCards = nodes.firstNotNullOfOrNull { CARDS_TOTAL.find(it.text.trim()) }?.groupValues?.get(1)?.toInt()
        if (scanning) {      // os totais valem para a leitura em andamento: passar por outra tela depois não os troca
            val before = totalCards
            if (pageCards != null && before != null && pageCards != before) { stopScan("Leitura parada: a lista mudou. Toque para ler de novo"); return }
            if (pageCards != null) totalCards = pageCards
            if (totalCards == null) TOTAL.find(nodes.joinToString(" ") { it.text })?.let { total = it.groupValues[1].toInt() }
        }
        readDayTotal(nodes)
        val found = (direct(nodes) + paired(nodes)).distinctBy { norm(it.name) + "|" + norm(it.raw) }
        val got = found.map { norm(it.name) }.toSet()
        val known = got + recentNames()
        val pendingNames = cards(nodes, null).filter { it.key !in known && norm(it.name) !in got }
        // depois da leitura, rolar à mão a mesma lista também completa a contagem
        val sameList = pageCards != null && pageCards == totalCards && Store.seenSize() > 0
        val n0 = Store.add(this, found, mark = scanning || sameList, passive = !scanning)
        ui { updateCount() }
        if (pendingNames.isEmpty() || !allowOcr) {
            // nada novo para ler por foto: rola a página inteira (rápido)
            nextScrollPx = if (allowOcr && !commandScroll && cards(nodes, null).isNotEmpty()) fullPage(root) else null
            if (found.isNotEmpty()) lastDump = dump(nodes, emptyList(), found.map { "${it.name} (${it.count}) -> ${it.raw}  [direto]" })
            done(n0); return
        }
        busy = true; photos++; trace("foto: ${pendingNames.size} sem endereço, ${found.size} lidos direto")
        // termina uma vez só, aconteça o que acontecer: a bolha volta a aparecer e a leitura segue
        val ended = java.util.concurrent.atomic.AtomicBoolean(false)
        val end = { n: Int -> if (ended.compareAndSet(false, true)) { busy = false; ui { overlay?.alpha = 1f }; worker.post { done(n0 + n) } } }
        ui {
            overlay?.alpha = 0f                  // só no modo reserva (OCR): a bolha não pode cobrir o texto
            main.postDelayed({ guard(end) { shoot(end, 0, known) } }, 60)
        }
    }

    @Volatile private var lastPageSig = ""
    /**
     * Total de PACOTES do dia, da tela inicial do app de entregas ("Tarefas de Hoje  65").
     * Fica guardado com a data: vale o dia todo, mesmo se o serviço reiniciar.
     */
    private fun dayTotal(): Int? {
        val v = getSharedPreferences("config", MODE_PRIVATE).getString("tarefas_hoje", "") ?: ""
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        return if (v.startsWith("$today|")) v.substringAfter('|').toIntOrNull() else null
    }
    private fun readDayTotal(nodes: List<TextNode>) {
        // a aba "Coleta" também tem "Tarefas de Hoje", mas de retiradas: só vale a da aba Entrega
        if (nodes.any { norm(it.text).startsWith("busca de retirada") }) return
        val label = nodes.firstOrNull { norm(it.text).startsWith("tarefas de hoje") } ?: return
        // o número vem no mesmo texto ("Tarefas de Hoje\n114\n…" ou "Tarefas de Hoje 65") ou à direita, na mesma linha
        val n = CardText.dayTotal(label.text) ?: nodes.filter { it !== label && it.text.trim().matches(Regex("\\d{1,5}")) &&
                kotlin.math.abs(it.r.centerY() - label.r.centerY()) < label.r.height().coerceAtLeast(60) && it.r.left > label.r.left }
            .minByOrNull { it.r.left }?.text?.trim()?.toIntOrNull() ?: return
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        getSharedPreferences("config", MODE_PRIVATE).edit().putString("tarefas_hoje", "$today|$n").apply()
    }

    /** Total de entregas (cards) da tela "Todos(88)". */
    @Volatile private var totalCards: Int? = null
    // posição da lista que o próprio app informa nos eventos de rolagem
    @Volatile private var posFrom = -1
    @Volatile private var posTo = -1
    @Volatile private var posCount = 0
    @Volatile private var posY = 0
    @Volatile private var posMaxY = 0
    @Volatile private var posAt = 0L
    private var seenTo = -1
    private var gaps = 0
    /** Chegou ao último card, pela posição que a lista informa (quando informa). */
    private fun atListEnd(): Boolean = (posCount > 0 && posTo >= posCount - 1) || (posMaxY > 0 && posY >= posMaxY - 2)
    /** Quando a página foi lida por foto: quanto rolar (px) para o próximo card aparecer inteiro. */
    @Volatile private var nextScrollPx: Int? = null

    /** Um erro na foto não pode derrubar o serviço nem deixar a leitura presa. */
    private fun guard(done: (Int) -> Unit, block: () -> Unit) {
        try { block() } catch (t: Throwable) { lastDump = "erro na foto: $t\n" + lastDump.take(4000); done(0) }
    }

    private fun shoot(done: (Int) -> Unit, tries: Int, skip: Set<String>) {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(res: ScreenshotResult) = guard(done) {
                overlay?.alpha = 1f
                val root = rootInActiveWindow
                val nodes = if (root != null && root.packageName?.toString() == deliveryPkg) textNodes(root) else emptyList()
                val list = root?.let { listRect(it) }
                val hb = res.hardwareBuffer
                val bmp = Bitmap.wrapHardwareBuffer(hb, res.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                hb.close()
                if (bmp == null) done(0) else process(bmp, nodes, list, skip, done)
            }

            override fun onFailure(code: Int) {
                if (tries < 4) main.postDelayed({ guard(done) { shoot(done, tries + 1, skip) } }, 350)
                else { overlay?.alpha = 1f; busy = false; done(0) }
            }
        })
    }

    private data class OLine(val text: String, val r: Rect)

    private fun process(bmp: Bitmap, nodes: List<TextNode>, list: Rect?, skip: Set<String>, done: (Int) -> Unit) {
        val all = cards(nodes, list)
        val cards = all.filter { it.key !in skip && norm(it.name) !in skip }
        if (cards.isEmpty()) {
            nextScrollPx = list?.height()
            busy = false; done(0); return
        }
        // A foto pode ter outra resolução que a tela (ex.: resolução reduzida nas configurações):
        // converte tudo para a mesma escala antes de recortar e ler.
        val screen = (getSystemService(WINDOW_SERVICE) as WindowManager).currentWindowMetrics.bounds
        val sx = bmp.width.toFloat() / screen.width().coerceAtLeast(1)
        val sy = bmp.height.toFloat() / screen.height().coerceAtLeast(1)
        val bandTop = ((cards.minOf { it.nameTop } - dp(40)) * sy).toInt().coerceIn(0, bmp.height - 1)
        val bandBottom = ((cards.maxOf { it.box.bottom } + dp(24)) * sy).toInt().coerceIn(bandTop + 1, bmp.height)
        val crop = Bitmap.createBitmap(bmp, 0, bandTop, bmp.width, bandBottom - bandTop)
        fun toScreen(b: Rect) = Rect((b.left / sx).toInt(), ((b.top + bandTop) / sy).toInt(), (b.right / sx).toInt(), ((b.bottom + bandTop) / sy).toInt())

        recognizer.process(InputImage.fromBitmap(crop, 0))
            .addOnSuccessListener { text -> guard(done) {
                val lines = text.textBlocks.flatMap { it.lines }.filter { abs(it.angle) < 8f }
                val oLines = lines.mapNotNull { l -> l.boundingBox?.let { OLine(l.text, toScreen(it)) } }
                val words = lines.flatMap { l ->
                    l.elements.mapNotNull { e -> e.boundingBox?.let { b -> Word(e.text, toScreen(b)) } }
                }.filterNot { WATERMARK.matches(it.text.trim(',', '.')) || Clean.junk(it.text) }
                val found = mutableListOf<Delivery>()
                val read = mutableListOf<String>()
                var firstUnread: Card? = null
                for (c in cards) {
                    // ÂNCORA: acha o nome do cliente na foto e lê o endereço logo abaixo dele
                    val anchor = findName(c, oLines)
                    val box = if (anchor != null) {
                        val dy = anchor.r.bottom - c.box.top
                        Rect(c.box.left, anchor.r.bottom, c.box.right, c.box.bottom + dy)
                    } else c.box
                    val addr = addressIn(box, words)
                    read += "${c.name} (${c.count}) -> $addr" + if (anchor == null) "  [sem âncora]" else ""
                    val d = Address.split(addr, c.name, c.count)?.copy(ocr = true)
                    if (d != null) { found += d; rememberName(c) }
                    else if (c.complete && anchor != null && addr.any { it.isDigit() } && addr.count { it.isLetter() } >= 8) {
                        // card achado e inteiro, mas o fim do endereço não deu para ler: guarda para conferir
                        found += Address.loose(addr, c.name, c.count).copy(ocr = true); rememberName(c)
                        read[read.size - 1] = read.last() + "  [parcial: conferir]"
                    }
                    else if (firstUnread == null || c.nameTop < firstUnread!!.nameTop) firstUnread = c
                }
                // rola o máximo possível: até o primeiro card que não deu para ler inteiro (ou a página toda)
                nextScrollPx = list?.let { l ->
                    val fu = firstUnread
                    val target = if (fu != null) fu.nameTop - l.top - dp(8) else l.height() - dp(8)
                    target.coerceIn((l.height() * 0.3).toInt(), l.height() - dp(8))
                }
                lastDump = dump(nodes, cards, read)
                val n = Store.add(this, found, mark = scanning)
                updateCount()
                busy = false
                done(n)
            } }
            .addOnFailureListener { busy = false; done(0) }
    }

    // nomes lidos nas últimas páginas (os cards que se repetem entre uma página e outra não são lidos de novo)
    private val recent = ArrayDeque<MutableSet<String>>()
    @Synchronized private fun recentNames(): Set<String> = recent.flatten().toSet()
    @Synchronized private fun rememberName(c: Card) { if (recent.isEmpty()) recent.addLast(mutableSetOf()); recent.last() += c.key }
    @Synchronized private fun newPage() { recent.addLast(mutableSetOf()); while (recent.size > 3) recent.removeFirst() }

    // rola ~80% da lista: sempre sobra um pedaço da página anterior (nenhum card passa sem ser lido)
    private fun fullPage(root: AccessibilityNodeInfo): Int? = listRect(root)?.let { (it.height() * 0.8f).toInt() }

    /** Linha da foto que corresponde ao nome do cliente (tolera erro de leitura), perto de onde o card está. */
    private fun findName(c: Card, lines: List<OLine>): OLine? {
        val want = norm(c.name).replace(" ", "")
        if (want.length < 2) return null
        val near = lines.filter { abs(it.r.centerY() - (c.nameTop + c.box.top) / 2) < dp(120) }
        return near.map { l ->
            val got = norm(l.text.replace(Regex("[(\\[{]\\s*\\w{0,3}\\s*[)\\]}]?\\s*\\S?$"), "")).replace(" ", "")
            val r = when {
                got.isEmpty() -> 0.0
                got == want -> 1.0
                got.startsWith(want) || want.startsWith(got) && got.length >= 3 -> 0.9
                else -> Same.ratio(got, want)
            }
            l to r
        }.filter { it.second >= 0.7 }.maxByOrNull { it.second }?.first
    }

    /** Junta as palavras dentro da área do endereço, linha por linha, na ordem da tela. */
    private fun addressIn(box: Rect, words: List<Word>): String {
        val inside = words.filter { it.r.centerY() in box.top..box.bottom && it.r.centerX() >= box.left }
        if (inside.isEmpty()) return ""
        val h = inside.map { it.r.height() }.sorted()[inside.size / 2].coerceAtLeast(8)
        val rows = mutableListOf<MutableList<Word>>()
        for (w in inside.sortedBy { it.r.centerY() }) {
            val row = rows.lastOrNull()
            if (row != null && abs(w.r.centerY() - row.map { it.r.centerY() }.average()) < h * 0.6) row += w else rows += mutableListOf(w)
        }
        val lines = mutableListOf<String>()
        for (row in rows) {
            val t = row.sortedBy { it.r.left }.map { it.text }.toMutableList()
            // ícones (alfinete, copiar) lidos como uma letra solta
            while (t.isNotEmpty() && ((t.first().length == 1 && !t.first()[0].isDigit()) || ICON.matches(t.first()))) t.removeAt(0)
            while (t.isNotEmpty() && t.last().length == 1 && !t.last()[0].isDigit()) t.removeAt(t.size - 1)
            val s = t.joinToString(" ")
            if (TAG.containsMatchIn(s)) break      // chegou nas etiquetas
            if (s.isNotBlank()) lines += s
        }
        return lines.joinToString(" ")
    }

    private fun dump(nodes: List<TextNode>, cards: List<Card>, read: List<String>) = buildString {
        append("PackRota diagnóstico v4\n")
        append("cards: ${cards.size}  total pacotes: ${total ?: "?"}  total entregas: ${totalCards ?: "?"}  Tarefas de Hoje: ${dayTotal() ?: "?"}\n")
        append("TESTE fora da tela: $hiddenInfo\n")
        append("TESTE posição da lista: $scrollInfo\n")
        read.forEach { append("LIDO: ").append(it).append('\n') }
        nodes.filterNot { n -> n.text.split(' ', '\n').all { WATERMARK.matches(it) } }
            .forEach { append("[${it.r.left},${it.r.top},${it.r.bottom}] ${it.text.replace('\n', '⏎')}\n") }
    }

    // ======================= varredura automática =======================
    // Página inteira por vez (o texto vem completo até de card meio cortado, então nada é pulado).
    // Usa o comando de rolar do próprio app: instantâneo, e ele avisa quando chegou no topo / no fim.

    private fun startScan() {
        if (scanning) { if (SystemClock.uptimeMillis() - scanStart > 900) stopScan("Leitura parada"); return }      // toque duplo sem querer não para a leitura
        scanning = true; busy = false; val id = ++scanId; justScrolled = false; steps = 0; sameCount = 0; lastSig = ""; actionScrollWorks = false
        attempt = 1; passSeen = 0; Store.beginRead(); scanDay = dayTotal()
        pageRetry = 1; prevSigSet = emptySet(); recovering = false; rereads = 0; overlapFixes = 0; photos = 0; scanStart = SystemClock.uptimeMillis()
        seenTo = -1; gaps = 0; posCount = 0; posMaxY = 0; posTo = -1; posFrom = -1
        commandScroll = true; fastEvents(true)
        total = null; totalCards = null      // a primeira página lê de novo o total da tela atual
        synchronized(this) { recent.clear() }
        bubble?.auto = true; ui { keepAwake(true) }
        say("Indo para o topo…")
        worker.post { goTop(id) }
    }

    /** ↻ Reler: começa de novo do topo; só entram entregas que ainda não estão na lista (nada duplica). */
    private fun reread() {
        if (scanning) { scanning = false; scanId++; worker.removeCallbacksAndMessages(null) }
        busy = false
        startScan()
        say("Relendo do topo…")
    }

    /**
     * O que foi lido agora x os totais da tela. A tela com total próprio ("Total: 254", concluídos) vale por ela mesma;
     * na lista de pendentes, os pacotes vêm de "Tarefas de Hoje" e as entregas de "Todos(59)".
     */
    private fun tally() = Tally(Store.seenPackages(), Store.seenSize(), total ?: scanDay, totalCards)

    private fun stopScan(msg: String?) {
        if (!scanning) return
        worker.removeCallbacksAndMessages(null)      // antes de liberar: uma leitura nova não pode perder o começo
        scanning = false; scanId++; Store.endRead(this); fastEvents(false)
        ui { keepAwake(false); bubble?.auto = false; msg?.let { say(it) } }
    }

    /** A janela some por um instante em algumas trocas de tela: espera um pouco antes de achar que você saiu do app. */
    private fun targetRoot(): AccessibilityNodeInfo? {
        repeat(4) { k -> val r = rootInActiveWindow; if (inTarget(r)) return r; if (k < 3) SystemClock.sleep(150) }
        return null
    }
    /** Tela acesa enquanto lê. */
    private fun keepAwake(on: Boolean) = runCatching {
        val o = overlay ?: return@runCatching; val p = o.layoutParams as WindowManager.LayoutParams; val f = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        p.flags = if (on) p.flags or f else p.flags and f.inv(); (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(o, p)
    }

    private fun inTarget(root: AccessibilityNodeInfo?) = root != null && root.packageName?.toString() == deliveryPkg

    /** Sobe até o topo o mais rápido possível. */
    private fun goTop(id: Int) {
        if (!alive(id)) return
        val root = targetRoot()
        if (root == null) { stopScan("Leitura parada: saiu do app"); return }
        val list = biggestScrollable(root)
        var moved = 0
        if (list != null) {
            // várias páginas de uma vez, até o app dizer que não dá mais
            while (alive(id) && moved < 400 && list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                moved++
                if (moved % 8 == 0) SystemClock.sleep(30)
            }
        }
        if (list == null) {
            // app não aceitou o comando: arrasta rápido para baixo até a tela parar de mudar
            val sig = signatureNow()
            // lista curta, que cabe na tela: já está no topo; arrastar só acionaria o "puxar para atualizar"
            if (sig.isEmpty() || deliveryPkg?.startsWith("com.imile") != true) if (steps++ < 40 && sig != lastSig) {
                lastSig = sig
                swipe(up = false, fast = true) { worker.postDelayed({ goTop(id) }, 120) }
                return
            }
        }
        actionScrollWorks = moved > 0
        steps = 0; sameCount = 0; lastSig = ""
        ui { say("Lendo a lista…") }
        settle(id) { readPage(id) }
    }

    private fun signatureNow(): String {
        val root = rootInActiveWindow
        return if (inTarget(root)) signature(textNodes(root!!)) else ""
    }

    /** Lê a página e desce uma página. Repete até o fim. */
    private fun readPage(id: Int) {
        if (!alive(id)) return
        newPage()
        capture {
            if (!alive(id)) return@capture
            // releitura: assim que todas as entregas da lista apareceram, não precisa ir até o fim de novo
            if (attempt > 1 && totalCards != null && !tally().missing) { finish(id); return@capture }
            val msg = tally().progress(attempt)
            trace("pagina $steps: ${Store.seenSize()} entregas · pos $posFrom-$posTo/$posCount")
            ui { say(msg) }
            // 1) a tela ainda estava mudando? lê a mesma página de novo antes de rolar
            val sigNow = lastPageSig
            if (pageRetry > 0 && signatureNow() != sigNow) { pageRetry--; rereads++; worker.postDelayed({ readPage(id) }, 120); return@capture }
            // rolou, mas a tela ainda é a mesma e a lista não acabou: espera atualizar e lê de novo, sem rolar outra vez
            if (justScrolled && sigNow == lastSig && !atListEnd()) { justScrolled = false; rereads++; worker.postDelayed({ freshScreen(); readPage(id) }, 150); return@capture }
            pageRetry = 1
            // (a volta automática "pulou cards?" saiu: dava alarme falso com card meio cortado e podia acionar o "puxar para atualizar")
            prevSigSet = sigNow.split('|').filter { it.isNotEmpty() }.toSet()
            recovering = false
            steps++
            val sig = lastPageSig
            if (sig == lastSig) sameCount++ else sameCount = 0
            lastSig = sig
            if (sameCount >= 2 || steps > 800) { finish(id); return@capture }
            // posição informada pela lista: confere buraco entre páginas e para no último card
            if (posCount > 0 && posTo >= 0) {
                if (seenTo >= 0 && posFrom > seenTo + 1) { gaps++; commandScroll = false }
                seenTo = maxOf(seenTo, posTo)
                if (steps > 1 && atListEnd() && SystemClock.uptimeMillis() - posAt < 3000 && (!tally().missing || sameCount >= 1)) { finish(id); return@capture }
            }

            val root = targetRoot()
            if (root == null) { stopScan("Leitura parada: saiu do app"); return@capture }
            val list = biggestScrollable(root)
            val px = nextScrollPx
            if (px != null && list != null) {
                // endereço lido por foto: rola só até o próximo card não lido (nenhum card fica cortado para sempre)
                val r = Rect().also { list.getBoundsInScreen(it) }
                swipeBy(r, px) { settle(id) { readPage(id) } }
                return@capture
            }
            val asked = SystemClock.uptimeMillis()
            val ok = list?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true
            when {
                ok -> { actionScrollWorks = true; justScrolled = true; arrived(id, asked) { readPage(id) } }
                actionScrollWorks -> {
                    // o app disse que não dá para descer mais: fim da lista (lê mais uma vez por garantia)
                    if (sameCount >= 1) finish(id) else settle(id) { readPage(id) }
                }
                else -> swipe(up = true, fast = false) { settle(id) { readPage(id) } }
            }
        }
    }

    /** Fim da leitura: confere os totais; se faltou, relê do topo (até 3 tentativas; para se uma não achar nada a mais). */
    private fun finish(id: Int) {
        val t = tally()
        if (t.missing && attempt < 3 && (attempt == 1 || t.cards > passSeen)) {
            attempt++; passSeen = t.cards; commandScroll = false
            steps = 0; sameCount = 0; lastSig = ""; prevSigSet = emptySet(); recovering = false; seenTo = -1
            synchronized(this) { recent.clear() }
            val msg = t.retry(attempt)
            ui { say(msg) }
            worker.postDelayed({ goTop(id) }, 400)
            return
        }
        val secs = (SystemClock.uptimeMillis() - scanStart) / 1000
        lastDump = "medição: ${secs}s · $steps páginas · $attempt tentativa(s) · $rereads releituras · $photos fotos · buracos na rolagem: $gaps · ${t.packages} de ${t.packagesTotal ?: "?"} pacotes · ${t.cards} de ${t.cardsTotal ?: "?"} entregas · ${Store.packages(this)} pacotes na lista\n" + lastDump
        val byPhoto = steps >= 3 && photos * 2 > steps      // sinal de que o app de entregas mudou o formato da tela
        val msg = t.result(attempt, Organizer.stops(this, Store.seenItems()).size) + if (byPhoto) " · lido por foto, confira os endereços" else ""
        if (!alive(id)) return
        trace("fim: $msg · $steps páginas · $photos fotos · $rereads releituras")
        stopScan(msg)
        ui { updateCount(); bubble?.flash() }
    }

    /** Depois do comando de rolar: segue assim que o app avisa que a lista andou (e a tela assentou um instante). */
    private fun arrived(id: Int, asked: Long, then: () -> Unit) {
        lateinit var check: Runnable
        check = Runnable {
            if (!alive(id)) return@Runnable
            val now = SystemClock.uptimeMillis()
            val quiet = if (attempt > 1) 120 else 40
            if ((lastScrollAt >= asked && now - lastScrollAt >= quiet) || now - asked > 600) { freshScreen(); then() }
            else worker.postDelayed(check, 12)
        }
        worker.postDelayed(check, 20)
    }

    /** Espera a rolagem terminar: curto quando a lista para logo (normal), no máximo 0,6 s. */
    private fun settle(id: Int, then: () -> Unit) {
        val start = SystemClock.uptimeMillis()
        lateinit var check: Runnable
        check = Runnable {
            if (!alive(id)) return@Runnable
            val now = SystemClock.uptimeMillis()
            val slow = if (attempt > 1) 2 else 1     // releitura: espera o app carregar os cartões
            if ((now - lastScrollAt > 90 * slow && now - start > 70 * slow) || now - start > 600 * slow) then()
            else worker.postDelayed(check, 30)
        }
        worker.postDelayed(check, 40)
    }

    /**
     * Reserva, para apps que não aceitam o comando de rolar: arrasta 3/4 da tela e segura no fim
     * (sem deslizar), para nenhum card ser pulado.
     */
    private fun swipe(up: Boolean, fast: Boolean, then: () -> Unit) {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val a = dm.heightPixels * 0.82f
        val b = dm.heightPixels * 0.22f
        val y1 = if (up) a else b
        val y2 = if (up) b else a
        val path = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        val stroke = GestureDescription.StrokeDescription(path, 0, if (fast) 120L else 300L, !fast)
        val next = { worker.post { then() }; Unit }
        val cb = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (fast) { next(); return }
                val hold = Path().apply { moveTo(x, y2); lineTo(x, y2 + 1f) }
                val stay = stroke.continueStroke(hold, 0, 100L, false)
                val ok = dispatchGesture(GestureDescription.Builder().addStroke(stay).build(), object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { lastScrollAt = SystemClock.uptimeMillis(); next() }
                    override fun onCancelled(gestureDescription: GestureDescription?) { next() }
                }, null)
                if (!ok) next()
            }
            override fun onCancelled(gestureDescription: GestureDescription?) { next() }
        }
        if (!dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), cb, null)) next()
    }

    /** Arrasta a lista exatamente px pixels para cima e segura no fim (sem deslizar). */
    private fun swipeBy(list: Rect, px: Int, then: () -> Unit) {
        val x = list.centerX().toFloat()
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        val y1 = (list.bottom - dp(16)).toFloat()
        val y2 = (y1 - px - slop).coerceAtLeast((list.top + dp(8)).toFloat())
        val path = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 190L, true)
        val next = { worker.post { then() }; Unit }
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                val hold = Path().apply { moveTo(x, y2); lineTo(x, y2 + 1f) }
                val stay = stroke.continueStroke(hold, 0, 70L, false)
                val ok2 = dispatchGesture(GestureDescription.Builder().addStroke(stay).build(), object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { lastScrollAt = SystemClock.uptimeMillis(); next() }
                    override fun onCancelled(gestureDescription: GestureDescription?) { next() }
                }, null)
                if (!ok2) next()
            }
            override fun onCancelled(gestureDescription: GestureDescription?) { next() }
        }, null)
        if (!ok) next()
    }

    /** Arrasta para baixo (a lista sobe) px pixels, sem embalo. */
    private fun swipeBack(list: Rect, px: Int, then: () -> Unit) {
        val x = list.centerX().toFloat()
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        val y1 = (list.top + dp(16)).toFloat()
        val y2 = (y1 + px + slop).coerceAtMost((list.bottom - dp(8)).toFloat())
        val stroke = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y1); lineTo(x, y2) }, 0, 260L, true)
        val next = { worker.post { then() }; Unit }
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                val stay = stroke.continueStroke(Path().apply { moveTo(x, y2); lineTo(x, y2 - 1f) }, 0, 70L, false)
                val ok2 = dispatchGesture(GestureDescription.Builder().addStroke(stay).build(), object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { lastScrollAt = SystemClock.uptimeMillis(); next() }
                    override fun onCancelled(gestureDescription: GestureDescription?) { next() }
                }, null)
                if (!ok2) next()
            }
            override fun onCancelled(gestureDescription: GestureDescription?) { next() }
        }, null)
        if (!ok) next()
    }

    private fun biggestScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val r = Rect()
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isScrollable && n.isVisibleToUser) {
                n.getBoundsInScreen(r)
                val area = r.width() * r.height()
                if (area > bestArea) { bestArea = area; best = n }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return best
    }

    // ======================= bolha =======================

    private var countView: TextView? = null

    private var countSub: TextView? = null
    private var dockRight = true
    private var snapping = false

    private fun updateCount() {
        val t = tally()
        when {
            // nenhuma leitura feita ainda: mostra só o que está guardado, sem comparar com o total
            !scanning && t.cards == 0 -> { countView?.text = Store.packages(this).toString(); countSub?.text = "pacotes" }
            t.packagesTotal != null -> { countView?.text = t.packages.toString(); countSub?.text = "de ${t.packagesTotal}" }
            else -> { countView?.text = t.packages.toString(); countSub?.text = "pacotes" }
        }
    }

    /**
     * Cápsula flutuante: botão laranja (lê a lista inteira), número de pacotes lidos e ✓ (voltar ao PackRota).
     * Arraste pela cápsula para mudar de lugar; ela encosta na borda.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        if (overlay != null) return
        C.dark = Theme.isDark(this)
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(10), dp(10), dp(10), dp(12))          // espaço para a sombra
        }
        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(C.cardHi, 34, C.line, 1)
            elevation = dp(8).toFloat()
            setPadding(dp(5), dp(5), dp(5), dp(6))
        }
        val bub = BubbleView(this)
        capsule.addView(bub)
        val cnt = label("0", 17f, C.ink, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0); maxLines = 1 }
        capsule.addView(cnt, LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT))
        val sub = label("pacotes", 10f, C.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(1), 0, dp(6)); maxLines = 1 }
        capsule.addView(sub, LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT))
        countSub = sub
        capsule.addView(View(this).apply { setBackgroundColor(C.line) }, LinearLayout.LayoutParams(dp(28), dp(1)))
        capsule.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_refresh)
            imageTintList = android.content.res.ColorStateList.valueOf(C.primary)
            setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = "Reler a lista do começo"
            background = touchable(rounded(Color.TRANSPARENT, 99), ripple(C.primary))
            isClickable = true
            setOnClickListener { reread() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { topMargin = dp(4) })
        capsule.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_check)
            imageTintList = android.content.res.ColorStateList.valueOf(C.ok)
            setPadding(dp(10), dp(10), dp(10), dp(10)); contentDescription = "Concluir e voltar ao PackRota"
            background = touchable(rounded(Color.TRANSPARENT, 99), ripple(C.ok))
            isClickable = true
            setOnClickListener {
                stopScan(null)
                startActivity(Intent(this@ReaderService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { topMargin = dp(2) })
        capsule.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = android.content.res.ColorStateList.valueOf(C.mute)
            setPadding(dp(12), dp(12), dp(12), dp(12)); contentDescription = "Fechar a bolha"
            background = touchable(rounded(Color.TRANSPARENT, 99), ripple(C.mute))
            isClickable = true
            setOnClickListener {
                stopScan(null); closed(true); hideOverlay()
                android.widget.Toast.makeText(this@ReaderService, "Bolha fechada. Ela volta em PackRota → Abrir app de entregas.", android.widget.Toast.LENGTH_LONG).show()
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { topMargin = dp(2) })
        root.addView(capsule, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val fb = label("", 12f, Color.WHITE, true).apply {
            background = rounded(Color.argb(240, 11, 31, 36), 12)
            setPadding(dp(10), dp(7), dp(10), dp(7)); visibility = View.GONE; gravity = Gravity.CENTER
            maxWidth = dp(140)
        }
        root.addView(fb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val dm = resources.displayMetrics
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val prefs = getSharedPreferences("config", MODE_PRIVATE)
            x = prefs.getInt("bolha_x", dm.widthPixels - dp(84))
            y = prefs.getInt("bolha_y", (dm.heightPixels * 0.45f).toInt())
        }

        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var dragging = false
        val drag = View.OnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = params.x; oy = params.y; dragging = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        params.x = (ox + dx).toInt(); params.y = (oy + dy).toInt().coerceIn(0, dm.heightPixels - root.height)
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                }
                MotionEvent.ACTION_UP -> if (dragging) snapToEdge(wm, root, params) else startScan()
            }
            true
        }
        bub.setOnTouchListener(drag)
        dockRight = params.x > dm.widthPixels / 2
        root.gravity = if (dockRight) Gravity.END else Gravity.START
        root.addOnLayoutChangeListener { v, l, _, r, b, ol, _, or_, ob ->
            if (dragging || snapping) return@addOnLayoutChangeListener
            if (r - l == or_ - ol && b == ob) return@addOnLayoutChangeListener
            val sw = resources.displayMetrics.widthPixels; val sh = resources.displayMetrics.heightPixels
            val nx = if (dockRight) sw - v.width else 0
            val ny = params.y.coerceIn(dp(24), maxOf(dp(24), sh - v.height - dp(48)))
            if (nx != params.x || ny != params.y) { params.x = nx; params.y = ny; runCatching { wm.updateViewLayout(v, params) } }
        }

        // usa a sobreposição de tela quando permitida; senão, a janela da acessibilidade
        val types = buildList {
            if (Settings.canDrawOverlays(this@ReaderService)) add(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            add(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        }
        var added = false
        for (t in types) {
            params.type = t
            if (runCatching { wm.addView(root, params) }.isSuccess) { added = true; break }
        }
        if (!added) return
        overlay = root; bubble = bub; feedback = fb; countView = cnt; overlayAt = SystemClock.uptimeMillis()
        root.alpha = 0f; root.scaleX = 0.85f; root.scaleY = 0.85f
        root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()
        root.post { snapToEdge(wm, root, params) }
        updateCount()
    }

    private fun hideOverlay() {
        overlay?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        overlay = null; bubble = null; feedback = null; countView = null
    }

    private fun snapToEdge(wm: WindowManager, v: View, p: WindowManager.LayoutParams) {
        val w = resources.displayMetrics.widthPixels
        dockRight = p.x + v.width / 2 >= w / 2
        (v as? LinearLayout)?.gravity = if (dockRight) Gravity.END else Gravity.START
        val target = if (dockRight) w - v.width else 0
        snapping = true
        android.animation.ValueAnimator.ofInt(p.x, target).apply {
            duration = 220; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { p.x = it.animatedValue as Int; if (v.isAttachedToWindow) runCatching { wm.updateViewLayout(v, p) } }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    snapping = false
                    getSharedPreferences("config", MODE_PRIVATE).edit().putInt("bolha_x", p.x).putInt("bolha_y", p.y).apply()
                }
            })
        }.start()
    }

    private fun say(msg: String) {
        val fb = feedback ?: return
        main.removeCallbacks(hideFeedback)
        fb.text = msg
        if (fb.visibility != View.VISIBLE) { fb.alpha = 0f; fb.visibility = View.VISIBLE; fb.animate().alpha(1f).setDuration(150).start() }
        main.postDelayed(hideFeedback, if (scanning) 5000 else 4500)
    }
}
