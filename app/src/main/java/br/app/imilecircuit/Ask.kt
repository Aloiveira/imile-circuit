package br.app.imilecircuit

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

private const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Cor de toque (ripple) a partir de uma cor de [C]. */
fun ripple(color: Int): Int = Color.argb(45, Color.red(color), Color.green(color), Color.blue(color))

/** Campo de texto das janelas: fundo suave, cantos redondos e borda forte quando está em uso. */
fun EditText.askStyle(): EditText = apply {
    textSize = 18f; typeface = F.of(context, 400); setTextColor(C.ink); setHintTextColor(C.hint)
    minimumHeight = context.dp(54); setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
    background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), context.rounded(C.bg, 16, C.primary, 2))
        addState(intArrayOf(), context.rounded(C.bg, 16, C.outline, 1))
    }
}

/**
 * Janela de pergunta ou aviso do app. Voltar ou tocar fora fecha sem fazer nada.
 * Os botões aparecem na ordem em que são pedidos (o principal primeiro); lado a lado, o principal fica à direita.
 */
class Ask(private val ctx: Context, private val kind: Kind, private val title: String, private val message: String? = null, private val iconRes: Int = kind.icon) {
    enum class Kind(val icon: Int) {
        INFO(R.drawable.ic_info), WARN(R.drawable.ic_warn), DANGER(R.drawable.ic_delete), OK(R.drawable.ic_check);
        val tint get() = when (this) { INFO -> C.primary; WARN -> C.warn; DANGER -> C.danger; OK -> C.ok }
        val soft get() = when (this) { INFO -> C.soft; WARN -> C.warnSoft; DANGER -> C.dangerSoft; OK -> C.okSoft }
    }
    companion object {
        private var last: java.lang.ref.WeakReference<Ask>? = null
        /** Fecha a janela aberta nesta tela sem fazer nada: o que ela mostra não vale mais. */
        fun closeOpen(ctx: Context) { last?.get()?.takeIf { it.ctx === ctx }?.close {} }
    }
    class Option(val text: String, val danger: Boolean = false, val act: () -> Unit)

    private val dialog = Dialog(ctx)
    private val buttons = Buttons(ctx)
    private var body: View? = null
    private var focus: EditText? = null
    private var error: android.widget.TextView? = null
    private var options: List<Option>? = null
    private var done = false      // dois toques rápidos valem um só

