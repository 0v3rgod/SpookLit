package com.taylor.spooklit

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

data class CapituloEpub(val titulo: String, val html: String)

/**
 * Parser de EPUB (2 e 3): le container.xml -> OPF -> spine e devolve os
 * capitulos na ordem de leitura. Titulos vem do NCX quando existe; senao do
 * <title>/<h1> de cada documento.
 *
 * Nao depende de Android: pode ser testado na JVM.
 */
object EpubParser {

    fun carregar(arquivo: File): List<CapituloEpub> {
        ZipFile(arquivo).use { zip ->
            val container = lerXml(zip, "META-INF/container.xml") ?: return emptyList()
            val rootfile = container.getElementsByTagName("rootfile").item(0) as? Element
                ?: return emptyList()
            val opfPath = rootfile.getAttribute("full-path")
            val opf = lerXml(zip, opfPath) ?: return emptyList()
            val base = opfPath.substringBeforeLast('/', "")

            val manifest = mutableMapOf<String, Pair<String, String>>()
            val itens = opf.getElementsByTagName("item")
            for (i in 0 until itens.length) {
                val el = itens.item(i) as? Element ?: continue
                manifest[el.getAttribute("id")] =
                    el.getAttribute("href") to el.getAttribute("media-type")
            }

            val spineIds = mutableListOf<String>()
            val spineItens = opf.getElementsByTagName("itemref")
            for (i in 0 until spineItens.length) {
                val el = spineItens.item(i) as? Element ?: continue
                spineIds += el.getAttribute("idref")
            }

            val titulos = mutableMapOf<String, String>()
            val spine = opf.getElementsByTagName("spine").item(0) as? Element
            val ncxHref = spine?.getAttribute("toc")?.let { manifest[it]?.first }
            if (!ncxHref.isNullOrBlank()) {
                lerNcx(zip, juntar(base, ncxHref), titulos)
            }

            val capitulos = mutableListOf<CapituloEpub>()
            for ((indice, id) in spineIds.withIndex()) {
                val (href, tipo) = manifest[id] ?: continue
                if (!tipo.contains("html") && !tipo.contains("xml")) continue
                val caminho = juntar(base, href)
                val bruto = lerTexto(zip, caminho) ?: continue
                val limpo = limparXhtml(bruto)
                if (limpo.isBlank()) continue
                val titulo = titulos[caminho]?.takeIf { it.isNotBlank() }
                    ?: extrairTitulo(limpo)
                    ?: "Chapter ${indice + 1}"
                capitulos += CapituloEpub(titulo, limpo)
            }
            return capitulos
        }
    }

    // ───────────────────────── helpers ─────────────────────────

    private fun lerXml(zip: ZipFile, caminho: String): Document? {
        return try {
            val entrada = zip.getEntry(caminho) ?: return null
            val bytes = zip.getInputStream(entrada).use { it.readBytes() }
            val fabrica = DocumentBuilderFactory.newInstance()
            fabrica.isNamespaceAware = false
            fabrica.newDocumentBuilder().parse(bytes.inputStream())
        } catch (_: Exception) {
            null
        }
    }

    private fun lerTexto(zip: ZipFile, caminho: String): String? {
        return try {
            val entrada = zip.getEntry(caminho) ?: return null
            zip.getInputStream(entrada).use { it.readBytes() }
                .toString(Charsets.UTF_8)
                .removePrefix("\uFEFF")
        } catch (_: Exception) {
            null
        }
    }

    /** Resolve href relativo ao OPF, sem escapar da raiz do ZIP. */
    private fun juntar(base: String, href: String): String {
        val partes = mutableListOf<String>()
        for (pedaco in "$base/${href.substringBefore('#')}".replace('\\', '/').split('/')) {
            when (pedaco) {
                "", "." -> {}
                ".." -> if (partes.isNotEmpty()) partes.removeAt(partes.size - 1)
                else -> partes += pedaco
            }
        }
        return partes.joinToString("/")
    }

    private fun filho(el: Element, tag: String): Element? {
        val filhos = el.childNodes
        for (i in 0 until filhos.length) {
            val n = filhos.item(i)
            if (n is Element && n.tagName == tag) return n
        }
        return null
    }

    private fun lerNcx(zip: ZipFile, caminho: String, destino: MutableMap<String, String>) {
        val doc = lerXml(zip, caminho) ?: return
        val base = caminho.substringBeforeLast('/', "")
        val navPoints = doc.getElementsByTagName("navPoint")
        for (i in 0 until navPoints.length) {
            val nav = navPoints.item(i) as? Element ?: continue
            val label = filho(nav, "navLabel")?.textContent?.trim().orEmpty()
            val src = filho(nav, "content")?.getAttribute("src").orEmpty()
            if (label.isNotBlank() && src.isNotBlank()) {
                destino.putIfAbsent(juntar(base, src), label)
            }
        }
    }

    private fun limparXhtml(bruto: String): String {
        var s = bruto
        s = s.replace(Regex("(?is)<script\\b.*?</script>"), "")
        s = s.replace(Regex("(?is)<style\\b.*?</style>"), "")
        s = s.replace(Regex("(?is)<head\\b.*?</head>"), "")
        s = s.replace(Regex("(?is)<!DOCTYPE[^>]*>"), "")
        s = s.replace(Regex("(?is)<\\?xml.*?\\?>"), "")
        // imagens ainda nao sao renderizadas no leitor de texto
        s = s.replace(Regex("(?is)<img\\b[^>]*>"), "")
        return s.trim()
    }

    private fun extrairTitulo(html: String): String? {
        val patterns = listOf(
            Regex("(?is)<title[^>]*>(.*?)</title>"),
            Regex("(?is)<h1[^>]*>(.*?)</h1>"),
            Regex("(?is)<h2[^>]*>(.*?)</h2>")
        )
        for (p in patterns) {
            val m = p.find(html) ?: continue
            val texto = m.groupValues[1].replace(Regex("<[^>]+>"), " ").trim()
            if (texto.isNotBlank()) return texto
        }
        return null
    }
}
