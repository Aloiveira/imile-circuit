package br.app.imilecircuit

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Memória que sobrevive à desinstalação.
 *
 * Tudo o que o app guarda por dentro é apagado quando ele é desinstalado. Por isso, sempre que você sai do app,
 * ele grava uma cópia em  Download/PackRota/packrota-memoria.json  (fora da pasta do app):
 * ruas aprendidas, correções, junções, bairros juntados, revisões, histórico de ganhos e valores do pacote.
 * Depois de reinstalar, o Painel oferece "Restaurar memória" e você escolhe esse arquivo.
 *
 * O arquivo é embaralhado (AES-GCM) para não ficar legível por qualquer app; a chave fica no próprio PackRota,
 * então funciona em qualquer celular onde o PackRota for instalado.
 */
object Persist {
    private const val FILE = "packrota-memoria.json"
    private val FILES = listOf("memoria", "organizador")
    private val CONFIG_KEYS = setOf("historico", "rotas", "precos", "valor_pacote", "valor_antigo", "resumo_metricas", "periodo", "app_entregas", "enviar_circuit", "meus_ceps", "fora_do_cep_ok")

    private fun key(): SecretKeySpec =
        SecretKeySpec(MessageDigest.getInstance("SHA-256").digest("PackRota·memória·v1·entregas".toByteArray()), "AES")

    private fun dump(ctx: Context, name: String, only: Set<String>? = null): JSONObject {
        val o = JSONObject()
        ctx.getSharedPreferences(name, Context.MODE_PRIVATE).all.forEach { (k, v) ->
            if (only != null && k !in only) return@forEach
            val e = JSONObject()
            when (v) {
                is String -> if (v.startsWith("v1:")) e.put("t", "enc").put("v", Vault.decrypt(v) ?: return@forEach) else e.put("t", "s").put("v", v)
                is Int -> e.put("t", "i").put("v", v)
                is Long -> e.put("t", "l").put("v", v)
                is Boolean -> e.put("t", "b").put("v", v)
                is Float -> e.put("t", "f").put("v", v.toDouble())
                is Set<*> -> e.put("t", "set").put("v", JSONArray(v.map { it.toString() }.sorted()))
                else -> return@forEach
            }
            o.put(k, e)
        }
        return o
    }

    /** O estado do guia é de cada aparelho: cópias antigas ainda trazem "guia_visto", que aqui é ignorado. */
    internal fun restore(ctx: Context, name: String, o: JSONObject, clearFirst: Boolean) {
        val ed = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
        if (clearFirst) ed.clear()
        o.keys().forEach { k ->
            if (Setup.local(k)) return@forEach
            val e = o.getJSONObject(k)
            when (e.getString("t")) {
                "enc" -> ed.putString(k, runCatching { Vault.encrypt(e.getString("v")) }.getOrElse { e.getString("v") })
                "s" -> ed.putString(k, e.getString("v"))
                "i" -> ed.putInt(k, e.getInt("v"))
                "l" -> ed.putLong(k, e.getLong("v"))
                "b" -> ed.putBoolean(k, e.getBoolean("v"))
                "f" -> ed.putFloat(k, e.getDouble("v").toFloat())
                "set" -> { val a = e.getJSONArray("v"); ed.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet()) }
            }
        }
        ed.commit()
    }

    private fun body(ctx: Context): JSONObject {
        Memory.save(ctx)
        val b = JSONObject()
        FILES.forEach { b.put(it, dump(ctx, it)) }
        b.put("config", dump(ctx, "config", CONFIG_KEYS))
        return b
    }

    /** Tem algo que valha guardar? (não sobrescreve uma cópia boa com memória vazia logo depois de reinstalar) */
    fun hasMemory(ctx: Context): Boolean {
        val m = Memory.stats(ctx)
        val cfg = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)
        return m.streets + m.corrections + m.merges > 0 || (cfg.getString("historico", "{}") ?: "{}").length > 2
    }

    /** Grava a cópia (só se mudou). Rode fora da tela. Devolve true se gravou. */
    @Synchronized fun save(ctx: Context, force: Boolean = false): Boolean {
        if (!hasMemory(ctx)) return false
        val plain = body(ctx).toString()
        val hash = MessageDigest.getInstance("SHA-256").digest(plain.toByteArray()).joinToString("") { "%02x".format(it) }
        val p = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)
        if (!force && p.getString("persist_hash", "") == hash && exists(ctx, p.getString("persist_uri", null))) return false
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        val file = JSONObject().put("app", "PackRota").put("tipo", "memoria").put("versao", 1)
            .put("salvo", System.currentTimeMillis())
            .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            .put("dados", Base64.encodeToString(c.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
            .toString().toByteArray(Charsets.UTF_8)
        val r = ctx.contentResolver
        fun write(u: Uri) = runCatching { r.openOutputStream(u, "wt")!!.use { it.write(file) }; true }.getOrDefault(false)
        var uri = p.getString("persist_uri", null)?.let(Uri::parse)
        if (uri == null || !write(uri)) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, FILE)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PackRota")
            }
            uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return false
            if (!write(uri)) return false
        }
        p.edit().putString("persist_uri", uri.toString()).putString("persist_hash", hash).putLong("persist_em", System.currentTimeMillis()).apply()
        return true
    }

    /** A cópia ainda está lá? (a pessoa pode ter apagado o arquivo em Download) */
    private fun exists(ctx: Context, uri: String?) = uri != null && runCatching { ctx.contentResolver.openInputStream(Uri.parse(uri))!!.close(); true }.getOrDefault(false)

    /** Data da cópia escolhida, ou null se o arquivo não for a memória do PackRota. */
    fun savedAt(ctx: Context, uri: Uri): Long? {
        val f = JSONObject(ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) })
        return if (f.optString("app") == "PackRota" && f.optString("tipo") == "memoria") f.optLong("salvo") else null
    }

    /** Lê o arquivo escolhido e devolve a memória para o app. */
    @Synchronized fun load(ctx: Context, uri: Uri) {
        val text = ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) }
        val f = JSONObject(text)
        require(f.optString("app") == "PackRota" && f.optString("tipo") == "memoria") { "Esse arquivo não é a memória do PackRota" }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(f.getString("iv"), Base64.NO_WRAP)))
        }
        val b = JSONObject(String(c.doFinal(Base64.decode(f.getString("dados"), Base64.NO_WRAP)), Charsets.UTF_8))
        FILES.forEach { if (b.has(it)) restore(ctx, it, b.getJSONObject(it), true) }
        if (b.has("config")) restore(ctx, "config", b.getJSONObject("config"), false)
        Memory.reload()
        Organizer.invalidate()
        ctx.getSharedPreferences("config", Context.MODE_PRIVATE).edit().remove("persist_hash").putBoolean("restaurado", true).apply()
    }
}
