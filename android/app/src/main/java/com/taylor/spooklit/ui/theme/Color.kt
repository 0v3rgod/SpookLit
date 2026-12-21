package com.taylor.spooklit.ui.theme

import androidx.compose.ui.graphics.Color

val Primary = Color(0xFFFF4D9A)
val PrimaryVariant = Color(0xFFE040FB)
val Secondary = Color(0xFF5CE1E6)
val Accent = Color(0xFFFF7A45)
val Success = Color(0xFF5CE1E6)
val Error = Color(0xFFFF5C6C)
val Warning = Color(0xFFFF7A45)
val Surface = Color(0xFF16141F)
val SurfaceVariant = Color(0xFF1E1C2A)
val Background = Color(0xFF0B0A12)
val OnPrimary = Color(0xFF0B0A12)
val OnSurface = Color(0xFFF4F1FF)
val OnSurfaceVariant = Color(0xFFB8B4C8)
val OnBackground = Color(0xFFF4F1FF)
val Outline = Color(0xFF3A3648)
val OutlineVariant = Color(0xFF2A2736)

val MatrixGreen = Secondary
val InfoCyan = Color(0xFFB44AFF)
val WarningAmber = Warning
val AlertRed = Error
val TerminalSurface = Surface
val TerminalSurfaceAlt = SurfaceVariant
val HackerGlow = Color(0x33FF4D9A)
val ScanLine = Color(0x0AFF4D9A)

// ───────────────────────── PAD (notas) — neon extra ─────────────────────────
val NeonLime = Color(0xFF9CFF57)
val NeonViolet = Color(0xFFB44AFF)
val NeonSky = Color(0xFF38BDF8)
val NeonAmber = Color(0xFFFFC400)
val NeonMagenta = Color(0xFFFF2FD1)
val PadInk = Color(0xFF07060C)
val PadSurface = Color(0xFF12101B)
val PadSurfaceAlt = Color(0xFF191527)

/** Cores das notas: cada nota ganha uma "assinatura" estavel pelo id. */
val NotaCores = listOf(Primary, Secondary, NeonViolet, NeonLime, NeonAmber, NeonSky)

fun corDaNota(id: String): Color =
    NotaCores[(id.hashCode() and 0x7fffffff) % NotaCores.size]

