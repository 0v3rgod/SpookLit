package com.taylor.spooklit

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ponte com a IA que ja existe no relay do Spook (namespace `/ia`).
 *
 * Reaproveita o modelo/memoria do Spook sem duplicar configuracao: o usuario
 * informa a URL do relay do Spook e o token de pareamento dele nas configuracoes.
 * Tudo opcional: sem IA configurada, o SpookLit continua funcionando offline.
 */
object IaSpook {
    private const val USUARIO = "taylor"

    @Volatile
    private var sessaoId: String = ""

    fun configurado(context: Context): Boolean =
        ConfiguracaoServidor.obterIaUrl(context).isNotBlank() &&
            !Pareamento.obterTokenIa(context).isNullOrBlank()

    private fun urlIa(context: Context): String {
        val base = ConfiguracaoServidor.obterIaUrl(context).trim().trimEnd('/')
        if (base.isBlank()) return ""
        return if (base.endsWith("/ia")) base else "$base/ia"
    }

    fun perguntar(context: Context, pergunta: String, onResultado: (Boolean, String) -> Unit) {
        val app = context.applicationContext
        val url = urlIa(app)
        val token = Pareamento.obterTokenIa(app)
        if (url.isBlank() || token.isNullOrBlank()) {
            onResultado(
                false,
                "Spook AI is not configured. Go to Settings (back arrow) and enter the Spook relay URL and token."
            )
            return
        }
        val principal = Handler(Looper.getMainLooper())
        val respondido = AtomicBoolean(false)
        var socket: Socket? = null

        fun finalizar(ok: Boolean, texto: String) {
            if (!respondido.compareAndSet(false, true)) return
            try {
                socket?.off()
                socket?.disconnect()
            } catch (_: Exception) {
            }
            principal.post { onResultado(ok, texto) }
        }

        try {
            val opts = IO.Options.builder()
                .setTimeout(30_000)
                .setReconnection(false)
                .setAuth(mapOf("token" to token))
                .build()
            val s = IO.socket(url, opts)
            socket = s

            s.on("ia_ferramenta_celular") { args ->
                // O SpookLit nao executa ferramentas do celular; responde para
                // o relay nao ficar esperando.
                val d = ConexaoHub.parsearArgs(args) ?: return@on
                try {
                    s.emit(
                        "ia_ferramenta_resultado",
                        JSONObject()
                            .put("id", d.optString("id"))
                            .put(
                                "resultado",
                                JSONObject()
                                    .put("ok", false)
                                    .put("erro", "Tool not available in SpookLit")
                            )
                    )
                } catch (_: Exception) {
                }
            }

            s.on("chat_ia_resposta") { args ->
                val d = ConexaoHub.parsearArgs(args)
                if (d == null) {
                    finalizar(false, "Invalid AI response.")
                    return@on
                }
                val sid = d.optString("sessao_id", "")
                if (sid.isNotBlank()) sessaoId = sid
                val ok = d.optBoolean("ok", false)
                val texto = d.optString("resposta", "").ifBlank { d.optString("erro", "") }
                finalizar(ok, texto.ifBlank { if (ok) "No AI response." else "The AI did not respond." })
            }

            s.on(Socket.EVENT_CONNECT) {
                val envio = JSONObject().put("pergunta", pergunta).put("usuario", USUARIO)
                if (sessaoId.isNotBlank()) envio.put("sessao_id", sessaoId)
                s.emit("chat_ia_perguntar", envio)
            }

            s.on(Socket.EVENT_DISCONNECT) { _ ->
                finalizar(false, "AI connection closed before the answer.")
            }

            s.on(Socket.EVENT_CONNECT_ERROR) { args ->
                val detalhe = args?.firstOrNull()?.toString().orEmpty()
                finalizar(
                    false,
                    if (detalhe.isBlank()) "AI offline (Spook relay unreachable)."
                    else "AI offline (Spook relay unreachable): $detalhe"
                )
            }

            principal.postDelayed({
                finalizar(false, "Timed out waiting for Spook AI.")
            }, 180_000L)

            s.connect()
        } catch (e: Exception) {
            finalizar(false, "Failed to connect to AI: ${e.message}")
        }
    }

