package com.taylor.spooklit

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.AlertRed
import com.taylor.spooklit.ui.theme.Background
import com.taylor.spooklit.ui.theme.InfoCyan
import com.taylor.spooklit.ui.theme.MatrixGreen
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.Secondary
import com.taylor.spooklit.ui.theme.SpookButton
import com.taylor.spooklit.ui.theme.SpookCard
import com.taylor.spooklit.ui.theme.TerminalSurface
import com.taylor.spooklit.ui.theme.WarningAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * SPOOKLIT - leitura cross-device (Arch + Poco) via Hub.
 *
 * Modelo: uma FICHA por livro (`SpookLitClient.Ficha`), identidade = SHA-256
 * do conteudo. O relay guarda o ponteiro global `retomar` (last-write-wins por
 * `em`) e o arquivo content-addressed em `gdrive:SPOOK/reading/arquivos`.
 *
 * Regras que evitam os bugs antigos:
 *  - abrir livro NAO reenvia posicao (origem "restaurado" / sync desligado);
 *  - virar pagina (inclusive VOLTAR) reenvia com `em` novo -> sincroniza;
 *  - "feito" e "excluir" viajam como LWW/tombstone, nao como lista inteira;
 *  - se o outro aparelho virar a pagina com o livro aberto aqui, este pula
 *    junto (auto-follow) sem reemitir posicao — evita ping-pong.
 */
