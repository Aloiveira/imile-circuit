package br.app.imilecircuit

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Backup protegido por senha: memória da região (ruas, correções, junções), histórico de ganhos e ajustes.
 * A chave do celular (Keystore) não sai do aparelho, então o arquivo usa uma chave tirada da senha
 * (PBKDF2-HMAC-SHA256) + AES-GCM. Sem a senha, o arquivo não abre.
 */
object Backup {
    private const val ITER = 120_000
    private val FILES = listOf("memoria", "organizador")
    private const val CONFIG = "config"
    private val CONFIG_KEYS = setOf("historico", "valor_pacote", "resumo_metricas", "periodo", "app_entregas")

    class WrongPassword : Exception()

    private fun key(pass: CharArray, salt: ByteArray): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val k = f.generateSecret(PBEKeySpec(pass, salt, ITER, 256)).encoded
        return SecretKeySpec(k, "AES")
    }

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
                is Set<*> -> e.put("t", "set").put("v", JSONArray(v.map { it.toString() }))
                else -> return@forEach
            }
            o.put(k, e)
        }
        return o
    }

    private fun restore(ctx: Context, name: String, o: JSONObject, clearFirst: Boolean) {
        val ed = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
        if (clearFirst) ed.clear()
        o.keys().forEach { k ->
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

    /** Gera o conteúdo do arquivo de backup (texto). Rode fora da tela: a senha leva ~1 s para virar chave. */
    fun export(ctx: Context, pass: CharArray): String {
        Memory.save(ctx)
        val body = JSONObject().put("criado", System.currentTimeMillis())
        FILES.forEach { body.put(it, dump(ctx, it)) }
        body.put(CONFIG, dump(ctx, CONFIG, CONFIG_KEYS))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(pass, salt))
        val data = c.doFinal(body.toString().toByteArray(Charsets.UTF_8))
        return JSONObject().put("app", "PackRota").put("versao", 1)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
            .put("dados", Base64.encodeToString(data, Base64.NO_WRAP)).toString()
    }

    /** Lê o arquivo e substitui a memória, junções e histórico deste celular. */
    fun import(ctx: Context, text: String, pass: CharArray) {
        val f = JSONObject(text)
        require(f.optString("app") == "PackRota") { "Arquivo não é um backup do PackRota" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(pass, Base64.decode(f.getString("salt"), Base64.NO_WRAP)),
            GCMParameterSpec(128, Base64.decode(f.getString("iv"), Base64.NO_WRAP)))
        val plain = try { c.doFinal(Base64.decode(f.getString("dados"), Base64.NO_WRAP)) } catch (e: javax.crypto.AEADBadTagException) { throw WrongPassword() }
        val body = JSONObject(String(plain, Charsets.UTF_8))
        FILES.forEach { if (body.has(it)) restore(ctx, it, body.getJSONObject(it), true) }
        if (body.has(CONFIG)) restore(ctx, CONFIG, body.getJSONObject(CONFIG), false)
        Memory.reload()
        Organizer.invalidate()
    }
}
