package com.taylor.spooklit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SrsTest {

    private fun palavra(caixa: Int = 0, proxima: Long = 0L) = PalavraVocab(
        id = "1",
        termo = "ephemeral",
        significado = "efêmero",
        caixa = caixa,
        proximaRevisao = proxima
    )

    @Test
    fun bomSobeUmaCaixaEAgendaPeloIntervalo() {
        val agora = 1_000_000L
        val r = Srs.revisar(palavra(caixa = 0), Srs.BOM, agora)
        assertEquals(1, r.caixa)
        assertEquals(agora + 24 * 60 * 60_000L, r.proximaRevisao)
        assertEquals(1, r.acertos)
        assertEquals(0, r.erros)
    }

    @Test
    fun facilSobeDuasCaixasELimitaNoTopo() {
        val agora = 0L
        val r1 = Srs.revisar(palavra(caixa = 1), Srs.FACIL, agora)
        assertEquals(3, r1.caixa)
        assertEquals(7 * 24 * 60 * 60_000L, r1.proximaRevisao)
        val r2 = Srs.revisar(palavra(caixa = 5), Srs.FACIL, agora)
        assertEquals(5, r2.caixa)
        assertEquals(35 * 24 * 60 * 60_000L, r2.proximaRevisao)
    }

    @Test
    fun deNovoVoltaParaCaixaZeroEContaErro() {
        val agora = 500L
        val r = Srs.revisar(palavra(caixa = 4), Srs.DE_NOVO, agora)
        assertEquals(0, r.caixa)
        assertEquals(agora + 10 * 60_000L, r.proximaRevisao)
        assertEquals(1, r.erros)
        assertEquals(0, r.acertos)
    }

    @Test
    fun dificilDesceUmaCaixaSemPassarDeZero() {
        val r = Srs.revisar(palavra(caixa = 3), Srs.DIFICIL, 0L)
        assertEquals(2, r.caixa)
        val r2 = Srs.revisar(palavra(caixa = 0), Srs.DIFICIL, 0L)
        assertEquals(0, r2.caixa)
    }

    @Test
    fun formataEsperaAteProximaRevisao() {
        assertEquals("less than 1 min", Srs.formatarEspera(30_000L))
        assertEquals("10 min", Srs.formatarEspera(10 * 60_000L))
        assertEquals("2 h", Srs.formatarEspera(2 * 3600_000L))
        assertEquals("24 h", Srs.formatarEspera(24 * 3600_000L - 2_000L))
        assertEquals("1 day", Srs.formatarEspera(24 * 3600_000L))
        assertEquals("3 days", Srs.formatarEspera(3 * 24 * 3600_000L))
        assertEquals("2 days", Srs.formatarEspera(30 * 3600_000L))
        assertEquals("less than 1 min", Srs.formatarEspera(-5L))
    }

    @Test
    fun vencidaQuandoProximaRevisaoJaPassou() {
        assertTrue(Srs.vencida(palavra(proxima = 100L), 100L))
        assertTrue(Srs.vencida(palavra(proxima = 100L), 200L))
        assertFalse(Srs.vencida(palavra(proxima = 300L), 200L))
    }
}
