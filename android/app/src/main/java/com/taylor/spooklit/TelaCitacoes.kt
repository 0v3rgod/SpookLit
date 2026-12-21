package com.taylor.spooklit

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.Background
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.SpookCard
import com.taylor.spooklit.ui.theme.TerminalSurface
import com.taylor.spooklit.ui.theme.WarningAmber

private data class CitacaoComLivro(
    val bookId: String,
    val livro: String,
    val destaque: Destaque
)

@Composable
fun TelaCitacoes(
    fichas: List<SpookLitClient.Ficha>,
    onVoltar: () -> Unit
) {
    val context = LocalContext.current
    var versao by remember { mutableIntStateOf(0) }
    val grupos = remember(fichas, versao) {
        val out = mutableListOf<Pair<SpookLitClient.Ficha, List<Destaque>>>()
        for (f in fichas) {
            val favs = DestaquesStore.carregar(context, f.bookId)
                .filter { it.favorito && !it.ehNotaDePagina }
                .sortedByDescending { it.criadoEm }
            if (favs.isNotEmpty()) out += f to favs
        }
        out
    }

    fun compartilharTudo() {
        val md = buildString {
            append("# Favorite quotes\n\n")
            for ((f, lista) in grupos) {
                append("## ").append(f.titulo.ifBlank { "Book" }).append("\n\n")
                for (d in lista) {
                    append("> ").append(d.texto.trim().replace("\n", "\n> ")).append("\n\n")
                    if (d.nota.isNotBlank()) append("**Note:** ").append(d.nota.trim()).append("\n\n")
                }
            }
        }
        ExportarAndroid.compartilhar(context, "Favorite quotes", md)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onVoltar) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = Primary)
                }
                Text(
                    "FAVORITE QUOTES",
                    color = Primary,
                    fontFamily = MonoFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
        }

        if (grupos.isEmpty()) {
            item {
                Text(
                    "No favorite quotes yet.\n\nIn the reader, open Highlights and tap the star on a highlight to keep it here.",
                    color = OnSurfaceVariant,
                    fontFamily = MonoFont,
                    fontSize = 12.sp
                )
            }
        } else {
            item {
                Button(
                    onClick = { compartilharTudo() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, tint = Color.Black)
                    Text(
                        "  COMPARTILHAR TODAS",
                        fontFamily = MonoFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
            for ((ficha, lista) in grupos) {
                item(key = "livro_${ficha.bookId}") {
                    Text(
                        ficha.titulo.ifBlank { "Book" },
                        color = Color.White,
                        fontFamily = MonoFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                items(lista, key = { "${ficha.bookId}_${it.id}" }) { d ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TerminalSurface, SpookCard)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "“${d.texto.trim()}”",
                            color = Color.White,
                            fontFamily = MonoFont,
                            fontSize = 13.sp
                        )
                        if (d.nota.isNotBlank()) {
                            Text(
                                "✎ ${d.nota.trim()}",
                                color = OnSurfaceVariant,
                                fontFamily = MonoFont,
                                fontSize = 11.sp
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            IconButton(onClick = {
                                try {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("quote", d.texto.trim()))
                                } catch (_: Exception) {
                                }
                            }) {
                                Icon(
                                    Icons.Filled.Share,
                                    contentDescription = "Copy quote",
                                    tint = OnSurfaceVariant
                                )
                            }
                            IconButton(onClick = {
                                val listaAtual = DestaquesStore.carregar(context, ficha.bookId)
                                DestaquesStore.salvar(
                                    context,
                                    ficha.bookId,
                                    listaAtual.map {
                                        if (it.id == d.id) it.copy(favorito = false) else it
                                    }
                                )
                                versao++
                            }) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = "Remove from favorites",
                                    tint = WarningAmber
                                )
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
