package com.taylor.spooklit

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class DiaLeitura(
    val segundos: Long = 0L,
    val paginas: Float = 0f
)

data class MetaLeitura(
    val diariaTipo: String = "minutos", // "minutos" | "paginas"
    val diariaValor: Int = 20,
    val anual: Int = 12
)

data class Estatisticas(
    val dias: Map<String, DiaLeitura> = emptyMap(),
    val concluidos: Map<String, Long> = emptyMap(), // bookId -> ms
    val meta: MetaLeitura = MetaLeitura()
)

/**
 * Regras puras de estatisticas/habito (testaveis na JVM).
 */
object RegrasEstatisticas {

    val FORMATO_DIA: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun chaveDoDia(ms: Long, zona: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zona).toLocalDate().format(FORMATO_DIA)

    fun metaBatida(dia: DiaLeitura?, meta: MetaLeitura): Boolean {
        if (dia == null) return false
        return if (meta.diariaTipo == "paginas") {
            dia.paginas >= meta.diariaValor.coerceAtLeast(1)
        } else {
            dia.segundos >= meta.diariaValor.coerceAtLeast(1) * 60L
        }
    }

    /**
     * Dias seguidos batendo a meta. Se hoje ainda nao bateu, a sequencia de
     * ontem continua valendo (o dia ainda nao acabou).
     */
    fun streakAtual(dias: Map<String, DiaLeitura>, meta: MetaLeitura, hoje: LocalDate): Int {
        val batido = { d: LocalDate -> metaBatida(dias[d.format(FORMATO_DIA)], meta) }
        var cursor = if (batido(hoje)) hoje else hoje.minusDays(1)
        if (!batido(cursor)) return 0
        var total = 0
        while (batido(cursor)) {
            total++
            cursor = cursor.minusDays(1)
        }
        return total
    }

    fun recordeStreak(dias: Map<String, DiaLeitura>, meta: MetaLeitura, hoje: LocalDate): Int {
        val datas = dias.keys.mapNotNull {
            try {
                LocalDate.parse(it, FORMATO_DIA)
            } catch (_: Exception) {
                null
            }
        }.filter { !it.isAfter(hoje) }.sorted()
        if (datas.isEmpty()) return 0
        var melhor = 0
        var atual = 0
        var anterior: LocalDate? = null
        for (d in datas) {
            if (!metaBatida(dias[d.format(FORMATO_DIA)], meta)) continue
            atual = if (anterior != null && anterior!!.plusDays(1) == d) atual + 1 else 1
            anterior = d
            if (atual > melhor) melhor = atual
        }
        return melhor
    }

    fun livrosPorMes(concluidos: Map<String, Long>, zona: ZoneId = ZoneId.systemDefault()): Map<String, Int> {
        val out = sortedMapOf<String, Int>()
        for (ms in concluidos.values) {
            val ym = Instant.ofEpochMilli(ms).atZone(zona).let {
                "%04d-%02d".format(it.year, it.monthValue)
            }
            out[ym] = (out[ym] ?: 0) + 1
        }
        return out
    }

    fun livrosNoAno(concluidos: Map<String, Long>, ano: Int, zona: ZoneId = ZoneId.systemDefault()): Int =
        concluidos.values.count { Instant.ofEpochMilli(it).atZone(zona).year == ano }

    fun paginasPorHora(est: Estatisticas): Float {
        val seg = est.dias.values.sumOf { it.segundos }
        val pag = est.dias.values.sumOf { it.paginas.toDouble() }
        if (seg < 60) return 0f
        return (pag / (seg / 3600.0)).toFloat()
    }
}

/** Persistencia local das estatisticas (JSON em filesDir). */
object EstatisticasStore {
    private const val ARQUIVO = "estatisticas.json"

    private fun arquivo(context: Context) = File(context.filesDir, ARQUIVO)

    fun carregar(context: Context): Estatisticas {
        val f = arquivo(context)
        if (!f.exists()) return Estatisticas()
        return try {
            val raiz = JSONObject(f.readText(Charsets.UTF_8))
            val dias = mutableMapOf<String, DiaLeitura>()
            raiz.optJSONObject("dias")?.let { obj ->
                val chaves = obj.keys()
                while (chaves.hasNext()) {
                    val k = chaves.next()
                    val d = obj.optJSONObject(k) ?: continue
                    dias[k] = DiaLeitura(
                        segundos = d.optLong("segundos", 0L),
                        paginas = d.optDouble("paginas", 0.0).toFloat()
                    )
                }
            }
            val concluidos = mutableMapOf<String, Long>()
            raiz.optJSONObject("concluidos")?.let { obj ->
                val chaves = obj.keys()
                while (chaves.hasNext()) {
                    val k = chaves.next()
                    concluidos[k] = obj.optLong(k, 0L)
                }
            }
            val m = raiz.optJSONObject("meta") ?: JSONObject()
            Estatisticas(
                dias = dias,
                concluidos = concluidos,
                meta = MetaLeitura(
                    diariaTipo = m.optString("diariaTipo", "minutos").let {
                        if (it == "paginas") "paginas" else "minutos"
                    },
                    diariaValor = m.optInt("diariaValor", 20).coerceIn(1, 10000),
                    anual = m.optInt("anual", 12).coerceIn(1, 1000)
                )
            )
        } catch (_: Exception) {
            Estatisticas()
        }
    }

