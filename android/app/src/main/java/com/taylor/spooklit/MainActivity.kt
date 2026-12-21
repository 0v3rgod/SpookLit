package com.taylor.spooklit

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.Background
import com.taylor.spooklit.ui.theme.MatrixGreen
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.SpookLitTheme
import com.taylor.spooklit.ui.theme.TerminalSurface

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        try {
            Pareamento.gerarOuCarregarChave()
        } catch (_: Exception) {
        }
        setContent {
            SpookLitTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Background) {
                    AppSpookLit()
                }
            }
        }
    }
}

@Composable
fun AppSpookLit() {
    val context = LocalContext.current
    var status by remember { mutableStateOf("OFFLINE") }

    LaunchedEffect(Unit) {
        if (ConfiguracaoServidor.modoOffline(context)) return@LaunchedEffect
        val token = Pareamento.obterToken(context)
        if (token.isNullOrBlank()) return@LaunchedEffect
        val hub = ConfiguracaoServidor.obterHubUrl(context)
        SpookLitClient.configurar(context, hub)
        ConexaoHub.desconectar()
        ConexaoHub.conectar(
            hub,
            context,
            onConectado = { status = "CONNECTED" },
            onDesconectado = { status = "DISCONNECTED" },
            onErro = { status = "ERROR: $it" }
        )
    }

    TelaLeitor()
}

/** Nome de exibicao de um content:// vindo do seletor de arquivos. */
fun obterNomeArquivo(context: Context, uri: Uri): String {
    var nome = "unknown_file"
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val indice = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (indice >= 0) nome = cursor.getString(indice)
        }
    }
    return nome
}
