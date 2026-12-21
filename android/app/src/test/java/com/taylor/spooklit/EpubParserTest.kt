package com.taylor.spooklit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubParserTest {

    private fun epubDeTeste(): File {
        val arquivo = File.createTempFile("livro", ".epub")
        ZipOutputStream(arquivo.outputStream()).use { zip ->
            fun por(nome: String, conteudo: String) {
                zip.putNextEntry(ZipEntry(nome))
                zip.write(conteudo.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            por(
                "META-INF/container.xml",
                """<?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>"""
            )
            por(
                "OEBPS/content.opf",
                """<?xml version="1.0"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata><dc:title xmlns:dc="http://purl.org/dc/elements/1.1/">Livro de Teste</dc:title></metadata>
                  <manifest>
                    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                    <item id="c1" href="cap1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="sub/cap2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine toc="ncx">
                    <itemref idref="c1"/>
                    <itemref idref="c2"/>
                  </spine>
                </package>"""
            )
            por(
                "OEBPS/toc.ncx",
                """<?xml version="1.0"?>
                <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/">
                  <navMap>
                    <navPoint id="n1"><navLabel><text>Primeiro</text></navLabel><content src="cap1.xhtml"/></navPoint>
                    <navPoint id="n2"><navLabel><text>Segundo</text></navLabel><content src="sub/cap2.xhtml"/></navPoint>
                  </navMap>
                </ncx>"""
            )
            por(
                "OEBPS/cap1.xhtml",
                """<html><head><title>Ignorado</title><style>p{}</style></head>
                <body><h1>Um</h1><p>Ola mundo.</p><script>alert(1)</script></body></html>"""
            )
            por(
                "OEBPS/sub/cap2.xhtml",
                """<html><body><h1>Dois</h1><p>Segundo capitulo.</p></body></html>"""
            )
        }
        return arquivo
    }

    @Test
    fun leSpineETitulosDoNcx() {
        val capitulos = EpubParser.carregar(epubDeTeste())
        assertEquals(2, capitulos.size)
        assertEquals("Primeiro", capitulos[0].titulo)
        assertEquals("Segundo", capitulos[1].titulo)
        assertTrue(capitulos[0].html.contains("Ola mundo."))
        assertTrue(capitulos[1].html.contains("Segundo capitulo."))
    }

    @Test
    fun removeScriptEStyle() {
        val primeiro = EpubParser.carregar(epubDeTeste()).first()
        assertTrue(!primeiro.html.contains("<script"))
        assertTrue(!primeiro.html.contains("<style"))
        assertTrue(!primeiro.html.contains("alert(1)"))
    }
}
