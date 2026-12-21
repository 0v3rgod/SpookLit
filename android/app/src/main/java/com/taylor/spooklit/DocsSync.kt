package com.taylor.spooklit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

/** Documento sincronizado com o Hub: versao em ms + conteudo JSON. */
data class DocSync(val tipo: String, val chave: String, val em: Long, val dados: Any)

/**
 * Sincroniza arquivos locais (estante, destaques, estudo, vocabulario) com o
 * Hub usando o mtime do arquivo como versao (last-write-wins), igual ao desktop.
 */
object DocsSync {
    const val CHAVE_ESTANTE = "estante"
    const val CHAVE_VOCAB = "lista"
    val TIPOS = setOf("biblioteca", "destaques", "estudo", "vocabulario")

    private fun em(caminho: File): Long = if (caminho.exists()) caminho.lastModified() else 0L

    fun mapa(context: Context): Map<Pair<String, String>, File> {
        val base = context.filesDir
        val out = mutableMapOf<Pair<String, String>, File>()
        File(base, "biblioteca.json")
            .takeIf { it.exists() }?.let { out["biblioteca" to CHAVE_ESTANTE] = it }
        File(base, "vocabulario.json")
            .takeIf { it.exists() }?.let { out["vocabulario" to CHAVE_VOCAB] = it }
        File(base, "destaques").listFiles()
            ?.filter { it.isFile && it.extension == "json" }
            ?.forEach { out["destaques" to it.nameWithoutExtension] = it }
        File(base, "estudo").listFiles()
            ?.filter { it.isFile && it.extension == "json" }
            ?.forEach { out["estudo" to it.nameWithoutExtension] = it }
        return out
    }

    fun coletar(context: Context): List<DocSync> =
        mapa(context).mapNotNull { (chave, arquivo) ->
            try {
                DocSync(
                    tipo = chave.first,
                    chave = chave.second,
                    em = em(arquivo),
                    dados = JSONTokener(arquivo.readText(Charsets.UTF_8)).nextValue()
                )
            } catch (_: Exception) {
                null
            }
        }

    fun caminho(context: Context, tipo: String, chave: String): File? = when (tipo) {
        "biblioteca" -> File(context.filesDir, "biblioteca.json")
        "vocabulario" -> File(context.filesDir, "vocabulario.json")
        "destaques", "estudo" -> File(File(context.filesDir, tipo), "$chave.json")
        else -> null
    }

    /** Grava o documento remoto se for mais novo que o arquivo local. */
    fun aplicar(context: Context, doc: DocSync): Boolean {
        if (doc.tipo !in TIPOS || doc.chave.isBlank() || doc.em <= 0L) return false
        val alvo = caminho(context, doc.tipo, doc.chave) ?: return false
        if (em(alvo) >= doc.em) return false
        return try {
            alvo.parentFile?.mkdirs()
            val texto = when (val d = doc.dados) {
                is JSONObject -> d.toString()
                is JSONArray -> d.toString()
                else -> d.toString()
            }
            alvo.writeText(texto, Charsets.UTF_8)
            alvo.setLastModified(doc.em)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun docDe(json: JSONObject): DocSync? {
        val tipo = json.optString("tipo")
        val chave = json.optString("chave")
        val em = json.optLong("em")
        if (tipo.isBlank() || chave.isBlank() || em <= 0L) return null
        return DocSync(tipo, chave, em, json.opt("dados") ?: JSONObject.NULL)
    }

    fun paraJson(doc: DocSync, device: String): Map<String, Any> = mapOf(
        "tipo" to doc.tipo,
        "chave" to doc.chave,
        "em" to doc.em,
        "dados" to doc.dados,
        "device" to device
    )
}
