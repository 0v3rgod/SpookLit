package com.taylor.spooklit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.Background
import com.taylor.spooklit.ui.theme.MatrixGreen
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.SpookCard
import com.taylor.spooklit.ui.theme.TerminalSurface
import com.taylor.spooklit.ui.theme.WarningAmber

@Composable
fun TelaVocabulario(onVoltar: () -> Unit) {
    val context = LocalContext.current
    var palavras by remember { mutableStateOf(VocabularioStore.carregar(context)) }
    var revisando by remember { mutableStateOf(false) }
    var mostrarSignificado by remember { mutableStateOf(false) }
    var relogio by remember { mutableLongStateOf(System.currentTimeMillis()) }

    fun salvar(nova: List<PalavraVocab>) {
        palavras = nova
        VocabularioStore.salvar(context, nova)
    }

    val devidas = palavras.filter { Srs.vencida(it, relogio) }.sortedBy { it.proximaRevisao }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                if (revisando) {
                    revisando = false
                    mostrarSignificado = false
                    relogio = System.currentTimeMillis()
                } else {
                    onVoltar()
                }
            }) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = Primary)
            }
            Text(
                "VOCABULARY (${palavras.size})",
                color = Primary,
                fontFamily = MonoFont,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        }

        if (revisando) {
            val atual = devidas.firstOrNull()
            if (atual == null) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Tudo revisado por agora!",
                        color = MatrixGreen,
                        fontFamily = MonoFont,
                        fontWeight = FontWeight.Bold
                    )
                    val proxima = palavras.minByOrNull { it.proximaRevisao }
                    Text(
                        if (proxima != null) {
                            "Next: \"${proxima.termo}\" in ${Srs.formatarEspera(proxima.proximaRevisao - relogio)}."
                        } else {
                            "Save words in the reader to review them here."
                        },
                        color = OnSurfaceVariant,
                        fontFamily = MonoFont,
                        fontSize = 11.sp
                    )
                    Button(
                        onClick = {
                            revisando = false
                            mostrarSignificado = false
                            relogio = System.currentTimeMillis()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                    ) {
                        Text("BACK TO LIST", fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        "${devidas.size} to review",
                        color = OnSurfaceVariant,
                        fontFamily = MonoFont,
                        fontSize = 11.sp
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TerminalSurface, SpookCard)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            atual.termo,
                            color = Primary,
                            fontFamily = MonoFont,
                            fontWeight = FontWeight.Bold,
                            fontSize = 26.sp
                        )
                        if (atual.livroTitulo.isNotBlank()) {
                            Text(
                                "from ${atual.livroTitulo}",
                                color = OnSurfaceVariant,
                                fontFamily = MonoFont,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            "caixa: ${Srs.rotuloCaixa(atual.caixa)}",
                            color = OnSurfaceVariant,
                            fontFamily = MonoFont,
                            fontSize = 10.sp
                        )
                        if (mostrarSignificado) {
                            Text(
                                atual.significado.ifBlank { "(no saved meaning)" },
                                color = Color.White,
                                fontFamily = MonoFont,
                                fontSize = 14.sp
                            )
                        }
                    }
                    if (!mostrarSignificado) {
                        Button(
                            onClick = { mostrarSignificado = true },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                        ) {
                            Text("SHOW MEANING", fontFamily = MonoFont, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BotaoRevisao("AGAIN", WarningAmber, Modifier.weight(1f)) {
                                salvar(palavras.map { if (it.id == atual.id) Srs.revisar(atual, Srs.DE_NOVO, System.currentTimeMillis()) else it })
                                mostrarSignificado = false
                                relogio = System.currentTimeMillis()
                            }
                            BotaoRevisao("HARD", OnSurfaceVariant, Modifier.weight(1f)) {
                                salvar(palavras.map { if (it.id == atual.id) Srs.revisar(atual, Srs.DIFICIL, System.currentTimeMillis()) else it })
                                mostrarSignificado = false
                                relogio = System.currentTimeMillis()
                            }
                            BotaoRevisao("GOOD", Primary, Modifier.weight(1f)) {
                                salvar(palavras.map { if (it.id == atual.id) Srs.revisar(atual, Srs.BOM, System.currentTimeMillis()) else it })
                                mostrarSignificado = false
                                relogio = System.currentTimeMillis()
                            }
                            BotaoRevisao("EASY", MatrixGreen, Modifier.weight(1f)) {
                                salvar(palavras.map { if (it.id == atual.id) Srs.revisar(atual, Srs.FACIL, System.currentTimeMillis()) else it })
                                mostrarSignificado = false
                                relogio = System.currentTimeMillis()
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    if (devidas.isNotEmpty()) {
                        Button(
                            onClick = {
                                relogio = System.currentTimeMillis()
                                revisando = true
                                mostrarSignificado = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                        ) {
                            Text(
                                "REVISAR (${devidas.size})",
                                fontFamily = MonoFont,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                if (palavras.isEmpty()) {
                    item {
                        Text(
                            "No words saved yet.\n\nIn the reader, select a word → DICTIONARY → SAVE TO VOCABULARY (or use the Study panel).",
                            color = OnSurfaceVariant,
                            fontFamily = MonoFont,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 16.dp)
                        )
                    }
                }
                items(palavras.sortedByDescending { it.criadoEm }, key = { it.id }) { p ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TerminalSurface, SpookCard)
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    p.termo,
                                    color = Color.White,
                                    fontFamily = MonoFont,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    "caixa ${p.caixa}",
                                    color = if (Srs.vencida(p, relogio)) WarningAmber else OnSurfaceVariant,
                                    fontFamily = MonoFont,
                                    fontSize = 9.sp
                                )
                            }
                            if (p.significado.isNotBlank()) {
                                Text(
                                    p.significado,
                                    color = OnSurfaceVariant,
                                    fontFamily = MonoFont,
                                    fontSize = 11.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (p.livroTitulo.isNotBlank()) {
                                Text(
                                    "from ${p.livroTitulo}",
                                    color = OnSurfaceVariant,
                                    fontFamily = MonoFont,
                                    fontSize = 9.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(onClick = { salvar(palavras.filterNot { it.id == p.id }) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Remove", tint = WarningAmber)
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun BotaoRevisao(texto: String, cor: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(containerColor = cor, contentColor = Color.Black),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp)
    ) {
        Text(texto, fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 10.sp)
    }
}
