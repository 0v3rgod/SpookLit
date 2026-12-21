package com.taylor.spooklit

import android.content.Context
import androidx.compose.ui.graphics.Color

enum class TemaLeitura(val rotulo: String) {
    CLARO("Light"),
    SEPIA("Sepia"),
    ESCURO("Dark");

    fun corFundo(): Color = when (this) {
        CLARO -> Color(0xFFF7F7F2)
        SEPIA -> Color(0xFFF2E8D5)
        ESCURO -> Color(0xFF0B0A12)
    }

    fun corTexto(): Color = when (this) {
        CLARO -> Color(0xFF1A1A1A)
        SEPIA -> Color(0xFF3B2F1E)
        ESCURO -> Color(0xFFE7E3F5)
    }

    fun corSecundaria(): Color = when (this) {
        CLARO -> Color(0xFF6B6B6B)
        SEPIA -> Color(0xFF7A6A4F)
        ESCURO -> Color(0xFF8A8F98)
    }
}

/**
 * Preferencias de leitura do SpookLit, salvas localmente.
 */
data class AjustesLeitura(
    val fonte: String = "serif",
    val tamanho: Float = 17f,
    val espacamento: Float = 1.4f,
    val tema: TemaLeitura = TemaLeitura.ESCURO
) {
    fun salvar(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("fonte", fonte)
            .putFloat("tamanho", tamanho)
            .putFloat("espacamento", espacamento)
            .putString("tema", tema.name)
            .apply()
    }

    companion object {
        private const val PREFS = "spooklit_ajustes"
        val FONTES = listOf("serif", "sans", "mono", "dyslexic")

        fun carregar(context: Context): AjustesLeitura {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val tema = try {
                TemaLeitura.valueOf(p.getString("tema", TemaLeitura.ESCURO.name) ?: TemaLeitura.ESCURO.name)
            } catch (_: Exception) {
                TemaLeitura.ESCURO
            }
            return AjustesLeitura(
                fonte = p.getString("fonte", "serif") ?: "serif",
                tamanho = p.getFloat("tamanho", 17f).coerceIn(12f, 30f),
                espacamento = p.getFloat("espacamento", 1.4f).coerceIn(1f, 2.2f),
                tema = tema
            )
        }
    }
}
