package com.taylor.spooklit

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * CLIENTE DO SPOOK READER (protocolo v2, uma FICHA por livro no Oracle relay).
 *
 * A identidade do livro e o SHA-256 do CONTEUDO do arquivo (`bookId`), entao o
 * mesmo PDF tem o mesmo id no Arch e no Poco mesmo com nomes diferentes.
 *
 * Socket.IO (namespace default):
 *   prateleira_listar {}                       -> prateleira_lista {livros:[ficha]}
 *   livro_puxar   {bookId}                     -> livro_resposta {ok, livro}
 *   livro_atualizar {bookId, deviceId, page, offsetY, percent, em, origem,
 *                    [done, doneEm], [removido, removidoEm]}
 *                                              -> livro_resposta + livro_estado (outros)
 *   livro_apagar  {bookId, deviceId}           -> livro_resposta + livro_estado
 *   livro_publicar {bookId, titulo, ext, arquivo:{noDrive,nome}} -> livro_resposta
 *
 * HTTP (Bearer = token de pareamento):
 *   GET    /livros                     prateleira
 *   POST   /livros (multipart)         publica o arquivo (auto-upload ao importar)
 *   GET    /livros/<bookId>/arquivo    baixa o arquivo (MIME/Range corretos)
 *   DELETE /livros/<bookId>            tombstone
 *
 * Convergencia: `em` (epoch ms do cliente) + `origem` ("leitura" | "restaurado").
 * O relay so move o ponteiro global (`retomar`) quando origem != "restaurado",
 * entao abrir um livro nunca apaga a pagina de quem esta lendo no outro aparelho.
 */
object SpookLitClient {

    val DEVICE_ID: String = ("android-" + android.os.Build.MODEL.orEmpty())
        .lowercase().replace(' ', '-').ifBlank { "android" }

    /** Hub do SpookLit, configurado na tela inicial. */
    @Volatile
    private var baseUrlCache: String = ""

    private fun baseUrl(): String = baseUrlCache.trimEnd('/')

    @Volatile
    private var appContext: Context? = null

    private val principal = Handler(Looper.getMainLooper())

    @Volatile
    private var handlersOk = false

    private var pendentePrateleira: ((List<Ficha>) -> Unit)? = null
    private val pendenteLivro = ConcurrentHashMap<String, (Ficha?) -> Unit>()

    /** Prateleira chegando do relay (inclusive por push). */
    @Volatile
    var onPrateleira: ((List<Ficha>) -> Unit)? = null

    /** Ficha individual chegando por broadcast (outro aparelho mexeu). */
    @Volatile
    var onFicha: ((Ficha) -> Unit)? = null

    /** Documentos (estante, destaques, estudo, vocabulario) chegando do Hub. */
    @Volatile
    var onDocs: ((List<DocSync>) -> Unit)? = null

    // ───────────────────────── MODELO ─────────────────────────

    data class Posicao(
        val page: Int = 0,
        val offsetY: Float = 0f,
        val percent: Float = 0f,
        val em: Long = 0L,
        val device: String = ""
    )

    data class Ficha(
        val bookId: String,
        val titulo: String = "",
        val ext: String = "",
        val mimeType: String = "",
        val tamanho: Long = 0L,
        val done: Boolean = false,
        val removido: Boolean = false,
        val noDrive: Boolean = false,
        val nomeArquivo: String = "",
        val disponivel: Boolean = false,
        val retomar: Posicao = Posicao(),
        val posicoes: Map<String, Posicao> = emptyMap(),
        val atualizadoEm: Long = 0L
    ) {
        val ehPdf: Boolean get() = ext.equals("pdf", ignoreCase = true)
        val extSegura: String get() = if (ext.isBlank()) "pdf" else ext.lowercase()
    }

    // ───────────────────────── PARSERS ─────────────────────────

    private fun posicaoDe(o: JSONObject?): Posicao {
        if (o == null) return Posicao()
        return Posicao(
            page = o.optInt("page", 0),
            offsetY = o.optDouble("offsetY", 0.0).toFloat(),
            percent = o.optDouble("percent", 0.0).toFloat(),
            em = o.optLong("em", 0L),
            device = o.optString("device", "")
        )
    }

