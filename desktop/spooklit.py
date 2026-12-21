#!/usr/bin/env python3
"""SPOOKLIT // DESKTOP - janela GTK4 do leitor.

O leitor em si vive em spooklit_leitor.py (herdado do READER do Spook).
Este arquivo so monta a janela e o CSS que o leitor espera.
"""
import sys

import gi

gi.require_version("Gtk", "4.0")
gi.require_version("Gdk", "4.0")
from gi.repository import Gtk, Gdk  # noqa: E402

from spooklit_leitor import SpookLitLeitorManager  # noqa: E402

CSS = """
window { background: #0B0A12; color: #F4F1FF; }
.spook-root { background: #0B0A12; padding: 16px; }

/* ── Superficies e tipografia (Material 3 do app Android) ── */
.spook-topbar { background: #16141F; border-radius: 18px; border: 1px solid #2A2736; padding: 14px 16px; }
.spook-title { font-size: 22px; font-weight: 800; color: #FF4D9A; }
.spook-subtitle { font-family: "JetBrains Mono", monospace; font-size: 10px; font-weight: 700; color: #B8B4C8; }
.spook-secao { font-family: "JetBrains Mono", monospace; font-size: 12px; font-weight: 700; color: #FF4D9A; margin-top: 6px; }
.spook-status { font-family: "JetBrains Mono", monospace; font-size: 11px; font-weight: 700; }
.spook-card { background: #16141F; border-radius: 18px; border: 1px solid #3A3648; padding: 14px 16px; }
.spook-livros-sec { font-family: "JetBrains Mono", monospace; font-size: 12px; font-weight: 700; color: #FF4D9A; margin-top: 8px; }
.spook-note { font-size: 11px; color: #B8B4C8; }
.spook-loc { font-size: 13px; color: #F4F1FF; }
.spook-ok { color: #5CE1E6; }
.spook-err { color: #FF5C6C; }
.spook-warn { color: #FF7A45; }

/* ── Entradas, seletores e listas ── */
.spook-input { background: #16141F; color: #F4F1FF; border: 1px solid #3A3648; border-radius: 18px; padding: 9px 16px; font-size: 13px; }
.spook-input:focus { border-color: #FF4D9A; box-shadow: 0 0 0 3px rgba(255, 77, 154, 0.15); }
entry { background: #16141F; color: #F4F1FF; border-radius: 18px; }
dropdown > button { background: #16141F; color: #F4F1FF; border-radius: 50px; border: 1px solid #3A3648; padding: 6px 14px; }
popover > contents { background: #1E1C2A; color: #F4F1FF; border-radius: 14px; }
spinbutton { background: #16141F; color: #F4F1FF; border-radius: 18px; }
checkbutton { color: #F4F1FF; }
separator { background: #2A2736; }
scrollbar slider { background: #3A3648; border-radius: 8px; min-width: 6px; min-height: 6px; }
progressbar > trough { background: #1E2A35; border-radius: 50px; min-height: 6px; }
progressbar > progress { background: #FF4D9A; border-radius: 50px; min-height: 6px; }

/* ── Texto do leitor ── */
.spook-texto, .spook-texto text { background: #0B0A12; color: #F4F1FF; font-size: 15px; }
.spook-texto selection, .spook-texto text selection { background: rgba(92, 225, 230, 0.35); color: #F4F1FF; }
.spook-texto-claro, .spook-texto-claro text { background: #F7F3EA; color: #1B1A22; font-size: 15px; }
.spook-texto-claro selection, .spook-texto-claro text selection { background: rgba(92, 225, 230, 0.45); color: #1B1A22; }
.spook-texto-sepia, .spook-texto-sepia text { background: #F2E8D5; color: #3B2F1E; font-size: 15px; }
.spook-texto-sepia selection, .spook-texto-sepia text selection { background: rgba(255, 196, 0, 0.35); color: #3B2F1E; }

/* ── Botoes e chips (ChipAcao do Android) ── */
button.spook-btn { background: #1E1C2A; color: #F4F1FF; border-radius: 22px; border: 1px solid #3A3648; padding: 7px 16px; font-size: 12px; font-weight: 600; }
button.spook-btn:hover { background: #2A2736; border-color: #6E6A81; }
button.spook-btn:active { background: #16141F; }
button.spook-btn:focus { outline: 2px solid #FF4D9A; outline-offset: 2px; }
button.spook-btn.spook-msi-btn { padding: 6px 11px; }
button.spook-accent { background: #FF4D9A; color: #0B0A12; border: none; font-weight: 700; }
button.spook-accent:hover { background: #FF6BA8; }
button.spook-ok-btn { background: #5CE1E6; color: #0B0A12; border: none; font-weight: 700; }
button.spook-chip { background: #16141F; color: #B8B4C8; border: 1px solid #3A3648; border-radius: 50px; padding: 6px 14px; font-family: "JetBrains Mono", monospace; font-size: 11px; font-weight: 500; }
button.spook-chip:hover { background: #1E1C2A; color: #F4F1FF; }
button.spook-chip.spook-chip-ativo { background: #FF4D9A; color: #0B0A12; border-color: #FF4D9A; font-weight: 700; }
button.spook-chip.spook-chip-ativo-ok { background: #5CE1E6; color: #0B0A12; border-color: #5CE1E6; font-weight: 700; }
button.spook-chip.spook-chip-ativo-sky { background: #38BDF8; color: #0B0A12; border-color: #38BDF8; font-weight: 700; }
button.spook-chip.spook-chip-ativo-warn { background: #FF7A45; color: #0B0A12; border-color: #FF7A45; font-weight: 700; }
.spook-pink { color: #FF4D9A; }
.spook-green { color: #00C853; }
.spook-amber { color: #FFC400; }
.spook-violet { color: #B44AFF; }
.spook-info { color: #B44AFF; }
.spook-sky { color: #38BDF8; }
.spook-msi { font-family: "Material Symbols Rounded"; font-size: 18px; color: #5CE1E6; }
.spook-msi-btn { font-family: "Material Symbols Rounded"; font-size: 16px; color: #5CE1E6; }
.spook-msi-del { color: #FF5C6C; }
.spook-btn-text { font-size: 12px; font-weight: 600; }
.spook-reader-bar { background: #16141F; border-radius: 18px; border: 1px solid #2A2736; padding: 10px 12px; }
.spook-reader-title { font-size: 14px; font-weight: 700; color: #FF4D9A; }
.reader-path { font-size: 11px; font-family: "JetBrains Mono", monospace; color: #A78BFA; }
.reader-hint { font-size: 11px; color: #B8B4C8; }
button.reader-row { padding: 7px 10px; border-radius: 12px; background: #191722; border: 1px solid #2A2736; border-left: 3px solid #7C5CFF; }
button.reader-row:hover { background: #221E33; border-left-color: #FF4D9A; }
button.reader-row-folder { border-left-color: #FFB84D; }
.reader-badge { font-size: 10px; font-weight: 800; padding: 2px 7px; border-radius: 6px; background: rgba(200,200,220,.12); color: #C8C8DC; }
.reader-badge-pdf { background: rgba(255,77,154,.16); color: #FF4D9A; }
.reader-badge-epub { background: rgba(92,225,230,.14); color: #5CE1E6; }
.reader-size { font-size: 10px; color: #8A8F98; font-family: "JetBrains Mono", monospace; }
.reader-count { color: #5CE1E6; font-weight: 700; }
.reader-folder-ico { color: #FFB84D; font-size: 16px; }
"""


