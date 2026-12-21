package com.taylor.spooklit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Um destaque/anotacao de um livro.
 *
 * `capitulo` e o indice do capitulo (texto) ou da pagina (PDF). Para PDF,
 * `inicio`/`fim` sao 0 e `texto` fica vazio: e uma nota de pagina.
 */
data class Destaque(
    val id: String = UUID.randomUUID().toString(),
    val capitulo: Int,
    val inicio: Int,
    val fim: Int,
    val texto: String,
    val nota: String = "",
    val cor: Int = 0,
    val criadoEm: Long = System.currentTimeMillis(),
    val favorito: Boolean = false
) {
    val ehNotaDePagina: Boolean get() = inicio == 0 && fim == 0 && texto.isBlank()
}

/** Cores dos destaques (ARGB), iguais as do app. */
val CORES_DESTAQUE = listOf(
    0x665CE1E6, // ciano
    0x66FF4D9A, // rosa
    0x66FFC400, // ambar
    0x669CFF57, // lima
)

/** Persistencia local dos destaques, um JSON por livro. */
object DestaquesStore {

    private fun pasta(context: Context): File =
        File(context.filesDir, "destaques").apply { mkdirs() }

    private fun arquivo(context: Context, bookId: String): File =
        File(pasta(context), "$bookId.json")

    fun carregar(context: Context, bookId: String): List<Destaque> {
        val f = arquivo(context, bookId)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Destaque(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    capitulo = o.optInt("capitulo", 0),
                    inicio = o.optInt("inicio", 0),
                    fim = o.optInt("fim", 0),
                    texto = o.optString("texto", ""),
                    nota = o.optString("nota", ""),
                    cor = o.optInt("cor", 0),
                    criadoEm = o.optLong("criadoEm", 0L),
                    favorito = o.optBoolean("favorito", false)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun salvar(context: Context, bookId: String, lista: List<Destaque>) {
        try {
            val arr = JSONArray()
            for (d in lista) {
                arr.put(JSONObject().apply {
                    put("id", d.id)
                    put("capitulo", d.capitulo)
                    put("inicio", d.inicio)
                    put("fim", d.fim)
                    put("texto", d.texto)
                    put("nota", d.nota)
                    put("cor", d.cor)
                    put("criadoEm", d.criadoEm)
                    put("favorito", d.favorito)
                })
            }
            arquivo(context, bookId).writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }
}
