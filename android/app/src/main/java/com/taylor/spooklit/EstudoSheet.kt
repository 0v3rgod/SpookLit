package com.taylor.spooklit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.MatrixGreen
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.TerminalSurface
import com.taylor.spooklit.ui.theme.WarningAmber
import kotlinx.coroutines.launch

/** Painel de estudo: resumo IA, perguntas de compreensao, glossario e dicionario. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstudoSheet(
    livroTitulo: String,
    livroId: String,
    tituloCapitulo: String,
    textoCapitulo: String,
    capitulo: Int,
    estudo: EstudoLivro,
    onEstudo: (EstudoLivro) -> Unit,
    onFechar: () -> Unit
) {
    val context = LocalContext.current
    val escopo = rememberCoroutineScope()
    val iaOk = remember { IaSpook.configurado(context) }

    var carregandoResumo by remember { mutableStateOf(false) }
    var carregandoPerguntas by remember { mutableStateOf(false) }
    var carregandoGlossario by remember { mutableStateOf(false) }
    var erroIa by remember { mutableStateOf("") }

    var mostrarRespostas by remember { mutableStateOf(false) }
    var termoManual by remember { mutableStateOf("") }
    var defManual by remember { mutableStateOf("") }
    var termoDicionario by remember { mutableStateOf("") }
    var dicionarioAberto by remember { mutableStateOf<String?>(null) }

    val resumo = estudo.resumos[capitulo].orEmpty()
    val perguntasBrutas = estudo.perguntas[capitulo].orEmpty()
    val (perguntas, respostas) = remember(perguntasBrutas) {
        AnaliseIa.separarPerguntasRespostas(perguntasBrutas)
    }

    fun chamarIa(pergunta: String, aoReceber: (String) -> Unit, aoTerminar: () -> Unit) {
        erroIa = ""
        IaSpook.perguntar(context, pergunta) { ok, texto ->
            if (ok) {
                aoReceber(texto.trim())
            } else {
                erroIa = texto
            }
            aoTerminar()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onFechar,
        containerColor = TerminalSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "STUDY · ${tituloCapitulo.ifBlank { "Chapter ${capitulo + 1}" }.take(40)}",
                color = Primary,
                fontFamily = MonoFont,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
            if (!iaOk) {
                Text(
                    "Spook AI is not configured. Go back to the library → settings and enter the Spook relay URL + token. The rest of the panel works without AI.",
                    color = WarningAmber,
                    fontFamily = MonoFont,
                    fontSize = 10.sp
                )
            }
            if (erroIa.isNotBlank()) {
                Text(erroIa, color = WarningAmber, fontFamily = MonoFont, fontSize = 11.sp)
            }

            // ── resumo ──
            Text("CHAPTER SUMMARY", color = Color.White, fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            if (resumo.isNotBlank()) {
                Text(resumo, color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 12.sp)
            }
            if (carregandoResumo) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Primary, strokeWidth = 2.dp)
                    Text("AI is summarizing...", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp)
                }
            } else {
                Button(
                    onClick = {
                        carregandoResumo = true
                        escopo.launch {
                            chamarIa(
                                IaSpook.montarPerguntaResumo(livroTitulo, tituloCapitulo, textoCapitulo),
                                { texto ->
                                    onEstudo(estudo.copy(resumos = estudo.resumos + (capitulo to texto)))
                                },
                                { carregandoResumo = false }
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) {
                    Text(
                        if (resumo.isBlank()) "GENERATE SUMMARY (AI)" else "NEW SUMMARY",
                        fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp
                    )
                }
            }

            // ── perguntas de compreensao ──
            Text("COMPREHENSION QUESTIONS", color = Color.White, fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            if (perguntas.isNotBlank()) {
                Text(perguntas, color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 12.sp)
                if (respostas.isNotBlank()) {
                    TextButton(onClick = { mostrarRespostas = !mostrarRespostas }) {
                        Text(
                            if (mostrarRespostas) "HIDE ANSWERS" else "SHOW ANSWERS",
                            color = Primary, fontFamily = MonoFont, fontSize = 11.sp
                        )
                    }
                    if (mostrarRespostas) {
                        Text(respostas, color = MatrixGreen, fontFamily = MonoFont, fontSize = 12.sp)
                    }
                }
            }
            if (carregandoPerguntas) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Primary, strokeWidth = 2.dp)
                    Text("AI is writing the questions...", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp)
                }
            } else {
                Button(
                    onClick = {
                        carregandoPerguntas = true
                        mostrarRespostas = false
                        escopo.launch {
                            chamarIa(
                                IaSpook.montarPerguntaCompreensao(livroTitulo, tituloCapitulo, textoCapitulo),
                                { texto ->
                                    onEstudo(estudo.copy(perguntas = estudo.perguntas + (capitulo to texto)))
                                },
                                { carregandoPerguntas = false }
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TerminalSurface, contentColor = Primary)
                ) {
                    Text(
                        if (perguntasBrutas.isBlank()) "GENERATE QUESTIONS (AI)" else "NEW QUESTIONS",
                        fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp
                    )
                }
            }

            // ── glossario ──
            Text(
                "GLOSSARY (${estudo.glossario.size})",
                color = Color.White, fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp
            )
            estudo.glossario.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.termo, color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Text(item.definicao, color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp)
                    }
                    IconButton(onClick = {
                        onEstudo(estudo.copy(glossario = estudo.glossario - item))
                    }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Remove term", tint = WarningAmber, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (carregandoGlossario) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Primary, strokeWidth = 2.dp)
                    Text("AI is building the glossary...", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp)
                }
            } else {
                Button(
                    onClick = {
                        carregandoGlossario = true
                        escopo.launch {
                            chamarIa(
                                IaSpook.montarPerguntaGlossario(livroTitulo, tituloCapitulo, textoCapitulo),
                                { texto ->
                                    val novos = AnaliseIa.parsearGlossario(texto)
                                    val atuais = estudo.glossario.toMutableList()
                                    for (n in novos) {
                                        if (atuais.none { it.termo.equals(n.termo, ignoreCase = true) }) atuais += n
                                    }
                                    onEstudo(estudo.copy(glossario = atuais))
                                },
                                { carregandoGlossario = false }
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TerminalSurface, contentColor = Primary)
                ) {
                    Text("GENERATE GLOSSARY (AI)", fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = termoManual,
                    onValueChange = { termoManual = it },
                    placeholder = { Text("Termo") },
                    singleLine = true,
                    modifier = Modifier.weight(0.8f)
                )
                OutlinedTextField(
                    value = defManual,
                    onValueChange = { defManual = it },
                    placeholder = { Text("Description") },
                    singleLine = true,
                    modifier = Modifier.weight(1.2f)
                )
            }
            TextButton(onClick = {
                val t = termoManual.trim()
                val d = defManual.trim()
                if (t.isNotBlank() && d.isNotBlank()) {
                    val atuais = estudo.glossario.filterNot { it.termo.equals(t, ignoreCase = true) } +
                        ItemGlossario(t.take(80), d.take(300))
                    onEstudo(estudo.copy(glossario = atuais))
                    termoManual = ""
                    defManual = ""
                }
            }) {
                Text("+ ADD TO GLOSSARY", color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }

            // ── dicionario ──
            Text("DICTIONARY / TRANSLATION", color = Color.White, fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = termoDicionario,
                    onValueChange = { termoDicionario = it },
                    placeholder = { Text("Word (English or Portuguese)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val t = Dicionario.normalizar(termoDicionario)
                        if (t.isNotBlank()) dicionarioAberto = t
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) {
                    Text("SEARCH", fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }

    val termoDicio = dicionarioAberto
    if (termoDicio != null) {
        DialogDicionario(
            termoInicial = termoDicio,
            livroId = livroId,
            livroTitulo = livroTitulo,
            onFechar = { dicionarioAberto = null }
        )
    }
}