private enum class TelaAux { NENHUMA, ESTATISTICAS, VOCABULARIO, CITACOES }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelaLeitor(
) {
    val context = LocalContext.current
    val escopo = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("spook_leitura_offline", Context.MODE_PRIVATE) }
    val dirLivros = remember {
        File(context.getExternalFilesDir(null), "SpookLit").apply { mkdirs() }
    }
    var ajustes by remember { mutableStateOf(AjustesLeitura.carregar(context)) }
    var metas by remember { mutableStateOf(BibliotecaStore.carregar(context)) }
    var auxiliar by remember { mutableStateOf(TelaAux.NENHUMA) }
    var livroDetalhe by remember { mutableStateOf<SpookLitClient.Ficha?>(null) }

    var fichas by remember { mutableStateOf<List<SpookLitClient.Ficha>>(emptyList()) }
    var locais by remember { mutableStateOf<Map<String, File>>(emptyMap()) }
    var baixando by remember { mutableStateOf<Set<String>>(emptySet()) }
    var carregando by remember { mutableStateOf(true) }
    var mensagem by remember { mutableStateOf("") }

    var aberto by remember { mutableStateOf<SpookLitClient.Ficha?>(null) }
    var arquivo by remember { mutableStateOf<File?>(null) }
    var paginaAtual by remember { mutableIntStateOf(0) }
    var totalPaginas by remember { mutableIntStateOf(0) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var percent by remember { mutableFloatStateOf(0f) }
    var emAbertura by remember { mutableStateOf(0L) }
    var paginaAbertura by remember { mutableIntStateOf(0) }
    var syncLigado by remember { mutableStateOf(false) }
    var ultimoEmEnviado by remember { mutableStateOf(0L) }
    var puxando by remember { mutableStateOf("") }
    var chip by remember { mutableStateOf<ChipRemoto?>(null) }

    // ─────────────────────── helpers ───────────────────────

    fun salvarLocal(bookId: String, pag: Int, off: Float, pct: Float, em: Long) {
        try {
            prefs.edit()
                .putInt("page_$bookId", pag)
                .putFloat("offset_$bookId", off)
                .putFloat("pct_$bookId", pct)
                .putLong("time_$bookId", em)
                .apply()
        } catch (_: Exception) {
        }
    }

    fun fichaLocal(bookId: String, titulo: String, ext: String, tamanho: Long): SpookLitClient.Ficha =
        SpookLitClient.Ficha(
            bookId = bookId,
            titulo = titulo,
            ext = ext,
            mimeType = when (ext) {
                "epub" -> "application/epub+zip"
                "txt" -> "text/plain"
                else -> "application/pdf"
            },
            tamanho = tamanho,
            noDrive = false
        )

    fun nomeDispositivo(dev: String): String = when {
        dev.contains("arch", ignoreCase = true) -> "Arch"
        dev.contains("poco", ignoreCase = true) -> "Poco X7"
        dev.isBlank() -> "this device"
        else -> dev
    }

    fun upsert(f: SpookLitClient.Ficha) {
        fichas = if (fichas.any { it.bookId == f.bookId }) {
            fichas.map { if (it.bookId == f.bookId) f else it }
        } else {
            listOf(f) + fichas
        }
    }

    fun atualizarMeta(bookId: String, transform: (MetaLivro) -> MetaLivro) {
        val atual = metas[bookId] ?: MetaLivro()
        val novo = transform(atual)
        val mapa = if (novo == MetaLivro()) metas - bookId else metas + (bookId to novo)
        metas = mapa
        BibliotecaStore.salvar(context, mapa)
    }

    fun aplicarFicha(f: SpookLitClient.Ficha, abertura: Boolean) {
        if (f.removido) {
            fichas = fichas.filterNot { it.bookId == f.bookId }
        } else {
            upsert(f)
        }
        val at = aberto ?: return
        if (at.bookId != f.bookId) return
        aberto = f

        val ret = f.retomar
        if (abertura) {
            if (ret.em > emAbertura && ret.page != paginaAtual) {
                paginaAtual = ret.page.coerceAtLeast(0)
                percent = ret.percent
                offsetY = ret.offsetY
                paginaAbertura = paginaAtual
                syncLigado = false
                mensagem = "Synced: p. ${paginaAtual + 1} (${nomeDispositivo(ret.device)})"
            }
            emAbertura = maxOf(emAbertura, ret.em)
            return
        }

        if (puxando == f.bookId) return
        if (ret.device.isNotBlank() && ret.device != SpookLitClient.DEVICE_ID &&
            ret.em > maxOf(emAbertura, ultimoEmEnviado)
        ) {
            // Auto-follow: o Arch virou a pagina -> este tambem vira.
            // syncLigado = false de proposito: pular por comando remoto NAO
            // deve carimbar posicao nova (senao os dois ficam se puxando).
            val alvo = ret.page.coerceAtLeast(0)
            if (alvo != paginaAtual) {
                paginaAtual = alvo
                percent = ret.percent
                offsetY = ret.offsetY
                syncLigado = false
                mensagem = "Following ${nomeDispositivo(ret.device)}: p. ${alvo + 1}"
            }
            emAbertura = maxOf(emAbertura, ret.em)
            chip = null
        } else if (ret.device == SpookLitClient.DEVICE_ID) {
            chip = null
        }
    }

    fun abrirArquivo(f: SpookLitClient.Ficha, arq: File) {
        aberto = f
        arquivo = arq
        val metaAtual = metas[f.bookId] ?: MetaLivro()
        if (metaAtual.status.isBlank() || metaAtual.status == "quero_ler") {
            atualizarMeta(f.bookId) { it.copy(status = "lendo") }
        }
        val ret = f.retomar
        val emPrefs = prefs.getLong("time_${f.bookId}", 0L)
        val pagPrefs = prefs.getInt("page_${f.bookId}", 0)
        val usarRemoto = ret.em > 0 && ret.em >= emPrefs
        paginaAtual = if (usarRemoto) ret.page.coerceAtLeast(0) else pagPrefs
        percent = if (usarRemoto) ret.percent else prefs.getFloat("pct_${f.bookId}", 0f)
        offsetY = 0f
        emAbertura = maxOf(ret.em, emPrefs)
        paginaAbertura = paginaAtual
        syncLigado = false
        chip = null
        val dev = if (usarRemoto) ret.device else SpookLitClient.DEVICE_ID
        mensagem = if (dev.isNotBlank() && dev != SpookLitClient.DEVICE_ID) {
            "Opening at p. ${paginaAtual + 1} (${nomeDispositivo(dev)})"
        } else {
            "Opening ${f.titulo.take(28)}..."
        }
        puxando = f.bookId
        escopo.launch {
            val remota = SpookLitClient.puxar(f.bookId)
            if (puxando == f.bookId) puxando = ""
            if (remota != null) aplicarFicha(remota, abertura = true)
        }
    }

    fun baixarFicha(f: SpookLitClient.Ficha, abrirDepois: Boolean) {
        if (f.bookId in baixando) return
        baixando = baixando + f.bookId
        escopo.launch {
            val destino = File(dirLivros, "${f.bookId}.${f.extSegura}")
            val ok = withContext(Dispatchers.IO) {
                SpookLitClient.baixar(context, f.bookId, destino)
            }
            baixando = baixando - f.bookId
            if (ok) {
                locais = locais + (f.bookId to destino)
                mensagem = "✓ ${f.titulo.take(28)} downloaded from Hub"
                if (abrirDepois) abrirArquivo(f, destino)
            } else {
                mensagem = "✕ Failed to download ${f.titulo.take(28)}"
            }
        }
    }

    fun baixarPendentes() {
        for (f in fichas) {
            if (f.removido || !f.noDrive) continue
            if (locais.containsKey(f.bookId)) continue
            if (f.bookId in baixando) continue
            baixarFicha(f, abrirDepois = false)
        }
    }

    fun abrirFicha(f: SpookLitClient.Ficha) {
        val arq = locais[f.bookId]
        if (arq != null && arq.exists()) {
            abrirArquivo(f, arq)
            return
        }
        if (f.noDrive) {
            mensagem = "Downloading ${f.titulo.take(28)}..."
            baixarFicha(f, abrirDepois = true)
        } else {
            mensagem = "File unavailable: reimport it with + OPEN FILE"
        }
    }

    fun navegar(nova: Int) {
        if (nova < 0 || nova == paginaAtual) return
        if (totalPaginas > 0 && nova >= totalPaginas) return
        paginaAtual = nova
        offsetY = 0f
        percent = if (totalPaginas > 0) (nova + 1f) / totalPaginas else percent
        syncLigado = true
    }

    fun fecharLivro() {
        val f = aberto
        if (f != null && paginaAtual != paginaAbertura) {
            // Captura os valores ANTES de zerar o estado: a coroutine lê as
            // variaveis depois do reset e mandava page=0 (bug do "volta pro
            // inicio" no outro aparelho).
            val em = System.currentTimeMillis()
            val pag = paginaAtual
            val off = offsetY
            val pct = percent
            ultimoEmEnviado = em
            salvarLocal(f.bookId, pag, off, pct, em)
            escopo.launch {
                SpookLitClient.atualizar(
                    f.bookId, pag, off, pct, em,
                    origem = "leitura", titulo = f.titulo, ext = f.ext, tamanho = f.tamanho
                )
            }
            mensagem = "${f.titulo.take(24)} · p. ${pag + 1}"
        }
        aberto = null
        arquivo = null
        chip = null
        puxando = ""
        paginaAtual = 0
        paginaAbertura = 0
        totalPaginas = 0
        percent = 0f
    }

    fun remover(f: SpookLitClient.Ficha) {
        fichas = fichas.filterNot { it.bookId == f.bookId }
        if (aberto?.bookId == f.bookId) fecharLivro()
        mensagem = "Removing ${f.titulo.take(28)}..."
        escopo.launch {
            val r = SpookLitClient.apagar(f.bookId)
            mensagem = if (r != null) {
                "Removed from list (the file stays in the Hub)"
            } else {
                "Removed here only (Hub offline)"
            }
        }
    }

    fun marcarFeito(f: SpookLitClient.Ficha, done: Boolean) {
        val atualizada = f.copy(done = done)
        upsert(atualizada)
        if (aberto?.bookId == f.bookId) aberto = atualizada
        EstatisticasStore.marcarConcluido(context, f.bookId, done)
        atualizarMeta(f.bookId) { m ->
            when {
                done -> m.copy(status = "lido")
                m.status == "lido" -> m.copy(status = "lendo")
                else -> m
            }
        }
        escopo.launch { SpookLitClient.marcarFeito(f.bookId, done) }
    }

    suspend fun varrerLocais() {
        val mapa = withContext(Dispatchers.IO) {
            val out = mutableMapOf<String, File>()
            dirLivros.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                val ext = f.extension.lowercase()
                if (ext !in setOf("pdf", "epub", "txt") || f.name.endsWith(".part")) return@forEach
                val base = f.nameWithoutExtension.lowercase()
                val jaHash = base.length == 64 && base.all { it in "0123456789abcdef" }
                if (jaHash) {
                    out[base] = f
                    return@forEach
                }
                // migra arquivos antigos (nome = titulo) para <bookId>.<ext>
                val id = try {
                    SpookLitClient.calcularBookIdSync(f)
                } catch (_: Exception) {
                    return@forEach
                }
                val destino = File(dirLivros, "$id.$ext")
                if (destino.exists() && destino.absolutePath != f.absolutePath) {
                    f.delete()
                } else if (!destino.exists()) {
                    f.renameTo(destino)
                }
                out[id] = if (destino.exists()) destino else f
            }
            out
        }
        locais = mapa
    }

    fun atualizarTudo() {
        escopo.launch {
            carregando = true
            varrerLocais()
            val lista = SpookLitClient.prateleira()
            if (lista != null) {
                // Publica no Hub os livros que so existem neste aparelho: a
                // estante do Hub e autoritativa, entao sem isso eles sumiriam
                // da lista (os arquivos ficariam orfaos no aparelho).
                val noHub = lista.map { it.bookId }.toSet()
                val pendentes = locais.filterKeys { it !in noHub }
                val novos = mutableListOf<SpookLitClient.Ficha>()
                for ((id, arquivo) in pendentes) {
                    mensagem = "Publishing local book ${id.take(8)}..."
                    val titulo = prefs.getString("titulo_$id", null) ?: "Local book ${id.take(8)}"
                    SpookLitClient.publicar(context, arquivo, id, titulo)?.let { novos += it }
                }
                fichas = (lista + novos).filterNot { it.removido }
                mensagem = "Shelf: ${fichas.size} book(s) on the Hub"
            } else {
                if (fichas.isEmpty()) {
                    fichas = locais.map { (id, f) ->
                        fichaLocal(
                            id,
                            prefs.getString("titulo_$id", null) ?: "Local book ${id.take(8)}",
                            f.extension.lowercase(),
                            f.length()
                        )
                    }
                }
                mensagem = "Hub offline (modo local)"
            }
            carregando = false
            baixarPendentes()
        }
    }

    fun importarUri(uri: Uri) {
        escopo.launch {
            mensagem = "Importing..."
            val ext = withContext(Dispatchers.IO) {
                obterNomeArquivo(context, uri).substringAfterLast('.', "").lowercase()
            }.ifBlank { "pdf" }
            if (ext !in setOf("pdf", "epub", "txt")) {
                mensagem = "Unsupported format: $ext"
                return@launch
            }
            val temp = File(dirLivros, "import_${System.currentTimeMillis()}.$ext")
            val ok = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { entrada ->
                        temp.outputStream().use { saida -> entrada.copyTo(saida, 256 * 1024) }
                    }
                    temp.exists() && temp.length() > 0
                } catch (_: Exception) {
                    false
                }
            }
            if (!ok) {
                temp.delete()
                mensagem = "✕ Could not read the file"
                return@launch
            }
            val bookId = withContext(Dispatchers.IO) { SpookLitClient.calcularBookIdSync(temp) }
            val destino = File(dirLivros, "$bookId.$ext")
            withContext(Dispatchers.IO) {
                if (destino.exists()) {
                    temp.delete()
                } else {
                    destino.delete()
                    if (!temp.renameTo(destino)) temp.copyTo(destino, overwrite = true)
                    temp.delete()
                }
            }
            val titulo = withContext(Dispatchers.IO) {
                obterNomeArquivo(context, uri).substringBeforeLast('.').ifBlank { "Book" }
            }
            locais = locais + (bookId to destino)
            prefs.edit().putString("titulo_$bookId", titulo).apply()
            val base = fichas.firstOrNull { it.bookId == bookId }
                ?: fichaLocal(bookId, titulo, ext, destino.length())
            val limpa = base.copy(
                removido = false,
                titulo = base.titulo.ifBlank { titulo },
                ext = ext
            )
            upsert(limpa)
            abrirArquivo(limpa, destino)
            mensagem = "Publishing to Drive..."
            val remota = SpookLitClient.publicar(context, destino, bookId, titulo)
            if (remota != null) {
                upsert(remota)
                mensagem = "✓ ${titulo.take(28)} no Hub (p. ${remota.retomar.page + 1})"
            } else {
                mensagem = "Salvo aqui; publicar no Hub falhou (offline)"
            }
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { importarUri(it) }
    }

    // ─────────────────────── ciclo de vida ───────────────────────

    // Voltar do sistema fecha o livro (salvando a posicao) em vez de sair do
    // app sem carimbar nada.
    BackHandler(enabled = aberto != null) { fecharLivro() }

    LaunchedEffect(Unit) {
        SpookLitClient.configurar(context, ConfiguracaoServidor.obterHubUrl(context))
        SpookLitClient.onPrateleira = { lista ->
            fichas = lista.filterNot { it.removido }
            baixarPendentes()
        }
        SpookLitClient.onFicha = { f -> aplicarFicha(f, abertura = false) }

        var tentativas = 0
        while (!SpookLitClient.registrarHandlers() && tentativas < 40) {
            delay(500)
            tentativas++
        }
        atualizarTudo()
    }

    // Sincroniza organizacao/notas/estudo/vocabulario com o Hub (LWW por mtime),
    // o mesmo esquema do desktop. Assim editar/apagar/nota vale nos dois aparelhos.
    LaunchedEffect(Unit) {
        val remotos = mutableMapOf<Pair<String, String>, Long>()
        SpookLitClient.onDocs = { docs ->
            for (d in docs) {
                val chave = d.tipo to d.chave
                if (d.em > (remotos[chave] ?: 0L)) remotos[chave] = d.em
            }
            var aplicou = false
            for (d in docs) {
                if (DocsSync.aplicar(context.applicationContext, d)) aplicou = true
            }
            if (aplicou) {
                metas = BibliotecaStore.carregar(context)
            }
            for (d in DocsSync.coletar(context.applicationContext)) {
                val chave = d.tipo to d.chave
                if (d.em > (remotos[chave] ?: 0L)) {
                    remotos[chave] = d.em
                    SpookLitClient.enviarDoc(d)
                }
            }
        }
        while (true) {
            SpookLitClient.pedirDocs()
            delay(10_000)
        }
    }

    // Envia a posicao 1,2 s depois da ULTIMA virada de pagina. `syncLigado` fica
    // falso quando a pagina mudou por restauracao/abertura -> nunca sobrescreve
    // a posicao de quem esta lendo no outro aparelho.
    LaunchedEffect(paginaAtual, offsetY) {
        if (!syncLigado) return@LaunchedEffect
        delay(1200)
        val f = aberto ?: return@LaunchedEffect
        val em = System.currentTimeMillis()
        ultimoEmEnviado = em
        salvarLocal(f.bookId, paginaAtual, offsetY, percent, em)
        syncLigado = false
        SpookLitClient.atualizar(
            f.bookId, paginaAtual, offsetY, percent, em,
            origem = "leitura", titulo = f.titulo, ext = f.ext, tamanho = f.tamanho
        )
    }

    LaunchedEffect(totalPaginas) {
        if (totalPaginas > 0 && paginaAtual >= totalPaginas) {
            paginaAtual = totalPaginas - 1
            syncLigado = false
        }
    }

    // Chegou ao fim do livro (>= 99%): marca como lido (local + Hub) e conta
    // nas estatisticas do ano.
    LaunchedEffect(percent, aberto?.bookId) {
        val f = aberto ?: return@LaunchedEffect
        if (percent >= 0.995f && !f.done) {
            marcarFeito(f, true)
        }
    }

    // O socket do app morre calado quando a MIUI congela o processo; enquanto
    // um livro esta aberto, consulta a ficha no relay por HTTP para o chip
    // "ARCH p.N" continuar aparecendo mesmo sem push.
    LaunchedEffect(aberto?.bookId) {
        val id = aberto?.bookId ?: return@LaunchedEffect
        while (true) {
            delay(15_000)
            if (aberto?.bookId != id) break
            val remota = SpookLitClient.puxar(id) ?: continue
            aplicarFicha(remota, abertura = false)
        }
    }

    // ─────────────────────── UI ───────────────────────

    BackHandler(enabled = auxiliar != TelaAux.NENHUMA) { auxiliar = TelaAux.NENHUMA }
    when (auxiliar) {
        TelaAux.ESTATISTICAS -> {
            TelaEstatisticas(onVoltar = { auxiliar = TelaAux.NENHUMA })
            return
        }
        TelaAux.VOCABULARIO -> {
            TelaVocabulario(onVoltar = { auxiliar = TelaAux.NENHUMA })
            return
        }
        TelaAux.CITACOES -> {
            TelaCitacoes(fichas = fichas, onVoltar = { auxiliar = TelaAux.NENHUMA })
            return
        }
        TelaAux.NENHUMA -> {}
    }

    val detalhe = livroDetalhe
    if (detalhe != null) {
        SheetLivro(
            ficha = detalhe,
            metaInicial = metas[detalhe.bookId] ?: MetaLivro(),
            todasEstantes = BibliotecaStore.todasEstantes(metas),
            todasTags = BibliotecaStore.todasTags(metas),
            onSalvar = { nova -> atualizarMeta(detalhe.bookId) { nova } },
            onFechar = { livroDetalhe = null }
        )
    }

    val fichaAberta = aberto
    val arquivoAberto = arquivo
    if (fichaAberta == null || arquivoAberto == null) {
        TelaBiblioteca(
            fichas = fichas,
            metas = metas,
            locais = locais,
            baixando = baixando,
            carregando = carregando,
            mensagemStatus = mensagem,
            prefs = prefs,
            onAbrir = { f -> abrirFicha(f) },
            onBaixar = { f -> baixarFicha(f, abrirDepois = false) },
            onImportar = { filePickerLauncher.launch(arrayOf("application/pdf", "application/epub+zip", "text/plain")) },
            onAtualizar = { atualizarTudo() },
            onRemover = { f -> remover(f) },
            onToggleDone = { f, done -> marcarFeito(f, done) },
            onDetalhes = { f -> livroDetalhe = f },
            onEstatisticas = { auxiliar = TelaAux.ESTATISTICAS },
            onVocabulario = { auxiliar = TelaAux.VOCABULARIO },
            onCitacoes = { auxiliar = TelaAux.CITACOES },
        )
        return
    }

    val aoMudarAjustes: (AjustesLeitura) -> Unit = {
        ajustes = it
        it.salvar(context)
    }

    if (fichaAberta.ehPdf) {
        LeitorPdf(
            titulo = fichaAberta.titulo,
            bookId = fichaAberta.bookId,
            arquivo = arquivoAberto,
            paginaAtual = paginaAtual,
            totalPaginas = totalPaginas,
            percent = percent,
            mensagemStatus = mensagem,
            chip = chip,
            ajustes = ajustes,
            onAjustes = aoMudarAjustes,
            onNavegar = { nova -> navegar(nova) },
            onIrParaPagina = { nova -> navegar(nova) },
            onIrParaChip = {
                val c = chip
                if (c != null) {
                    paginaAtual = c.page
                    offsetY = 0f
                    percent = if (totalPaginas > 0) (c.page + 1f) / totalPaginas else percent
                    syncLigado = true
                    chip = null
                }
            },
            onFechar = { fecharLivro() },
            onVoltar = { fecharLivro() },
            onTotalPaginas = { totalPaginas = it }
        )
    } else {
        LeitorTexto(
            titulo = fichaAberta.titulo,
            arquivo = arquivoAberto,
            bookId = fichaAberta.bookId,
            ext = fichaAberta.extSegura,
            ajustes = ajustes,
            onAjustes = aoMudarAjustes,
            paginaAtual = paginaAtual,
            offsetY = offsetY,
            percent = percent,
            mensagemStatus = mensagem,
            onProgresso = { cap, off, pct ->
                paginaAtual = cap
                offsetY = off
                percent = pct
                syncLigado = true
            },
            onFechar = { fecharLivro() }
        )
    }
}

