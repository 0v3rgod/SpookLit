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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.TerminalSurface
import com.taylor.spooklit.ui.theme.WarningAmber

/** Ficha de organizacao do livro: status, avaliacao, notas, estantes e tags. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetLivro(
    ficha: SpookLitClient.Ficha,
    metaInicial: MetaLivro,
    todasEstantes: List<String>,
    todasTags: List<String>,
    onSalvar: (MetaLivro) -> Unit,
    onFechar: () -> Unit
) {
    var meta by remember(ficha.bookId) { mutableStateOf(metaInicial) }
    var notas by remember(ficha.bookId) { mutableStateOf(metaInicial.notas) }
    var novaEstante by remember { mutableStateOf("") }
    var novaTag by remember { mutableStateOf("") }

    fun atualizar(nova: MetaLivro) {
        meta = nova
        onSalvar(nova)
    }

    fun adicionarNaLista(atual: List<String>, bruto: String): List<String> {
        val limpo = normalizarRotulo(bruto)
        if (limpo.isBlank()) return atual
        if (atual.any { it.equals(limpo, ignoreCase = true) }) return atual
        return atual + limpo
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (notas.trim() != meta.notas.trim()) onSalvar(meta.copy(notas = notas.trim()))
            onFechar()
        },
        containerColor = TerminalSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "ORGANIZE BOOK",
                color = Primary,
                fontFamily = MonoFont,
                fontWeight = FontWeight.Bold
            )
            Text(
                ficha.titulo.ifBlank { "(untitled)" },
                color = Color.White,
                fontFamily = MonoFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text("STATUS", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                STATUS_LIVRO.forEach { (codigo, rotulo) ->
                    ChipAcao(
                        texto = rotulo,
                        selecionado = meta.status == codigo,
                        onClick = {
                            atualizar(meta.copy(status = if (meta.status == codigo) "" else codigo))
                        }
                    )
                }
            }

            Text("RATING", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                for (i in 1..5) {
                    IconButton(
                        onClick = {
                            atualizar(meta.copy(avaliacao = if (meta.avaliacao == i) 0 else i))
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            if (i <= meta.avaliacao) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = "$i estrela(s)",
                            tint = if (i <= meta.avaliacao) WarningAmber else OnSurfaceVariant,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Text("NOTES", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
            OutlinedTextField(
                value = notas,
                onValueChange = { notas = it },
                placeholder = { Text("Your notes about this book...") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 8
            )
            Button(
                onClick = { atualizar(meta.copy(notas = notas.trim())) },
                colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
            ) {
                Text("SAVE NOTE", fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            // ── estantes ──
            Text("SHELVES", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
            if (meta.estantes.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    meta.estantes.forEach { e ->
                        ChipAcao(
                            texto = "$e  ✕",
                            selecionado = true,
                            onClick = { atualizar(meta.copy(estantes = meta.estantes - e)) }
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = novaEstante,
                    onValueChange = { novaEstante = it },
                    placeholder = { Text("New shelf (e.g. Fiction)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = {
                    atualizar(meta.copy(estantes = adicionarNaLista(meta.estantes, novaEstante)))
                    novaEstante = ""
                }) {
                    Icon(Icons.Filled.Add, contentDescription = "Add shelf", tint = Primary)
                }
            }
            val sugestoesEstantes = todasEstantes.filter { s -> meta.estantes.none { it.equals(s, true) } }
            if (sugestoesEstantes.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sugestoesEstantes.take(4).forEach { s ->
                        ChipAcao(texto = "+ $s", onClick = {
                            atualizar(meta.copy(estantes = adicionarNaLista(meta.estantes, s)))
                        })
                    }
                }
            }

            // ── tags ──
            Text("TAGS", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
            if (meta.tags.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    meta.tags.forEach { t ->
                        ChipAcao(
                            texto = "#$t  ✕",
                            selecionado = true,
                            onClick = { atualizar(meta.copy(tags = meta.tags - t)) }
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = novaTag,
                    onValueChange = { novaTag = it },
                    placeholder = { Text("New tag (e.g. favorite)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = {
                    atualizar(meta.copy(tags = adicionarNaLista(meta.tags, novaTag)))
                    novaTag = ""
                }) {
                    Icon(Icons.Filled.Add, contentDescription = "Add tag", tint = Primary)
                }
            }
            val sugestoesTags = todasTags.filter { s -> meta.tags.none { it.equals(s, true) } }
            if (sugestoesTags.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sugestoesTags.take(4).forEach { s ->
                        ChipAcao(texto = "+ #$s", onClick = {
                            atualizar(meta.copy(tags = adicionarNaLista(meta.tags, s)))
                        })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
