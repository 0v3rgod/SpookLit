package com.taylor.spooklit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportarMarkdownTest {

    private val destaques = listOf(
        Destaque(
            id = "1",
            capitulo = 1,
            inicio = 0,
            fim = 5,
            texto = "Segundo capítulo",
            nota = "Importante",
            favorito = true,
            criadoEm = 10L
        ),
        Destaque(
            id = "2",
            capitulo = 0,
            inicio = 0,
            fim = 5,
            texto = "Primeiro capítulo",
            criadoEm = 20L
        ),
        Destaque(
            id = "3",
            capitulo = 2,
            inicio = 0,
            fim = 0,
            texto = "",
            nota = "Revisar isso",
            criadoEm = 30L
        )
    )

    private val titulos = mapOf(0 to "O Início", 1 to "O Meio")

    @Test
    fun agrupaPorCapituloEIncluiNotaEFavorito() {
        val md = ExportarMarkdown.gerar(
            titulo = "Meu Livro",
            capituloEhPagina = false,
            tituloUnidade = { titulos[it] },
            destaques = destaques
        )
        assertTrue(md.startsWith("# Meu Livro\n"))
        assertTrue(md.contains("## Chapter 1 — O Início"))
        assertTrue(md.contains("> Primeiro capítulo"))
        assertTrue(md.contains("## Chapter 2 — O Meio"))
        assertTrue(md.contains("> Segundo capítulo"))
        assertTrue(md.contains("**Note:** Importante"))
        assertTrue(md.contains("*★ favorite*"))
        assertTrue(md.contains("## Chapter 3\n\n- Revisar isso"))
        // ordem: cap 0 antes do cap 1
        assertTrue(md.indexOf("Primeiro capítulo") < md.indexOf("Segundo capítulo"))
    }

    @Test
    fun somenteFavoritosFiltra() {
        val md = ExportarMarkdown.gerar(
            titulo = "Meu Livro",
            capituloEhPagina = false,
            tituloUnidade = { titulos[it] },
            destaques = destaques,
            somenteFavoritos = true
        )
        assertTrue(md.contains("Segundo capítulo"))
        assertFalse(md.contains("Primeiro capítulo"))
        assertFalse(md.contains("Revisar isso"))
    }

    @Test
    fun formatoDePaginaParaPdf() {
        val md = ExportarMarkdown.gerar(
            titulo = "PDF Teste",
            capituloEhPagina = true,
            tituloUnidade = { null },
            destaques = destaques
        )
        assertTrue(md.contains("## Page 2\n\n> Segundo capítulo"))
        assertTrue(md.contains("## Page 3\n\n- Revisar isso"))
    }

    @Test
    fun semDestaquesGeraCabecalho() {
        val md = ExportarMarkdown.gerar("Vazio", false, { null }, emptyList())
        assertTrue(md.contains("# Vazio"))
        assertTrue(md.contains("No highlights"))
    }

    @Test
    fun nomeDeArquivoSanitizado() {
        assertEquals("Meu_ Livro - destaques.md", ExportarMarkdown.nomeArquivo("Meu: Livro"))
        assertTrue(ExportarMarkdown.nomeArquivo("   ").endsWith(" - destaques.md"))
        assertFalse(ExportarMarkdown.nomeArquivo("a/b\\c").contains("/"))
    }
}
