package com.taylor.spooklit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.TerminalSurface

/** Botao de icone compacto para caberem varias acoes na barra do leitor. */
@Composable
fun IconeAcao(
    icone: ImageVector,
    descricao: String,
    tint: Color = Primary,
    tamanho: Dp = 40.dp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(tamanho)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icone, contentDescription = descricao, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** Chip/botao compacto usado em filtros e acoes secundarias. */
@Composable
fun ChipAcao(
    texto: String,
    selecionado: Boolean = false,
    corSelecionado: Color = Primary,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val fundo = if (selecionado) corSelecionado else TerminalSurface
    val textoCor = if (selecionado) Color.Black else OnSurfaceVariant
    Box(
        modifier = modifier
            .background(fundo, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            texto,
            color = textoCor,
            fontFamily = MonoFont,
            fontSize = 11.sp,
            fontWeight = if (selecionado) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

/** Linha de chips com rolagem horizontal (filtros). */
@Composable
fun LinhaChips(
    modifier: Modifier = Modifier,
    conteudo: @Composable () -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        conteudo()
    }
}

@Composable
fun TituloSecao(texto: String, modifier: Modifier = Modifier) {
    Text(
        texto,
        modifier = modifier,
        color = Primary,
        fontFamily = MonoFont,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        style = MaterialTheme.typography.labelMedium
    )
}

fun corStatus(status: String): Color = when (status) {
    "quero_ler" -> Color(0xFF38BDF8)
    "lendo" -> Primary
    "lido" -> com.taylor.spooklit.ui.theme.MatrixGreen
    "abandonado" -> com.taylor.spooklit.ui.theme.WarningAmber
    else -> OnSurfaceVariant
}
