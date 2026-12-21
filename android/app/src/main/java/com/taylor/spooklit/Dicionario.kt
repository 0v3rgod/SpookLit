package com.taylor.spooklit

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlin.math.min

data class Verbete(
    val termo: String,
    val definicao: String = "",
    val traducao: String = "",
    val classe: String = "",
    val fonte: String = "",
    val erro: String = ""
) {
    val vazio: Boolean get() = definicao.isBlank() && traducao.isBlank()
}

/** Dicionario online (dictionaryapi.dev + MyMemory) com cache local. */
object Dicionario {
    private const val PREFS = "spooklit_dicionario"

    fun normalizar(selecao: String): String {
        val primeira = selecao.trim().split(Regex("[\\s\\n\\r\\t]+")).firstOrNull().orEmpty()
        val limpo = primeira.trim { !(it.isLetter() || it == '-' || it == '\'') }
        return limpo.take(48)
    }

    fun carregarCache(context: Context, termo: String): Verbete? {
        val bruto = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(chave(termo), null) ?: return null
        return try {
            val o = JSONObject(bruto)
            Verbete(
                termo = o.optString("termo", termo),
                definicao = o.optString("definicao", ""),
                traducao = o.optString("traducao", ""),
                classe = o.optString("classe", ""),
                fonte = "cache local"
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun salvarCache(context: Context, v: Verbete) {
        if (v.vazio) return
        val o = JSONObject()
            .put("termo", v.termo)
            .put("definicao", v.definicao)
            .put("traducao", v.traducao)
            .put("classe", v.classe)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(chave(v.termo), o.toString()).apply()
    }

    private fun chave(termo: String) = "v_" + termo.trim().lowercase()

    suspend fun consultar(context: Context, selecao: String): Verbete = withContext(Dispatchers.IO) {
        val termo = normalizar(selecao)
        if (termo.isBlank()) return@withContext Verbete(selecao, erro = "Select a word.")
        val cache = carregarCache(context, termo)
        if (cache != null) return@withContext cache

        var definicao = ""
        var traducao = ""
        var classe = ""
        var erro = ""
        var achouAlgo = false

        // 1) Ingles: definicao + traducao para pt-BR
        val verbeteEn = buscarDictionaryApi(termo)
        if (verbeteEn != null) {
            achouAlgo = true
            definicao = verbeteEn.first
            classe = verbeteEn.second
            val tr = myMemory(termo, "en", "pt-BR")
            if (!tr.isNullOrBlank()) traducao = tr
        } else {
            // 2) Talvez seja portugues: traduz para ingles e busca definicao
            val en = myMemory(termo, "pt-BR", "en")
            if (!en.isNullOrBlank() && !en.equals(termo, ignoreCase = true)) {
                achouAlgo = true
                traducao = "in English: $en"
                val def = buscarDictionaryApi(en)
                if (def != null) {
                    definicao = "${def.first} (${def.second})".trim()
                    classe = def.second
                }
            }
        }

        if (!achouAlgo) {
            erro = "Word not found (or no connection to look it up online)."
        }
        val v = Verbete(
            termo = termo,
            definicao = definicao,
            traducao = traducao,
            classe = classe,
            fonte = "dictionaryapi.dev + MyMemory",
            erro = erro
        )
        if (!v.vazio) salvarCache(context, v)
        v
    }

    private fun abrir(url: String): String? {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.setRequestProperty("User-Agent", "SpookLit/0.1")
            try {
                if (conn.responseCode !in 200..299) return null
                conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Devolve (definicao, classe gramatical) em ingles, ou null. */
    private fun buscarDictionaryApi(palavra: String): Pair<String, String>? {
        val enc = URLEncoder.encode(palavra, "UTF-8")
        val txt = abrir("https://api.dictionaryapi.dev/api/v2/entries/en/$enc") ?: return null
        return try {
            val arr = JSONArray(txt)
            val primeiro = arr.optJSONObject(0) ?: return null
            val significados = primeiro.optJSONArray("meanings") ?: return null
            val defs = mutableListOf<String>()
            var classe = ""
            for (i in 0 until min(significados.length(), 2)) {
                val m = significados.optJSONObject(i) ?: continue
                if (classe.isBlank()) classe = m.optString("partOfSpeech", "")
                val dArr = m.optJSONArray("definitions") ?: continue
                for (j in 0 until min(dArr.length(), 2)) {
                    val d = dArr.optJSONObject(j)?.optString("definition", "").orEmpty().trim()
                    if (d.isNotBlank() && defs.none { it == d }) defs += d
                }
            }
            if (defs.isEmpty()) null else defs.joinToString("; ") to classe
        } catch (_: Exception) {
            null
        }
    }

    private fun myMemory(texto: String, de: String, para: String): String? {
        return try {
            val q = URLEncoder.encode(texto, "UTF-8")
            val par = URLEncoder.encode("$de|$para", "UTF-8")
            val txt = abrir("https://api.mymemory.translated.net/get?q=$q&langpair=$par") ?: return null
            val o = JSONObject(txt)
            val bruto = o.optJSONObject("responseData")?.optString("translatedText", "").orEmpty()
            if (bruto.isBlank() || bruto.contains("MYMEMORY WARNING", ignoreCase = true)) null else bruto.trim()
        } catch (_: Exception) {
            null
        }
    }
}

// ───────────────────────── vocabulario + SRS ─────────────────────────

data class PalavraVocab(
    val id: String = UUID.randomUUID().toString(),
    val termo: String,
    val significado: String = "",
    val livroId: String = "",
    val livroTitulo: String = "",
    val criadoEm: Long = System.currentTimeMillis(),
    val caixa: Int = 0,
    val proximaRevisao: Long = System.currentTimeMillis(),
    val acertos: Int = 0,
    val erros: Int = 0
)

/** Repeticao espacada simples (caixas 0..5, estilo Leitner). */
object Srs {
    val INTERVALOS_MS = longArrayOf(
        10 * 60_000L,          // caixa 0: 10 min
        24 * 60 * 60_000L,     // caixa 1: 1 dia
        3 * 24 * 60 * 60_000L,
        7 * 24 * 60 * 60_000L,
        16 * 24 * 60 * 60_000L,
        35 * 24 * 60 * 60_000L
    )

    const val DE_NOVO = "de_novo"
    const val DIFICIL = "dificil"
    const val BOM = "bom"
    const val FACIL = "facil"

    fun intervaloMs(caixa: Int): Long = INTERVALOS_MS[caixa.coerceIn(0, INTERVALOS_MS.lastIndex)]

    fun vencida(p: PalavraVocab, agora: Long): Boolean = p.proximaRevisao <= agora

    fun revisar(p: PalavraVocab, resposta: String, agora: Long): PalavraVocab {
        val novaCaixa = when (resposta) {
            DE_NOVO -> 0
            DIFICIL -> (p.caixa - 1).coerceAtLeast(0)
            BOM -> (p.caixa + 1).coerceAtMost(5)
            FACIL -> (p.caixa + 2).coerceAtMost(5)
            else -> p.caixa
        }
        return p.copy(
            caixa = novaCaixa,
            proximaRevisao = agora + intervaloMs(novaCaixa),
            acertos = if (resposta == DE_NOVO) p.acertos else p.acertos + 1,
            erros = if (resposta == DE_NOVO) p.erros + 1 else p.erros
        )
    }

    fun rotuloCaixa(caixa: Int): String = when (caixa.coerceIn(0, 5)) {
        0 -> "new"
        1 -> "1 day"
        2 -> "3 days"
        3 -> "7 days"
        4 -> "16 days"
        else -> "35 days"
    }

    fun formatarEspera(ms: Long): String {
        val s = ms.coerceAtLeast(0L) / 1000
        return when {
            s < 60 -> "less than 1 min"
            s < 3600 -> "${(s + 59) / 60} min"
            s < 24 * 3600 -> "${(s + 3599) / 3600} h"
            else -> {
                val dias = (s + 86399) / 86400
                if (dias == 1L) "1 day" else "$dias days"
            }
        }
    }
}

object VocabularioStore {
    private const val ARQUIVO = "vocabulario.json"

    private fun arquivo(context: Context) = File(context.filesDir, ARQUIVO)

    fun carregar(context: Context): List<PalavraVocab> {
        val f = arquivo(context)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val termo = o.optString("termo", "").trim()
                if (termo.isBlank()) return@mapNotNull null
                PalavraVocab(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    termo = termo,
                    significado = o.optString("significado", ""),
                    livroId = o.optString("livroId", ""),
                    livroTitulo = o.optString("livroTitulo", ""),
                    criadoEm = o.optLong("criadoEm", 0L),
                    caixa = o.optInt("caixa", 0).coerceIn(0, 5),
                    proximaRevisao = o.optLong("proximaRevisao", 0L),
                    acertos = o.optInt("acertos", 0),
                    erros = o.optInt("erros", 0)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun salvar(context: Context, lista: List<PalavraVocab>) {
        try {
            val arr = JSONArray()
            for (p in lista) {
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("termo", p.termo)
                        .put("significado", p.significado)
                        .put("livroId", p.livroId)
                        .put("livroTitulo", p.livroTitulo)
                        .put("criadoEm", p.criadoEm)
                        .put("caixa", p.caixa)
                        .put("proximaRevisao", p.proximaRevisao)
                        .put("acertos", p.acertos)
                        .put("erros", p.erros)
                )
            }
            arquivo(context).writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    fun adicionar(context: Context, palavra: PalavraVocab): List<PalavraVocab> {
        val atual = carregar(context)
        val existente = atual.firstOrNull { it.termo.equals(palavra.termo, ignoreCase = true) }
        val nova = if (existente != null) {
            atual.map {
                if (it.id == existente.id) {
                    it.copy(
                        significado = palavra.significado.ifBlank { it.significado },
                        livroId = palavra.livroId.ifBlank { it.livroId },
                        livroTitulo = palavra.livroTitulo.ifBlank { it.livroTitulo }
                    )
                } else it
            }
        } else {
            atual + palavra
        }
        salvar(context, nova)
        return nova
    }
}
