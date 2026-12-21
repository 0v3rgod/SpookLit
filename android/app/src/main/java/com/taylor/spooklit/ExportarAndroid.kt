package com.taylor.spooklit

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Efeitos colaterais da exportacao: salvar em Downloads e compartilhar. */
object ExportarAndroid {

    /**
     * Salva o Markdown em Downloads/SpookLit (MediaStore, sem permissao extra
     * no Android 10+). Devolve o caminho/Nome salvo ou null em erro.
     */
    fun salvarEmDownloads(context: Context, nomeArquivo: String, conteudo: String): String? {
        return try {
            val valores = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, nomeArquivo)
                put(MediaStore.Downloads.MIME_TYPE, "text/markdown")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SpookLit")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                out.write(conteudo.toByteArray(Charsets.UTF_8))
            } ?: return null
            valores.clear()
            valores.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, valores, null, null)
            "Downloads/SpookLit/$nomeArquivo"
        } catch (_: Exception) {
            null
        }
    }

    fun compartilhar(context: Context, titulo: String, texto: String) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, titulo)
                putExtra(Intent.EXTRA_TEXT, texto)
            }
            context.startActivity(Intent.createChooser(intent, "Compartilhar destaques"))
        } catch (_: Exception) {
        }
    }

    fun salvarEmArquivoLocal(context: Context, nomeArquivo: String, conteudo: String): File? {
        return try {
            val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "export")
            dir.mkdirs()
            val f = File(dir, nomeArquivo)
            f.writeText(conteudo, Charsets.UTF_8)
            f
        } catch (_: Exception) {
            null
        }
    }
}
