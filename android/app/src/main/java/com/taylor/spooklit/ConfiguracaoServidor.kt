package com.taylor.spooklit

import android.content.Context

/**
 * Configuracao do SpookLit: um unico Hub (o servidor do SpookLit) e o token
 * de acesso. Nada de endereco fixo no APK: o usuario configura na tela inicial.
 */
object ConfiguracaoServidor {
    private const val PREFS = "spooklit_config"
    private const val KEY_HUB_URL = "hub_url"
    private const val KEY_OFFLINE = "modo_offline"
    private const val KEY_IA_URL = "ia_url"

    const val HUB_PADRAO = "http://127.0.0.1:5000"

    fun obterHubUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return (prefs.getString(KEY_HUB_URL, HUB_PADRAO) ?: HUB_PADRAO).trimEnd('/')
    }

    fun modoOffline(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OFFLINE, false)

    fun definirModoOffline(context: Context, valor: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_OFFLINE, valor).apply()
    }

    fun obterIaUrl(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_IA_URL, "")?.trim().orEmpty()

    fun definirIaUrl(context: Context, url: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_IA_URL, url.trim().trimEnd('/')).apply()
    }

    fun definirHubUrl(context: Context, url: String) {
        val limpa = url.trim().trimEnd('/')
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_HUB_URL, limpa.ifBlank { HUB_PADRAO }).apply()
    }
}
