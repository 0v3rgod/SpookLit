package com.taylor.spooklit

/**
 * Geracao do Markdown de destaques/anotacoes (puro, sem Android).
 */
object ExportarMarkdown {

    fun nomeArquivo(titulo: String): String {
        val base = titulo.trim().ifBlank { "spooklit" }
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim().take(60).ifBlank { "spooklit" }
        return "$base - destaques.md"
    }

    fun gerar(
        titulo: String,
        capituloEhPagina: Boolean,
        tituloUnidade: (Int) -> String?,
        destaques: List<Destaque>,
        somenteFavoritos: Boolean = false
    ): String {
        val sb = StringBuilder()
        sb.append("# ").append(titulo.trim().ifBlank { "Book" }).append("\n\n")
        val lista = destaques.filter { !somenteFavoritos || it.favorito }
            .sortedWith(compareBy({ it.capitulo }, { it.criadoEm }))
        if (lista.isEmpty()) {
            sb.append("_No highlights yet._\n")
            return sb.toString()
        }
        var unidadeAtual = -1
        for (d in lista) {
            if (d.capitulo != unidadeAtual) {
                unidadeAtual = d.capitulo
                val nome = tituloUnidade(d.capitulo)?.trim().orEmpty()
                if (capituloEhPagina) {
                    sb.append("## Page ").append(d.capitulo + 1)
                } else {
                    sb.append("## Chapter ").append(d.capitulo + 1)
                }
                if (nome.isNotBlank()) sb.append(" — ").append(nome)
                sb.append("\n\n")
            }
            val texto = d.texto.trim()
            if (texto.isNotBlank()) {
                for (linha in texto.lines()) {
                    sb.append("> ").append(linha.trim()).append("\n")
                }
                sb.append("\n")
            }
            val nota = d.nota.trim()
            if (nota.isNotBlank()) {
                if (texto.isNotBlank()) {
                    sb.append("**Note:** ").append(nota.replace("\n", " ")).append("\n\n")
                } else {
                    sb.append("- ").append(nota.replace("\n", " ")).append("\n")
                }
            } else if (d.ehNotaDePagina) {
                continue
            }
            if (d.favorito) {
                sb.append("*★ favorite*\n\n")
            }
        }
        return sb.toString().trimEnd() + "\n"
    }
}
