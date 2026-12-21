package com.taylor.spooklit

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taylor.spooklit.ui.theme.Background
import com.taylor.spooklit.ui.theme.MatrixGreen
import com.taylor.spooklit.ui.theme.MonoFont
import com.taylor.spooklit.ui.theme.OnSurfaceVariant
import com.taylor.spooklit.ui.theme.Primary
import com.taylor.spooklit.ui.theme.SpookCard
import com.taylor.spooklit.ui.theme.TerminalSurface
import com.taylor.spooklit.ui.theme.WarningAmber
import java.time.LocalDate

@Composable
fun TelaEstatisticas(onVoltar: () -> Unit, onAlterou: () -> Unit = {}) {
    val context = LocalContext.current
    var est by remember { mutableStateOf(EstatisticasStore.carregar(context)) }
    var versao by remember { mutableStateOf(0) }

    val hoje = remember(versao) { LocalDate.now() }
    val chaveHoje = hoje.format(RegrasEstatisticas.FORMATO_DIA)
    val diaHoje = est.dias[chaveHoje] ?: DiaLeitura()
    val streak = RegrasEstatisticas.streakAtual(est.dias, est.meta, hoje)
    val recorde = RegrasEstatisticas.recordeStreak(est.dias, est.meta, hoje)
    val totalSeg = est.dias.values.sumOf { it.segundos }
    val totalPag = est.dias.values.sumOf { it.paginas.toDouble() }.toFloat()
    val pagHora = RegrasEstatisticas.paginasPorHora(est)
    val anoAtual = hoje.year
    val livrosAno = RegrasEstatisticas.livrosNoAno(est.concluidos, anoAtual)
    val porMes = RegrasEstatisticas.livrosPorMes(est.concluidos)
    val mesAtual = "%04d-%02d".format(anoAtual, hoje.monthValue)
    val livrosMes = porMes[mesAtual] ?: 0

    var tipoMeta by remember { mutableStateOf(est.meta.diariaTipo) }
    var valorMeta by remember { mutableStateOf(est.meta.diariaValor.toString()) }
    var valorAnual by remember { mutableStateOf(est.meta.anual.toString()) }
    var novoHorario by remember { mutableStateOf("") }
    var horarios by remember { mutableStateOf(Lembretes.listar(context)) }
    var aviso by remember { mutableStateOf("") }

    val permissaoNotif = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun recarregar() {
        est = EstatisticasStore.carregar(context)
        versao++
        onAlterou()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onVoltar) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = Primary)
            }
            Text(
                "STATISTICS",
                color = Primary,
                fontFamily = MonoFont,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        }

        // ── resumo ──
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(TerminalSurface, SpookCard)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("STREAK", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
                    Text(
                        "$streak ${if (streak == 1) "day" else "days"}",
                        color = Primary,
                        fontFamily = MonoFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("RECORD", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
                    Text(
                        "$recorde ${if (recorde == 1) "day" else "days"}",
                        color = MatrixGreen,
                        fontFamily = MonoFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }
            val meta = est.meta
            val frac = if (meta.diariaTipo == "paginas") {
                if (meta.diariaValor > 0) diaHoje.paginas / meta.diariaValor else 0f
            } else {
                if (meta.diariaValor > 0) diaHoje.segundos.toFloat() / (meta.diariaValor * 60f) else 0f
            }
            Text(
                if (meta.diariaTipo == "paginas") {
                    "Today: ${"%.1f".format(diaHoje.paginas)} / ${meta.diariaValor} pages"
                } else {
                    "Today: ${(diaHoje.segundos / 60).toInt()} / ${meta.diariaValor} minutes"
                },
                color = Color.White,
                fontFamily = MonoFont,
                fontSize = 12.sp
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .background(Color(0xFF242031), RoundedCornerShape(50))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(frac.coerceIn(0f, 1f))
                        .height(8.dp)
                        .background(
                            if (frac >= 1f) MatrixGreen else Primary,
                            RoundedCornerShape(50)
                        )
                )
            }
        }

        // ── numeros gerais ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .background(TerminalSurface, SpookCard)
                    .padding(14.dp)
            ) {
                Text("TOTAL TIME", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
                Text(
                    "${totalSeg / 3600}h ${(totalSeg % 3600) / 60}min",
                    color = Color.White,
                    fontFamily = MonoFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .background(TerminalSurface, SpookCard)
                    .padding(14.dp)
            ) {
                Text("SPEED", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
                Text(
                    if (pagHora > 0f) "${pagHora.toInt()} pages/h" else "—",
                    color = Color.White,
                    fontFamily = MonoFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .background(TerminalSurface, SpookCard)
                    .padding(14.dp)
            ) {
                Text("PAGES READ", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
                Text(
                    "%.1f".format(totalPag),
                    color = Color.White,
                    fontFamily = MonoFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .background(TerminalSurface, SpookCard)
                    .padding(14.dp)
            ) {
                Text("BOOKS THIS MONTH", color = OnSurfaceVariant, fontFamily = MonoFont, fontSize = 10.sp)
                Text(
                    "$livrosMes",
                    color = Color.White,
                    fontFamily = MonoFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
        }

        // ── meta anual ──
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(TerminalSurface, SpookCard)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("YEARLY GOAL", color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold)
            Text(
                "Books finished in $anoAtual: $livrosAno / ${est.meta.anual}",
                color = Color.White,
                fontFamily = MonoFont,
                fontSize = 12.sp
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = valorAnual,
                    onValueChange = { valorAnual = it.filter { c -> c.isDigit() }.take(4) },
                    label = { Text("Books/year") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val n = valorAnual.toIntOrNull()?.coerceIn(1, 1000)
                        if (n != null) {
                            EstatisticasStore.definirMeta(context, est.meta.copy(anual = n))
                            recarregar()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) {
                    Text("SAVE", fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
            if (porMes.isNotEmpty()) {
                val ultimos = porMes.toList().takeLast(6)
                Text(
                    ultimos.joinToString(" · ") { (ym, n) -> "$ym: $n" },
                    color = OnSurfaceVariant,
                    fontFamily = MonoFont,
                    fontSize = 10.sp
                )
            }
        }

        // ── meta diaria ──
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(TerminalSurface, SpookCard)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("DAILY GOAL", color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipAcao("Minutes", selecionado = tipoMeta == "minutos") { tipoMeta = "minutos" }
                ChipAcao("Pages", selecionado = tipoMeta == "paginas") { tipoMeta = "paginas" }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = valorMeta,
                    onValueChange = { valorMeta = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text(if (tipoMeta == "paginas") "Pages/day" else "Minutes/day") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val n = valorMeta.toIntOrNull()?.coerceIn(1, 10000)
                        if (n != null) {
                            EstatisticasStore.definirMeta(
                                context,
                                est.meta.copy(diariaTipo = tipoMeta, diariaValor = n)
                            )
                            recarregar()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = Color.Black)
                ) {
                    Text("SAVE", fontFamily = MonoFont, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }

        // ── ultimos 7 dias ──
        val ultimos7 = remember(versao, est) {
            (0..6).map { volta ->
                val d = hoje.minusDays((6 - volta).toLong())
                val chave = d.format(RegrasEstatisticas.FORMATO_DIA)
                Triple(d, est.dias[chave] ?: DiaLeitura(), RegrasEstatisticas.metaBatida(est.dias[chave], est.meta))
            }
        }
        val maxSeg = (ultimos7.maxOfOrNull { it.second.segundos } ?: 0L).coerceAtLeast(1L)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(TerminalSurface, SpookCard)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("LAST 7 DAYS", color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                ultimos7.forEach { (d, dia, batida) ->
                    val altura = (4 + (dia.segundos.toFloat() / maxSeg * 64f)).toInt()
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${(dia.segundos / 60).toInt()}",
                            color = OnSurfaceVariant,
                            fontFamily = MonoFont,
                            fontSize = 9.sp
                        )
                        Box(
                            modifier = Modifier
                                .width(22.dp)
                                .height(altura.dp)
                                .background(if (batida) MatrixGreen else Primary, RoundedCornerShape(6.dp))
                        )
                        Text(
                            when (d.dayOfWeek.value) {
                                1 -> "Mon"; 2 -> "Tue"; 3 -> "Wed"; 4 -> "Thu"; 5 -> "Fri"; 6 -> "Sat"; else -> "Sun"
                            },
                            color = OnSurfaceVariant,
                            fontFamily = MonoFont,
                            fontSize = 9.sp
                        )
                    }
                }
            }
            Text(
                "Height = minutes read; green = goal met.",
                color = OnSurfaceVariant,
                fontFamily = MonoFont,
                fontSize = 9.sp
            )
        }

        // ── lembretes ──
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(TerminalSurface, SpookCard)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("DAILY REMINDERS", color = Primary, fontFamily = MonoFont, fontWeight = FontWeight.Bold)
            Text(
                "Local SpookLit notification at the chosen time (24h, e.g. 20:30).",
                color = OnSurfaceVariant,
                fontFamily = MonoFont,
                fontSize = 10.sp
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = novoHorario,
                    onValueChange = { novoHorario = it.take(5) },
                    placeholder = { Text("HH:mm") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = {
                    val hora = Lembretes.normalizarHora(novoHorario)
                    if (hora == null) {
                        aviso = "Invalid time (use HH:mm, e.g. 20:30)"
                    } else {
                        if (Build.VERSION.SDK_INT >= 33) {
                            permissaoNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        horarios = Lembretes.adicionar(context, hora)
                        novoHorario = ""
                        aviso = "Daily reminder at $hora scheduled."
                    }
                }) {
                    Icon(Icons.Filled.Add, contentDescription = "Add reminder", tint = Primary)
                }
            }
            if (horarios.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    horarios.forEach { h ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ChipAcao(
                                texto = h,
                                selecionado = true
                            ) { }
                            IconButton(
                                onClick = {
                                    horarios = Lembretes.remover(context, h)
                                    aviso = "Reminder at $h removed."
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = "Remove $h",
                                    tint = WarningAmber,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
            if (aviso.isNotBlank()) {
                Text(aviso, color = MatrixGreen, fontFamily = MonoFont, fontSize = 10.sp)
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "Finished books = marked as \"read\" in the library or read to the end.",
            color = OnSurfaceVariant,
            fontFamily = MonoFont,
            fontSize = 9.sp
        )
    }
}
