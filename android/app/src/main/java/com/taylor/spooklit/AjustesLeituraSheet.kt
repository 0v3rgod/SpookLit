package com.taylor.spooklit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.SpookButton
import com.taylor.spooklit.ui.theme.TerminalSurface

/** Painel de ajustes de leitura usado pelo leitor de texto e pelo PDF. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AjustesLeituraSheet(
    ajustes: AjustesLeitura,
    onAjustes: (AjustesLeitura) -> Unit,
    onFechar: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onFechar,
        containerColor = TerminalSurface
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "READING SETTINGS",
                color = Primary,
                fontFamily = MonoFont,
                fontWeight = FontWeight.Bold
            )

            Text("THEME", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TemaLeitura.entries.forEach { tema ->
                    BotaoOpcao(tema.rotulo, ajustes.tema == tema) {
                        onAjustes(ajustes.copy(tema = tema))
                    }
                }
            }

            Text("FONT", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AjustesLeitura.FONTES.forEach { fonte ->
                    val rotulo = when (fonte) {
                        "sans" -> "Sans"
                        "mono" -> "Mono"
                        "dyslexic" -> "Dyslexic"
                        else -> "Serif"
                    }
                    BotaoOpcao(rotulo, ajustes.fonte == fonte) {
                        onAjustes(ajustes.copy(fonte = fonte))
                    }
                }
            }

            Text(
                "SIZE: ${ajustes.tamanho.toInt()}",
                color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp
            )
            Slider(
                value = ajustes.tamanho,
                onValueChange = { onAjustes(ajustes.copy(tamanho = it)) },
                valueRange = 12f..30f
            )

            Text(
                "SPACING: ${"%.1f".format(ajustes.espacamento)}",
                color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp
            )
            Slider(
                value = ajustes.espacamento,
                onValueChange = { onAjustes(ajustes.copy(espacamento = it)) },
                valueRange = 1f..2.2f
            )
        }
    }
}

@Composable
private fun BotaoOpcao(texto: String, selecionado: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = SpookButton,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selecionado) Primary else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (selecionado) Color.Black else OnSurfaceVariant
        )
    ) {
        Text(texto, fontFamily = MonoFont, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}
