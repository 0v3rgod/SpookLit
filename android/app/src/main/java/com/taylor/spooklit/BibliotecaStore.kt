package com.taylor.spooklit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Organizacao por livro: status, avaliacao, notas, estantes e tags. */
data class MetaLivro(
    val status: String = "",
    val avaliacao: Int = 0,
    val notas: String = "",
    val estantes: List<String> = emptyList(),
    val tags: List<String> = emptyList()
)

val STATUS_LIVRO: List<Pair<String, String>> = listOf(
    "quero_ler" to "Want to read",
    "lendo" to "Reading",
    "lido" to "Read",
    "abandonado" to "Dropped"
)

fun rotuloStatus(codigo: String): String =
    STATUS_LIVRO.firstOrNull { it.first == codigo }?.second ?: ""

object BibliotecaStore {
    private const val ARQUIVO = "biblioteca.json"

    private fun arquivo(context: Context) = File(context.filesDir, ARQUIVO)

    fun carregar(context: Context): Map<String, MetaLivro> {
        val f = arquivo(context)
        if (!f.exists()) return emptyMap()
        return try {
            val raiz = JSONObject(f.readText(Charsets.UTF_8))
            val out = mutableMapOf<String, MetaLivro>()
            val chaves = raiz.keys()
            while (chaves.hasNext()) {
                val id = chaves.next()
                val o = raiz.optJSONObject(id) ?: continue
                fun lista(nome: String): List<String> {
                    val arr = o.optJSONArray(nome) ?: return emptyList()
                    val l = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i, "").trim()
                        if (v.isNotBlank()) l += v
                    }
                    return l
                }
                val meta = MetaLivro(
                    status = o.optString("status", ""),
                    avaliacao = o.optInt("avaliacao", 0).coerceIn(0, 5),
                    notas = o.optString("notas", ""),
                    estantes = lista("estantes"),
                    tags = lista("tags")
                )
                if (meta != MetaLivro()) out[id] = meta
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun salvar(context: Context, metas: Map<String, MetaLivro>) {
        try {
            val raiz = JSONObject()
            for ((id, m) in metas) {
                if (m == MetaLivro()) continue
                val o = JSONObject()
                    .put("status", m.status)
                    .put("avaliacao", m.avaliacao)
                    .put("notas", m.notas)
                    .put("estantes", JSONArray(m.estantes))
                    .put("tags", JSONArray(m.tags))
                raiz.put(id, o)
            }
            arquivo(context).writeText(raiz.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    fun todasEstantes(metas: Map<String, MetaLivro>): List<String> =
        metas.values.flatMap { it.estantes }.map { it.trim() }.filter { it.isNotBlank() }
            .distinct().sorted()

    fun todasTags(metas: Map<String, MetaLivro>): List<String> =
        metas.values.flatMap { it.tags }.map { it.trim() }.filter { it.isNotBlank() }
            .distinct().sorted()
}

fun normalizarRotulo(texto: String): String =
    texto.trim().replace(Regex("\\s+"), " ").take(32)
