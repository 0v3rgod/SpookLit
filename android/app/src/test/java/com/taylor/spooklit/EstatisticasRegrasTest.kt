package com.taylor.spooklit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class EstatisticasRegrasTest {

    private val metaMin = MetaLeitura(diariaTipo = "minutos", diariaValor = 20, anual = 12)
    private val metaPag = MetaLeitura(diariaTipo = "paginas", diariaValor = 10, anual = 12)
    private val hoje = LocalDate.of(2026, 12, 20)

    private fun chave(d: LocalDate) = d.format(RegrasEstatisticas.FORMATO_DIA)

    @Test
    fun streakContaDiasConsecutivosEIncluiHoje() {
        val dias = mapOf(
            chave(hoje) to DiaLeitura(segundos = 25 * 60),
            chave(hoje.minusDays(1)) to DiaLeitura(segundos = 20 * 60),
            chave(hoje.minusDays(2)) to DiaLeitura(segundos = 40 * 60),
            chave(hoje.minusDays(4)) to DiaLeitura(segundos = 60 * 60)
        )
        assertEquals(3, RegrasEstatisticas.streakAtual(dias, metaMin, hoje))
        assertEquals(3, RegrasEstatisticas.recordeStreak(dias, metaMin, hoje))
    }

    @Test
    fun streakDeOntemContinuaSeHojeAindaNaoBateu() {
        val dias = mapOf(
            chave(hoje.minusDays(1)) to DiaLeitura(segundos = 30 * 60),
            chave(hoje.minusDays(2)) to DiaLeitura(segundos = 30 * 60),
            chave(hoje) to DiaLeitura(segundos = 5 * 60)
        )
        assertEquals(2, RegrasEstatisticas.streakAtual(dias, metaMin, hoje))
    }

    @Test
    fun streakZeraQuandoDiaAnteriorNaoBateu() {
        val dias = mapOf(
            chave(hoje.minusDays(2)) to DiaLeitura(segundos = 30 * 60)
        )
        assertEquals(0, RegrasEstatisticas.streakAtual(dias, metaMin, hoje))
        assertEquals(1, RegrasEstatisticas.recordeStreak(dias, metaMin, hoje))
    }

    @Test
    fun metaPorPaginas() {
        val dias = mapOf(
            chave(hoje) to DiaLeitura(paginas = 12f),
            chave(hoje.minusDays(1)) to DiaLeitura(paginas = 9.9f)
        )
        assertEquals(1, RegrasEstatisticas.streakAtual(dias, metaPag, hoje))
        assertTrue(RegrasEstatisticas.metaBatida(dias[chave(hoje)], metaPag))
        assertFalse(RegrasEstatisticas.metaBatida(dias[chave(hoje.minusDays(1))], metaPag))
    }

    @Test
    fun contaLivrosPorMesEAno() {
        val zona = ZoneId.of("UTC")
        val ts = { iso: String -> java.time.Instant.parse(iso).toEpochMilli() }
        val concluidos = mapOf(
            "a" to ts("2026-12-01T10:00:00Z"),
            "b" to ts("2026-12-15T10:00:00Z"),
            "c" to ts("2026-11-20T10:00:00Z"),
            "d" to ts("2025-12-20T10:00:00Z")
        )
        val porMes = RegrasEstatisticas.livrosPorMes(concluidos, zona)
        assertEquals(2, porMes["2026-12"])
        assertEquals(1, porMes["2026-11"])
        assertEquals(1, porMes["2025-12"])
        assertEquals(3, RegrasEstatisticas.livrosNoAno(concluidos, 2026, zona))
    }

    @Test
    fun velocidadeMedia() {
        val est = Estatisticas(
            dias = mapOf(
                "2026-12-19" to DiaLeitura(segundos = 1800, paginas = 15f),
                "2026-12-20" to DiaLeitura(segundos = 1800, paginas = 25f)
            )
        )
        assertEquals(40f, RegrasEstatisticas.paginasPorHora(est), 0.01f)
    }
}