    /** Conteúdo próprio; [focus] é o campo que abre com o teclado. */
    fun body(v: View, focus: EditText? = null) = apply { body = v; this.focus = focus }
    fun field(e: EditText): Ask {
        val msg = ctx.label("", 14f, C.danger, true).apply { setPadding(ctx.dp(4), ctx.dp(8), ctx.dp(4), 0); visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE }
        error = msg; e.askStyle()
        e.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { if (msg.visibility != View.GONE) { msg.visibility = View.GONE; e.askStyle() } }
        })
        return body(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(e, LinearLayout.LayoutParams(FILL, WRAP)); addView(msg, LinearLayout.LayoutParams(FILL, WRAP)) }, e)
    }
    /** Mostra o erro embaixo do campo e devolve falso, para usar em [main]. */
    fun fail(text: String): Boolean {
        val msg = error ?: return false
        msg.text = text; msg.visibility = View.VISIBLE; focus?.background = ctx.rounded(C.bg, 16, C.danger, 2)
        msg.post { msg.requestRectangleOnScreen(Rect(0, 0, msg.width, msg.height)) }
        return false
    }
    fun options(l: List<Option>) = apply { options = l }

    /** Botão principal. Se [valid] devolver falso, a janela continua aberta e nada é feito. */
    fun main(text: String, valid: () -> Boolean = { true }, act: () -> Unit = {}) =
        button(text, ctx.rounded(C.fill, 16), Color.WHITE, valid, act)
    /** Botão principal de ação que apaga ou remove. */
    fun danger(text: String, act: () -> Unit) = button(text, ctx.rounded(C.dangerFill, 16), Color.WHITE, { true }, act)
    /** Botão secundário; sem ação, só fecha. */
    fun other(text: String, act: () -> Unit = {}) = button(text, ctx.rounded(C.soft, 16), C.primary, { true }, act)

    private fun button(text: String, bg: Drawable, fg: Int, valid: () -> Boolean, act: () -> Unit) = apply {
        buttons.addView(tap(text, bg, fg) { if (valid()) close(act) }.apply { gravity = Gravity.CENTER })
    }
    private fun tap(text: String, bg: Drawable, fg: Int, onClick: () -> Unit) = Button(ctx, null, 0).apply {
        this.text = text; isAllCaps = false; textSize = 16f; setTextColor(fg); includeFontPadding = false
        typeface = F.of(ctx, 600)
        minimumHeight = ctx.dp(54); setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(12))
        background = ctx.touchable(bg, ripple(fg)); isFocusable = true; setOnClickListener { onClick() }
    }
    private fun close(act: () -> Unit) { if (done) return; done = true; dialog.dismiss(); act() }

    private fun header(): View {
        // com campo, lista ou tela baixa, ícone e título dividem a mesma linha para sobrar espaço
        val compact = body != null || options != null || ctx.resources.configuration.screenHeightDp < 480
        val size = if (compact) 44 else 60
        val circle = FrameLayout(ctx).apply {
            background = ctx.rounded(kind.soft, 99); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(ctx.icon(iconRes, kind.tint), FrameLayout.LayoutParams(ctx.dp(size / 2), ctx.dp(size / 2), Gravity.CENTER))
        }
        val head = ctx.label(title, 22f, C.ink, strong = true).apply { setLineSpacing(0f, 1.1f); isAccessibilityHeading = true; id = android.R.id.title }
        return LinearLayout(ctx).apply {
            gravity = Gravity.CENTER; orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            addView(circle, LinearLayout.LayoutParams(ctx.dp(size), ctx.dp(size)))
            if (compact) addView(head, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dp(14) })
            else { head.gravity = Gravity.CENTER; addView(head, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = ctx.dp(16) }) }
        }
    }

    fun show(): Dialog {
        last = java.lang.ref.WeakReference(this)
        val inner = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dp(22), ctx.dp(24), ctx.dp(22), ctx.dp(6)) }
        val head = header(); inner.addView(head)
        fun add(v: View, top: Int) = inner.addView(v, LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = ctx.dp(top) })
        if (!message.isNullOrBlank()) add(ctx.label(message, 16f, C.ink).apply {
            setLineSpacing(0f, 1.25f)
            if (body == null && options == null && message.length < 160 && '\n' !in message) gravity = Gravity.CENTER_HORIZONTAL
        }, 12)
        body?.let { add(it, 16) }
        options?.forEachIndexed { i, o ->
            add(tap(o.text, ctx.rounded(if (o.danger) C.dangerSoft else C.bg, 16), if (o.danger) C.danger else C.ink) { close(o.act) }
                .apply { gravity = Gravity.CENTER_VERTICAL or Gravity.START }, if (i == 0) 16 else 8)
        }
        val line = View(ctx).apply { setBackgroundColor(C.line) }
        val foot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(C.cardHi)
            addView(line, LinearLayout.LayoutParams(FILL, ctx.dp(1)))
            buttons.setPadding(ctx.dp(18), ctx.dp(14), ctx.dp(18), ctx.dp(18)); addView(buttons, LinearLayout.LayoutParams(FILL, WRAP))
        }
        val card = Card(ctx, inner, foot, line) { c -> dialog.window?.setLayout(width(c), WRAP) }

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setTitle(title)                       // o leitor de tela anuncia ao abrir
        dialog.setContentView(card)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(width(ctx.resources.configuration), WRAP); setGravity(Gravity.CENTER)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); setDimAmount(0.55f)
            setWindowAnimations(if (ValueAnimator.areAnimatorsEnabled()) R.style.AskMotion else 0)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                if (focus != null) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE else WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED)
        }
        focus?.let { val a = it.selectionStart; val b = it.selectionEnd; it.requestFocus(); if (a >= 0 && b >= 0) it.setSelection(a, b) }
        dialog.show()
        if (focus == null) head.findViewById<View>(android.R.id.title).let { t -> t.post { t.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) } }
        return dialog
    }
    private fun width(c: Configuration) = ctx.dp(minOf(c.screenWidthDp - 32, 440))

    /** Cartão que rola inteiro; os botões ficam presos embaixo enquanto houver altura (sem teclado apertando a tela). */
    private class Card(ctx: Context, inner: View, private val foot: View, private val line: View, private val turned: (Configuration) -> Unit) : ScrollView(ctx) {
        init {
            background = ctx.rounded(C.cardHi, 24); clipToOutline = true
            if (C.dark) foreground = ctx.rounded(Color.TRANSPARENT, 24, C.line)      // por cima de tudo, para a borda dar a volta inteira
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(inner, LinearLayout.LayoutParams(FILL, WRAP)); addView(foot, LinearLayout.LayoutParams(FILL, WRAP)) }, LayoutParams(FILL, WRAP))
        }
        private fun pinned() = height >= foot.height + context.dp(140)
        private fun place() {
            val hidden = foot.bottom - (scrollY + height)      // quanto falta rolar até o fim
            foot.translationY = if (pinned() && hidden > 0) -hidden.toFloat() else 0f
            line.alpha = if (foot.translationY < 0f) 1f else 0f
        }
        override fun onMeasure(w: Int, h: Int) {
            val most = context.dp(resources.configuration.screenHeightDp * 0.9f)
            val room = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) most else minOf(most, MeasureSpec.getSize(h))
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST))
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); place() }
        override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); place() }
        override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); turned(c) }
        /** O campo em uso não pode parar atrás dos botões presos. */
        override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int {
            if (!pinned()) return super.computeScrollDeltaToGetChildRectOnScreen(rect)
            if (rect.top >= foot.top) return 0
            return super.computeScrollDeltaToGetChildRectOnScreen(Rect(rect).apply { bottom += foot.height })
        }
    }

    /** Botões lado a lado quando todos cabem em uma linha; senão, um embaixo do outro. */
    private class Buttons(ctx: Context) : ViewGroup(ctx) {
        private val gap = ctx.dp(10)
        private var row = false
        override fun onMeasure(w: Int, h: Int) {
            val full = MeasureSpec.getSize(w) - paddingLeft - paddingRight
            val kids = (0 until childCount).map(::getChildAt)
            val each = if (kids.isEmpty()) full else (full - gap * (kids.size - 1)) / kids.size
            val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            row = kids.size > 1 && kids.all { it.measure(free, free); it.measuredWidth <= each }
            kids.forEach { it.measure(MeasureSpec.makeMeasureSpec(if (row) each else full, MeasureSpec.EXACTLY), free) }
            val tall = if (row) kids.maxOf { it.measuredHeight } else kids.sumOf { it.measuredHeight } + gap * maxOf(0, kids.size - 1)
            setMeasuredDimension(MeasureSpec.getSize(w), tall + paddingTop + paddingBottom)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            var x = width - paddingRight; var y = paddingTop
            for (i in 0 until childCount) getChildAt(i).let {
                if (row) { it.layout(x - it.measuredWidth, y, x, y + it.measuredHeight); x -= it.measuredWidth + gap }
                else { it.layout(paddingLeft, y, paddingLeft + it.measuredWidth, y + it.measuredHeight); y += it.measuredHeight + gap }
            }
        }
    }
}