    fun salvar(context: Context, est: Estatisticas) {
        try {
            val raiz = JSONObject()
            val dias = JSONObject()
            for ((k, d) in est.dias) {
                dias.put(k, JSONObject().put("segundos", d.segundos).put("paginas", d.paginas.toDouble()))
            }
            raiz.put("dias", dias)
            val concluidos = JSONObject()
            for ((k, v) in est.concluidos) concluidos.put(k, v)
            raiz.put("concluidos", concluidos)
            raiz.put(
                "meta",
                JSONObject()
                    .put("diariaTipo", est.meta.diariaTipo)
                    .put("diariaValor", est.meta.diariaValor)
                    .put("anual", est.meta.anual)
            )
            arquivo(context).writeText(raiz.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    /** Soma tempo/paginas lidos hoje (um livro por vez). */
    fun registrar(context: Context, bookId: String, segundos: Long, paginas: Float) {
        if (segundos <= 0L && paginas <= 0f) return
        val est = carregar(context)
        val chave = RegrasEstatisticas.chaveDoDia(System.currentTimeMillis())
        val atual = est.dias[chave] ?: DiaLeitura()
        val novo = atual.copy(
            segundos = atual.segundos + segundos.coerceAtLeast(0L),
            paginas = atual.paginas + paginas.coerceAtLeast(0f)
        )
        salvar(context, est.copy(dias = est.dias + (chave to novo)))
    }

    fun definirMeta(context: Context, meta: MetaLeitura) {
        val est = carregar(context)
        salvar(context, est.copy(meta = meta))
    }

    fun marcarConcluido(context: Context, bookId: String, concluido: Boolean) {
        val est = carregar(context)
        val novo = if (concluido) {
            est.concluidos + (bookId to System.currentTimeMillis())
        } else {
            est.concluidos - bookId
        }
        salvar(context, est.copy(concluidos = novo))
    }
}

/**
 * Conta o tempo da sessao de leitura aberta (so enquanto o app esta em primeiro
 * plano) e grava paginas lidas pela evolucao do progresso. Devolve o tempo
 * decorrido da sessao em segundos para o leitor mostrar o timer.
 */
private class AcumuladorSessao {
    var segundos: Long = 0L
    var paginas: Float = 0f
    private var maxPct: Float = 0f
    private var iniciado = false

    fun retomar(progresso: Float, totalPaginas: Int) {
        if (!iniciado) {
            maxPct = progresso.coerceIn(0f, 1f)
            iniciado = true
        } else if (progresso > maxPct) {
            // progresso mudou enquanto pausado (ex.: sincronizou de outro aparelho): so move a base
            maxPct = progresso.coerceIn(0f, 1f)
        }
    }

    fun amostrar(progresso: Float, totalPaginas: Int) {
        val pct = progresso.coerceIn(0f, 1f)
        if (totalPaginas > 0 && pct > maxPct) {
            paginas += (pct - maxPct) * totalPaginas
            maxPct = pct
        }
    }

    fun zerar() {
        segundos = 0L
        paginas = 0f
    }
}

@Composable
fun RegistrarSessaoLeitura(bookId: String, progresso: Float, totalPaginas: Int): Int {
    val context = LocalContext.current
    val progressoAtual by rememberUpdatedState(progresso)
    val totalAtual by rememberUpdatedState(totalPaginas)
    val lifecycleOwner = LocalLifecycleOwner.current
    val acumulador = remember(bookId) { AcumuladorSessao() }
    var ativo by remember(bookId) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var decorrido by remember(bookId) { mutableIntStateOf(0) }

    suspend fun gravar() {
        val seg = acumulador.segundos
        val pag = acumulador.paginas
        if (seg <= 0L && pag <= 0f) return
        acumulador.zerar()
        withContext(Dispatchers.IO) {
            EstatisticasStore.registrar(context.applicationContext, bookId, seg, pag)
        }
    }

    DisposableEffect(lifecycleOwner, bookId) {
        val observer = LifecycleEventObserver { _, evento ->
            when (evento) {
                Lifecycle.Event.ON_RESUME -> {
                    acumulador.retomar(progressoAtual, totalAtual)
                    ativo = true
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    ativo = false
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            val seg = acumulador.segundos
            val pag = acumulador.paginas
            acumulador.zerar()
            if (seg > 0L || pag > 0f) {
                try {
                    EstatisticasStore.registrar(context.applicationContext, bookId, seg, pag)
                } catch (_: Exception) {
                }
            }
        }
    }

    LaunchedEffect(bookId, ativo) {
        if (!ativo) return@LaunchedEffect
        acumulador.retomar(progressoAtual, totalAtual)
        while (ativo) {
            delay(1000)
            decorrido += 1
            acumulador.segundos += 1
            acumulador.amostrar(progressoAtual, totalAtual)
            if (acumulador.segundos >= 15L) {
                val seg = acumulador.segundos
                val pag = acumulador.paginas
                acumulador.zerar()
                withContext(Dispatchers.IO) {
                    EstatisticasStore.registrar(context.applicationContext, bookId, seg, pag)
                }
            }
        }
        gravar()
    }

    return decorrido
}

fun formatarDuracao(segundos: Long): String {
    val s = segundos.coerceAtLeast(0L)
    val h = s / 3600
    val m = (s % 3600) / 60
    val seg = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, seg) else "%02d:%02d".format(m, seg)
}
