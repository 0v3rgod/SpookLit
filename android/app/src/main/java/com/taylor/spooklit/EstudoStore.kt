package com.taylor.spooklit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ItemGlossario(val termo: String, val definicao: String)

/** Material de estudo gerado/guardado por livro: resumos, perguntas e glossario. */
data class EstudoLivro(
    val resumos: Map<Int, String> = emptyMap(),
    val perguntas: Map<Int, String> = emptyMap(),
    val glossario: List<ItemGlossario> = emptyList()
)

object EstudoStore {
    private fun pasta(context: Context): File =
        File(context.filesDir, "estudo").apply { mkdirs() }

    private fun arquivo(context: Context, bookId: String) =
        File(pasta(context), "$bookId.json")

    fun carregar(context: Context, bookId: String): EstudoLivro {
        val f = arquivo(context, bookId)
        if (!f.exists()) return EstudoLivro()
        return try {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            fun mapaInt(nome: String): Map<Int, String> {
                val obj = o.optJSONObject(nome) ?: return emptyMap()
                val out = mutableMapOf<Int, String>()
                val chaves = obj.keys()
                while (chaves.hasNext()) {
                    val k = chaves.next()
                    val v = obj.optString(k, "")
                    k.toIntOrNull()?.let { if (v.isNotBlank()) out[it] = v }
                }
                return out
            }
            val glossario = mutableListOf<ItemGlossario>()
            o.optJSONArray("glossario")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i) ?: continue
                    val t = g.optString("termo", "").trim()
                    val d = g.optString("definicao", "").trim()
                    if (t.isNotBlank()) glossario += ItemGlossario(t, d)
                }
            }
            EstudoLivro(mapaInt("resumos"), mapaInt("perguntas"), glossario)
        } catch (_: Exception) {
            EstudoLivro()
        }
    }

    fun salvar(context: Context, bookId: String, estudo: EstudoLivro) {
        try {
            val o = JSONObject()
            val resumos = JSONObject()
            for ((k, v) in estudo.resumos) resumos.put(k.toString(), v)
            o.put("resumos", resumos)
            val perguntas = JSONObject()
            for ((k, v) in estudo.perguntas) perguntas.put(k.toString(), v)
            o.put("perguntas", perguntas)
            val arr = JSONArray()
            for (g in estudo.glossario) {
                arr.put(JSONObject().put("termo", g.termo).put("definicao", g.definicao))
            }
            o.put("glossario", arr)
            arquivo(context, bookId).writeText(o.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }
}
