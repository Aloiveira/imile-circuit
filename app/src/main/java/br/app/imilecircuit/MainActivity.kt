package br.app.imilecircuit

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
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

    private val reqCapture = 7
    private lateinit var info: TextView
    private lateinit var startBtn: Button
    private lateinit var adapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            setBackgroundColor(Color.WHITE)
        }
        root.addView(TextView(this).apply {
            text = "iMile → Circuit"; textSize = 28f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.rgb(29, 43, 216))
        })
        root.addView(TextView(this).apply {
            text = "1. Toque em Iniciar captura e permita gravar a tela inteira.\n" +
                   "2. Abra a lista de entregas no iMile.\n" +
                   "3. Use o botão flutuante: Capturar a cada tela, ou Auto e role devagar.\n" +
                   "4. Toque em Concluir e depois em Gerar Excel."
            textSize = 15f; setTextColor(Color.DKGRAY); setPadding(0, pad / 2, 0, pad / 2)
        })
        startBtn = Button(this).apply { setOnClickListener { start() } }
        root.addView(startBtn)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(Button(this).apply { text = "Gerar Excel"; setOnClickListener { export() } }, lp)
        row.addView(Button(this).apply { text = "Limpar lista"; setOnClickListener { confirmClear() } }, lp)
        root.addView(row)
        info = TextView(this).apply { textSize = 15f; setTextColor(Color.BLACK); setPadding(0, pad / 2, 0, pad / 4) }
        root.addView(info)
        root.addView(TextView(this).apply {
            text = "Toque e segure uma entrega para apagar."; textSize = 12f; setTextColor(Color.GRAY)
        })
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        val list = ListView(this).apply {
            this.adapter = this@MainActivity.adapter
            setOnItemLongClickListener { _, _, pos, _ ->
                Store.remove(this@MainActivity, pos); refresh(); true
            }
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        Store.listener = { runOnUiThread { refresh() } }
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val all = Store.all(this)
        info.text = "${all.size} entregas capturadas"
        adapter.clear()
        adapter.addAll(all.map { d ->
            buildString {
                append(d.line1)
                if (d.complement.isNotBlank()) append(" (").append(d.complement).append(")")
                append("\n").append(listOf(d.city, d.state).filter { it.isNotBlank() }.joinToString("/"))
                if (d.name.isNotBlank()) append(" · ").append(d.name)
                if (d.count > 1) append(" · ").append(d.count).append(" pacotes")
            }
        })
        startBtn.text = if (CaptureService.running) "Parar captura" else "Iniciar captura"
    }

    private fun start() {
        if (CaptureService.running) { stopService(Intent(this, CaptureService::class.java)); startBtn.postDelayed({ refresh() }, 300); return }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Ative \"Sobrepor a outros apps\" para o botão flutuante e volte aqui", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), reqCapture)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != reqCapture) return
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, "Permissão de gravar a tela negada", Toast.LENGTH_SHORT).show(); return
        }
        startForegroundService(Intent(this, CaptureService::class.java)
            .putExtra(CaptureService.EXTRA_CODE, resultCode)
            .putExtra(CaptureService.EXTRA_DATA, data))
        Toast.makeText(this, "Pronto! Abra o iMile e use o botão flutuante", Toast.LENGTH_LONG).show()
        // tenta abrir o iMile direto
        val imile = packageManager.getInstalledApplications(0)
            .firstOrNull { it.packageName.contains("imile", true) && packageManager.getLaunchIntentForPackage(it.packageName) != null }
        imile?.let { startActivity(packageManager.getLaunchIntentForPackage(it.packageName)) } ?: moveTaskToBack(true)
    }

    private fun confirmClear() {
        AlertDialog.Builder(this).setMessage("Apagar todas as entregas capturadas?")
            .setPositiveButton("Apagar") { _, _ -> Store.clear(this); refresh() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun export() {
        val all = Store.all(this)
        if (all.isEmpty()) { Toast.makeText(this, "Nenhuma entrega capturada ainda", Toast.LENGTH_SHORT).show(); return }
        val name = "circuit-paradas-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".xlsx"
        val mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        val rows = Xlsx.rows(all)
        try {
            // 1) salva em Downloads (para importar pelo Circuit)
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.let { uri ->
                contentResolver.openOutputStream(uri)?.use { Xlsx.write(it, rows) }
            }
            // 2) cópia para compartilhar direto com o Circuit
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