    fun fichaDe(o: JSONObject): Ficha? {
        val id = o.optString("bookId", "").lowercase()
        if (id.length != 64) return null
        val arq = o.optJSONObject("arquivo") ?: JSONObject()
        val posicoes = mutableMapOf<String, Posicao>()
        o.optJSONObject("posicoes")?.let { p ->
            val chaves = p.keys()
            while (chaves.hasNext()) {
                val k = chaves.next()
                posicoes[k] = posicaoDe(p.optJSONObject(k))
            }
        }
        return Ficha(
            bookId = id,
            titulo = o.optString("titulo", ""),
            ext = o.optString("ext", "").lowercase(),
            mimeType = o.optString("mimeType", ""),
            tamanho = o.optLong("tamanho", 0L),
            done = o.optBoolean("done", false),
            removido = o.optBoolean("removido", false),
            noDrive = arq.optBoolean("noDrive", false),
            nomeArquivo = arq.optString("nome", ""),
            disponivel = o.optBoolean("disponivel", false),
            retomar = posicaoDe(o.optJSONObject("retomar")),
            posicoes = posicoes,
            atualizadoEm = o.optLong("atualizadoEm", 0L)
        )
    }

    private fun listaDe(dados: JSONObject?): List<Ficha> {
        val arr = dados?.optJSONArray("livros") ?: return emptyList()
        val out = mutableListOf<Ficha>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { fichaDe(it)?.let(out::add) }
        }
        return out
    }

    private fun naPrincipal(bloco: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) bloco() else principal.post(bloco)
    }

    // ───────────────────────── HANDLERS ─────────────────────────

    /**
     * Registra os handlers uma vez. Se o socket do chat ainda nao existe,
     * retorna false e tenta de novo na proxima chamada (o socket e criado no
     * onCreate do app, entao isso so falha se nao houver token).
     */
    fun registrarHandlers(): Boolean {
        if (handlersOk) return true
        if (!ConexaoHub.existe()) return false
        handlersOk = true

        ConexaoHub.onJson("prateleira_lista") { d ->
            val lista = listaDe(d)
            naPrincipal {
                pendentePrateleira?.invoke(lista)
                onPrateleira?.invoke(lista)
            }
        }

        ConexaoHub.onJson("livro_resposta") { d ->
            val livro = d.optJSONObject("livro")?.let { fichaDe(it) }
            val id = livro?.bookId ?: d.optString("bookId", "")
            naPrincipal {
                if (id.isNotBlank()) pendenteLivro.remove(id)?.invoke(livro)
                if (livro != null) onFicha?.invoke(livro)
            }
        }

        ConexaoHub.onJson("livro_estado") { d ->
            val livro = d.optJSONObject("livro")?.let { fichaDe(it) } ?: return@onJson
            naPrincipal { onFicha?.invoke(livro) }
        }

        ConexaoHub.onJson("doc_resposta") { d ->
            val docs = mutableListOf<DocSync>()
            d.optJSONArray("docs")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { o -> DocsSync.docDe(o)?.let(docs::add) }
                }
            }
            d.optJSONObject("doc")?.let { o -> DocsSync.docDe(o)?.let(docs::add) }
            naPrincipal { onDocs?.invoke(docs) }
        }

        ConexaoHub.onJson("doc_estado") { d ->
            val doc = d.optJSONObject("doc")?.let { DocsSync.docDe(it) } ?: return@onJson
            naPrincipal { onDocs?.invoke(listOf(doc)) }
        }

        return true
    }

    /** Pede ao Hub todos os documentos sincronizaveis. */
    fun pedirDocs() {
        if (ConexaoHub.isConnected()) ConexaoHub.emitir("doc_listar", mapOf())
    }

    fun enviarDoc(doc: DocSync) {
        if (ConexaoHub.isConnected()) {
            ConexaoHub.emitir("doc_enviar", DocsSync.paraJson(doc, DEVICE_ID))
        }
    }

    // ───────────────────────── SOCKET ─────────────────────────

    private suspend fun esperarLivro(bookId: String, evento: String, payload: Map<String, Any>): Ficha? {
        if (!ConexaoHub.isConnected()) return null
        val espera = CompletableDeferred<Ficha?>()
        pendenteLivro[bookId] = { espera.complete(it) }
        return try {
            ConexaoHub.emitir(evento, payload)
            withTimeout(8_000) { espera.await() }
        } catch (_: Exception) {
            null
        } finally {
            pendenteLivro.remove(bookId)
        }
    }

    suspend fun prateleira(): List<Ficha>? = withContext(Dispatchers.IO) {
        // HTTP primeiro: o socket morre calado quando a MIUI congela o app.
        httpJson("GET", "/livros")?.let { d ->
            if (d.optBoolean("ok", false)) return@withContext listaDe(d)
        }
        if (!ConexaoHub.isConnected()) return@withContext null
        val espera = CompletableDeferred<List<Ficha>?>()
        pendentePrateleira = { espera.complete(it) }
        try {
            ConexaoHub.emitir("prateleira_listar", mapOf("deviceId" to DEVICE_ID))
            withTimeout(5_000) { espera.await() }
        } catch (_: Exception) {
            null
        } finally {
            pendentePrateleira = null
        }
    }

    suspend fun puxar(bookId: String): Ficha? = withContext(Dispatchers.IO) {
        httpJson("GET", "/livros/$bookId")?.let { d ->
            if (d.optBoolean("ok", false)) {
                d.optJSONObject("livro")?.let { fichaDe(it) }?.let { return@withContext it }
            }
        }
        esperarLivro(bookId, "livro_puxar", mapOf("bookId" to bookId))
    }

    data class AchadoBusca(val page: Int, val trecho: String)

    /** Texto de uma pagina do PDF, extraido pelo Hub (o Android nao tem extrator). */
    suspend fun textoDaPagina(bookId: String, page: Int): String? = withContext(Dispatchers.IO) {
        val d = httpJson("GET", "/livros/$bookId/texto?page=$page") ?: return@withContext null
        if (d.optBoolean("ok", false)) d.optString("texto", "") else null
    }

    suspend fun buscarNoLivro(bookId: String, termo: String): List<AchadoBusca>? =
        withContext(Dispatchers.IO) {
            val enc = java.net.URLEncoder.encode(termo, "UTF-8")
            val d = httpJson("GET", "/livros/$bookId/buscar?termo=$enc") ?: return@withContext null
            if (!d.optBoolean("ok", false)) return@withContext null
            val arr = d.optJSONArray("achados") ?: return@withContext emptyList()
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let {
                    AchadoBusca(it.optInt("page", 0), it.optString("trecho", ""))
                }
            }
        }

    /** Posicao de leitura de verdade (virou pagina): move o ponteiro global. */
    suspend fun atualizar(
        bookId: String,
        page: Int,
        offsetY: Float,
        percent: Float,
        em: Long,
        origem: String = "leitura",
        titulo: String = "",
        ext: String = "",
        tamanho: Long = 0L
    ): Ficha? = withContext(Dispatchers.IO) {
        val patch = JSONObject().apply {
            put("deviceId", DEVICE_ID)
            put("page", page)
            put("offsetY", offsetY.toDouble())
            put("percent", percent.toDouble())
            put("em", em)
            put("origem", origem)
            if (titulo.isNotBlank()) put("titulo", titulo)
            if (ext.isNotBlank()) put("ext", ext)
            if (tamanho > 0L) put("tamanho", tamanho)
        }
        httpJson("POST", "/livros/$bookId", patch)?.optJSONObject("livro")?.let { fichaDe(it) }
            ?: esperarLivro(bookId, "livro_atualizar", mapOf(
                "bookId" to bookId,
                "deviceId" to DEVICE_ID,
                "page" to page,
                "offsetY" to offsetY,
                "percent" to percent,
                "em" to em,
                "origem" to origem,
                "titulo" to titulo,
                "ext" to ext,
                "tamanho" to tamanho
            ))
    }

    suspend fun marcarFeito(bookId: String, done: Boolean): Ficha? = withContext(Dispatchers.IO) {
        val em = System.currentTimeMillis()
        val patch = JSONObject().apply {
            put("deviceId", DEVICE_ID)
            put("done", done)
            put("doneEm", em)
            put("donePor", DEVICE_ID)
        }
        httpJson("POST", "/livros/$bookId", patch)?.optJSONObject("livro")?.let { fichaDe(it) }
            ?: esperarLivro(bookId, "livro_atualizar", mapOf(
                "bookId" to bookId,
                "deviceId" to DEVICE_ID,
                "done" to done,
                "doneEm" to em,
                "donePor" to DEVICE_ID
            ))
    }

    /** Tombstone: some da lista nos dois aparelhos; o arquivo fica no Drive. */
    suspend fun apagar(bookId: String): Ficha? = withContext(Dispatchers.IO) {
        httpJson("DELETE", "/livros/$bookId")?.optJSONObject("livro")?.let { fichaDe(it) }
            ?: esperarLivro(bookId, "livro_apagar", mapOf(
                "bookId" to bookId,
                "deviceId" to DEVICE_ID
            ))
    }

    // ───────────────────────── HTTP ─────────────────────────

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.MINUTES)
            .readTimeout(10, TimeUnit.MINUTES)
            .build()
    }

    private fun token(context: Context): String? = Pareamento.obterToken(context)

    // ── transporte HTTP (principal) ──

    @Volatile
    private var tokenCache: String = ""

    /** Guarda o token de pareamento para as chamadas HTTP do Reader. */
    fun configurar(context: Context, hubUrl: String) {
        appContext = context.applicationContext
        baseUrlCache = hubUrl.trim().trimEnd('/')
        tokenCache = Pareamento.obterToken(context).orEmpty()
    }

    private fun authHeader(): String? {
        val ctx = appContext
        if (ctx != null) {
            Pareamento.obterToken(ctx)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return tokenCache.ifBlank { null }
    }

    private fun httpJson(metodo: String, caminho: String, corpo: JSONObject? = null): JSONObject? {
        repeat(2) { tentativa ->
            val base = baseUrl()
            val b = Request.Builder().url("$base$caminho")
            authHeader()?.let { b.header("Authorization", "Bearer $it") }
            when (metodo.uppercase()) {
                "GET" -> b.get()
                "DELETE" -> b.delete()
                else -> b.post(
                    RequestBody.create(
                        MediaType.parse("application/json")!!,
                        (corpo ?: JSONObject()).toString()
                    )
                )
            }
            try {
                http.newCall(b.build()).execute().use { r ->
                    val txt = r.body()?.string().orEmpty()
                    if (!r.isSuccessful) return null
                    return JSONObject(txt)
                }
            } catch (_: Exception) {
                if (tentativa == 1) return null
            }
        }
        return null
    }

    /** Auto-upload: manda o arquivo para o Hub ativo. */
    suspend fun publicar(context: Context, arquivo: File, bookId: String, titulo: String): Ficha? =
        withContext(Dispatchers.IO) {
            val ext = arquivo.extension.lowercase()
            val mime = when (ext) {
                "epub" -> "application/epub+zip"
                "txt" -> "text/plain"
                else -> "application/pdf"
            }
            repeat(2) { tentativa ->
                val base = baseUrl()
                val tk = token(context) ?: return@withContext null
                val corpo = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("file", arquivo.name, RequestBody.create(MediaType.parse(mime)!!, arquivo))
                    .addFormDataPart("bookId", bookId)
                    .addFormDataPart("titulo", titulo)
                    .addFormDataPart("deviceId", DEVICE_ID)
                    .build()
                val req = Request.Builder()
                    .url("$base/livros")
                    .header("Authorization", "Bearer $tk")
                    .post(corpo)
                    .build()
                try {
                    http.newCall(req).execute().use { r ->
                        val txt = r.body()?.string().orEmpty()
                        if (!r.isSuccessful) return@withContext null
                        return@withContext JSONObject(txt).optJSONObject("livro")?.let { fichaDe(it) }
                    }
                } catch (_: Exception) {
                    if (tentativa == 1) return@withContext null
                }
            }
            null
        }

    /**
     * Baixa o arquivo do relay para [destino], validando o SHA-256. Um arquivo
     * corrompido nunca vira "sincronizado".
     */
    suspend fun baixar(context: Context, bookId: String, destino: File): Boolean =
        withContext(Dispatchers.IO) {
            repeat(2) { tentativa ->
                val base = baseUrl()
                val tk = token(context) ?: return@withContext false
                val parcial = File(destino.parentFile, destino.name + ".part")
                try {
                    destino.parentFile?.mkdirs()
                    parcial.delete()
                    val req = Request.Builder()
                        .url("$base/livros/$bookId/arquivo")
                        .header("Authorization", "Bearer $tk")
                        .get()
                        .build()
                    http.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) return@withContext false
                        val corpo = r.body() ?: return@withContext false
                        corpo.byteStream().use { entrada ->
                            parcial.outputStream().use { saida -> entrada.copyTo(saida, 256 * 1024) }
                        }
                    }
                    if (!parcial.exists() || parcial.length() <= 0L) {
                        parcial.delete()
                        return@withContext false
                    }
                    if (calcularBookIdSync(parcial) != bookId) {
                        parcial.delete()
                        return@withContext false
                    }
                    destino.delete()
                    parcial.renameTo(destino)
                    return@withContext destino.exists()
                } catch (_: Exception) {
                    parcial.delete()
                    if (tentativa == 1) return@withContext false
                }
            }
            false
        }

    // ───────────────────────── HASH ─────────────────────────

    fun calcularBookIdSync(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(256 * 1024)
            var lidos: Int
            while (stream.read(buffer).also { lidos = it } != -1) {
                digest.update(buffer, 0, lidos)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Outro aparelho virou a pagina deste livro: mostra o chip, nao pula sozinho. */
data class ChipRemoto(val device: String, val page: Int) {
    val tag: String
        get() = when {
            device.contains("arch", ignoreCase = true) -> "ARCH"
            device.contains("poco", ignoreCase = true) -> "POCO"
            device.isBlank() -> "REMOTO"
            else -> device.take(8).uppercase()
        }
}
