package com.taylor.spooklit.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.R

val SpookFont = FontFamily.Default

/** Monoespacada para saida de terminal (nmap/gobuster/curl): a pixelada
 *  alinha mal colunas de tabela, e a JetBrains Mono le bem em 9-10sp. */
val MonoFont = FontFamily(
    Font(R.font.mono, FontWeight.Normal),
    Font(R.font.mono_bold, FontWeight.Bold)
)

/**
 * Paleta de terminal da tela de scan e do viewer de relatorios.
 *
 * Nota: neste aparelho a renderizacao clareia bastante o texto fino (ate
 * cinza-claro vira quase branco), entao a hierarquia foi feita por SATURACAO,
 * nao por luminosidade: fundo quase preto, corpo branco proposital, e tudo
 * que e "fraco" usa um tom saturado bem escuro (verde/azul), que continua
 * legivel como secundario depois do clareamento.
 */
object Terminal {
    val Fundo = Color(0xFF05070A)
    val Prompt = Color(0xFF00C853)      // a linha "$ comando"
    val Titulo = Color(0xFFFFD400)      // cabecalho de tabela / secoes
    val Aberto = Color(0xFF00C853)      // porta open, "Host is up"
    val Fechado = Color(0xFF1F6FB2)     // closed: info, nao erro
    val Versao = Color(0xFFFF8A3D)      // coluna VERSION do nmap
    val Erro = Color(0xFFFF3B3B)        // error / failed / refused / denied
    val Aviso = Color(0xFFFFC400)       // warning / filtered
    val Texto = Color(0xFFE8F1F5)       // corpo normal (branco de proposito)
    val Apagado = Color(0xFF12664A)     // ruido/separadores: verde bem escuro
}

/**
 * Uma linha de saida partida em ate 2 trechos, cada um com sua cor.
 * Usar cores explicitas por trecho (em vez de AnnotatedString) garante que o
 * texto saia sempre na cor escolhida, independente de como o Compose funde
 * span com o estilo do Text.
 */
data class LinhaEstilo(
    val esquerda: String,
    val corEsquerda: Color,
    val direita: String = "",
    val corDireita: Color = Color.Unspecified
)

private val rePorta = Regex("""^(\S+)/(tcp|udp)\s+(\S+)""")
private val reErro = Regex(
    """\b(error|failed|failure|refused|denied|timeout|timed out|unreachable|not found|invalid)\b""",
    RegexOption.IGNORE_CASE
)
private val reTabela = Regex("""^\s*(PORT|STATE|SERVICE|VERSION|NAME|TYPE|DOMAIN|CODE)\b""")
private val reAviso = Regex("""\b(warning|warn|deprecated|not shown|filtered)\b""", RegexOption.IGNORE_CASE)
private val reResumo = Regex("""^Nmap (done|scan report)|scanned in|\d+ hosts? up""", RegexOption.IGNORE_CASE)
private val reSecao = Regex("""^\s*[=\-_*]{3,}\s*$""")
private val reRuido = Regex("""^\s*(Starting Nmap|Nmap done|Service detection|WARNING:|Warning:)""")

/**
 * Decide a cor de cada trecho da linha: prompt, cabecalho de tabela, porta
 * por estado (com a coluna VERSION em destaque), erro, aviso e corpo.
 */
fun estilizarLinha(linha: String): LinhaEstilo {
    fun simples(cor: Color) = LinhaEstilo(linha, cor)

    val t = linha.trim()
    if (t.startsWith("$")) return simples(Terminal.Prompt)
    if (reSecao.matches(linha)) return simples(Terminal.Apagado)
    if (reTabela.containsMatchIn(linha)) return simples(Terminal.Titulo)
    if (reErro.containsMatchIn(linha)) return simples(Terminal.Erro)
    if (linha.contains("Host is up")) return simples(Terminal.Aberto)

    val m = rePorta.find(linha)
    if (m != null && m.range.first == 0) {
        val estado = m.groupValues[3]
        val corEstado = when {
            estado.startsWith("open") -> Terminal.Aberto
            estado.startsWith("closed") -> Terminal.Fechado
            estado.startsWith("filtered") -> Terminal.Aviso
            else -> Terminal.Texto
        }
        val versao = linha.split(Regex("""\s{2,}""")).getOrNull(3)
        val iVersao = if (versao.isNullOrBlank() || !versao.contains(' ')) -1 else linha.indexOf(versao)
        if (iVersao <= 0) return simples(corEstado)
        return LinhaEstilo(
            esquerda = linha.substring(0, iVersao),
            corEsquerda = corEstado,
            direita = linha.substring(iVersao),
            corDireita = Terminal.Versao
        )
    }

    if (reResumo.containsMatchIn(linha)) return simples(Terminal.Aberto)
    if (reAviso.containsMatchIn(linha)) return simples(Terminal.Aviso)
    if (t.isEmpty()) return simples(Terminal.Texto)
    if (reRuido.containsMatchIn(linha)) return simples(Terminal.Apagado)
    return simples(Terminal.Texto)
}

val Typography = Typography(
    bodyLarge = TextStyle(
        fontFamily = SpookFont,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = SpookFont,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = SpookFont,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    titleLarge = TextStyle(
        fontFamily = SpookFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = SpookFont,
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    labelLarge = TextStyle(
        fontFamily = SpookFont,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp
    ),
    labelMedium = TextStyle(
        fontFamily = SpookFont,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp
    )
)

val PixelFont = SpookFont