// ============================ BIBLIOTECA ============================

@Composable
fun TelaBiblioteca(
    fichas: List<SpookLitClient.Ficha>,
    metas: Map<String, MetaLivro>,
    locais: Map<String, File>,
    baixando: Set<String>,
    carregando: Boolean,
    mensagemStatus: String,
    prefs: SharedPreferences,
    onAbrir: (SpookLitClient.Ficha) -> Unit,
    onBaixar: (SpookLitClient.Ficha) -> Unit,
    onImportar: () -> Unit,
    onAtualizar: () -> Unit,
    onRemover: (SpookLitClient.Ficha) -> Unit,
    onToggleDone: (SpookLitClient.Ficha, Boolean) -> Unit,
    onDetalhes: (SpookLitClient.Ficha) -> Unit,
    onEstatisticas: () -> Unit,
    onVocabulario: () -> Unit,
    onCitacoes: () -> Unit,
) {
    var filtro by remember { mutableStateOf("") }
    val visiveis = fichas.filter { f ->
        val m = metas[f.bookId] ?: MetaLivro()
        when {
            filtro.isBlank() -> true
            filtro.startsWith("status:") -> m.status == filtro.removePrefix("status:")
            filtro.startsWith("estante:") -> m.estantes.any { it.equals(filtro.removePrefix("estante:"), true) }
            filtro.startsWith("tag:") -> m.tags.any { it.equals(filtro.removePrefix("tag:"), true) }
            else -> true
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
    ) {
        LazyColumn(
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(
                                "SPOOKLIT",
                                style = androidx.compose.material3.MaterialTheme.typography.titleMedium.copy(
                                    color = Primary,
                                    fontFamily = MonoFont,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                            )
                            Text(
                                "HUB · CROSS-DEVICE",
                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                                    color = MatrixGreen,
                                    fontFamily = MonoFont,
                                    fontSize = 10.sp
                                )
                            )
                        }
                    }
                    Row {
                        IconButton(onClick = onAtualizar) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = MatrixGreen)
                        }
                    }
                }
            }

            if (mensagemStatus.isNotBlank()) {
                item {
                    Text(
                        "> $mensagemStatus",
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall.copy(
                            color = WarningAmber,
                            fontFamily = MonoFont
                        )
                    )
                }
            }

            item {
                Button(
                    onClick = onImportar,
                    modifier = Modifier.fillMaxWidth(),
                    shape = SpookButton,
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "+ OPEN FILE",
                            style = androidx.compose.material3.MaterialTheme.typography.labelMedium.copy(
                                color = Color.Black,
                                fontFamily = MonoFont,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChipAcao("STATISTICS") { onEstatisticas() }
                    ChipAcao("VOCABULARY") { onVocabulario() }
                    ChipAcao("QUOTES") { onCitacoes() }
                }
            }

            if (fichas.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ChipAcao("ALL", selecionado = filtro.isBlank()) { filtro = "" }
                        STATUS_LIVRO.forEach { (codigo, rotulo) ->
                            ChipAcao(
                                rotulo,
                                selecionado = filtro == "status:$codigo",
                                corSelecionado = corStatus(codigo)
                            ) {
                                filtro = if (filtro == "status:$codigo") "" else "status:$codigo"
                            }
                        }
                        BibliotecaStore.todasEstantes(metas).forEach { nome ->
                            ChipAcao("@$nome", selecionado = filtro == "estante:$nome") {
                                filtro = if (filtro == "estante:$nome") "" else "estante:$nome"
                            }
                        }
                        BibliotecaStore.todasTags(metas).forEach { nome ->
                            ChipAcao("#$nome", selecionado = filtro == "tag:$nome") {
                                filtro = if (filtro == "tag:$nome") "" else "tag:$nome"
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "YOUR BOOKS (${visiveis.size})",
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                        color = Color(0xFF8A8F98),
                        fontFamily = MonoFont,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            if (carregando && fichas.isEmpty()) {
                item {
                    Text(
                        "Loading...",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium.copy(
                            color = Color.Gray,
                            fontFamily = MonoFont
                        )
                    )
                }
            } else if (fichas.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        colors = CardDefaults.cardColors(containerColor = TerminalSurface),
                        shape = SpookCard,
                        border = BorderStroke(1.dp, Color(0xFF1E2A35))
                    ) {
                        Column(
                            Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Filled.PictureAsPdf,
                                contentDescription = null,
                                tint = MatrixGreen,
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "No books in your reading list",
                                style = androidx.compose.material3.MaterialTheme.typography.titleSmall.copy(
                                    color = Color.White,
                                    fontFamily = MonoFont
                                )
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Import PDF, EPUB or TXT: with the Hub configured,\nthe book shows up on your other devices by itself.",
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall.copy(
                                    color = Color.Gray,
                                    fontFamily = MonoFont
                                )
                            )
                        }
                    }
                }
            } else if (visiveis.isEmpty()) {
                item {
                    Text(
                        "No books with this filter.",
                        color = Color.Gray,
                        fontFamily = MonoFont,
                        fontSize = 12.sp
                    )
                }
            } else {
                items(visiveis, key = { it.bookId }) { f ->
                    val ret = f.retomar
                    val emPrefs = prefs.getLong("time_${f.bookId}", 0L)
                    val pagPrefs = prefs.getInt("page_${f.bookId}", -1)
                    val usarPrefs = emPrefs > ret.em && pagPrefs >= 0
                    val pagina = if (usarPrefs) pagPrefs else ret.page
                    val pct = if (usarPrefs) prefs.getFloat("pct_${f.bookId}", 0f) else ret.percent
                    val dev = if (usarPrefs) SpookLitClient.DEVICE_ID else ret.device
                    val temArquivo = locais.containsKey(f.bookId)
                    val baixandoAgora = f.bookId in baixando
                    val meta = metas[f.bookId] ?: MetaLivro()

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAbrir(f) },
                        colors = CardDefaults.cardColors(containerColor = TerminalSurface),
                        shape = SpookCard,
                        border = BorderStroke(1.dp, Color(0xFF1E2A35))
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = if (f.ehPdf) Icons.Filled.PictureAsPdf else Icons.Filled.Book,
                                    contentDescription = f.ext,
                                    tint = if (f.ehPdf) WarningAmber else MatrixGreen,
                                    modifier = Modifier.size(28.dp)
                                )
                                Column {
                                    Text(
                                        f.titulo.ifBlank { "(untitled)" },
                                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium.copy(
                                            color = Color.White,
                                            fontFamily = MonoFont,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (meta.status.isNotBlank()) {
                                            Text(
                                                rotuloStatus(meta.status).uppercase(),
                                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                                                    color = corStatus(meta.status),
                                                    fontFamily = MonoFont,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 9.sp
                                                )
                                            )
                                        }
                                        if (meta.avaliacao > 0) {
                                            Text(
                                                "★".repeat(meta.avaliacao),
                                                color = WarningAmber,
                                                fontFamily = MonoFont,
                                                fontSize = 9.sp
                                            )
                                        }
                                        Text(
                                            formatarTamanho(f.tamanho),
                                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                                                color = Color.Gray,
                                                fontFamily = MonoFont
                                            )
                                        )
                                        if (ret.em > 0L || pagPrefs >= 0) {
                                            val tagDev = when {
                                                dev.contains("arch", ignoreCase = true) -> " • ARCH"
                                                dev.contains("poco", ignoreCase = true) -> " • POCO"
                                                else -> ""
                                            }
                                            Text(
                                                "• Page ${pagina + 1} (${(pct * 100).toInt()}%)$tagDev",
                                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                                                    color = MatrixGreen,
                                                    fontFamily = MonoFont,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            )
                                        }
                                    }
                                    val etiquetas = meta.estantes.map { "@$it" } + meta.tags.map { "#$it" }
                                    if (etiquetas.isNotEmpty()) {
                                        Text(
                                            etiquetas.joinToString(" "),
                                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                                                color = InfoCyan,
                                                fontFamily = MonoFont,
                                                fontSize = 9.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                when {
                                    baixandoAgora -> CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = InfoCyan,
                                        strokeWidth = 2.dp
                                    )
                                    !temArquivo && f.noDrive -> IconButton(onClick = { onBaixar(f) }) {
                                        Icon(
                                            Icons.Filled.CloudDownload,
                                            contentDescription = "Download",
                                            tint = InfoCyan,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    !temArquivo && !f.noDrive -> Icon(
                                        Icons.Filled.CloudOff,
                                        contentDescription = "No file",
                                        tint = Color.DarkGray,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                IconButton(onClick = { onDetalhes(f) }) {
                                    Icon(
                                        Icons.Filled.Edit,
                                        contentDescription = "Organize book",
                                        tint = Primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                Checkbox(
                                    checked = f.done,
                                    onCheckedChange = { novo -> onToggleDone(f, novo) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = MatrixGreen,
                                        uncheckedColor = Color.Gray
                                    )
                                )

                                IconButton(onClick = { onRemover(f) }) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "Remove from list",
                                        tint = AlertRed,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(80.dp))
            }
        }
    }
}

// ============================ PDF READER ============================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeitorPdf(
    titulo: String,
    bookId: String,
    arquivo: File,
    paginaAtual: Int,
    totalPaginas: Int,
    percent: Float,
    mensagemStatus: String,
    chip: ChipRemoto?,
    ajustes: AjustesLeitura,
    onAjustes: (AjustesLeitura) -> Unit,
    onNavegar: (Int) -> Unit,
    onIrParaPagina: (Int) -> Unit,
    onIrParaChip: () -> Unit,
    onFechar: () -> Unit,
    onVoltar: () -> Unit,
    onTotalPaginas: (Int) -> Unit
) {
    val context = LocalContext.current
    var pdfRenderer by remember { mutableStateOf<android.graphics.pdf.PdfRenderer?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var mostrarAjustes by remember { mutableStateOf(false) }
    var notas by remember(arquivo) { mutableStateOf(DestaquesStore.carregar(context, bookId)) }
    var notaEditando by remember { mutableStateOf(false) }
    var textoNota by remember { mutableStateOf("") }
    val notaDaPagina = notas.firstOrNull { it.capitulo == paginaAtual && it.ehNotaDePagina }
    var mostrarNotas by remember { mutableStateOf(false) }
    var avisoNotas by remember { mutableStateOf("") }
    val segundosSessao = RegistrarSessaoLeitura(bookId, percent, totalPaginas)
    var showJumpDialog by remember { mutableStateOf(false) }
    var inputPagina by remember { mutableStateOf("") }
    var scale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var barrasVisiveis by remember { mutableStateOf(true) }
    var mostrarBusca by remember { mutableStateOf(false) }
    var termoBusca by remember { mutableStateOf("") }
    var achadosBusca by remember { mutableStateOf<List<SpookLitClient.AchadoBusca>>(emptyList()) }
    var buscando by remember { mutableStateOf(false) }
    val escopoBusca = rememberCoroutineScope()

    val invertFilter = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }
    val sepiaFilter = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    0.393f, 0.769f, 0.189f, 0f, 0f,
                    0.349f, 0.686f, 0.168f, 0f, 0f,
                    0.272f, 0.534f, 0.131f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }
    val filtroPagina = when (ajustes.tema) {
        TemaLeitura.ESCURO -> invertFilter
        TemaLeitura.SEPIA -> sepiaFilter
        TemaLeitura.CLARO -> null
    }

    LaunchedEffect(arquivo, paginaAtual) {
        pdfRenderer?.close()
        pdfRenderer = null
        bitmap = null
        scale = 1f
        panX = 0f
        panY = 0f

        try {
            val fd = ParcelFileDescriptor.open(arquivo, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = android.graphics.pdf.PdfRenderer(fd)
            pdfRenderer = renderer
            onTotalPaginas(renderer.pageCount)

            val idx = paginaAtual.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
            if (renderer.pageCount > 0) {
                val page = renderer.openPage(idx)
                val renderScale = 2.0f
                val bmp = Bitmap.createBitmap(
                    (page.width * renderScale).toInt(),
                    (page.height * renderScale).toInt(),
                    Bitmap.Config.ARGB_8888
                )
                page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                bitmap = bmp
            }
        } catch (_: Exception) {
            onTotalPaginas(0)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pdfRenderer?.close()
            pdfRenderer = null
        }
    }

    if (notaEditando) {
        AlertDialog(
            onDismissRequest = { notaEditando = false },
            title = {
                Text(
                    "PAGE NOTE ${paginaAtual + 1}",
                    color = Primary,
                    fontFamily = MonoFont
                )
            },
            text = {
                OutlinedTextField(
                    value = textoNota,
                    onValueChange = { textoNota = it },
                    label = { Text("Note") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val outras = notas.filterNot { it.capitulo == paginaAtual && it.ehNotaDePagina }
                        val nova = if (textoNota.isBlank()) {
                            outras
                        } else {
                            outras + Destaque(
                                capitulo = paginaAtual,
                                inicio = 0,
                                fim = 0,
                                texto = "",
                                nota = textoNota.trim()
                            )
                        }
                        notas = nova
                        DestaquesStore.salvar(context, bookId, nova)
                        notaEditando = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) {
                    Text("SAVE", fontFamily = MonoFont, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Button(
                    onClick = { notaEditando = false },
                    colors = ButtonDefaults.buttonColors(containerColor = TerminalSurface, contentColor = Color.Gray)
                ) {
                    Text("CANCEL", fontFamily = MonoFont)
                }
            },
            containerColor = TerminalSurface
        )
    }

    if (mostrarBusca) {
        AlertDialog(
            onDismissRequest = { mostrarBusca = false },
            title = {
                Text(
                    "SEARCH IN BOOK",
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium.copy(
                        color = Primary, fontFamily = MonoFont
                    )
                )
            },
            text = {
                Column {
                    OutlinedTextField(
                        value = termoBusca,
                        onValueChange = { termoBusca = it },
                        singleLine = true,
                        placeholder = { Text("word or passage") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Primary,
                            unfocusedBorderColor = Color(0xFF1E2A35),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    Spacer(Modifier.height(8.dp))
                    when {
                        buscando -> Text(
                            "Searching the Hub...",
                            color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp
                        )
                        achadosBusca.isNotEmpty() -> Column(
                            Modifier
                                .heightIn(max = 260.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            achadosBusca.forEach { a ->
                                TextButton(onClick = {
                                    onIrParaPagina(a.page)
                                    mostrarBusca = false
                                }) {
                                    Text(
                                        "p.${a.page + 1}: ${a.trecho}",
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        fontFamily = MonoFont,
                                        fontSize = 11.sp,
                                        color = Primary
                                    )
                                }
                            }
                        }
                        termoBusca.isNotBlank() -> Text(
                            "No results.",
                            color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        escopoBusca.launch {
                            buscando = true
                            achadosBusca = SpookLitClient.buscarNoLivro(bookId, termoBusca) ?: emptyList()
                            buscando = false
                        }
                    },
                    enabled = termoBusca.isNotBlank() && !buscando
                ) {
                    Text("SEARCH", fontFamily = MonoFont)
                }
            },
            dismissButton = {
                TextButton(onClick = { mostrarBusca = false }) {
                    Text("CLOSE", fontFamily = MonoFont)
                }
            }
        )
    }

    if (showJumpDialog) {
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            title = {
                Text(
                    "GO TO PAGE",
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium.copy(
                        color = Primary,
                        fontFamily = MonoFont
                    )
                )
            },
            text = {
                Column {
                    Text(
                        "Enter a number between 1 and $totalPaginas:",
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall.copy(
                            color = Color.LightGray,
                            fontFamily = MonoFont
                        )
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = inputPagina,
                        onValueChange = { inputPagina = it.filter { c -> c.isDigit() } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Primary,
                            unfocusedBorderColor = Color(0xFF1E2A35),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val p = inputPagina.toIntOrNull()
                        if (p != null && p in 1..totalPaginas) {
                            onIrParaPagina(p - 1)
                        }
                        showJumpDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) {
                    Text("GO", fontFamily = MonoFont, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Button(
                    onClick = { showJumpDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = TerminalSurface, contentColor = Color.Gray)
                ) {
                    Text("CANCEL", fontFamily = MonoFont)
                }
            },
            containerColor = TerminalSurface
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
    ) {
        AnimatedVisibility(visible = barrasVisiveis) {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = titulo,
                            style = androidx.compose.material3.MaterialTheme.typography.titleSmall.copy(
                                color = Color.White,
                                fontFamily = MonoFont
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${paginaAtual + 1} / $totalPaginas · ⏱ ${formatarDuracao(segundosSessao.toLong())}",
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                                color = Primary,
                                fontFamily = MonoFont,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.clickable {
                                inputPagina = (paginaAtual + 1).toString()
                                showJumpDialog = true
                            }
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onFechar) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Close", tint = Primary)
                    }
                },
                actions = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconeAcao(Icons.Filled.Search, "Search in book", tint = Secondary) {
                            mostrarBusca = true
                        }
                        IconeAcao(
                            Icons.Filled.Bookmark,
                            "Page note",
                            tint = if (notaDaPagina != null) WarningAmber else Primary
                        ) {
                            textoNota = notaDaPagina?.nota.orEmpty()
                            notaEditando = true
                        }
                        IconeAcao(Icons.Filled.FormatQuote, "PDF notes and export") {
                            avisoNotas = ""
                            mostrarNotas = true
                        }
                        IconeAcao(Icons.Filled.Settings, "Reading settings", tint = MatrixGreen) {
                            mostrarAjustes = true
                        }
                        IconeAcao(Icons.Filled.FormatListNumbered, "Jump Page") {
                            inputPagina = (paginaAtual + 1).toString()
                            showJumpDialog = true
                        }
                        IconeAcao(
                            if (scale > 1f) Icons.Filled.ZoomOut else Icons.Filled.ZoomIn,
                            "Zoom",
                            tint = MatrixGreen
                        ) {
                            scale = if (scale > 1f) 1f else 1.6f
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = TerminalSurface, titleContentColor = Primary)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(ajustes.tema.corFundo())
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 4f)
                        if (scale > 1f) {
                            panX += pan.x
                            panY += pan.y
                        } else {
                            panX = 0f
                            panY = 0f
                        }
                    }
                }
        ) {
            bitmap?.let { bmp ->
                val imageBitmap: ImageBitmap = bmp.asImageBitmap()
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "Page ${paginaAtual + 1}",
                    contentScale = ContentScale.Fit,
                    colorFilter = filtroPagina,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = panX,
                            translationY = panY
                        )
                )
            }

            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(0.25f)
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onNavegar(paginaAtual - 1) }
                )
                Box(
                    modifier = Modifier
                        .weight(0.5f)
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { barrasVisiveis = !barrasVisiveis }
                )
                Box(
                    modifier = Modifier
                        .weight(0.25f)
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onNavegar(paginaAtual + 1) }
                )
            }
        }

        AnimatedVisibility(visible = barrasVisiveis) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TerminalSurface)
            ) {
                // Outro aparelho virou a pagina neste livro: oferece IR, nao pula.
                chip?.let { c ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0E2833))
                            .clickable { onIrParaChip() }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.CloudDownload,
                            contentDescription = null,
                            tint = InfoCyan,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${c.tag} p.${c.page + 1}",
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                                color = InfoCyan,
                                fontFamily = MonoFont,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "· IR",
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                                color = MatrixGreen,
                                fontFamily = MonoFont,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                LinearProgressIndicator(
                    progress = { percent.coerceIn(0f, 1f) },
                    color = MatrixGreen,
                    trackColor = Color(0xFF1E2A35),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { onNavegar(paginaAtual - 1) }, enabled = paginaAtual > 0) {
                        Icon(
                            Icons.Filled.Undo,
                            contentDescription = "Previous Page",
                            tint = if (paginaAtual > 0) MatrixGreen else Color.DarkGray
                        )
                    }

                    Text(
                        "${paginaAtual + 1} of $totalPaginas (${(percent * 100).toInt()}%)",
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall.copy(
                            color = Primary,
                            fontFamily = MonoFont,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = Modifier.clickable {
                            inputPagina = (paginaAtual + 1).toString()
                            showJumpDialog = true
                        }
                    )

                    IconButton(
                        onClick = { onNavegar(paginaAtual + 1) },
                        enabled = totalPaginas <= 0 || paginaAtual < totalPaginas - 1
                    ) {
                        Icon(
                            Icons.Filled.Redo,
                            contentDescription = "Next Page",
                            tint = if (totalPaginas <= 0 || paginaAtual < totalPaginas - 1) MatrixGreen else Color.DarkGray
                        )
                    }
                }

                if (mensagemStatus.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF080C10))
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Text(
                            "> $mensagemStatus",
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(
                                color = WarningAmber,
                                fontFamily = MonoFont,
                                fontSize = 10.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (mostrarAjustes) {
        AjustesLeituraSheet(
            ajustes = ajustes,
            onAjustes = onAjustes,
            onFechar = { mostrarAjustes = false }
        )
    }

    if (mostrarNotas) {
        ModalBottomSheet(
            onDismissRequest = {
                mostrarNotas = false
                avisoNotas = ""
            },
            containerColor = TerminalSurface
        ) {
            Text(
                "PDF NOTES (${notas.size})",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = Primary,
                fontFamily = MonoFont,
                fontWeight = FontWeight.Bold
            )
            if (notas.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChipAcao("EXPORTAR .MD") {
                        val md = ExportarMarkdown.gerar(
                            titulo = titulo,
                            capituloEhPagina = true,
                            tituloUnidade = { null },
                            destaques = notas
                        )
                        val nome = ExportarMarkdown.nomeArquivo(titulo)
                        val caminho = ExportarAndroid.salvarEmDownloads(context, nome, md)
                        avisoNotas = if (caminho != null) "✓ Saved to $caminho" else "Could not save to Downloads"
                    }
                    ChipAcao("COMPARTILHAR") {
                        val md = ExportarMarkdown.gerar(
                            titulo = titulo,
                            capituloEhPagina = true,
                            tituloUnidade = { null },
                            destaques = notas
                        )
                        ExportarAndroid.compartilhar(context, "Notes - $titulo", md)
                    }
                }
            }
            if (avisoNotas.isNotBlank()) {
                Text(
                    avisoNotas,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    color = MatrixGreen,
                    fontFamily = MonoFont,
                    fontSize = 11.sp
                )
            }
            if (notas.isEmpty()) {
                Text(
                    "No notes yet. Tap the marker in the top bar to annotate the current page.",
                    modifier = Modifier.padding(20.dp),
                    color = OnSurfaceVariant,
                    fontFamily = MonoFont,
                    fontSize = 12.sp
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth().padding(bottom = 32.dp)) {
                    items(notas.sortedWith(compareBy({ it.capitulo }, { it.criadoEm })), key = { it.id }) { d ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        onIrParaPagina(d.capitulo)
                                        mostrarNotas = false
                                    }
                            ) {
                                Text(
                                    "Page ${d.capitulo + 1}",
                                    color = Primary,
                                    fontFamily = MonoFont,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                                Text(
                                    d.nota,
                                    color = Color.White,
                                    fontFamily = MonoFont,
                                    fontSize = 12.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = {
                                val nova = notas.filterNot { it.id == d.id }
                                notas = nova
                                DestaquesStore.salvar(context, bookId, nova)
                            }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete note", tint = AlertRed)
                            }
                        }
                    }
                }
            }
        }
    }

}

// ============================ helpers ============================

private fun formatarTamanho(bytes: Long): String {
    return when {
        bytes >= 1_000_000_000 -> "${(bytes / 1_000_000_000.0).toString().take(4)} GB"
        bytes >= 1_000_000 -> "${(bytes / 1_000_000.0).toString().take(4)} MB"
        bytes >= 1_000 -> "${(bytes / 1_000.0).toString().take(4)} KB"
        else -> "$bytes B"
    }
}
