package com.taylor.spooklit

import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import android.text.Html
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Subject
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.taylor.spooklit.ui.theme.Background
import com.taylor.spooklit.ui.theme.MatrixGreen
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.TerminalSurface
import com.taylor.spooklit.ui.theme.WarningAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class Capitulo(val titulo: String, val base: Spanned)

private data class ParBusca(
    val capitulo: Int,
    val offset: Int,
    val tamanho: Int,
    val trecho: String
)

private enum class PainelLeitor { NENHUM, TOC, BUSCA, DESTAQUES, AJUSTES, ESTUDO }

/**
 * Leitor de texto do SpookLit: EPUB e TXT.
 *
 * - ajustes de fonte/tamanho/espaçamento/tema
 * - sumario, busca no livro e destaques/anotações (salvos localmente)
 * - progresso sincronizado como capitulo + fracao rolada + percentual
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeitorTexto(
    titulo: String,
    arquivo: File,
    bookId: String,
    ext: String,
    ajustes: AjustesLeitura,
    onAjustes: (AjustesLeitura) -> Unit,
    paginaAtual: Int,
    offsetY: Float,
    percent: Float,
    mensagemStatus: String,
    onProgresso: (Int, Float, Float) -> Unit,
    onFechar: () -> Unit
) {
    val context = LocalContext.current
    val escopo = rememberCoroutineScope()
    val scroll = rememberScrollState()

    var capitulos by remember(arquivo) { mutableStateOf<List<Capitulo>?>(null) }
    var erro by remember(arquivo) { mutableStateOf("") }
    var capitulo by remember(arquivo) { mutableIntStateOf(paginaAtual.coerceAtLeast(0)) }
    var destaques by remember(arquivo) { mutableStateOf(DestaquesStore.carregar(context, bookId)) }
    var painel by remember { mutableStateOf(PainelLeitor.NENHUM) }

    var consulta by remember { mutableStateOf("") }
    var resultados by remember { mutableStateOf<List<ParBusca>>(emptyList()) }
    var matchAtual by remember { mutableStateOf<ParBusca?>(null) }

    var notaEditando by remember { mutableStateOf<Destaque?>(null) }
    var textoNota by remember { mutableStateOf("") }

    var textView by remember { mutableStateOf<TextView?>(null) }
    var guiado by remember { mutableStateOf(false) }
    var linhaGuia by remember { mutableIntStateOf(0) }
    var restaurado by remember(arquivo) { mutableStateOf(false) }
    var restaurandoScroll by remember { mutableStateOf(false) }

    var estudo by remember(arquivo) { mutableStateOf(EstudoStore.carregar(context, bookId)) }
    var dicionarioTermo by remember { mutableStateOf<String?>(null) }
    var avisoExport by remember { mutableStateOf("") }

    // ─────────────────────── carga do livro ───────────────────────

    LaunchedEffect(arquivo) {
        erro = ""
        capitulos = withContext(Dispatchers.IO) {
            try {
                if (ext.equals("epub", true)) {
                    EpubParser.carregar(arquivo).map { Capitulo(it.titulo, Html.fromHtml(it.html, Html.FROM_HTML_MODE_COMPACT)) }
                } else {
                    val texto = lerTextoSimples(arquivo)
                    listOf(Capitulo(titulo.ifBlank { arquivo.nameWithoutExtension }, SpannableStringBuilder(texto)))
                }
            } catch (e: Exception) {
                erro = "Failed to open: ${e.message}"
                emptyList()
            }
        }
    }

    LaunchedEffect(capitulos) {
        val caps = capitulos ?: return@LaunchedEffect
        if (!restaurado) {
            restaurado = true
            capitulo = paginaAtual.coerceIn(0, caps.lastIndex.coerceAtLeast(0))
            restaurandoScroll = true
            delay(400)
            scroll.scrollTo((offsetY.coerceIn(0f, 1f) * scroll.maxValue).toInt())
            delay(100)
            restaurandoScroll = false
        }
    }

    // Mudanca vinda da sincronizacao (outro aparelho virou o capitulo).
    LaunchedEffect(paginaAtual) {
        if (!restaurado) return@LaunchedEffect
        if (paginaAtual != capitulo) {
            restaurandoScroll = true
            capitulo = paginaAtual
            scroll.scrollTo(0)
            delay(100)
            restaurandoScroll = false
        }
    }

    LaunchedEffect(scroll.value, capitulo, capitulos) {
        val caps = capitulos ?: return@LaunchedEffect
        if (!restaurado || restaurandoScroll) return@LaunchedEffect
        delay(700)
        val fracao = if (scroll.maxValue > 0) scroll.value.toFloat() / scroll.maxValue else 0f
        val pct = ((capitulo + fracao) / caps.size.coerceAtLeast(1)).coerceIn(0f, 1f)
        onProgresso(capitulo, fracao, pct)
    }

    // ─────────────────────── busca / navegação ───────────────────────

    fun irPara(p: ParBusca) {
        matchAtual = p
        capitulo = p.capitulo
        painel = PainelLeitor.NENHUM
        val plano = capitulos?.getOrNull(p.capitulo)?.base?.toString().orEmpty()
        val fracao = if (plano.isEmpty()) 0f else p.offset.toFloat() / plano.length
        escopo.launch {
            delay(250)
            scroll.scrollTo((fracao * scroll.maxValue).toInt())
        }
    }

    fun executarBusca(q: String) {
        consulta = q
        val caps = capitulos
        if (q.length < 2 || caps == null) {
            resultados = emptyList()
            matchAtual = null
            return
        }
        val achados = mutableListOf<ParBusca>()
        caps.forEachIndexed { i, cap ->
            val plano = cap.base.toString()
            var idx = plano.indexOf(q, ignoreCase = true)
            while (idx >= 0 && achados.size < 300) {
                val ini = (idx - 30).coerceAtLeast(0)
                val fim = (idx + q.length + 30).coerceAtMost(plano.length)
                achados += ParBusca(
                    i, idx, q.length,
                    plano.substring(ini, fim).replace('\n', ' ')
                )
                idx = plano.indexOf(q, idx + q.length, ignoreCase = true)
            }
        }
        resultados = achados
        achados.firstOrNull()?.let { irPara(it) }
    }

    fun salvarDestaques(nova: List<Destaque>) {
        destaques = nova
        DestaquesStore.salvar(context, bookId, nova)
    }

    fun exportarDestaques(salvarArquivo: Boolean) {
        val md = ExportarMarkdown.gerar(
            titulo = titulo,
            capituloEhPagina = false,
            tituloUnidade = { i -> capitulos?.getOrNull(i)?.titulo },
            destaques = destaques
        )
        val nome = ExportarMarkdown.nomeArquivo(titulo)
        if (salvarArquivo) {
            val caminho = ExportarAndroid.salvarEmDownloads(context, nome, md)
            avisoExport = if (caminho != null) "✓ Saved to $caminho" else "Could not save to Downloads"
        } else {
            ExportarAndroid.compartilhar(context, "Highlights - $titulo", md)
        }
    }

    // ─────────────────────── leitura guiada ───────────────────────

    fun destacarLinhaGuia() {
        val tv = textView ?: return
        val layout = tv.layout ?: return
        if (layout.lineCount <= 0) return
        val linha = linhaGuia.coerceIn(0, layout.lineCount - 1)
        val inicio = layout.getLineStart(linha)
        val fim = layout.getLineEnd(linha)
        val texto = tv.text
        val spannable: Spannable = if (texto is Spannable) texto else SpannableStringBuilder(texto)
        for (marca in spannable.getSpans(0, spannable.length, MarcaGuia::class.java)) {
            spannable.removeSpan(marca)
        }
        spannable.setSpan(MarcaGuia(), inicio, fim, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (texto !is Spannable) tv.text = spannable
        tv.scrollTo(0, (layout.getLineTop(linha) - tv.height / 3).coerceAtLeast(0))
    }

    LaunchedEffect(guiado) {
        while (guiado) {
            destacarLinhaGuia()
            delay(2500)
            linhaGuia += 1
            val total = textView?.layout?.lineCount ?: 0
            if (total > 0 && linhaGuia >= total - 1) guiado = false
        }
    }

    // ─────────────────────── render ───────────────────────

    val caps = capitulos
    val cap = caps?.getOrNull(capitulo)
    val paginasEstimadas = remember(caps) {
        caps?.let { c -> (c.sumOf { it.base.length } / 1200).coerceAtLeast(1) } ?: 0
    }
    val segundosSessao = RegistrarSessaoLeitura(bookId, percent, paginasEstimadas)
    val textoCapituloPlano = remember(cap) { cap?.base?.toString().orEmpty() }
    val textoRender = remember(cap, destaques, matchAtual, capitulo) {
        val builder = SpannableStringBuilder(cap?.base ?: "")
        if (cap != null) {
            for (d in destaques.filter { it.capitulo == capitulo && !it.ehNotaDePagina }) {
                val i = d.inicio.coerceIn(0, builder.length)
                val f = d.fim.coerceIn(i, builder.length)
                if (f > i) {
                    builder.setSpan(
                        BackgroundColorSpan(CORES_DESTAQUE[d.cor % CORES_DESTAQUE.size]),
                        i, f, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
            val m = matchAtual
            if (m != null && m.capitulo == capitulo) {
                val i = m.offset.coerceIn(0, builder.length)
                val f = (i + m.tamanho).coerceIn(i, builder.length)
                if (f > i) {
                    builder.setSpan(
                        BackgroundColorSpan(0x99FFC400.toInt()),
                        i, f, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
        }
        builder
    }

    if (notaEditando != null) {
        AlertDialog(
            onDismissRequest = { notaEditando = null },
            title = { Text("NOTE", color = Primary, fontFamily = MonoFont) },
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
                        val base = notaEditando
                        if (base != null) {
                            salvarDestaques(destaques + base.copy(nota = textoNota.trim()))
                        }
                        notaEditando = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) { Text("SAVE", fontFamily = MonoFont, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { notaEditando = null }) { Text("CANCEL", fontFamily = MonoFont) }
            }
        )
    }

    Column(Modifier.fillMaxSize().background(ajustes.tema.corFundo())) {
        TopAppBar(
            title = {
                Column {
                    Text(
                        titulo.ifBlank { "SpookLit" },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFont)
                    )
                    Text(
                        "${cap?.titulo ?: "Carregando"} · ${(percent * 100).toInt()}% · ⏱ ${formatarDuracao(segundosSessao.toLong())}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = ajustes.tema.corSecundaria(), fontFamily = MonoFont
                        )
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = { onFechar() }) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "Back to library", tint = Primary)
                }
            },
            actions = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!ext.equals("txt", true)) {
                        IconeAcao(Icons.Filled.FormatListNumbered, "Contents") { painel = PainelLeitor.TOC }
                    }
                    IconeAcao(
                        Icons.Filled.Subject,
                        if (guiado) "Stop guided reading" else "Guided reading",
                        tint = if (guiado) Primary else MatrixGreen
                    ) {
                        guiado = !guiado
                        if (guiado) linhaGuia = 0
                    }
                    IconeAcao(Icons.Filled.Search, "Search") { painel = PainelLeitor.BUSCA }
                    IconeAcao(Icons.Filled.FormatQuote, "Destaques") { painel = PainelLeitor.DESTAQUES }
                    IconeAcao(Icons.Filled.School, "Estudo") { painel = PainelLeitor.ESTUDO }
                    IconeAcao(Icons.Filled.Settings, "Ajustes") { painel = PainelLeitor.AJUSTES }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = TerminalSurface,
                titleContentColor = ajustes.tema.corTexto()
            )
        )

        if (mensagemStatus.isNotBlank()) {
            Text(
                "> $mensagemStatus",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall.copy(
                    color = ajustes.tema.corSecundaria(), fontFamily = MonoFont
                )
            )
        }

        if (erro.isNotBlank()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(erro, color = Primary, fontFamily = MonoFont)
            }
        } else if (caps == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Loading...", color = ajustes.tema.corSecundaria(), fontFamily = MonoFont)
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    TextView(ctx).apply {
                        setTextIsSelectable(true)
                        setPadding(40, 24, 40, 140)
                        setCustomSelectionActionModeCallback(object : ActionMode.Callback {
                            override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
                                menu?.add(0, 9001, 0, "DESTACAR")
                                menu?.add(0, 9002, 1, "NOTA")
                                menu?.add(0, 9003, 2, "DICTIONARY")
                                return true
                            }

                            override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean = true

                            override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
                                val ini = selectionStart.coerceAtLeast(0)
                                val fim = selectionEnd.coerceAtLeast(ini)
                                if (fim <= ini) return false
                                val trecho = text.subSequence(ini, fim).toString()
                                return when (item?.itemId) {
                                    9001 -> {
                                        salvarDestaques(
                                            destaques + Destaque(
                                                capitulo = capitulo,
                                                inicio = ini,
                                                fim = fim,
                                                texto = trecho,
                                                cor = destaques.size % CORES_DESTAQUE.size
                                            )
                                        )
                                        mode?.finish()
                                        true
                                    }
                                    9002 -> {
                                        textoNota = ""
                                        notaEditando = Destaque(
                                            capitulo = capitulo,
                                            inicio = ini,
                                            fim = fim,
                                            texto = trecho,
                                            cor = destaques.size % CORES_DESTAQUE.size
                                        )
                                        mode?.finish()
                                        true
                                    }
                                    9003 -> {
                                        val termo = Dicionario.normalizar(trecho)
                                        if (termo.isNotBlank()) dicionarioTermo = termo
                                        mode?.finish()
                                        true
                                    }
                                    else -> false
                                }
                            }

                            override fun onDestroyActionMode(mode: ActionMode?) {}
                        })
                    }.also { textView = it }
                },
                update = { tv ->
                    tv.text = textoRender
                    tv.textSize = ajustes.tamanho
                    tv.typeface = when (ajustes.fonte) {
                        "sans" -> Typeface.SANS_SERIF
                        "mono" -> Typeface.MONOSPACE
                        "dyslexic" -> ResourcesCompat.getFont(context, R.font.opendyslexic)
                            ?: Typeface.SERIF
                        else -> Typeface.SERIF
                    }
                    tv.setLineSpacing(0f, ajustes.espacamento)
                    if (guiado) destacarLinhaGuia()
                    tv.setTextColor(ajustes.tema.corTexto().toArgb())
                    tv.setBackgroundColor(ajustes.tema.corFundo().toArgb())
                    tv.setLinkTextColor(Primary.toArgb())
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scroll)
            )
        }
    }

    // ─────────────────────── painéis ───────────────────────

    if (painel == PainelLeitor.ESTUDO) {
        EstudoSheet(
            livroTitulo = titulo,
            livroId = bookId,
            tituloCapitulo = cap?.titulo ?: "Chapter ${capitulo + 1}",
            textoCapitulo = textoCapituloPlano,
            capitulo = capitulo,
            estudo = estudo,
            onEstudo = { novo ->
                estudo = novo
                EstudoStore.salvar(context, bookId, novo)
            },
            onFechar = { painel = PainelLeitor.NENHUM }
        )
    }

    if (painel == PainelLeitor.AJUSTES) {
        AjustesLeituraSheet(
            ajustes = ajustes,
            onAjustes = onAjustes,
            onFechar = { painel = PainelLeitor.NENHUM }
        )
    }

    if (painel == PainelLeitor.TOC && caps != null) {
        ModalBottomSheet(
            onDismissRequest = { painel = PainelLeitor.NENHUM },
            containerColor = TerminalSurface
        ) {
            Text(
                "CONTENTS (${caps.size})",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold
            )
            LazyColumn(Modifier.fillMaxWidth().padding(bottom = 32.dp)) {
                items(caps.size) { i ->
                    Text(
                        "${i + 1}. ${caps[i].titulo}",
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickableSemRipple {
                                capitulo = i
                                matchAtual = null
                                painel = PainelLeitor.NENHUM
                                escopo.launch { scroll.scrollTo(0) }
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        color = if (i == capitulo) Primary else MaterialTheme.colorScheme.onSurface,
                        fontFamily = MonoFont
                    )
                }
            }
        }
    }

    if (painel == PainelLeitor.BUSCA) {
        ModalBottomSheet(
            onDismissRequest = { painel = PainelLeitor.NENHUM },
            containerColor = TerminalSurface
        ) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("SEARCH IN BOOK", color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = consulta,
                    onValueChange = { executarBusca(it) },
                    placeholder = { Text("Passage or word...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "${resultados.size} resultado(s)",
                    color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp
                )
                LazyColumn(Modifier.fillMaxWidth().height(360.dp)) {
                    items(resultados) { p ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickableSemRipple { irPara(p) }
                                .padding(vertical = 10.dp)
                        ) {
                            Text(
                                caps?.getOrNull(p.capitulo)?.titulo ?: "Ch. ${p.capitulo + 1}",
                                color = Primary, fontFamily = MonoFont, fontSize = 11.sp
                            )
                            Text(
                                "…${p.trecho}…",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontFamily = MonoFont, fontSize = 12.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    if (painel == PainelLeitor.DESTAQUES) {
        ModalBottomSheet(
            onDismissRequest = {
                painel = PainelLeitor.NENHUM
                avisoExport = ""
            },
            containerColor = TerminalSurface
        ) {
            Text(
                "HIGHLIGHTS AND NOTES (${destaques.size})",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold
            )
            if (destaques.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChipAcao("EXPORTAR .MD") { exportarDestaques(true) }
                    ChipAcao("COMPARTILHAR") { exportarDestaques(false) }
                }
            }
            if (avisoExport.isNotBlank()) {
                Text(
                    avisoExport,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    color = MatrixGreen,
                    fontFamily = MonoFont,
                    fontSize = 11.sp
                )
            }
            if (destaques.isEmpty()) {
                Text(
                    "No highlights yet. Select a passage and use HIGHLIGHT or NOTE.",
                    modifier = Modifier.padding(20.dp),
                    color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 12.sp
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth().padding(bottom = 32.dp)) {
                    items(destaques.sortedByDescending { it.criadoEm }) { d ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clickableSemRipple {
                                        val alvo = ParBusca(d.capitulo, d.inicio, (d.fim - d.inicio).coerceAtLeast(1), "")
                                        irPara(alvo)
                                    }
                            ) {
                                Text(
                                    "Ch. ${d.capitulo + 1} · ${caps?.getOrNull(d.capitulo)?.titulo.orEmpty()}",
                                    color = Primary, fontFamily = MonoFont, fontSize = 10.sp
                                )
                                Text(
                                    d.texto.take(120).ifBlank { "(page note ${d.capitulo + 1})" },
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontFamily = MonoFont, fontSize = 12.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis
                                )
                                if (d.nota.isNotBlank()) {
                                    Text(
                                        "✎ ${d.nota}",
                                        color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(onClick = {
                                salvarDestaques(
                                    destaques.map {
                                        if (it.id == d.id) it.copy(favorito = !it.favorito) else it
                                    }
                                )
                            }) {
                                Icon(
                                    if (d.favorito) Icons.Filled.Star else Icons.Filled.StarBorder,
                                    contentDescription = if (d.favorito) "Remove from favorites" else "Favorite quote",
                                    tint = if (d.favorito) WarningAmber else OnSurfaceVariant
                                )
                            }
                            IconButton(onClick = { salvarDestaques(destaques.filterNot { it.id == d.id }) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Apagar", tint = Primary)
                            }
                        }
                    }
                }
            }
        }
    }

    val termoDicionario = dicionarioTermo
    if (termoDicionario != null) {
        DialogDicionario(
            termoInicial = termoDicionario,
            livroId = bookId,
            livroTitulo = titulo,
            onFechar = { dicionarioTermo = null }
        )
    }
}

/** clickable sem o efeito de onda, para listas de texto. */
private fun Modifier.clickableSemRipple(onClick: () -> Unit): Modifier =
    this.clickable(
        interactionSource = androidx.compose.foundation.interaction.MutableInteractionSource(),
        indication = null,
        onClick = onClick
    )

/** Le arquivo de texto tentando UTF-8 e caindo para Latin-1. */
private fun lerTextoSimples(arquivo: File): String {
    val bytes = arquivo.readBytes()
    val utf8 = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    } catch (_: Exception) {
        null
    }
    return (utf8 ?: String(bytes, Charsets.ISO_8859_1)).removePrefix("\uFEFF")
}


/** Span que marca a linha atual no modo de leitura guiada. */
private class MarcaGuia : BackgroundColorSpan(0x55FF4D9A)