class HostLeitor:
    """Interface minima que o leitor espera do antigo overlay."""

    def __init__(self, janela: Gtk.Window):
        self.janela = janela

    def _btn_icone(self, glyph, texto, horizontal=False, texto_css="spook-btn-text"):
        botao = Gtk.Button()
        caixa = Gtk.Box(
            orientation=Gtk.Orientation.HORIZONTAL if horizontal else Gtk.Orientation.VERTICAL,
            spacing=3,
        )
        if glyph:
            icone = Gtk.Label(label=glyph)
            icone.add_css_class("spook-msi-btn")
            caixa.append(icone)
        label = Gtk.Label(label=texto)
        label.add_css_class(texto_css)
        caixa.append(label)
        botao.set_child(caixa)
        return botao

    def _icone_svg(self, _nome, _tamanho=18, _cor="#F4F1FF"):
        # O SpookLit nao depende dos assets de icones do Spook.
        return Gtk.Label(label="")


class SpookLitApp(Gtk.Application):
    def __init__(self):
        super().__init__(application_id="com.taylor.spooklit.desktop")

    def do_activate(self):
        try:
            Gtk.Settings.get_default().set_property("gtk-application-prefer-dark-theme", True)
        except Exception:
            pass
        janela = Gtk.ApplicationWindow(application=self, title="SpookLit")
        janela.set_default_size(980, 760)

        provedor = Gtk.CssProvider()
        provedor.load_from_data(CSS.encode("utf-8"))
        Gtk.StyleContext.add_provider_for_display(
            Gdk.Display.get_default(),
            provedor,
            Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION,
        )

        host = HostLeitor(janela)
        leitor = SpookLitLeitorManager(host)
        janela.set_child(leitor.criar_pagina())
        janela.present()


def main():
    return SpookLitApp().run(sys.argv)


if __name__ == "__main__":
    sys.exit(main())
