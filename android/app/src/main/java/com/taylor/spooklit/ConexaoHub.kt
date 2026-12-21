package com.taylor.spooklit

import android.content.Context
import android.util.Log
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONObject

/**
 * Transporte Socket.IO do SpookLit (namespace default do Hub).
 *
 * O servidor usa o mesmo protocolo do antigo READER do Spook: eventos
 * `prateleira_listar`, `livro_puxar`, `livro_atualizar`, `livro_apagar` etc.
 */
object ConexaoHub {
    private var socket: Socket? = null

    /** Handlers por evento: sobrevivem a reconexoes (o socket e recriado). */
    private val handlers = mutableMapOf<String, (JSONObject) -> Unit>()

    fun isConnected(): Boolean = socket?.connected() == true

    fun existe(): Boolean = socket != null

    fun conectar(
        url: String,
        context: Context,
        onConectado: (() -> Unit)? = null,
        onDesconectado: (() -> Unit)? = null,
        onErro: ((String) -> Unit)? = null
    ) {
        if (socket?.connected() == true) {
            onConectado?.invoke()
            return
        }
        try {
            socket?.off()
            socket?.disconnect()
        } catch (_: Exception) {
        }

        val token = Pareamento.obterToken(context)
        if (token.isNullOrBlank()) {
            onErro?.invoke("No token configured.")
            return
        }

        val opts = IO.Options.builder()
            .setAuth(mapOf("token" to token, "device" to "android"))
            .build()

        socket = IO.socket(url, opts)

        // Religa os handlers registrados antes (o socket anterior foi descartado).
        for ((evento, handler) in handlers) {
            socket?.on(evento) { args ->
                parsearArgs(args)?.let { handler(it) }
            }
        }

        socket?.on(Socket.EVENT_CONNECT) {
            Log.i("SpookLit", "Connected to Hub $url")
            onConectado?.invoke()
        }
        socket?.on(Socket.EVENT_DISCONNECT) {
            Log.w("SpookLit", "Disconnected from Hub")
            onDesconectado?.invoke()
        }
        socket?.on(Socket.EVENT_CONNECT_ERROR) { args ->
            val msg = args.firstOrNull()?.toString() ?: "connection error"
            Log.e("SpookLit", "Failed to connect: $msg")
            onErro?.invoke(msg)
        }

        socket?.connect()
    }

    fun desconectar() {
        socket?.off()
        socket?.disconnect()
        socket = null
    }

    /** Handler permanente com o JSON cru (preserva objetos/arrays aninhados). */
    fun onJson(evento: String, handler: (JSONObject) -> Unit) {
        handlers[evento] = handler
        socket?.on(evento) { args ->
            parsearArgs(args)?.let { handler(it) }
        }
    }

    fun emitir(evento: String, dados: Map<String, Any>) {
        socket?.emit(evento, JSONObject(dados))
    }

    fun parsearArgs(args: Array<out Any>?): JSONObject? {
        if (args == null) return null
        for (arg in args) {
            when (arg) {
                is JSONObject -> return arg
                is String -> try {
                    return JSONObject(arg)
                } catch (_: Exception) {
                }
            }
        }
        return null
    }
}