    // ───────────────────────── prompts ─────────────────────────

    private fun limparTexto(texto: String, limite: Int): String {
        val colapsado = texto.replace(Regex("\\s+"), " ").trim()
        return if (colapsado.length <= limite) colapsado else colapsado.take(limite) + "…"
    }

    fun montarPerguntaResumo(livro: String, capitulo: String, texto: String): String {
        val trecho = limparTexto(texto, 3400)
        return "Voce e um assistente de estudos de literatura. Resuma em portugues do Brasil, " +
            "em ate 5 frases, o capitulo \"${capitulo.take(120)}\" do livro \"${livro.take(120)}\". " +
            "Destaque os acontecimentos principais e o que mudou na historia. " +
            "Use somente informacoes do texto; nao invente. Responda so com o resumo, sem titulo.\n\n" +
            "TEXTO DO CAPITULO:\n$trecho"
    }

    fun montarPerguntaCompreensao(livro: String, capitulo: String, texto: String): String {
        val trecho = limparTexto(texto, 3200)
        return "Voce e um professor de literatura. Com base no capitulo \"${capitulo.take(120)}\" " +
            "do livro \"${livro.take(120)}\", crie 3 perguntas de compreensao em portugues do Brasil, " +
            "de dificuldade media, que possam ser respondidas usando so o texto. " +
            "Responda EXATAMENTE neste formato, sem markdown:\n" +
            "PERGUNTAS:\n1. ...\n2. ...\n3. ...\nRESPOSTAS:\n1. ...\n2. ...\n3. ...\n\n" +
            "TEXTO DO CAPITULO:\n$trecho"
    }

    fun montarPerguntaGlossario(livro: String, capitulo: String, texto: String): String {
        val trecho = limparTexto(texto, 3400)
        return "Liste as personagens, lugares e termos importantes do capitulo \"${capitulo.take(120)}\" " +
            "do livro \"${livro.take(120)}\". Use o formato 'Termo: descricao curta em uma frase', " +
            "um por linha, em portugues do Brasil, sem markdown, sem numeracao, no maximo 10 itens. " +
            "Use somente informacoes do texto.\n\n" +
            "TEXTO DO CAPITULO:\n$trecho"
    }
}

/** Separacao das perguntas/respostas e do glossario devolvidos pela IA. */
object AnaliseIa {
    private val regexRespostas = Regex("(?im)^\\s*RESPOSTAS\\s*:\\s*$")

    fun separarPerguntasRespostas(texto: String): Pair<String, String> {
        val limpo = texto.trim()
        val m = regexRespostas.find(limpo) ?: return limpo to ""
        val perguntas = limpo.substring(0, m.range.first).trim()
            .lines()
            .filterNot { it.trim().equals("PERGUNTAS:", ignoreCase = true) }
            .joinToString("\n").trim()
        val respostas = limpo.substring(m.range.last + 1).trim()
        return perguntas to respostas
    }

    fun parsearGlossario(texto: String): List<ItemGlossario> {
        val itens = mutableListOf<ItemGlossario>()
        for (bruta in texto.lines()) {
            var linha = bruta.trim()
            if (linha.isBlank()) continue
            linha = linha.replace(Regex("^[-*•]+\\s*"), "")
            linha = linha.replace(Regex("^\\d+[.)]\\s*"), "")
            linha = linha.replace("**", "").replace("__", "").trim()
            val sep = when {
                linha.contains(":") -> ":"
                linha.contains(" — ") -> " — "
                linha.contains(" - ") -> " - "
                else -> null
            } ?: continue
            val partes = linha.split(sep, limit = 2)
            val termo = partes.getOrNull(0).orEmpty().trim().trim('"', '\'', '*').trim()
            val def = partes.getOrNull(1).orEmpty().trim()
            if (termo.isBlank() || def.isBlank()) continue
            if (itens.none { it.termo.equals(termo, ignoreCase = true) }) {
                itens += ItemGlossario(termo.take(80), def.take(300))
            }
            if (itens.size >= 12) break
        }
        return itens
    }
}
