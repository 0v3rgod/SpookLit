package com.taylor.spooklit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.MatrixGreen
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.TerminalSurface
import kotlinx.coroutines.launch

/** Consulta de dicionario/traducao com cache local e salvar no vocabulario. */
@Composable
fun DialogDicionario(
    termoInicial: String,
    livroId: String,
    livroTitulo: String,
    onFechar: () -> Unit
) {
    val context = LocalContext.current
    val escopo = rememberCoroutineScope()
    var termo by remember { mutableStateOf(Dicionario.normalizar(termoInicial)) }
    var resultado by remember { mutableStateOf<Verbete?>(null) }
    var carregando by remember { mutableStateOf(false) }
    var mensagem by remember { mutableStateOf("") }

    fun consultar(palavra: String) {
        val limpa = Dicionario.normalizar(palavra)
        termo = limpa
        if (limpa.isBlank()) {
            resultado = Verbete(termo = "", erro = "Type or select a word.")
            return
        }
        mensagem = ""
        carregando = true
        escopo.launch {
            val v = Dicionario.consultar(context, limpa)
            resultado = v
            carregando = false
        }
    }

    LaunchedEffect(termoInicial) {
        consultar(termoInicial)
    }

    AlertDialog(
        onDismissRequest = onFechar,
        containerColor = TerminalSurface,
        title = {
            Text("DICTIONARY", color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = termo,
                        onValueChange = { termo = it },
                        placeholder = { Text("Word") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { consultar(termo) })
                    )
                    Button(
                        onClick = { consultar(termo) },
                        colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                    ) {
                        Text("SEARCH", fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
                if (carregando) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Primary, strokeWidth = 2.dp)
                        Text("Consultando...", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp)
                    }
                }
                val v = resultado
                if (v != null && !carregando) {
                    if (v.termo.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                v.termo,
                                color = Color.White,
                                fontFamily = MonoFont,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                            if (v.classe.isNotBlank()) {
                                Text(v.classe, color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
                            }
                        }
                    }
                    if (v.definicao.isNotBlank()) {
                        Text("DEFINITION (EN)", color = Primary, fontFamily = MonoFont, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(v.definicao, color = Color.White, fontFamily = MonoFont, fontSize = 12.sp)
                    }
                    if (v.traducao.isNotBlank()) {
                        Text("TRANSLATION", color = Primary, fontFamily = MonoFont, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(v.traducao, color = MatrixGreen, fontFamily = MonoFont, fontSize = 12.sp)
                    }
                    if (v.erro.isNotBlank()) {
                        Text(v.erro, color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 11.sp)
                    }
                    if (v.fonte.isNotBlank()) {
                        Text("fonte: ${v.fonte}", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 9.sp)
                    }
                }
                if (mensagem.isNotBlank()) {
                    Text(mensagem, color = MatrixGreen, fontFamily = MonoFont, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {
            val v = resultado
            if (v != null && !v.vazio) {
                Button(
                    onClick = {
                        val significado = listOfNotNull(
                            v.traducao.takeIf { it.isNotBlank() },
                            v.definicao.takeIf { it.isNotBlank() }
                        ).joinToString(" — ")
                        VocabularioStore.adicionar(
                            context,
                            PalavraVocab(
                                termo = v.termo,
                                significado = significado,
                                livroId = livroId,
                                livroTitulo = livroTitulo
                            )
                        )
                        mensagem = "✓ \"${v.termo}\" saved to vocabulary"
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) {
                    Text("SAVE TO VOCABULARY", fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onFechar) {
                Text("CLOSE", fontFamily = MonoFont, color = OnSurfaceVariant)
            }
        }
    )
}
