package com.taylor.spooklit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnaliseIaTest {

    @Test
    fun separaPerguntasERespostas() {
        val texto = """
            PERGUNTAS:
            1. Quem é o narrador?
            2. Onde se passa a história?
            3. Qual é o conflito?

            RESPOSTAS:
            1. Um menino.
            2. Numa cidade pequena.
            3. A busca pelo pai.
        """.trimIndent()
        val (perguntas, respostas) = AnaliseIa.separarPerguntasRespostas(texto)
        assertTrue(perguntas.startsWith("1. Quem é o narrador?"))
        assertFalse(perguntas.contains("PERGUNTAS:"))
        assertFalse(perguntas.contains("RESPOSTAS:"))
        assertTrue(respostas.startsWith("1. Um menino."))
        assertTrue(respostas.contains("A busca pelo pai."))
    }

    @Test
    fun semSecaoDeRespostasMantemTudoNasPerguntas() {
        val (p, r) = AnaliseIa.separarPerguntasRespostas("1. Pergunta única?")
        assertEquals("1. Pergunta única?", p)
        assertEquals("", r)
    }

    @Test
    fun parseiaGlossarioEmFormatosVariados() {
        val texto = """
            - **Ana**: a protagonista da história
            2. Bento - o irmão mais velho
            * Casa Velha — cenário principal
            linha sem separador
            Ana: duplicada deve ser ignorada
            :: sem termo
        """.trimIndent()
        val itens = AnaliseIa.parsearGlossario(texto)
        assertEquals(3, itens.size)
        assertEquals(ItemGlossario("Ana", "a protagonista da história"), itens[0])
        assertEquals(ItemGlossario("Bento", "o irmão mais velho"), itens[1])
        assertEquals(ItemGlossario("Casa Velha", "cenário principal"), itens[2])
    }

    @Test
    fun normalizaPalavraDoDicionario() {
        assertEquals("Coração", Dicionario.normalizar("  “Coração”,  "))
        assertEquals("ephemeral", Dicionario.normalizar("ephemeral something else"))
        assertEquals("well-known", Dicionario.normalizar("(well-known)"))
        assertEquals("", Dicionario.normalizar("... !!!"))
    }

    @Test
    fun normalizaHoraDeLembrete() {
        assertEquals("20:30", Lembretes.normalizarHora("20:30"))
        assertEquals("08:05", Lembretes.normalizarHora("8h05"))
        assertEquals("07:00", Lembretes.normalizarHora("7.00"))
        assertEquals(null, Lembretes.normalizarHora("25:00"))
        assertEquals(null, Lembretes.normalizarHora("abc"))
    }
}
