#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
SPOOKLIT - Cross-Device Reading Module
Standalone GTK4 desktop app (extraido do Spook)
SPOOK Palette: #0B0A12, #16141F, #5CE1E6, #FF4D9A, #00C853, JetBrains Mono

Okular-inspired features:
- High-fidelity rendering (PyMuPDF / fitz)
- Terminal Dark Inverted mode (inverts colors for black bg, readable text)
- Table of Contents (TOC)
- Dynamic zoom and page fit
- Jump to page number
- Full keyboard navigation (PageUp/Down, arrows, j/k, space)
- Auto-sync with Spook Relay (hub configured locally in ~/.config/spook/hosts.json)
- Cross-device position sync (SHA-256 book ID)
"""

import os
import sys
import json
import time
import hashlib
import threading
import subprocess
import shutil
import urllib.parse
from pathlib import Path
from datetime import date, datetime
from typing import Optional, Dict, Any, List

import fitz  # PyMuPDF
import socketio

import gi
gi.require_version("Gtk", "4.0")
gi.require_version("Gdk", "4.0")
from gi.repository import Gtk, Gdk, GLib, Pango, Gio


def _btn_glyph(glifo, dica=""):
    """Botao com icone Material Symbols Rounded (mesmo conjunto do app Android).

    A classe vai TAMBEM no label interno: no GTK4 o tema pinta o label e a cor
    definida no no do Button nao chega nele (icone sairia sem cor).
    """
    b = Gtk.Button(label=glifo)
    b.add_css_class("spook-msi-btn")
    filho = b.get_child()
    if filho is not None:
        filho.add_css_class("spook-msi-btn")
    if dica:
        b.set_tooltip_text(dica)
    return b

# ============================ CONFIG ============================

import hub_router
import nucleo
import ia_spook

def _get_hub_url() -> str:
    return hub_router.get_hub_url()

TOKEN_FILE = Path.home() / ".spooklit" / "token.txt"
CACHE_DIR = Path.home() / ".cache" / "spooklit"

# Dados locais do nucleo (organizacao, estatisticas, destaques, estudo...).
# Mesmo formato JSON do app Android.
DADOS_LOCAIS = Path(
    os.environ.get("SPOOKLIT_DADOS_LOCAIS") or (Path.home() / ".local" / "share" / "spooklit")
)
POSICOES_FILE = CACHE_DIR / "positions.json"
LIVROS_FILE = CACHE_DIR / "books.json"  # Persisted book list on Arch

# Local books folder (mirrors Android's SpookReader)
SPOOK_READER_DIR = Path.home() / "SpookLit"

# Only user-opened files are tracked (no remote listing)
# Files are added via "OPEN FILE" button or from Hub
import socket
DEVICE_ID = os.environ.get("SPOOKLIT_DEVICE", "desktop-" + (socket.gethostname() or "arch").split(".")[0])


def carregar_token() -> str:
    try:
        if TOKEN_FILE.exists():
            return TOKEN_FILE.read_text(encoding="utf-8").strip()
    except Exception:
        pass
    return ""


def calcular_book_id(caminho: Path) -> str:
    """SHA-256 of file for canonical cross-device identity."""
    h = hashlib.sha256()
    with caminho.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def formatar_tamanho(bytes_: int) -> str:
    for unit in ["B", "KB", "MB", "GB"]:
        if bytes_ < 1024:
            return f"{bytes_:.1f} {unit}"
        bytes_ /= 1024
    return f"{bytes_:.1f} TB"


# ============================ GERENCIADOR DO LEITOR ============================

class SpookLitLeitorManager:
    def __init__(self, overlay_app):
        self.app = overlay_app
        self.token = carregar_token()
        CACHE_DIR.mkdir(parents=True, exist_ok=True)
        SPOOK_READER_DIR.mkdir(parents=True, exist_ok=True)

        self.posicoes: Dict[str, Dict[str, Any]] = self._carregar_posicoes()
        self.livros_lista: List[Dict[str, Any]] = self._carregar_livros()
        self.sio: Optional[socketio.Client] = None
        self.sio_conectado = False
        self.pendentes_pull: Dict[str, Any] = {}

        # Estado do livro atualmente aberto
        self.livro_atual: Optional[Dict[str, Any]] = None
        self.doc: Optional[fitz.Document] = None
        self.pagina_atual: int = 0
        self.total_paginas: int = 0
        self.zoom: float = 1.25
        self.modo_escuro: bool = True  # Default: Terminal Inverted
        self.debounce_timer: Optional[int] = None
        self.ultimo_dispositivo: str = ""

        # Leitura de texto (TXT/EPUB): paginas de texto em vez de imagens
        self.modo_texto: bool = False
        self.texto_paginas: List[str] = []
        self.texto_capitulos: List[tuple] = []  # (titulo, pagina_inicial)
        self.texto_imagens: List[list] = []     # por pagina: [(nome, bytes)]
        self.fonte_texto: float = 15.0
        self.fonte_familia: str = "Sans"
        self.espacamento_texto: float = 1.4
        self.tema_texto: str = "escuro"  # "escuro" | "claro" | "sepia"

        # Lembretes de leitura (so enquanto o app estiver aberto)
        self._lembretes_disparados = set()

        # Leitura guiada (acessibilidade)
        self.leitura_guiada = False
        self._linha_guiada = 0

        # Sincronismo v2 (uma ficha por livro)
        self._supress_sync = 0            # >0: render de restauracao, nao emitir
        self._ultimo_em_local = 0         # em da ultima posicao que EU escrevi
        self._em_abertura = 0             # em da posicao com que abri o livro
        self._baixando: set = set()       # bookIds com download em andamento
        self._remoto_pendente: Optional[Dict[str, Any]] = None
        self.btn_chip_remoto: Optional[Gtk.Button] = None
        self._chip_alvo: Optional[int] = None
        self._pagina_abertura: int = 0

        # Widgets
        self.categoria_ativa = "ALL"

        # Organizacao/estatisticas locais (mesmo formato JSON do Android)
        DADOS_LOCAIS.mkdir(parents=True, exist_ok=True)
        self.metas = nucleo.BibliotecaStore.carregar(DADOS_LOCAIS)
        self.filtro_biblioteca = ("todos", "")
        self._filtros = [("todos", "", "Todos")]
        self._supress_filtro = False

        # Sessao de leitura (timer na barra + estatisticas)
        self._sessao_acc = None
        self._sessao_timer_id = None
        self._sessao_livro_id = ""
        self._sessao_decorrido = 0

        # Ultima versao vista de cada documento no Hub (evita reenviar em loop)
        self._docs_em_remoto: Dict[tuple, int] = {}

        # IA do Spook (namespace /ia do relay)
        self.ia_spook = ia_spook.IaSpook()

        self._iniciar_socketio()

    # ── SOCKET.IO SYNC WITH ORACLE RELAY ──

    def _iniciar_socketio(self):
        def _conectar():
            try:
                # Desabilita reconexao automatica: reconectamos manualmente via
                # hub_router.set_failover_callback() para apontar para o hub ativo.
                self.sio = socketio.Client(reconnection=False)

                @self.sio.event
                def connect():
                    self.sio_conectado = True
                    GLib.idle_add(self._atualizar_badge_sync)
                    self._pedir_prateleira()
                    self._reenviar_posicoes_pendentes()
                    self._docs_sincronizar()
                    if self.livro_atual and self.livro_atual.get("bookId"):
                        try:
                            self.sio.emit("livro_puxar", {"bookId": self.livro_atual["bookId"]})
                        except Exception:
                            pass

                @self.sio.event
                def connect_error(data):
                    pass

                @self.sio.event
                def connect_timeout(data):
                    pass

                @self.sio.event
                def error(data):
                    pass

                @self.sio.event
                def disconnect():
                    self.sio_conectado = False
                    GLib.idle_add(self._atualizar_badge_sync)

                @self.sio.on("prateleira_lista")
                def on_prateleira(dados):
                    livros = (dados or {}).get("livros") or []
                    GLib.idle_add(lambda: self._receber_prateleira(livros))

                @self.sio.on("livro_resposta")
                def on_livro_resposta(dados):
                    livro = (dados or {}).get("livro")
                    if livro:
                        GLib.idle_add(lambda: self._aplicar_ficha(livro, abertura=True))

                @self.sio.on("livro_estado")
                def on_livro_estado(dados):
                    livro = (dados or {}).get("livro")
                    if livro:
                        GLib.idle_add(lambda: self._aplicar_ficha(livro, abertura=False))

                @self.sio.on("doc_resposta")
                def on_doc_resposta(dados):
                    dados = dados or {}
                    docs = dados.get("docs")
                    if docs is None and dados.get("doc"):
                        docs = [dados["doc"]]
                    if docs is not None:
                        GLib.idle_add(lambda: self._docs_receber(docs))

                @self.sio.on("doc_estado")
                def on_doc_estado(dados):
                    doc = (dados or {}).get("doc")
                    if doc:
                        GLib.idle_add(lambda: self._docs_receber([doc]))

                self.sio.connect(_get_hub_url(), auth={"token": self.token}, wait_timeout=10)
            except Exception:
                self.sio_conectado = False

        threading.Thread(target=_conectar, daemon=True).start()

        # Registra callback de failover: reconecta ao novo hub ativo
        def _on_failover(_is_reserve: bool):
            try:
                if self.sio and self.sio.connected:
                    self.sio.disconnect()
            except Exception:
                pass
            threading.Thread(target=_conectar, daemon=True).start()

        hub_router.set_failover_callback(_on_failover)

    # ── PRATELEIRA / FICHAS ──

    def _pedir_prateleira(self):
        if self.sio and self.sio_conectado:
            try:
                self.sio.emit("prateleira_listar", {"deviceId": DEVICE_ID})
            except Exception:
                pass

    def _ficha(self, book_id: str) -> Optional[Dict[str, Any]]:
        for livro in self.livros_lista:
            if livro.get("bookId") == book_id:
                return livro
        return None

    def _upsert_ficha(self, livro: Dict[str, Any]) -> Optional[Dict[str, Any]]:
        book_id = livro.get("bookId")
        if not book_id:
            return None
        for i, local in enumerate(self.livros_lista):
            if local.get("bookId") == book_id:
                self.livros_lista[i] = livro
                return livro
        self.livros_lista.append(livro)
        return livro

    def _caminho_local(self, book_id: str, ext: Optional[str] = None) -> Optional[Path]:
        """Arquivo do livro nesta maquina: ~/SpookReader/<bookId>.<ext>."""
        try:
            if book_id and ext:
                p = SPOOK_READER_DIR / f"{book_id}.{ext.lower()}"
                if p.exists() and p.stat().st_size > 0:
                    return p
            if book_id:
                for f in SPOOK_READER_DIR.glob(f"{book_id}.*"):
                    if f.is_file() and f.stat().st_size > 0:
                        return f
        except Exception:
            pass
        return None

    def _receber_prateleira(self, livros: List[Dict[str, Any]]):
        for livro in livros or []:
            if isinstance(livro, dict) and livro.get("bookId"):
                self._upsert_ficha(livro)
        self._salvar_livros()
        self._carregar_biblioteca()
        self._agendar_downloads()

    def _aplicar_ficha(self, livro: Dict[str, Any], abertura: bool = False):
        book_id = livro.get("bookId")
        if not book_id:
            return
        self._upsert_ficha(livro)
        self._salvar_livros()

        ret = livro.get("retomar") or {}
        em_ret = int(ret.get("em") or 0)
        em_local = int((self.posicoes.get(book_id) or {}).get("updatedAt") or 0)
        if em_ret and em_ret >= em_local:
            self.posicoes[book_id] = {
                "page": ret.get("page", 0),
                "offsetY": ret.get("offsetY", 0.0),
                "percent": ret.get("percent", 0.0),
                "lastDevice": ret.get("device", ""),
                "updatedAt": em_ret,
            }
            self._salvar_posicoes()

        if self.livro_atual and self.livro_atual.get("bookId") == book_id:
            em = int(ret.get("em") or 0)
            dev = str(ret.get("device") or "")
            if abertura:
                if em > self._em_abertura and int(ret.get("page") or 0) != self.pagina_atual:
                    self._aplicar_posicao_remota(int(ret.get("page") or 0), dev)
                    self._pagina_abertura = self.pagina_atual
                self._em_abertura = max(self._em_abertura, em)
            elif (dev and dev != DEVICE_ID and em > max(self._em_abertura, self._ultimo_em_local)):
                # Auto-follow (pedido do Taylor): o outro aparelho virou a pagina,
                # este pula junto. _aplicar_posicao_remota NAO reemite, entao nao
                # ha ping-pong entre os dois.
                alvo = int(ret.get("page") or 0)
                if alvo != self.pagina_atual:
                    self._aplicar_posicao_remota(alvo, dev)
                self._em_abertura = max(self._em_abertura, em)
            elif dev == DEVICE_ID:
                self._esconder_chip_remoto()

        self._carregar_biblioteca()
        self._agendar_downloads()

    def _reenviar_posicoes_pendentes(self):
        """Ao reconectar: sobe posicoes locais que o relay ainda nao tem."""
        if not (self.sio and self.sio_conectado):
            return
        for book_id, pos in list(self.posicoes.items()):
            ficha = self._ficha(book_id) or {}
            ret = ficha.get("retomar") or {}
            if int(pos.get("updatedAt") or 0) > int(ret.get("em") or 0):
                try:
                    self.sio.emit("livro_atualizar", {
                        "bookId": book_id,
                        "deviceId": DEVICE_ID,
                        "page": pos.get("page", 0),
                        "offsetY": pos.get("offsetY", 0.0),
                        "percent": pos.get("percent", 0.0),
                        "em": int(pos.get("updatedAt") or 0),
                        "origem": "leitura",
                    })
                except Exception:
                    pass

    # ── DOWNLOAD / UPLOAD ──

    def _agendar_downloads(self):
        """Auto-download: toda ficha na prateleira que nao existe aqui, baixa sozinha."""
        if not self.sio_conectado:
            return
        for ficha in list(self.livros_lista):
            book_id = ficha.get("bookId")
            if not book_id or ficha.get("removido"):
                continue
            if self._caminho_local(book_id, ficha.get("ext")):
                continue
            if not (ficha.get("arquivo") or {}).get("noDrive"):
                continue
            if book_id in self._baixando:
                continue
            self._baixando.add(book_id)
            threading.Thread(target=self._baixar_livro, args=(ficha,), daemon=True).start()

    def _http_atualizar(self, book_id: str, payload: Dict[str, Any]) -> bool:
        """Mesma semantica LWW do socket, mas por HTTP (socket da VM pode cair)."""
        for tentativa in range(2):
            url = _get_hub_url().rstrip("/")
            try:
                import requests
                r = requests.post(
                    f"{url}/livros/{book_id}",
                    headers={"Authorization": f"Bearer {self.token}"},
                    json=payload, timeout=(5, 20),
                )
                if r.ok:
                    return True
                if r.status_code >= 500 and tentativa == 0:
                    hub_router.mark_hub_unhealthy()
                    continue
                return False
            except Exception:
                if tentativa == 0:
                    hub_router.mark_hub_unhealthy()
                    continue
                return False
        return False

    def _http_apagar(self, book_id: str) -> bool:
        for tentativa in range(2):
            url = _get_hub_url().rstrip("/")
            try:
                import requests
                r = requests.delete(
                    f"{url}/livros/{book_id}",
                    headers={"Authorization": f"Bearer {self.token}"},
                    timeout=(5, 20),
                )
                if r.ok:
                    return True
                if r.status_code >= 500 and tentativa == 0:
                    hub_router.mark_hub_unhealthy()
                    continue
                return False
            except Exception:
                if tentativa == 0:
                    hub_router.mark_hub_unhealthy()
                    continue
                return False
        return False

    def _baixar_livro(self, ficha: Dict[str, Any], abrir: bool = False):
        book_id = ficha.get("bookId") or ""
        ext = (ficha.get("ext") or "pdf").lower()
        titulo = (ficha.get("titulo") or "")[:40]
        try:
            GLib.idle_add(lambda: self._set_status_sync(f"⇣ Downloading {titulo}..."))
            import requests
            url = f"{_get_hub_url()}/livros/{book_id}/arquivo"
            destino = SPOOK_READER_DIR / f"{book_id}.{ext}"
            parcial = destino.with_suffix(destino.suffix + ".part")
            with requests.get(url, headers={"Authorization": f"Bearer {self.token}"},
                              stream=True, timeout=(10, 900)) as r:
                r.raise_for_status()
                with open(parcial, "wb") as f:
                    for pedaco in r.iter_content(256 * 1024):
                        if pedaco:
                            f.write(pedaco)
            if calcular_book_id(parcial) != book_id:
                parcial.unlink(missing_ok=True)
                raise RuntimeError("sha256 mismatch")
            os.replace(parcial, destino)
            ficha["arquivo"] = {**(ficha.get("arquivo") or {}), "noDrive": True}
            GLib.idle_add(lambda: self._set_status_sync(f"✓ {titulo} downloaded"))
            GLib.idle_add(self._carregar_biblioteca)
            if abrir:
                GLib.idle_add(lambda: self._abrir_livro({**ficha, "caminho": str(destino)}))
        except Exception as e:
            msg = str(e)
            if "parcial" in dir():
                try:
                    parcial.unlink(missing_ok=True)
                except Exception:
                    pass
            GLib.idle_add(lambda: self._set_status_sync(f"✕ download failed: {msg}"))
        finally:
            self._baixando.discard(book_id)

    def _publicar_livro(self, caminho: Path, titulo: str = ""):
        """Sobe o arquivo pro Hub (auto-upload ao importar).

        Vai por HTTP de proposito: nao depende do socket da VM.
        """
        if not self.token:
            return

        def _up():
            try:
                import requests
                mime = {
                    ".pdf": "application/pdf",
                    ".epub": "application/epub+zip",
                    ".txt": "text/plain",
                }.get(caminho.suffix.lower(), "application/octet-stream")
                with open(caminho, "rb") as f:
                    r = requests.post(
                        f"{_get_hub_url()}/livros",
                        headers={"Authorization": f"Bearer {self.token}"},
                        files={"file": (caminho.name, f, mime)},
                        data={"deviceId": DEVICE_ID, "titulo": titulo or caminho.stem},
                        timeout=(10, 900),
                    )
                r.raise_for_status()
                GLib.idle_add(lambda: self._set_status_sync(f"✓ {titulo or caminho.stem} published"))
            except Exception as e:
                msg = str(e)
                GLib.idle_add(lambda: self._set_status_sync(f"✕ publish failed: {msg}"))

        threading.Thread(target=_up, daemon=True).start()

    def _atualizar_badge_sync(self):
        if self.status_biblioteca_label:
            if self.sio_conectado:
                self.status_biblioteca_label.set_text("● HUB ONLINE")
                self.status_biblioteca_label.remove_css_class("spook-err")
                self.status_biblioteca_label.add_css_class("spook-ok")
            else:
                self.status_biblioteca_label.set_text("○ ORACLE OFFLINE (LOCAL MODE)")
                self.status_biblioteca_label.remove_css_class("spook-ok")
                self.status_biblioteca_label.add_css_class("spook-err")

    def _aplicar_posicao_remota(self, pagina: int, dispositivo: str):
        """Pula para a pagina do outro aparelho SEM reemitir (evita o eco que
        apagava a posicao de quem estava lendo)."""
        if 0 <= pagina < self.total_paginas and pagina != self.pagina_atual:
            self._cancelar_sync()
            self.pagina_atual = pagina
            dev_str = "Poco X7" if "poco" in dispositivo.lower() else (dispositivo or "remote")
            self._set_status_sync(f"Position restored from {dev_str}: page {pagina + 1}")
            self._supress_sync += 1
            try:
                self._renderizar_pagina_atual()
            finally:
                self._supress_sync -= 1
            self._esconder_chip_remoto()

    def _notificar_remoto(self, msg: str):
        self._set_status_sync(f"● {msg}")

    def _set_status_sync(self, texto: str):
        if self.label_status_sync:
            self.label_status_sync.set_text(texto)

    def _carregar_posicoes(self) -> Dict[str, Dict[str, Any]]:
        try:
            if POSICOES_FILE.exists():
                return json.loads(POSICOES_FILE.read_text(encoding="utf-8"))
        except Exception:
            pass
        return {}

    def _salvar_posicoes(self):
        try:
            POSICOES_FILE.write_text(json.dumps(self.posicoes, ensure_ascii=False, indent=2), encoding="utf-8")
        except Exception:
            pass

    def _carregar_livros(self) -> List[Dict[str, Any]]:
        """Load persisted book list from local cache."""
        try:
            if LIVROS_FILE.exists():
                return json.loads(LIVROS_FILE.read_text(encoding="utf-8"))
        except Exception:
            pass
        return []

    def _salvar_livros(self):
        """Cache local da prateleira (modo offline). O relay e a fonte da verdade."""
        try:
            LIVROS_FILE.write_text(json.dumps(self.livros_lista, ensure_ascii=False, indent=2), encoding="utf-8")
        except Exception:
            pass

    def _emitir_atualizacao(self):
        if not self.livro_atual:
            return
        book_id = self.livro_atual.get("bookId")
        if not book_id:
            return
        
        pct = (self.pagina_atual + 1) / self.total_paginas if self.total_paginas > 0 else 0.0
        agora = int(time.time() * 1000)
        self._ultimo_em_local = agora

        # Salva localmente (fallback offline)
        self.posicoes[book_id] = {
            "page": self.pagina_atual,
            "offsetY": 0.0,
            "percent": pct,
            "lastDevice": DEVICE_ID,
            "updatedAt": agora,
        }
        self._salvar_posicoes()

        # Bônus de interoperabilidade com o Okular
        if not self.modo_texto:
            self._atualizar_okular_docdata(self.livro_atual.get("caminho"), self.pagina_atual)

        # Ficha local: retomar vira a posicao global
        ficha = self._ficha(book_id)
        if ficha is not None:
            ficha["retomar"] = {"page": self.pagina_atual, "offsetY": 0.0, "percent": pct,
                                "device": DEVICE_ID, "em": agora}
        payload = {
            "bookId": book_id,
            "deviceId": DEVICE_ID,
            "page": self.pagina_atual,
            "offsetY": 0.0,
            "percent": pct,
            "em": agora,
            "origem": "leitura",
            "titulo": self.livro_atual.get("titulo", ""),
            "ext": self.livro_atual.get("ext", ""),
            "tamanho": self.livro_atual.get("tamanho", 0),
        }
        if self.sio and self.sio_conectado:
            try:
                self.sio.emit("livro_atualizar", payload)
                self._set_status_sync(f"✓ Relay: page {self.pagina_atual + 1}")
            except Exception:
                corpo = {k: v for k, v in payload.items() if k != "bookId"}
                if self._http_atualizar(book_id, corpo):
                    self._set_status_sync(f"✓ HTTP: page {self.pagina_atual + 1}")
                else:
                    self._set_status_sync(f"Offline: saved locally (page {self.pagina_atual + 1})")
        else:
            corpo = {k: v for k, v in payload.items() if k != "bookId"}
            if self._http_atualizar(book_id, corpo):
                self._set_status_sync(f"✓ HTTP: page {self.pagina_atual + 1}")
            else:
                self._set_status_sync(f"Offline: saved locally (page {self.pagina_atual + 1})")

    def _atualizar_okular_docdata(self, caminho_str: Optional[str], pagina: int):
        if not caminho_str:
            return
        try:
            p = Path(caminho_str)
            if not p.exists():
                return
            tamanho = p.stat().st_size
            docdata_dir = Path.home() / ".local" / "share" / "okular" / "docdata"
            docdata_dir.mkdir(parents=True, exist_ok=True)
            xml_path = docdata_dir / f"{tamanho}.{p.name}.xml"
            xml_content = f"""<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE documentInfo>
<documentInfo url="{p.absolute()}">
 <generalInfo>
  <history>
   <current viewport="{pagina};C2:0.5:0.0:1"/>
  </history>
  <views>
   <view name="PageView">
    <zoom mode="0" value="1.0"/>
   </view>
  </views>
 </generalInfo>
</documentInfo>
"""
            xml_path.write_text(xml_content, encoding="utf-8")
        except Exception:
            pass

    # ── BUILD READER PAGE ──

    def criar_pagina(self) -> Gtk.Widget:
        self.stack = Gtk.Stack()
        self.stack.set_transition_type(Gtk.StackTransitionType.SLIDE_LEFT_RIGHT)
        self.stack.set_transition_duration(180)

        self.box_biblioteca = self._construir_biblioteca()
        self.box_visualizador = self._construir_visualizador()

        self.stack.add_named(self.box_biblioteca, "biblioteca")
        self.stack.add_named(self.box_visualizador, "visualizador")
        self.stack.set_visible_child_name("biblioteca")

        GLib.timeout_add_seconds(10, self._docs_tick)
        GLib.timeout_add_seconds(20, self._checar_lembretes)
        return self.stack

    def _construir_biblioteca(self) -> Gtk.Widget:
        raiz = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        raiz.add_css_class("spook-root")

        # Header (duas linhas: titulo/status e botoes que quebram em 460 px)
        cabeca = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        cabeca.add_css_class("spook-topbar")
        linha_tit = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        tit_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
        tit = Gtk.Label(label="SPOOKLIT", xalign=0)
        tit.add_css_class("spook-title")
        sub = Gtk.Label(label="HUB · CROSS-DEVICE", xalign=0)
        sub.add_css_class("spook-subtitle")
        tit_box.append(tit)
        tit_box.append(sub)
        linha_tit.append(tit_box)

        spacer = Gtk.Box()
        spacer.set_hexpand(True)
        linha_tit.append(spacer)

        self.status_biblioteca_label = Gtk.Label(label="● HUB", xalign=1)
        self.status_biblioteca_label.add_css_class("spook-status")
        self.status_biblioteca_label.add_css_class("spook-ok")
        linha_tit.append(self.status_biblioteca_label)
        cabeca.append(linha_tit)

        acoes = Gtk.FlowBox()
        acoes.set_selection_mode(Gtk.SelectionMode.NONE)
        acoes.set_max_children_per_line(4)
        acoes.set_min_children_per_line(1)
        acoes.set_homogeneous(False)
        acoes.set_row_spacing(6)
        acoes.set_column_spacing(6)

        btn_abrir = self.app._btn_icone("\ue2c8", "OPEN FILE", horizontal=True)
        btn_abrir.add_css_class("spook-btn")
        btn_abrir.add_css_class("spook-accent")
        btn_abrir.connect("clicked", lambda _: self._escolher_arquivo_local())
        acoes.append(btn_abrir)

        btn_stats = Gtk.Button(label="STATS")
        btn_stats.add_css_class("spook-chip")
        btn_stats.set_tooltip_text("Reading habit, streak and goals")
        btn_stats.connect("clicked", lambda _: self._abrir_dialogo_estatisticas())
        acoes.append(btn_stats)

        btn_vocab = Gtk.Button(label="VOCAB")
        btn_vocab.add_css_class("spook-chip")
        btn_vocab.set_tooltip_text("Vocabulary and spaced review")
        btn_vocab.connect("clicked", lambda _: self._abrir_dialogo_vocabulario())
        acoes.append(btn_vocab)

        btn_lembretes = Gtk.Button(label="REMINDERS")
        btn_lembretes.add_css_class("spook-chip")
        btn_lembretes.set_tooltip_text("Reading reminders while the app is open")
        btn_lembretes.connect("clicked", lambda _: self._abrir_dialogo_lembretes())
        acoes.append(btn_lembretes)

        btn_citacoes = Gtk.Button(label="QUOTES")
        btn_citacoes.add_css_class("spook-chip")
        btn_citacoes.set_tooltip_text("Favorite quotes from all books")
        btn_citacoes.connect("clicked", lambda _: self._abrir_dialogo_citacoes())
        acoes.append(btn_citacoes)

        cabeca.append(acoes)

        self.banner_lembrete = Gtk.Button(label="")
        self.banner_lembrete.add_css_class("spook-btn")
        self.banner_lembrete.add_css_class("spook-accent")
        self.banner_lembrete.set_visible(False)
        self.banner_lembrete.connect("clicked", lambda _: self.banner_lembrete.set_visible(False))
        cabeca.append(self.banner_lembrete)

        # Filtros em chips (igual a LinhaChips do Android)
        scroll_chips = Gtk.ScrolledWindow()
        scroll_chips.set_policy(Gtk.PolicyType.AUTOMATIC, Gtk.PolicyType.NEVER)
        self.linha_chips = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        scroll_chips.set_child(self.linha_chips)
        cabeca.append(scroll_chips)

        raiz.append(cabeca)

        self.lbl_livros = Gtk.Label(label="YOUR BOOKS (0)", xalign=0)
        self.lbl_livros.add_css_class("spook-livros-sec")
        raiz.append(self.lbl_livros)

        # Library List (ScrolledWindow)
        scroll_livros = Gtk.ScrolledWindow()
        scroll_livros.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll_livros.set_vexpand(True)

        self.lista_livros_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        scroll_livros.set_child(self.lista_livros_box)
        raiz.append(scroll_livros)

        # Load saved positions and rebuild list
        GLib.idle_add(self._carregar_biblioteca)
        return raiz

    def _montar_filtros(self):
        filtros = [("todos", "", "All")]
        for chave, rotulo in nucleo.STATUS_LIVRO:
            filtros.append(("status", chave, rotulo))
        for estante in nucleo.BibliotecaStore.todas_estantes(self.metas):
            filtros.append(("estante", estante, f"@{estante}"))
        for tag in nucleo.BibliotecaStore.todas_tags(self.metas):
            filtros.append(("tag", tag, f"#{tag}"))
        self._filtros = filtros

    def _atualizar_filtros(self):
        self._montar_filtros()
        if not getattr(self, "linha_chips", None):
            return
        self._supress_filtro = True
        try:
            while (c := self.linha_chips.get_first_child()):
                self.linha_chips.remove(c)
            if self.filtro_biblioteca not in [f[:2] for f in self._filtros]:
                self.filtro_biblioteca = ("todos", "")
            for tipo, valor, rotulo in self._filtros:
                chip = Gtk.Button(label=rotulo)
                chip.add_css_class("spook-chip")
                if (tipo, valor) == self.filtro_biblioteca:
                    chip.add_css_class(self._classe_filtro_ativo(tipo, valor))
                chip.connect(
                    "clicked", lambda _b, filtro=(tipo, valor): self._escolher_filtro(filtro)
                )
                self.linha_chips.append(chip)
        finally:
            self._supress_filtro = False

    @staticmethod
    def _classe_filtro_ativo(tipo, valor):
        """Cor do chip selecionado, igual ao Android (corStatus por status)."""
        if tipo == "status":
            return {
                "lendo": "spook-chip-ativo",
                "lido": "spook-chip-ativo-ok",
                "quero_ler": "spook-chip-ativo-sky",
                "abandonado": "spook-chip-ativo-warn",
            }.get(valor, "spook-chip-ativo")
        return "spook-chip-ativo"

    def _escolher_filtro(self, filtro):
        if self._supress_filtro:
            return
        self.filtro_biblioteca = filtro
        self._carregar_biblioteca()

    def _livro_passa_filtro(self, livro: Dict[str, Any]) -> bool:
        tipo, valor = self.filtro_biblioteca
        if tipo == "todos":
            return True
        meta = self.metas.get(str(livro.get("bookId") or ""))
        if meta is None:
            return False
        if tipo == "status":
            return meta.status == valor
        if tipo == "estante":
            return valor in meta.estantes
        if tipo == "tag":
            return valor in meta.tags
        return True

    def _carregar_biblioteca(self):
        if not getattr(self, "lista_livros_box", None):
            return
        while (c := self.lista_livros_box.get_first_child()):
            self.lista_livros_box.remove(c)

        self._atualizar_filtros()
        visiveis = [l for l in self.livros_lista if not l.get("removido")]
        visiveis = [l for l in visiveis if self._livro_passa_filtro(l)]
        if getattr(self, "lbl_livros", None) is not None:
            self.lbl_livros.set_text(f"YOUR BOOKS ({len(visiveis)})")
        if not visiveis:
            caixa_vazia = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
            caixa_vazia.add_css_class("spook-card")
            l1 = Gtk.Label(label="No books in your reading list.", xalign=0)
            l1.add_css_class("spook-loc")
            l2 = Gtk.Label(label="Click '+ OPEN FILE' to add a PDF or EPUB from disk.", xalign=0)
            l2.add_css_class("spook-note")
            caixa_vazia.append(l1)
            caixa_vazia.append(l2)
            self.lista_livros_box.append(caixa_vazia)
            return

        for livro in visiveis:
            self._adicionar_livro_na_lista(livro)

    def _adicionar_livro_na_lista(self, livro: Dict[str, Any]):
        card = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        card.add_css_class("spook-card")

        ext = (livro.get("ext") or "").lower()
        icone_tipo = Gtk.Label(
            label={ "pdf": "[PDF]", "epub": "[EPUB]", "txt": "[TXT]" }.get(ext, f"[{(ext or 'LIVRO').upper()}]")
        )
        icone_tipo.add_css_class("spook-status")
        icone_tipo.add_css_class("spook-warn" if ext == "pdf" else "spook-ok")
        card.append(icone_tipo)

        info_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
        info_box.set_hexpand(True)

        tit = Gtk.Label(label=livro.get("titulo") or "(untitled)", xalign=0)
        tit.add_css_class("spook-loc")
        tit.set_ellipsize(Pango.EllipsizeMode.END)
        info_box.append(tit)

        sub_linha = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        book_id = livro.get("bookId", "")

        # Onde parei: ponteiro global (qualquer aparelho) + de quem foi
        ret = livro.get("retomar") or {}
        pag = int(ret.get("page") or 0)
        pct = float(ret.get("percent") or 0.0)
        dev = str(ret.get("device") or "")
        if ret.get("em"):
            dev_tag = "POCO" if "poco" in dev.lower() else ("ARCH" if "arch" in dev.lower() else dev[:8])
            txt = f"Page {pag + 1}"
            if pct > 0:
                txt += f" ({int(pct * 100)}%)"
            if dev_tag:
                txt += f" • {dev_tag}"
            prog_label = Gtk.Label(label=txt, xalign=0)
            prog_label.add_css_class("spook-status")
            prog_label.add_css_class("spook-ok")
            sub_linha.append(prog_label)

        # Disponibilidade local / na nuvem
        local = self._caminho_local(book_id, ext)
        if local is None:
            tag = Gtk.Label(label="⇣ DOWNLOADING" if book_id in self._baixando else "☁ HUB", xalign=0)
            tag.add_css_class("spook-status")
            tag.add_css_class("spook-note")
            sub_linha.append(tag)

        # Organizacao local: status, avaliacao, estantes e tags
        meta = self.metas.get(book_id)
        if meta is not None:
            if meta.status:
                st = Gtk.Label(label=nucleo.rotulo_status(meta.status) or meta.status, xalign=0)
                st.add_css_class("spook-status")
                st.add_css_class({
                    "lendo": "spook-pink",
                    "lido": "spook-ok",
                    "quero_ler": "spook-sky",
                    "abandonado": "spook-warn",
                }.get(meta.status, "spook-accent"))
                sub_linha.append(st)
            if meta.avaliacao > 0:
                av = Gtk.Label(label="★" * meta.avaliacao, xalign=0)
                av.add_css_class("spook-status")
                av.add_css_class("spook-warn")
                sub_linha.append(av)
            etiquetas = [f"@{e}" for e in meta.estantes] + [f"#{t}" for t in meta.tags]
            if etiquetas:
                et = Gtk.Label(label=" ".join(etiquetas), xalign=0)
                et.add_css_class("spook-status")
                et.add_css_class("spook-info")
                sub_linha.append(et)

        chk_done = Gtk.CheckButton()
        chk_done.set_active(bool(livro.get("done")))
        chk_done.set_tooltip_text("Mark as done")
        chk_done.connect("toggled", lambda b, bid=book_id: self._toggle_done(bid, b.get_active()))
        sub_linha.append(chk_done)

        info_box.append(sub_linha)
        card.append(info_box)

        # O cartao inteiro abre o livro (o botao READ era redundante).
        # Checkbox e botao de remover continuam com o clique proprio deles.
        clique_card = Gtk.GestureClick()
        clique_card.set_button(1)
        clique_card.connect("released", lambda _g, _n, _x, _y: self._abrir_livro(livro))
        info_box.add_controller(clique_card)
        info_box.set_cursor_from_name("pointer")
        info_box.set_tooltip_text("Open this book")

        btn_meta = _btn_glyph("\ue3c9", "Organize book")
        btn_meta.add_css_class("spook-btn")
        btn_meta.set_tooltip_text("Organize: status, rating, notes, shelves, tags")
        btn_meta.connect("clicked", lambda _, liv=livro: self._abrir_dialogo_organizar(liv))
        card.append(btn_meta)

        btn_del = _btn_glyph("\ue872", "Delete")
        btn_del.add_css_class("spook-btn")
        btn_del.add_css_class("spook-msi-btn")
        btn_del.add_css_class("spook-msi-del")
        btn_del.set_tooltip_text("Remove from list")
        self._tint_button(btn_del, "spook-msi-del")
        btn_del.connect("clicked", lambda _, bid=book_id: self._remover_da_lista(bid))
        card.append(btn_del)

        self.lista_livros_box.append(card)

    def _tint_button(self, btn, classe):
        """GTK4: CSS color on Button node doesn't tint internal label.
        Apply class to child (Gtk.Label) so colors show properly."""
        child = btn.get_child()
        if child is not None:
            child.add_css_class(classe)

    def _toggle_done(self, book_id: str, done: bool):
        livro = self._ficha(book_id)
        if livro is not None:
            livro["done"] = done
            livro["doneEm"] = int(time.time() * 1000)
            livro["donePor"] = DEVICE_ID
        payload = {
            "deviceId": DEVICE_ID,
            "done": done, "doneEm": int(time.time() * 1000), "donePor": DEVICE_ID,
        }
        enviado = False
        if self.sio and self.sio_conectado:
            try:
                self.sio.emit("livro_atualizar", {"bookId": book_id, **payload})
                enviado = True
            except Exception:
                pass
        if not enviado:
            self._http_atualizar(book_id, payload)
        self._salvar_livros()
        try:
            nucleo.EstatisticasStore.marcar_concluido(DADOS_LOCAIS, book_id, done)
        except Exception:
            pass
        # Status automatico, como no Android: concluir marca "lido".
        meta = self.metas.get(book_id) or nucleo.MetaLivro()
        novo_status = "lido" if done else ("lendo" if meta.status == "lido" else meta.status)
        if novo_status != meta.status:
            meta.status = novo_status
            self.metas[book_id] = meta
            nucleo.BibliotecaStore.salvar(DADOS_LOCAIS, self.metas)
            GLib.idle_add(self._carregar_biblioteca)

    def _remover_da_lista(self, book_id: str):
        """Remove da LISTA nos dois aparelhos. O arquivo continua no Hub."""
        self.livros_lista = [l for l in self.livros_lista if l.get("bookId") != book_id]
        enviado = False
        if self.sio and self.sio_conectado:
            try:
                self.sio.emit("livro_apagar", {"bookId": book_id, "deviceId": DEVICE_ID})
                enviado = True
            except Exception:
                pass
        if not enviado:
            self._http_apagar(book_id)
        self._salvar_livros()
        self._carregar_biblioteca()

    def _escolher_arquivo_local(self):
        """OPEN FILE now browses the Umbrel reader folder (rclone inbox)."""
        self._abrir_navegador_remoto()

    def _abrir_navegador_remoto(self, inicio="inbox"):
        import requests

        win = Gtk.Window(title="SPOOK // OPEN FILE")
        win.add_css_class("spook")
        win.add_css_class("reader-nav")
        win.set_transient_for(self.app.janela)
        win.set_modal(True)
        win.set_default_size(760, 620)

        raiz = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        raiz.add_css_class("spook-root")
        raiz.set_margin_top(14)
        raiz.set_margin_bottom(14)
        raiz.set_margin_start(16)
        raiz.set_margin_end(16)
        win.set_child(raiz)

        topo = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        if hasattr(self.app, "_icone_svg"):
            try:
                topo.append(self.app._icone_svg("book", 18))
            except Exception:
                pass
        titulo = Gtk.Label(label="OPEN FROM UMBREL", xalign=0)
        titulo.add_css_class("spook-title")
        titulo.set_hexpand(True)
        topo.append(titulo)
        up_btn = _btn_glyph("\ue5c4", "Back")
        up_btn.add_css_class("spook-btn")
        topo.append(up_btn)
        refresh_btn = _btn_glyph("\ue5d5", "Refresh")
        refresh_btn.add_css_class("spook-btn")
        topo.append(refresh_btn)
        raiz.append(topo)

        path_lbl = Gtk.Label(label="data/reader/inbox", xalign=0)
        path_lbl.add_css_class("reader-path")
        path_lbl.set_ellipsize(Pango.EllipsizeMode.START)
        raiz.append(path_lbl)

        hint = Gtk.Label(
            label="Books synced from Google Drive land here. Pick a PDF or EPUB to add it to your shelf.",
            xalign=0,
        )
        hint.add_css_class("reader-hint")
        hint.set_wrap(True)
        raiz.append(hint)

        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_vexpand(True)
        lista = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        scroll.set_child(lista)
        raiz.append(scroll)

        status = Gtk.Label(label="", xalign=0)
        status.add_css_class("spook-note")
        raiz.append(status)

        rodape = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        rodape.set_halign(Gtk.Align.END)
        fechar = _btn_glyph("\ue5cd", "Close")
        fechar.add_css_class("spook-btn")
        fechar.connect("clicked", lambda *_: win.close())
        rodape.append(fechar)
        raiz.append(rodape)

        nav = {"path": inicio or "inbox", "parent": ""}
        carregando = {"sim": False}

        def limpar():
            while (c := lista.get_first_child()):
                lista.remove(c)

        def carregar(rel):
            if carregando["sim"]:
                return
            carregando["sim"] = True
            status.set_text("Loading…")
            up_btn.set_sensitive(False)

            def _work():
                try:
                    r = requests.get(
                        f"{_get_hub_url().rstrip('/')}/leitor/navegar",
                        params={"path": rel or "inbox"},
                        headers={"Authorization": f"Bearer {self.token}"},
                        timeout=20,
                    )
                    r.raise_for_status()
                    dados = r.json()
                except Exception as e:
                    dados = {"ok": False, "erro": str(e)}
                GLib.idle_add(lambda: _render(dados))

            threading.Thread(target=_work, daemon=True).start()

        def _render(dados):
            carregando["sim"] = False
            limpar()
            if not dados.get("ok"):
                status.set_text(f"Could not list folder: {dados.get('erro') or 'unknown error'}")
                return
            nav["path"] = dados.get("path") or ""
            nav["parent"] = dados.get("parent") or ""
            path_lbl.set_text("data/reader/" + (nav["path"] or ""))
            up_btn.set_sensitive(bool(nav["parent"]) and nav["path"] not in ("", "inbox"))
            dirs = dados.get("dirs") or []
            files = dados.get("files") or []
            if not dirs and not files:
                vazio = Gtk.Label(
                    label="This folder is empty.\nRun the Google Drive sync or pick another folder.",
                    xalign=0,
                )
                vazio.add_css_class("spook-note")
                lista.append(vazio)
            for d in dirs:
                row = Gtk.Button()
                row.add_css_class("reader-row")
                row.add_css_class("reader-row-folder")
                box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
                ic = Gtk.Label(label="\ue2c7")
                ic.add_css_class("spook-msi")
                ic.add_css_class("reader-folder-ico")
                box.append(ic)
                nome = Gtk.Label(label=d.get("name") or "", xalign=0)
                nome.set_hexpand(True)
                box.append(nome)
                row.set_child(box)
                row.connect("clicked", lambda _b, rel=d.get("path") or "": carregar(rel))
                lista.append(row)
            for f in files:
                row = Gtk.Button()
                row.add_css_class("reader-row")
                box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
                ext = (f.get("ext") or "").upper()
                tag = Gtk.Label(label=f"[{ext}]")
                tag.add_css_class("reader-badge")
                if ext == "PDF":
                    tag.add_css_class("reader-badge-pdf")
                elif ext == "EPUB":
                    tag.add_css_class("reader-badge-epub")
                box.append(tag)
                nome = Gtk.Label(label=f.get("name") or "", xalign=0)
                nome.set_hexpand(True)
                nome.set_ellipsize(Pango.EllipsizeMode.END)
                box.append(nome)
                tam = Gtk.Label(label=formatar_tamanho(int(f.get("bytes") or 0)))
                tam.add_css_class("reader-size")
                box.append(tam)
                row.set_child(box)
                row.connect("clicked", lambda _b, item=f: importar(item))
                lista.append(row)
            status.set_text(
                f"{len(dirs)} folder(s) · {len(files)} book(s)"
            )
            status.add_css_class("reader-count")

        def importar(item):
            win.set_sensitive(False)
            status.set_text(f"Importing {item.get('name') or 'book'}…")

            def _work():
                try:
                    r = requests.post(
                        f"{_get_hub_url().rstrip('/')}/leitor/importar",
                        headers={"Authorization": f"Bearer {self.token}"},
                        json={
                            "path": item.get("path") or "",
                            "titulo": Path(item.get("name") or "").stem,
                            "deviceId": DEVICE_ID,
                        },
                        timeout=180,
                    )
                    r.raise_for_status()
                    dados = r.json()
                    if not dados.get("ok"):
                        raise RuntimeError(dados.get("erro") or "import failed")
                    livro = dados.get("livro") or {}
                except Exception as e:
                    msg = str(e)
                    def _err():
                        status.set_text(f"Import failed: {msg}")
                        win.set_sensitive(True)
                    GLib.idle_add(_err)
                    return

                def _ok():
                    self._upsert_ficha(livro)
                    self._salvar_livros()
                    self._carregar_biblioteca()
                    self._set_status_sync(f"✓ {livro.get('titulo') or item.get('name')} added")
                    win.close()
                    self._abrir_livro(livro)

                GLib.idle_add(_ok)

            threading.Thread(target=_work, daemon=True).start()

        up_btn.connect("clicked", lambda *_: carregar(nav.get("parent") or "inbox"))
        refresh_btn.connect("clicked", lambda *_: carregar(nav.get("path") or "inbox"))
        carregar(inicio or "inbox")
        win.present()

    def _on_arquivo_escolhido(self, dialog, res):
        """Legacy local file picker kept for compatibility; prefer the remote browser."""
        try:
            f = dialog.open_finish(res)
            if not f:
                return
            caminho = Path(f.get_path())
            ext = caminho.suffix.lower().lstrip(".")
            if ext not in ("pdf", "epub"):
                return
            book_id = calcular_book_id(caminho)
            destino = SPOOK_READER_DIR / f"{book_id}.{ext}"
            if not destino.exists():
                shutil.copyfile(caminho, destino)
            livro = self._ficha(book_id) or {
                "bookId": book_id,
                "titulo": caminho.stem,
                "ext": ext,
                "tamanho": destino.stat().st_size,
                "done": False,
            }
            livro["titulo"] = livro.get("titulo") or caminho.stem
            livro["ext"] = ext
            livro["tamanho"] = destino.stat().st_size
            livro["removido"] = False
            self._upsert_ficha(livro)
            self._salvar_livros()
            self._publicar_livro(destino, titulo=livro["titulo"])
            GLib.idle_add(self._carregar_biblioteca)
            GLib.idle_add(lambda: self._abrir_livro(livro))
        except Exception:
            pass

    # ── DOCUMENT VIEWER ──

    def _construir_visualizador(self) -> Gtk.Widget:
        raiz = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        raiz.add_css_class("spook-root")

        # Top Toolbar: linha 1 (voltar + titulo + pagina) e linha 2 (controles,
        # que quebra sozinha no painel de 460 px)
        toolbar = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        toolbar.add_css_class("spook-reader-bar")
        toolbar.set_margin_bottom(6)
        linha_topo = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)

        btn_voltar = _btn_glyph("\ue5c4", "Back to library")
        btn_voltar.add_css_class("spook-btn")
        btn_voltar.connect("clicked", lambda _: self._fechar_visualizador())
        linha_topo.append(btn_voltar)

        self.label_titulo_leitor = Gtk.Label(label="", xalign=0)
        self.label_titulo_leitor.add_css_class("spook-reader-title")
        self.label_titulo_leitor.set_hexpand(True)
        self.label_titulo_leitor.set_ellipsize(Pango.EllipsizeMode.END)
        linha_topo.append(self.label_titulo_leitor)

        self.label_timer = Gtk.Label(label="")
        self.label_timer.add_css_class("spook-status")
        self.label_timer.add_css_class("spook-accent")
        linha_topo.append(self.label_timer)

        self.label_pagina_leitor = Gtk.Button(label="Page 1 / 1")
        self.label_pagina_leitor.add_css_class("spook-btn")
        self.label_pagina_leitor.connect("clicked", lambda _: self._abrir_dialogo_pular_pagina())
        linha_topo.append(self.label_pagina_leitor)
        toolbar.append(linha_topo)

        controles = Gtk.FlowBox()
        controles.set_selection_mode(Gtk.SelectionMode.NONE)
        controles.set_max_children_per_line(8)
        controles.set_min_children_per_line(1)
        controles.set_homogeneous(False)
        controles.set_row_spacing(6)
        controles.set_column_spacing(6)

        btn_ant = _btn_glyph("\ue5ce", "Previous page")
        btn_ant.add_css_class("spook-btn")
        btn_ant.connect("clicked", lambda _: self._pagina_anterior())
        controles.append(btn_ant)

        btn_prox = _btn_glyph("\ue5cf", "Next page")
        btn_prox.add_css_class("spook-btn")
        btn_prox.connect("clicked", lambda _: self._proxima_pagina())
        controles.append(btn_prox)

        btn_zoom_out = _btn_glyph("\ue900", "Zoom out")
        btn_zoom_out.add_css_class("spook-btn")
        btn_zoom_out.connect("clicked", lambda _: self._alterar_zoom(-0.2))
        controles.append(btn_zoom_out)

        btn_zoom_in = _btn_glyph("\ue8ff", "Zoom in")
        btn_zoom_in.add_css_class("spook-btn")
        btn_zoom_in.connect("clicked", lambda _: self._alterar_zoom(0.2))
        controles.append(btn_zoom_in)

        btn_dark = _btn_glyph("\ue51c", "Dark theme")
        btn_dark.add_css_class("spook-btn")
        btn_dark.add_css_class("spook-ok-btn")
        btn_dark.connect("clicked", lambda b: self._toggle_modo_escuro(b))
        controles.append(btn_dark)

        btn_toc = _btn_glyph("\ue8ef", "Contents")
        btn_toc.add_css_class("spook-btn")
        btn_toc.connect("clicked", lambda _: self._abrir_sumario())
        controles.append(btn_toc)

        btn_estudo = Gtk.Button(label="STUDY")
        btn_estudo.add_css_class("spook-btn")
        btn_estudo.set_tooltip_text("AI study: summary, questions, glossary")
        btn_estudo.connect("clicked", lambda _: self._abrir_painel_estudo())
        btn_estudo.add_css_class("spook-chip-ok")
        controles.append(btn_estudo)

        btn_nota = Gtk.Button(label="NOTES")
        btn_nota.add_css_class("spook-btn")
        btn_nota.set_tooltip_text("Page notes and Markdown export")
        btn_nota.connect("clicked", lambda _: self._abrir_dialogo_notas())
        btn_nota.add_css_class("spook-chip-warn")
        controles.append(btn_nota)

        btn_buscar = Gtk.Button(label="SEARCH")
        btn_buscar.add_css_class("spook-btn")
        btn_buscar.set_tooltip_text("Search inside the book")
        btn_buscar.connect("clicked", lambda _: self._abrir_dialogo_busca())
        btn_buscar.add_css_class("spook-chip-info")
        controles.append(btn_buscar)

        btn_destacar = Gtk.Button(label="HIGHLIGHT")
        btn_destacar.add_css_class("spook-btn")
        btn_destacar.set_tooltip_text("Highlight the selected text")
        btn_destacar.connect("clicked", lambda _: self._destacar_selecao())
        btn_destacar.add_css_class("spook-chip-pink")
        controles.append(btn_destacar)

        btn_dicionario = Gtk.Button(label="DICTIONARY")
        btn_dicionario.add_css_class("spook-btn")
        btn_dicionario.set_tooltip_text("Look up the selected word")
        btn_dicionario.connect("clicked", lambda _: self._abrir_dialogo_dicionario())
        controles.append(btn_dicionario)

        btn_guiada = Gtk.Button(label="GUIDED")
        btn_guiada.add_css_class("spook-btn")
        btn_guiada.set_tooltip_text("Guided reading: one line at a time (arrows, Esc to exit)")
        btn_guiada.connect("clicked", lambda _: self._alternar_leitura_guiada())
        controles.append(btn_guiada)

        btn_ajustes = Gtk.Button(label="Aa")
        btn_ajustes.add_css_class("spook-btn")
        btn_ajustes.set_tooltip_text("Reading settings")
        btn_ajustes.connect("clicked", lambda _: self._abrir_dialogo_ajustes_leitura())
        controles.append(btn_ajustes)
        toolbar.append(controles)

        raiz.append(toolbar)

        # Progress Bar
        self.progress_bar = Gtk.ProgressBar()
        self.progress_bar.set_fraction(0.0)
        self.progress_bar.set_margin_bottom(6)
        raiz.append(self.progress_bar)

        # Page View Area (ScrolledWindow)
        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.AUTOMATIC, Gtk.PolicyType.AUTOMATIC)
        scroll.set_vexpand(True)
        scroll.set_hexpand(True)

        caixa_imagem = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        caixa_imagem.set_halign(Gtk.Align.CENTER)
        caixa_imagem.set_valign(Gtk.Align.START)
        caixa_imagem.set_margin_top(8)
        caixa_imagem.set_margin_bottom(8)

        self.picture_pagina = Gtk.Picture()
        self.picture_pagina.set_can_shrink(True)
        caixa_imagem.append(self.picture_pagina)

        # TXT/EPUB usam texto selecionavel; PDF continua como imagem.
        self.texto_view = Gtk.TextView()
        self.texto_view.set_editable(False)
        self.texto_view.set_cursor_visible(False)
        self.texto_view.set_wrap_mode(Gtk.WrapMode.WORD_CHAR)
        self.texto_view.set_left_margin(18)
        self.texto_view.set_right_margin(18)
        self.texto_view.set_top_margin(14)
        self.texto_view.set_bottom_margin(14)
        self.texto_view.set_pixels_below_lines(3)
        self.texto_view.add_css_class("spook-texto")

        self.stack_pagina = Gtk.Stack()
        self.stack_pagina.add_named(caixa_imagem, "imagem")

        caixa_texto = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        caixa_texto.append(self.texto_view)
        self.imagens_pagina = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        self.imagens_pagina.set_margin_start(18)
        self.imagens_pagina.set_margin_end(18)
        self.imagens_pagina.set_margin_bottom(14)
        caixa_texto.append(self.imagens_pagina)
        self.stack_pagina.add_named(caixa_texto, "texto")
        scroll.set_child(self.stack_pagina)
        raiz.append(scroll)

        # Bottom Status Bar
        rodape = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        rodape.set_margin_top(4)

        self.label_status_sync = Gtk.Label(label="✓ SPOOK READER", xalign=0)
        self.label_status_sync.add_css_class("spook-status")
        self.label_status_sync.add_css_class("spook-ok")
        self.label_status_sync.set_hexpand(True)
        rodape.append(self.label_status_sync)

        # Chip "ARCH p.40 · IR": o outro aparelho virou a pagina neste livro.
        # NUNCA pula sozinho; o usuario decide.
        self.btn_chip_remoto = Gtk.Button(label="")
        self.btn_chip_remoto.add_css_class("spook-btn")
        self.btn_chip_remoto.add_css_class("spook-accent")
        self.btn_chip_remoto.set_visible(False)
        self.btn_chip_remoto.connect("clicked", lambda _b: self._ir_para_chip())
        rodape.append(self.btn_chip_remoto)

        raiz.append(rodape)

        # Keyboard shortcuts
        teclado = Gtk.EventControllerKey()
        teclado.connect("key-pressed", self._on_tecla_leitor)
        raiz.add_controller(teclado)

        return raiz

    def _on_tecla_leitor(self, _ctrl, keyval, _code, _state):
        if self.leitura_guiada:
            if keyval in (Gdk.KEY_Down, Gdk.KEY_j, Gdk.KEY_Page_Down):
                self._linha_guiada += 1
                self._destacar_linha_guiada()
                return True
            if keyval in (Gdk.KEY_Up, Gdk.KEY_k, Gdk.KEY_Page_Up):
                self._linha_guiada = max(0, self._linha_guiada - 1)
                self._destacar_linha_guiada()
                return True
            if keyval == Gdk.KEY_Escape:
                self._alternar_leitura_guiada()
                return True
        if keyval in (Gdk.KEY_Page_Down, Gdk.KEY_Down, Gdk.KEY_j, Gdk.KEY_space):
            self._proxima_pagina()
            return True
        elif keyval in (Gdk.KEY_Page_Up, Gdk.KEY_Up, Gdk.KEY_k):
            self._pagina_anterior()
            return True
        elif keyval in (Gdk.KEY_plus, Gdk.KEY_equal):
            self._alterar_zoom(0.2)
            return True
        elif keyval == Gdk.KEY_minus:
            self._alterar_zoom(-0.2)
            return True
        elif keyval == Gdk.KEY_d:
            self._toggle_modo_escuro(None)
            return True
        elif keyval == Gdk.KEY_Home:
            self._ir_para_pagina(0)
            return True
        elif keyval == Gdk.KEY_End:
            self._ir_para_pagina(self.total_paginas - 1)
            return True
        elif keyval == Gdk.KEY_Escape:
            self._fechar_visualizador()
            return True
        return False

    def _abrir_livro(self, livro: Dict[str, Any]):
        """Abre o livro a partir do arquivo LOCAL (~/SpookReader/<bookId>.<ext>).
        Se ele nao existe aqui mas esta no Hub, baixa e reabre sozinho."""
        book_id = str(livro.get("bookId") or "")
        ext = (livro.get("ext") or "").lower()

        caminho = self._caminho_local(book_id, ext) if book_id else None
        if caminho is None:
            bruto = livro.get("caminho")
            if bruto:
                try:
                    p = Path(bruto)
                    if p.exists() and p.is_file():
                        caminho = p
                        if not book_id:
                            book_id = calcular_book_id(p)
                            livro["bookId"] = book_id
                            ext = p.suffix.lower().lstrip(".")
                except Exception:
                    caminho = None

        if caminho is None:
            if book_id and (livro.get("arquivo") or {}).get("noDrive"):
                if book_id not in self._baixando:
                    self._baixando.add(book_id)
                    self._set_status_sync(f"⇣ Downloading {(livro.get('titulo') or '')[:40]}...")
                    threading.Thread(target=self._baixar_livro, args=(livro, True), daemon=True).start()
            else:
                self._set_status_sync("File not available here: use OPEN FILE or download from the shelf")
            return

        livro["caminho"] = str(caminho)
        livro["bookId"] = book_id
        self.livro_atual = livro

        if not ext:
            ext = caminho.suffix.lower().lstrip(".")
            livro["ext"] = ext

        self.modo_texto = ext in ("txt", "epub")
        titulo_doc = ""
        try:
            if self.doc:
                self.doc.close()
            self.doc = None
            self.texto_paginas = []
            self.texto_capitulos = []
            if self.modo_texto:
                if ext == "epub":
                    titulo_doc, capitulos = nucleo.ler_epub(caminho)
                    if not capitulos:
                        capitulos = [
                            (titulo_doc, nucleo.decodificar_txt(caminho.read_bytes()), [])
                        ]
                else:
                    titulo_doc = caminho.stem
                    capitulos = [
                        (titulo_doc, nucleo.decodificar_txt(caminho.read_bytes()), [])
                    ]
                self.texto_paginas = []
                self.texto_capitulos = []
                self.texto_imagens = []
                for cap_titulo, cap_texto, cap_imgs in capitulos:
                    self.texto_capitulos.append((cap_titulo, len(self.texto_paginas)))
                    paginas = nucleo.paginar_texto(cap_texto)
                    self.texto_paginas.extend(paginas)
                    self.texto_imagens.extend([cap_imgs] * len(paginas))
                if not self.texto_paginas:
                    self.texto_paginas = [""]
                    self.texto_imagens = [[]]
                self.total_paginas = len(self.texto_paginas)
            else:
                self.doc = fitz.open(str(caminho))
                self.total_paginas = len(self.doc)
        except Exception as e:
            self._set_status_sync(f"✕ failed to open: {e}")
            return

        # Qual pagina abrir: o ponteiro global (retomar) manda quando for mais
        # novo que o cache local deste aparelho.
        ficha = self._ficha(book_id) or livro
        ret = ficha.get("retomar") or {}
        pos = self.posicoes.get(book_id) or {}
        em_ret = int(ret.get("em") or 0)
        em_pos = int(pos.get("updatedAt") or 0)
        if em_ret and em_ret >= em_pos:
            pag_inicial = int(ret.get("page") or 0)
            self._em_abertura = em_ret
            dev = str(ret.get("device") or "")
        else:
            pag_inicial = int(pos.get("page") or 0)
            self._em_abertura = em_pos
            dev = DEVICE_ID if pos else ""

        self.pagina_atual = min(max(0, pag_inicial), max(0, self.total_paginas - 1))
        self._pagina_abertura = self.pagina_atual

        self.label_titulo_leitor.set_text(livro.get("titulo") or titulo_doc or caminho.stem)
        self.stack.set_visible_child_name("visualizador")
        self._sessao_iniciar()

        # Status automatico, como no Android: abrir marca "lendo".
        if book_id:
            meta = self.metas.get(book_id)
            if meta is None or not meta.status:
                meta = meta or nucleo.MetaLivro()
                meta.status = "lendo"
                self.metas[book_id] = meta
                nucleo.BibliotecaStore.salvar(DADOS_LOCAIS, self.metas)
                self._carregar_biblioteca()

        self._cancelar_sync()
        self._esconder_chip_remoto()
        if dev and dev != DEVICE_ID:
            dev_tag = "POCO" if "poco" in dev.lower() else ("ARCH" if "arch" in dev.lower() else dev[:10])
            self._set_status_sync(f"Opening at page {self.pagina_atual + 1} (from {dev_tag})")
        else:
            self._set_status_sync("Loading document...")

        self._supress_sync += 1
        try:
            self._renderizar_pagina_atual()
        finally:
            self._supress_sync -= 1

        if self.sio and self.sio_conectado:
            try:
                self.sio.emit("livro_puxar", {"bookId": book_id})
            except Exception:
                pass

    def _fechar_visualizador(self):
        if self.leitura_guiada:
            self.leitura_guiada = False
            self._limpar_linha_guiada()
        self._sessao_parar()
        self._cancelar_sync()
        if self.livro_atual and self.pagina_atual != self._pagina_abertura:
            self._emitir_atualizacao()
        self._esconder_chip_remoto()
        if self.doc:
            self.doc.close()
            self.doc = None
        self.modo_texto = False
        self.texto_paginas = []
        self.texto_capitulos = []
        self.texto_imagens = []
        self.livro_atual = None
        self.stack.set_visible_child_name("biblioteca")
        self._carregar_biblioteca()

    def _renderizar_pagina_atual(self):
        if self.pagina_atual < 0 or self.pagina_atual >= self.total_paginas:
            return
        if not self.modo_texto and not self.doc:
            return

        pct = (self.pagina_atual + 1) / self.total_paginas if self.total_paginas > 0 else 0.0
        self.label_pagina_leitor.set_label(f"Page {self.pagina_atual + 1} / {self.total_paginas}")
        self.progress_bar.set_fraction(pct)

        if self.modo_texto:
            self.stack_pagina.set_visible_child_name("texto")
            self.texto_view.remove_css_class("spook-texto")
            self.texto_view.remove_css_class("spook-texto-claro")
            self.texto_view.remove_css_class("spook-texto-sepia")
            self.texto_view.add_css_class(
                {
                    "claro": "spook-texto-claro",
                    "sepia": "spook-texto-sepia",
                }.get(self.tema_texto, "spook-texto")
            )
            texto = (
                self.texto_paginas[self.pagina_atual]
                if self.pagina_atual < len(self.texto_paginas)
                else ""
            )
            buf = self.texto_view.get_buffer()
            buf.set_text(texto)
            self._aplicar_tag_fonte(buf)
            self._aplicar_destaques_pagina()
            self._renderizar_imagens_pagina()
            self._agendar_sync()
            return

        self.stack_pagina.set_visible_child_name("imagem")

        def _bg_render():
            try:
                page = self.doc[self.pagina_atual]
                mat = fitz.Matrix(self.zoom, self.zoom)
                pix = page.get_pixmap(matrix=mat, alpha=False)
                if self.modo_escuro:
                    pix.invert_irect()
                elif self.tema_texto == "sepia":
                    pix.tint_with(0x3B2F1E, 0xF2E8D5)
                png_bytes = pix.tobytes("png")
                gbytes = GLib.Bytes.new(png_bytes)
                texture = Gdk.Texture.new_from_bytes(gbytes)
                GLib.idle_add(lambda: self.picture_pagina.set_paintable(texture))
            except Exception:
                pass

        threading.Thread(target=_bg_render, daemon=True).start()

        # Trigger sync with debounce
        self._agendar_sync()

    def _agendar_sync(self):
        # Render de RESTAURACAO nao pode reemitir: era isso que apagava a
        # posicao de quem estava lendo no outro aparelho.
        if self._supress_sync > 0:
            return
        self._cancelar_sync()
        self.debounce_timer = GLib.timeout_add(1500, self._on_sync_timer)

    def _cancelar_sync(self):
        if self.debounce_timer:
            try:
                GLib.source_remove(self.debounce_timer)
            except Exception:
                pass
            self.debounce_timer = None

    # ── chip de posicao remota ──

    def _mostrar_chip_remoto(self, ret: Dict[str, Any]):
        if not getattr(self, "btn_chip_remoto", None):
            return
        dev = str(ret.get("device") or "")
        if "arch" in dev.lower():
            tag = "ARCH"
        elif "poco" in dev.lower():
            tag = "POCO"
        else:
            tag = dev[:8].upper() or "REMOTE"
        pag = int(ret.get("page") or 0) + 1
        self._chip_alvo = pag - 1
        self.btn_chip_remoto.set_label(f"{tag} p.{pag} · IR")
        self.btn_chip_remoto.set_tooltip_text(f"{dev} is on page {pag}")
        self.btn_chip_remoto.set_visible(True)

    def _esconder_chip_remoto(self):
        self._chip_alvo = None
        if getattr(self, "btn_chip_remoto", None):
            self.btn_chip_remoto.set_visible(False)

    def _ir_para_chip(self):
        alvo = self._chip_alvo
        if alvo is None:
            return
        self._ir_para_pagina(alvo)     # vira leitura real: este aparelho assume
        self._esconder_chip_remoto()

    def _on_sync_timer(self):
        self.debounce_timer = None
        self._emitir_atualizacao()
        return False

    def _proxima_pagina(self):
        if self.pagina_atual < self.total_paginas - 1:
            self.pagina_atual += 1
            self._renderizar_pagina_atual()

    def _pagina_anterior(self):
        if self.pagina_atual > 0:
            self.pagina_atual -= 1
            self._renderizar_pagina_atual()

    def _ir_para_pagina(self, num: int):
        if 0 <= num < self.total_paginas:
            self.pagina_atual = num
            self._renderizar_pagina_atual()

    def _alterar_zoom(self, delta: float):
        if self.modo_texto:
            self.fonte_texto = max(11.0, min(48.0, self.fonte_texto + delta * 8))
            self._renderizar_pagina_atual()
            return
        novo = max(0.25, min(6.0, self.zoom + delta))
        if novo != self.zoom:
            self.zoom = novo
            self._renderizar_pagina_atual()

    # ── LEITURA EM VOZ ALTA / GUIADA (acessibilidade) ──

    def _alternar_leitura_guiada(self):
        if not self.modo_texto:
            self._set_status_sync("Guided reading is available for TXT/EPUB.")
            return
        self.leitura_guiada = not self.leitura_guiada
        if self.leitura_guiada:
            self._linha_guiada = 0
            self._destacar_linha_guiada()
        else:
            self._limpar_linha_guiada()
            self._set_status_sync("Guided reading off.")

    def _destacar_linha_guiada(self):
        buf = self.texto_view.get_buffer()
        tag = buf.get_tag_table().lookup("linha-guia")
        if tag is None:
            tag = buf.create_tag("linha-guia", background="rgba(255, 77, 154, 0.28)")
        buf.remove_tag(tag, buf.get_start_iter(), buf.get_end_iter())
        linha = min(self._linha_guiada, max(0, buf.get_line_count() - 1))
        resultado = buf.get_iter_at_line(linha)
        inicio = resultado[-1] if isinstance(resultado, tuple) else resultado
        fim = inicio.copy()
        fim.forward_to_line_end()
        buf.apply_tag(tag, inicio, fim)
        self.texto_view.scroll_to_iter(inicio, 0.2, False, 0, 0)

    def _limpar_linha_guiada(self):
        buf = self.texto_view.get_buffer()
        tag = buf.get_tag_table().lookup("linha-guia")
        if tag is not None:
            buf.remove_tag(tag, buf.get_start_iter(), buf.get_end_iter())

    # ── BUSCA DENTRO DO LIVRO ──

    def _abrir_dialogo_busca(self):
        if not self.livro_atual:
            return
        win = Gtk.Window(title="SEARCH", transient_for=self.app.janela, modal=True)
        win.set_default_size(520, 520)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        linha = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        entry = Gtk.Entry()
        entry.add_css_class("spook-input")
        entry.set_placeholder_text("termo para buscar")
        entry.set_hexpand(True)
        linha.append(entry)
        btn = _btn_glyph("\ue8b6", "Search")
        btn.add_css_class("spook-btn")
        btn.add_css_class("spook-accent")
        linha.append(btn)
        box.append(linha)

        status = Gtk.Label(label="", xalign=0)
        status.add_css_class("spook-status")
        status.add_css_class("spook-note")
        box.append(status)

        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_vexpand(True)
        lista_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
        scroll.set_child(lista_box)
        box.append(scroll)

        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        box.append(btn_close)

        def procurar():
            termo = entry.get_text().strip()
            if not termo:
                return
            while (c := lista_box.get_first_child()):
                lista_box.remove(c)
            alvo = termo.lower()
            achados = []
            if self.modo_texto:
                for i, pag in enumerate(self.texto_paginas):
                    baixo = pag.lower()
                    inicio = 0
                    while len(achados) < 300:
                        pos = baixo.find(alvo, inicio)
                        if pos < 0:
                            break
                        trecho = pag[max(0, pos - 40): pos + len(termo) + 40].replace("\n", " ")
                        achados.append((i, pos, pos + len(termo), trecho))
                        inicio = pos + max(1, len(alvo))
            elif self.doc:
                for i in range(self.total_paginas):
                    try:
                        pag = self.doc[i].get_text("text")
                    except Exception:
                        continue
                    baixo = pag.lower()
                    inicio = 0
                    while len(achados) < 300:
                        pos = baixo.find(alvo, inicio)
                        if pos < 0:
                            break
                        trecho = pag[max(0, pos - 40): pos + len(termo) + 40].replace("\n", " ")
                        achados.append((i, -1, -1, trecho))
                        inicio = pos + max(1, len(alvo))
            if not achados:
                status.set_text("Nada encontrado.")
                return
            status.set_text(f"{len(achados)} resultado(s).")
            for pagina, pos, fim, trecho in achados[:200]:
                b = Gtk.Button(label=f"p.{pagina + 1}: {trecho}")
                b.add_css_class("spook-btn")
                b.connect(
                    "clicked",
                    lambda _b, pg=pagina, p=pos, f=fim: (
                        self._ir_para_resultado(pg, p, f),
                        win.close(),
                    ),
                )
                lista_box.append(b)

        btn.connect("clicked", lambda _: procurar())
        entry.connect("activate", lambda _: procurar())

        win.set_child(box)
        win.present()

    def _ir_para_resultado(self, pagina: int, inicio: int, fim: int):
        self._ir_para_pagina(pagina)
        if self.modo_texto and inicio >= 0:
            buf = self.texto_view.get_buffer()
            it_i = buf.get_iter_at_offset(inicio)
            it_f = buf.get_iter_at_offset(fim)
            buf.select_range(it_i, it_f)
            self.texto_view.scroll_to_iter(it_i, 0.15, False, 0, 0)

    # ── DESTAQUES DE TRECHO (TXT/EPUB) ──

    def _aplicar_tag_fonte(self, buf):
        tabela = buf.get_tag_table()
        tag = tabela.lookup("fonte-texto")
        if tag is None:
            tag = buf.create_tag("fonte-texto")
        tag.set_property("size-points", self.fonte_texto)
        tag.set_property("family", self.fonte_familia)
        extra = int(max(0.0, (self.espacamento_texto - 1.0) * 10))
        tag.set_property("pixels-above-lines", extra)
        tag.set_property("pixels-below-lines", extra)
        buf.apply_tag(tag, buf.get_start_iter(), buf.get_end_iter())

    def _tags_destaque(self, buf):
        tabela = buf.get_tag_table()
        tags = {}
        for indice, cor in enumerate(nucleo.CORES_DESTAQUE):
            nome = f"dest-{indice}"
            tag = tabela.lookup(nome)
            if tag is None:
                r, g, b = (cor >> 16) & 0xFF, (cor >> 8) & 0xFF, cor & 0xFF
                a = ((cor >> 24) & 0xFF) / 255.0
                tag = buf.create_tag(nome, background=f"rgba({r},{g},{b},{a:.2f})")
            tags[indice] = tag
        return tags

    def _renderizar_imagens_pagina(self):
        while (c := self.imagens_pagina.get_first_child()):
            self.imagens_pagina.remove(c)
        if self.pagina_atual >= len(self.texto_imagens):
            return
        for nome, dados in self.texto_imagens[self.pagina_atual][:8]:
            try:
                texture = Gdk.Texture.new_from_bytes(GLib.Bytes.new(dados))
            except Exception:
                continue
            caixa_img = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
            pic = Gtk.Picture.new_for_paintable(texture)
            pic.set_can_shrink(True)
            pic.set_content_fit(Gtk.ContentFit.CONTAIN)
            pic.set_size_request(-1, 220)
            caixa_img.append(pic)
            rot = Gtk.Label(label=Path(nome).name, xalign=0)
            rot.add_css_class("spook-note")
            rot.add_css_class("spook-status")
            caixa_img.append(rot)
            self.imagens_pagina.append(caixa_img)

    def _aplicar_destaques_pagina(self):
        if not self.livro_atual:
            return
        book_id = str(self.livro_atual.get("bookId") or "")
        if not book_id:
            return
        buf = self.texto_view.get_buffer()
        tags = self._tags_destaque(buf)
        total = buf.get_char_count()
        for d in nucleo.DestaquesStore.carregar(DADOS_LOCAIS, book_id):
            if d.capitulo != self.pagina_atual or d.eh_nota_de_pagina:
                continue
            inicio = max(0, d.inicio)
            fim = min(total, d.fim)
            if fim <= inicio:
                continue
            buf.apply_tag(
                tags.get(d.cor, tags[0]),
                buf.get_iter_at_offset(inicio),
                buf.get_iter_at_offset(fim),
            )

    def _destacar_selecao(self):
        if not self.livro_atual:
            return
        if not self.modo_texto:
            self._set_status_sync("Text highlight is available for TXT/EPUB.")
            return
        book_id = str(self.livro_atual.get("bookId") or "")
        buf = self.texto_view.get_buffer()
        faixa = buf.get_selection_bounds()
        if not faixa:
            self._set_status_sync("Select a passage to highlight.")
            return
        inicio_it, fim_it = faixa
        inicio, fim = inicio_it.get_offset(), fim_it.get_offset()
        texto = buf.get_text(inicio_it, fim_it, False)
        if not texto.strip():
            return
        lista = nucleo.DestaquesStore.carregar(DADOS_LOCAIS, book_id)
        lista.append(
            nucleo.Destaque(capitulo=self.pagina_atual, inicio=inicio, fim=fim, texto=texto)
        )
        nucleo.DestaquesStore.salvar(DADOS_LOCAIS, book_id, lista)
        self._renderizar_pagina_atual()
        self._set_status_sync("Passage highlighted.")

    def _toggle_modo_escuro(self, botao: Optional[Gtk.Button]):
        self.modo_escuro = not self.modo_escuro
        if botao:
            botao.set_label("\ue51c" if self.modo_escuro else "\ue518")
            if self.modo_escuro:
                botao.remove_css_class("spook-btn")
                botao.add_css_class("spook-ok-btn")
            else:
                botao.remove_css_class("spook-ok-btn")
                botao.add_css_class("spook-btn")
        if self.modo_texto:
            self.tema_texto = "claro" if self.tema_texto == "escuro" else "escuro"
        else:
            self.tema_texto = "escuro" if self.modo_escuro else "claro"
        self._renderizar_pagina_atual()

    # ── SESSAO DE LEITURA (timer + estatisticas) ──

    def _sessao_pct(self) -> float:
        if self.total_paginas <= 0:
            return 0.0
        return (self.pagina_atual + 1) / self.total_paginas

    def _sessao_gravar(self):
        acc = self._sessao_acc
        if acc is None:
            return
        segundos, paginas = acc.segundos, acc.paginas
        acc.zerar()
        if segundos > 0 or paginas > 0:
            try:
                nucleo.EstatisticasStore.registrar(
                    DADOS_LOCAIS, self._sessao_livro_id, segundos, paginas
                )
            except Exception:
                pass

    def _sessao_tick(self):
        if self._sessao_acc is None or not self.livro_atual:
            return False
        self._sessao_acc.segundos += 1
        self._sessao_decorrido += 1
        self._sessao_acc.amostrar(self._sessao_pct(), self.total_paginas)
        if getattr(self, "label_timer", None) is not None:
            self.label_timer.set_label("⏱ " + nucleo.formatar_duracao(self._sessao_decorrido))
        if self._sessao_acc.segundos >= 15:
            self._sessao_gravar()
        return True

    def _sessao_iniciar(self):
        self._sessao_parar()
        self._sessao_acc = nucleo.AcumuladorSessao()
        self._sessao_livro_id = str((self.livro_atual or {}).get("bookId") or "")
        self._sessao_decorrido = 0
        self._sessao_acc.retomar(self._sessao_pct(), self.total_paginas)
        self._sessao_timer_id = GLib.timeout_add_seconds(1, self._sessao_tick)

    def _sessao_parar(self):
        if self._sessao_timer_id:
            try:
                GLib.source_remove(self._sessao_timer_id)
            except Exception:
                pass
            self._sessao_timer_id = None
        self._sessao_gravar()
        self._sessao_acc = None
        if getattr(self, "label_timer", None) is not None:
            self.label_timer.set_label("")

    # ── NOTAS / DESTAQUES ──

    def _pasta_exportacao(self) -> Path:
        base = Path.home() / "Downloads"
        if not base.exists():
            base = Path.home()
        pasta = base / "SpookLit"
        pasta.mkdir(parents=True, exist_ok=True)
        return pasta

    def _abrir_dialogo_notas(self):
        if not self.livro_atual:
            return
        book_id = str(self.livro_atual.get("bookId") or "")
        if not book_id:
            return
        titulo = str(self.livro_atual.get("titulo") or "")
        pagina = self.pagina_atual
        lista = nucleo.DestaquesStore.carregar(DADOS_LOCAIS, book_id)

        win = Gtk.Window(title="NOTES", transient_for=self.app.janela, modal=True)
        win.set_default_size(480, 520)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        cab = Gtk.Label(label=f"{titulo} · page {pagina + 1}", xalign=0)
        cab.add_css_class("spook-loc")
        cab.set_ellipsize(Pango.EllipsizeMode.END)
        box.append(cab)

        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_vexpand(True)
        lista_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        scroll.set_child(lista_box)
        box.append(scroll)

        rot = Gtk.Label(label="NOTE FOR THIS PAGE", xalign=0)
        rot.add_css_class("spook-status")
        box.append(rot)

        entrada = Gtk.Entry()
        entrada.add_css_class("spook-input")
        box.append(entrada)

        linha = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        chk_fav = Gtk.CheckButton(label="favorite")
        linha.append(chk_fav)
        btn_salvar = _btn_glyph("\ue5ca", "Save note")
        btn_salvar.add_css_class("spook-btn")
        btn_salvar.add_css_class("spook-accent")
        linha.append(btn_salvar)
        btn_export = Gtk.Button(label="EXPORT MARKDOWN")
        btn_export.add_css_class("spook-btn")
        linha.append(btn_export)
        box.append(linha)

        status = Gtk.Label(label="", xalign=0)
        status.add_css_class("spook-status")
        status.add_css_class("spook-note")
        status.set_wrap(True)
        box.append(status)

        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        box.append(btn_close)

        existente = next(
            (d for d in lista if d.capitulo == pagina and d.eh_nota_de_pagina), None
        )
        if existente is not None:
            entrada.set_text(existente.nota)
            chk_fav.set_active(existente.favorito)

        def redesenhar():
            while (c := lista_box.get_first_child()):
                lista_box.remove(c)
            visiveis = [d for d in lista if d.nota.strip()]
            if not visiveis:
                vazio = Gtk.Label(label="No notes yet.", xalign=0)
                vazio.add_css_class("spook-note")
                lista_box.append(vazio)
                return
            for d in sorted(visiveis, key=lambda d: (d.capitulo, d.criado_em)):
                linha_d = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
                resumo = d.texto.strip() or d.nota.strip()
                rotulo_txt = f"p.{d.capitulo + 1} {'★ ' if d.favorito else ''}{resumo}"
                if d.texto.strip() and d.nota.strip():
                    rotulo_txt += f" · nota: {d.nota.strip()}"
                txt = Gtk.Label(label=rotulo_txt, xalign=0)
                txt.set_wrap(True)
                txt.set_hexpand(True)
                txt.add_css_class("spook-note")
                linha_d.append(txt)
                btn_apagar = Gtk.Button(label="✕")
                btn_apagar.add_css_class("spook-btn")
                btn_apagar.connect(
                    "clicked", lambda _b, alvo=d: apagar(alvo)
                )
                linha_d.append(btn_apagar)
                lista_box.append(linha_d)

        def apagar(alvo):
            if alvo in lista:
                lista.remove(alvo)
            nucleo.DestaquesStore.salvar(DADOS_LOCAIS, book_id, lista)
            redesenhar()
            if self.modo_texto:
                self._renderizar_pagina_atual()

        def salvar_nota():
            nota = entrada.get_text().strip()
            alvo = next(
                (d for d in lista if d.capitulo == pagina and d.eh_nota_de_pagina), None
            )
            if alvo is not None:
                alvo.nota = nota
                alvo.favorito = chk_fav.get_active()
                if not nota:
                    lista.remove(alvo)
            elif nota:
                lista.append(
                    nucleo.Destaque(
                        capitulo=pagina, nota=nota, favorito=chk_fav.get_active()
                    )
                )
            nucleo.DestaquesStore.salvar(DADOS_LOCAIS, book_id, lista)
            redesenhar()
            status.set_text("Note saved." if nota else "Note removed.")

        def exportar():
            md = nucleo.ExportarMarkdown.gerar(titulo, True, lambda _i: None, lista)
            alvo = self._pasta_exportacao() / nucleo.ExportarMarkdown.nome_arquivo(titulo)
            try:
                alvo.write_text(md, encoding="utf-8")
                status.set_text(f"Exported: {alvo}")
            except Exception as e:
                status.set_text(f"Export failed: {e}")

        btn_salvar.connect("clicked", lambda _: salvar_nota())
        btn_export.connect("clicked", lambda _: exportar())
        redesenhar()

        win.set_child(box)
        win.present()

    # ── VOCABULARIO / SRS ──

    def _abrir_dialogo_vocabulario(self):
        win = Gtk.Window(title="VOCABULARY", transient_for=self.app.janela, modal=True)
        win.set_default_size(520, 560)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        info = Gtk.Label(label="", xalign=0)
        info.add_css_class("spook-status")
        info.add_css_class("spook-ok")
        box.append(info)

        # adicionar palavra + consultar dicionario
        rot_add = Gtk.Label(label="NEW WORD", xalign=0)
        rot_add.add_css_class("spook-status")
        box.append(rot_add)
        entry_termo = Gtk.Entry()
        entry_termo.add_css_class("spook-input")
        entry_termo.set_placeholder_text("word")
        box.append(entry_termo)
        entry_sig = Gtk.Entry()
        entry_sig.add_css_class("spook-input")
        entry_sig.set_placeholder_text("meaning")
        box.append(entry_sig)
        linha_add = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        btn_buscar = Gtk.Button(label="DICTIONARY")
        btn_buscar.add_css_class("spook-btn")
        linha_add.append(btn_buscar)
        btn_add = _btn_glyph("\ue145", "Add")
        btn_add.add_css_class("spook-btn")
        btn_add.add_css_class("spook-accent")
        linha_add.append(btn_add)
        box.append(linha_add)
        busca_status = Gtk.Label(label="", xalign=0)
        busca_status.add_css_class("spook-status")
        busca_status.add_css_class("spook-note")
        busca_status.set_wrap(True)
        box.append(busca_status)

        sep = Gtk.Separator()
        box.append(sep)

        # area de revisao
        lab_termo = Gtk.Label(label="", xalign=0)
        lab_termo.add_css_class("spook-title")
        lab_termo.set_wrap(True)
        box.append(lab_termo)
        lab_sig = Gtk.Label(label="", xalign=0)
        lab_sig.add_css_class("spook-loc")
        lab_sig.set_wrap(True)
        box.append(lab_sig)

        linha_rev = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        btn_revisar = Gtk.Button(label="REVIEW")
        btn_revisar.add_css_class("spook-btn")
        btn_revisar.add_css_class("spook-accent")
        linha_rev.append(btn_revisar)
        btn_mostrar = Gtk.Button(label="SHOW")
        btn_mostrar.add_css_class("spook-btn")
        btn_mostrar.set_visible(False)
        linha_rev.append(btn_mostrar)
        box.append(linha_rev)

        linha_notas = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        botoes_nota = []
        for rotulo, resposta in (
            ("AGAIN", nucleo.Srs.DE_NOVO),
            ("HARD", nucleo.Srs.DIFICIL),
            ("GOOD", nucleo.Srs.BOM),
            ("EASY", nucleo.Srs.FACIL),
        ):
            b = Gtk.Button(label=rotulo)
            b.add_css_class("spook-btn")
            b.set_visible(False)
            b.connect("clicked", lambda _b, r=resposta: avaliar(r))
            linha_notas.append(b)
            botoes_nota.append(b)
        box.append(linha_notas)

        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        box.append(btn_close)

        estado = {"fila": [], "atual": None}

        def atualizar_info():
            lista = nucleo.VocabularioStore.carregar(DADOS_LOCAIS)
            agora = int(time.time() * 1000)
            vencidas = sum(1 for p in lista if nucleo.Srs.vencida(p, agora))
            info.set_text(f"{len(lista)} palavra(s) · {vencidas} para revisar agora")

        def proxima():
            if not estado["fila"]:
                estado["atual"] = None
                lab_termo.set_text("Review finished 🎉" if estado.get("iniciada") else "")
                lab_sig.set_text("")
                btn_mostrar.set_visible(False)
                for b in botoes_nota:
                    b.set_visible(False)
                return
            p = estado["fila"][0]
            estado["atual"] = p
            lab_termo.set_text(p.termo)
            lab_sig.set_text("")
            btn_mostrar.set_visible(True)
            for b in botoes_nota:
                b.set_visible(False)

        def iniciar_revisao():
            agora = int(time.time() * 1000)
            estado["iniciada"] = True
            estado["fila"] = [
                p
                for p in nucleo.VocabularioStore.carregar(DADOS_LOCAIS)
                if nucleo.Srs.vencida(p, agora)
            ]
            if not estado["fila"]:
                estado["atual"] = None
                lab_termo.set_text("Nothing to review now.")
                lab_sig.set_text("")
                btn_mostrar.set_visible(False)
                for b in botoes_nota:
                    b.set_visible(False)
                return
            proxima()

        def mostrar():
            p = estado["atual"]
            if p is None:
                return
            espera = nucleo.Srs.formatar_espera(p.proxima_revisao - int(time.time() * 1000))
            lab_sig.set_text(
                (p.significado or "(no meaning)")
                + f"\nbox {p.caixa} · {nucleo.Srs.rotulo_caixa(p.caixa)}"
                + f" · correct {p.acertos} · wrong {p.erros} · next in {espera}"
            )
            btn_mostrar.set_visible(False)
            for b in botoes_nota:
                b.set_visible(True)

        def avaliar(resposta):
            p = estado["atual"]
            if p is None:
                return
            nova = nucleo.Srs.revisar(p, resposta, int(time.time() * 1000))
            atual = nucleo.VocabularioStore.carregar(DADOS_LOCAIS)
            atual = [nova if x.id == p.id else x for x in atual]
            nucleo.VocabularioStore.salvar(DADOS_LOCAIS, atual)
            estado["fila"].pop(0)
            atualizar_info()
            proxima()

        def adicionar():
            termo = entry_termo.get_text().strip()
            if not termo:
                return
            nucleo.VocabularioStore.adicionar(
                DADOS_LOCAIS,
                nucleo.PalavraVocab(
                    termo=termo, significado=entry_sig.get_text().strip()
                ),
            )
            entry_termo.set_text("")
            entry_sig.set_text("")
            busca_status.set_text(f"'{termo}' saved to vocabulary.")
            atualizar_info()

        def buscar_dicionario():
            termo = entry_termo.get_text().strip()
            if not termo:
                return
            busca_status.set_text("Looking up the dictionary...")

            def trabalho():
                v = nucleo.Dicionario.consultar(DADOS_LOCAIS, termo)

                def aplicar():
                    if v.vazio:
                        busca_status.set_text(v.erro or "Word not found.")
                    else:
                        partes = []
                        if v.definicao:
                            partes.append(
                                v.definicao + (f" ({v.classe})" if v.classe else "")
                            )
                        if v.traducao:
                            partes.append("pt: " + v.traducao)
                        entry_sig.set_text(" · ".join(partes))
                        busca_status.set_text(f"Entry ({v.fonte}).")
                    return False

                GLib.idle_add(aplicar)

            threading.Thread(target=trabalho, daemon=True).start()

        btn_revisar.connect("clicked", lambda _: iniciar_revisao())
        btn_mostrar.connect("clicked", lambda _: mostrar())
        btn_add.connect("clicked", lambda _: adicionar())
        btn_buscar.connect("clicked", lambda _: buscar_dicionario())
        entry_sig.connect("activate", lambda _: adicionar())

        atualizar_info()

        win.set_child(box)
        win.present()

    # ── AJUSTES DE LEITURA ──

    def _abrir_dialogo_ajustes_leitura(self):
        win = Gtk.Window(
            title="READING SETTINGS", transient_for=self.app.janela, modal=True
        )
        win.set_default_size(420, 420)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        titulo = Gtk.Label(label="READING SETTINGS", xalign=0)
        titulo.add_css_class("spook-title")
        box.append(titulo)

        def secao(texto: str):
            lab = Gtk.Label(label=texto, xalign=0)
            lab.add_css_class("spook-status")
            box.append(lab)

        if self.modo_texto:
            secao("FONT")
            opcoes_fonte = ["Sans", "Serif", "Mono", "Dyslexic"]
            dd_fonte = Gtk.DropDown.new_from_strings(opcoes_fonte)
            dd_fonte.set_selected(
                opcoes_fonte.index(self.fonte_familia)
                if self.fonte_familia in opcoes_fonte
                else 0
            )
            box.append(dd_fonte)

            secao("SIZE")
            spin_tam = Gtk.SpinButton.new_with_range(11, 48, 1)
            spin_tam.set_value(self.fonte_texto)
            box.append(spin_tam)

            secao("LINE SPACING")
            spin_esp = Gtk.SpinButton.new_with_range(1.0, 2.2, 0.1)
            spin_esp.set_value(self.espacamento_texto)
            box.append(spin_esp)

            secao("THEME")
            dd_tema = Gtk.DropDown.new_from_strings(["Dark", "Light", "Sepia"])
            opcoes_tema = ["escuro", "claro", "sepia"]
            dd_tema.set_selected(
                opcoes_tema.index(self.tema_texto)
                if self.tema_texto in opcoes_tema
                else 0
            )
            box.append(dd_tema)

            def aplicar():
                escolha = opcoes_fonte[int(dd_fonte.get_selected())]
                self.fonte_familia = "OpenDyslexic" if escolha == "Dyslexic" else escolha
                self.fonte_texto = spin_tam.get_value()
                self.espacamento_texto = spin_esp.get_value()
                self.tema_texto = opcoes_tema[int(dd_tema.get_selected())]
                self.modo_escuro = self.tema_texto == "escuro"
                self._renderizar_pagina_atual()
                win.close()

        else:
            secao("THEME")
            opcoes_tema = ["Dark", "Light", "Sepia"]
            dd_tema = Gtk.DropDown.new_from_strings(opcoes_tema)
            dd_tema.set_selected(
                opcoes_tema.index(
                    {"escuro": "Dark", "claro": "Light", "sepia": "Sepia"}.get(
                        self.tema_texto, "Dark"
                    )
                )
            )
            box.append(dd_tema)

            secao("ZOOM")
            spin_zoom = Gtk.SpinButton.new_with_range(0.25, 6.0, 0.05)
            spin_zoom.set_value(self.zoom)
            box.append(spin_zoom)

            def aplicar():
                self.zoom = spin_zoom.get_value()
                self.tema_texto = ["escuro", "claro", "sepia"][int(dd_tema.get_selected())]
                self.modo_escuro = self.tema_texto == "escuro"
                self._renderizar_pagina_atual()
                win.close()

        linha = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        btn_aplicar = _btn_glyph("\ue5ca", "Apply")
        btn_aplicar.add_css_class("spook-btn")
        btn_aplicar.add_css_class("spook-accent")
        btn_aplicar.connect("clicked", lambda _: aplicar())
        linha.append(btn_aplicar)
        btn_cancelar = _btn_glyph("\ue5cd", "Cancel")
        btn_cancelar.add_css_class("spook-btn")
        btn_cancelar.connect("clicked", lambda _: win.close())
        linha.append(btn_cancelar)
        box.append(linha)

        win.set_child(box)
        win.present()

    # ── SINCRONISMO DE DOCUMENTOS (estante, destaques, estudo, vocabulario) ──

    def _docs_sincronizar(self):
        if self.sio and self.sio_conectado:
            try:
                self.sio.emit("doc_listar", {})
            except Exception:
                pass

    def _docs_tick(self):
        self._docs_sincronizar()
        return True

    def _docs_receber(self, docs: List[Dict[str, Any]]):
        ds = nucleo.DocsSync(DADOS_LOCAIS)
        for d in docs:
            chave = (str(d.get("tipo") or ""), str(d.get("chave") or ""))
            em = int(d.get("em") or 0)
            if em > self._docs_em_remoto.get(chave, 0):
                self._docs_em_remoto[chave] = em
        aplicou = False
        for doc in docs:
            if ds.aplicar(doc):
                aplicou = True
        if aplicou:
            self.metas = nucleo.BibliotecaStore.carregar(DADOS_LOCAIS)
            self._carregar_biblioteca()
            if self.livro_atual:
                try:
                    self._renderizar_pagina_atual()
                except Exception:
                    pass
        # Envia so o que e mais novo que a ultima versao vista do Hub.
        if self.sio and self.sio_conectado:
            for doc in ds.coletar():
                chave = (doc["tipo"], doc["chave"])
                if doc["em"] > self._docs_em_remoto.get(chave, 0):
                    self._docs_em_remoto[chave] = doc["em"]
                    doc["device"] = DEVICE_ID
                    try:
                        self.sio.emit("doc_enviar", doc)
                    except Exception:
                        break
        return False

    # ── LEMBRETES ──

    def _checar_lembretes(self):
        try:
            horarios = nucleo.LembretesStore.carregar(DADOS_LOCAIS)
            agora = datetime.now()
            for hora in nucleo.lembretes_da_agora(horarios, agora):
                marca = agora.strftime("%Y-%m-%d") + " " + hora
                if marca in self._lembretes_disparados:
                    continue
                self._lembretes_disparados.add(marca)
                self._avisar_lembrete(hora)
        except Exception:
            pass
        return True

    def _avisar_lembrete(self, hora: str):
        texto = f"⏰ {hora} · hora de ler!"
        if getattr(self, "banner_lembrete", None) is not None:
            self.banner_lembrete.set_label(texto)
            self.banner_lembrete.set_visible(True)
        try:
            app = self.app.janela.get_application()
            notificacao = Gio.Notification.new("SpookLit")
            notificacao.set_body(f"Hora de ler ({hora})")
            app.send_notification("lembrete-leitura", notificacao)
        except Exception:
            pass

    def _abrir_dialogo_lembretes(self):
        win = Gtk.Window(title="REMINDERS", transient_for=self.app.janela, modal=True)
        win.set_default_size(380, 420)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        rot = Gtk.Label(
            label="Reminders only fire while SpookLit is open.", xalign=0
        )
        rot.add_css_class("spook-status")
        rot.add_css_class("spook-note")
        rot.set_wrap(True)
        box.append(rot)

        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_vexpand(True)
        lista_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        scroll.set_child(lista_box)
        box.append(scroll)

        linha = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        entrada = Gtk.Entry()
        entrada.add_css_class("spook-input")
        entrada.set_placeholder_text("20:30")
        entrada.set_hexpand(True)
        linha.append(entrada)
        btn_add = _btn_glyph("\ue145", "Add")
        btn_add.add_css_class("spook-btn")
        btn_add.add_css_class("spook-accent")
        linha.append(btn_add)
        box.append(linha)

        status = Gtk.Label(label="", xalign=0)
        status.add_css_class("spook-status")
        status.add_css_class("spook-note")
        box.append(status)

        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        box.append(btn_close)

        def remover(hora: str):
            nucleo.LembretesStore.remover(DADOS_LOCAIS, hora)
            redesenhar()

        def redesenhar():
            while (c := lista_box.get_first_child()):
                lista_box.remove(c)
            horarios = nucleo.LembretesStore.carregar(DADOS_LOCAIS)
            if not horarios:
                vazio = Gtk.Label(label="No reminders.", xalign=0)
                vazio.add_css_class("spook-note")
                lista_box.append(vazio)
                return
            for hora in horarios:
                linha_h = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
                lab = Gtk.Label(label=hora, xalign=0)
                lab.add_css_class("spook-loc")
                lab.set_hexpand(True)
                linha_h.append(lab)
                btn_rm = Gtk.Button(label="✕")
                btn_rm.add_css_class("spook-btn")
                btn_rm.connect("clicked", lambda _b, h=hora: remover(h))
                linha_h.append(btn_rm)
                lista_box.append(linha_h)

        def adicionar():
            hora = nucleo.normalizar_hora(entrada.get_text())
            if not hora:
                status.set_text("Invalid time (use HH:MM).")
                return
            nucleo.LembretesStore.adicionar(DADOS_LOCAIS, hora)
            entrada.set_text("")
            status.set_text(f"{hora} added.")
            redesenhar()

        btn_add.connect("clicked", lambda _: adicionar())
        entrada.connect("activate", lambda _: adicionar())
        redesenhar()

        win.set_child(box)
        win.present()

    # ── CITACOES ──

    def _abrir_dialogo_citacoes(self):
        grupos = []
        for livro in self.livros_lista:
            if livro.get("removido"):
                continue
            book_id = str(livro.get("bookId") or "")
            if not book_id:
                continue
            lista = nucleo.DestaquesStore.carregar(DADOS_LOCAIS, book_id)
            itens = [
                (d.capitulo, d.texto.strip(), d.nota.strip())
                for d in lista
                if d.texto.strip() or d.nota.strip()
            ]
            if itens:
                grupos.append((livro.get("titulo") or book_id[:8], itens))

        win = Gtk.Window(title="QUOTES", transient_for=self.app.janela, modal=True)
        win.set_default_size(520, 560)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        total = sum(len(itens) for _, itens in grupos)
        info = Gtk.Label(label=f"{total} quote(s) in {len(grupos)} book(s)", xalign=0)
        info.add_css_class("spook-status")
        info.add_css_class("spook-ok")
        box.append(info)

        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_vexpand(True)
        lista_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        scroll.set_child(lista_box)
        box.append(scroll)

        def copiar(texto: str, aviso: str = "Copied."):
            try:
                Gdk.Display.get_default().get_clipboard().set(texto)
                status.set_text(aviso)
            except Exception:
                status.set_text("Could not copy.")

        def texto_plano() -> str:
            linhas = []
            for titulo, itens in grupos:
                for pagina, texto, nota in itens:
                    conteudo = texto or nota
                    linhas.append(f"{titulo} (p.{pagina + 1}): {conteudo}")
            return "\n".join(linhas)

        def markdown() -> str:
            partes = ["# SpookLit Quotes\n"]
            for titulo, itens in grupos:
                partes.append(f"\n## {titulo}\n")
                for pagina, texto, nota in itens:
                    if texto:
                        partes.append(f"\n> {texto.replace(chr(10), ' ')}\n")
                    if nota:
                        partes.append(f"\n**Note:** {nota.replace(chr(10), ' ')}\n")
                    partes.append(f"\n_(p.{pagina + 1})_\n")
            return "".join(partes)

        for titulo, itens in grupos:
            cab = Gtk.Label(label=titulo, xalign=0)
            cab.add_css_class("spook-loc")
            cab.set_ellipsize(Pango.EllipsizeMode.END)
            lista_box.append(cab)
            for pagina, texto, nota in itens:
                card = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
                card.add_css_class("spook-card")
                conteudo = texto or ""
                if nota:
                    conteudo = (conteudo + "\n" if conteudo else "") + f"nota: {nota}"
                lab = Gtk.Label(label=f"p.{pagina + 1} · {conteudo}", xalign=0)
                lab.set_wrap(True)
                lab.set_hexpand(True)
                lab.add_css_class("spook-note")
                card.append(lab)
                btn_copiar = Gtk.Button(label="COPY")
                btn_copiar.add_css_class("spook-btn")
                btn_copiar.connect(
                    "clicked", lambda _b, t=(texto or nota): copiar(t)
                )
                card.append(btn_copiar)
                lista_box.append(card)

        if not grupos:
            vazio = Gtk.Label(label="No quotes yet.", xalign=0)
            vazio.add_css_class("spook-note")
            lista_box.append(vazio)

        status = Gtk.Label(label="", xalign=0)
        status.add_css_class("spook-status")
        status.add_css_class("spook-note")
        status.set_wrap(True)
        box.append(status)

        rodape = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        btn_todas = Gtk.Button(label="COPY ALL")
        btn_todas.add_css_class("spook-btn")
        btn_todas.connect("clicked", lambda _: copiar(texto_plano(), "All copied."))
        rodape.append(btn_todas)
        btn_export = Gtk.Button(label="EXPORT MARKDOWN")
        btn_export.add_css_class("spook-btn")
        rodape.append(btn_export)
        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        rodape.append(btn_close)
        box.append(rodape)

        def exportar():
            alvo = self._pasta_exportacao() / "SpookLit - citacoes.md"
            try:
                alvo.write_text(markdown(), encoding="utf-8")
                status.set_text(f"Exported: {alvo}")
            except Exception as e:
                status.set_text(f"Export failed: {e}")

        btn_export.connect("clicked", lambda _: exportar())

        win.set_child(box)
        win.present()

    # ── DICIONARIO ──

    def _abrir_dialogo_dicionario(self, termo_inicial: str = ""):
        termo = termo_inicial
        if self.modo_texto:
            buf = self.texto_view.get_buffer()
            faixa = buf.get_selection_bounds()
            if faixa:
                termo = buf.get_text(faixa[0], faixa[1], False)

        win = Gtk.Window(title="DICTIONARY", transient_for=self.app.janela, modal=True)
        win.set_default_size(460, 420)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        entrada = Gtk.Entry()
        entrada.add_css_class("spook-input")
        entrada.set_text(termo)
        entrada.set_placeholder_text("word")
        box.append(entrada)

        linha = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        btn_buscar = Gtk.Button(label="LOOK UP")
        btn_buscar.add_css_class("spook-btn")
        btn_buscar.add_css_class("spook-accent")
        linha.append(btn_buscar)
        btn_salvar = Gtk.Button(label="SAVE TO VOCABULARY")
        btn_salvar.add_css_class("spook-btn")
        btn_salvar.set_sensitive(False)
        linha.append(btn_salvar)
        box.append(linha)

        status = Gtk.Label(label="", xalign=0)
        status.add_css_class("spook-status")
        status.add_css_class("spook-note")
        status.set_wrap(True)
        box.append(status)

        resultado = Gtk.Label(label="", xalign=0)
        resultado.add_css_class("spook-loc")
        resultado.set_wrap(True)
        resultado.set_selectable(True)
        resultado.set_vexpand(True)
        resultado.set_valign(Gtk.Align.START)
        box.append(resultado)

        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        box.append(btn_close)

        estado = {"verbete": None}

        def buscar():
            consulta = entrada.get_text().strip()
            if not consulta:
                return
            status.set_text("Looking up…")

            def trabalho():
                v = nucleo.Dicionario.consultar(DADOS_LOCAIS, consulta)

                def aplicar():
                    estado["verbete"] = v
                    if v.vazio:
                        resultado.set_text(v.erro or "Word not found.")
                        btn_salvar.set_sensitive(False)
                    else:
                        partes = []
                        if v.definicao:
                            partes.append(
                                v.definicao + (f" ({v.classe})" if v.classe else "")
                            )
                        if v.traducao:
                            partes.append("pt: " + v.traducao)
                        resultado.set_text("\n".join(partes))
                        btn_salvar.set_sensitive(True)
                    status.set_text(v.fonte)
                    return False

                GLib.idle_add(aplicar)

            threading.Thread(target=trabalho, daemon=True).start()

        def salvar():
            v = estado["verbete"]
            if v is None or v.vazio:
                return
            nucleo.VocabularioStore.adicionar(
                DADOS_LOCAIS,
                nucleo.PalavraVocab(
                    termo=v.termo,
                    significado=v.definicao or v.traducao,
                    livro_id=str((self.livro_atual or {}).get("bookId") or ""),
                    livro_titulo=str((self.livro_atual or {}).get("titulo") or ""),
                ),
            )
            status.set_text("Saved to vocabulary.")

        btn_buscar.connect("clicked", lambda _: buscar())
        entrada.connect("activate", lambda _: buscar())
        btn_salvar.connect("clicked", lambda _: salvar())

        win.set_child(box)
        win.present()
        if entrada.get_text().strip():
            buscar()

    # ── ESTUDO (IA do Spook) ──

    def _texto_pagina_atual(self) -> str:
        if not (0 <= self.pagina_atual < self.total_paginas):
            return ""
        if self.modo_texto:
            if self.pagina_atual < len(self.texto_paginas):
                return self.texto_paginas[self.pagina_atual]
            return ""
        if not self.doc:
            return ""
        try:
            return self.doc[self.pagina_atual].get_text("text") or ""
        except Exception:
            return ""

    def _abrir_painel_estudo(self):
        if not self.livro_atual:
            return
        book_id = str(self.livro_atual.get("bookId") or "")
        titulo = str(self.livro_atual.get("titulo") or "")
        pagina = self.pagina_atual
        estudo = (
            nucleo.EstudoStore.carregar(DADOS_LOCAIS, book_id)
            if book_id
            else nucleo.EstudoLivro()
        )

        win = Gtk.Window(title="STUDY", transient_for=self.app.janela, modal=True)
        win.set_default_size(560, 620)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        cab = Gtk.Label(label=f"{titulo} · page {pagina + 1}", xalign=0)
        cab.add_css_class("spook-loc")
        cab.set_ellipsize(Pango.EllipsizeMode.END)
        box.append(cab)

        acoes = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        btn_resumo = Gtk.Button(label="SUMMARY")
        btn_perguntas = Gtk.Button(label="QUESTIONS")
        btn_glossario = Gtk.Button(label="GLOSSARY")
        for b in (btn_resumo, btn_perguntas, btn_glossario):
            b.add_css_class("spook-btn")
            acoes.append(b)
        box.append(acoes)

        linha_extra = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        btn_respostas = Gtk.Button(label="SHOW ANSWERS")
        btn_respostas.add_css_class("spook-btn")
        btn_respostas.set_visible(False)
        linha_extra.append(btn_respostas)
        box.append(linha_extra)

        status = Gtk.Label(label="", xalign=0)
        status.add_css_class("spook-status")
        status.add_css_class("spook-note")
        status.set_wrap(True)
        box.append(status)

        view = Gtk.TextView()
        view.set_editable(False)
        view.set_cursor_visible(False)
        view.set_wrap_mode(Gtk.WrapMode.WORD_CHAR)
        view.add_css_class("spook-input")
        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.AUTOMATIC, Gtk.PolicyType.AUTOMATIC)
        scroll.set_vexpand(True)
        scroll.set_child(view)
        box.append(scroll)

        def mostrar(texto: str):
            view.get_buffer().set_text(texto or "")

        def material_salvo() -> str:
            partes = []
            if pagina in estudo.resumos:
                partes.append("SAVED SUMMARY\n" + estudo.resumos[pagina])
            if pagina in estudo.perguntas:
                partes.append("SAVED QUESTIONS\n" + estudo.perguntas[pagina])
            if estudo.glossario:
                partes.append(
                    "GLOSSARY\n"
                    + "\n".join(f"- {g.termo}: {g.definicao}" for g in estudo.glossario)
                )
            return "\n\n".join(partes)

        mostrar(material_salvo())

        estado = {"mostrando": False, "perguntas": "", "respostas": ""}

        def alternar_respostas(_b):
            if not estado["respostas"]:
                return
            estado["mostrando"] = not estado["mostrando"]
            btn_respostas.set_label(
                "HIDE ANSWERS" if estado["mostrando"] else "SHOW ANSWERS"
            )
            if estado["mostrando"]:
                mostrar(estado["perguntas"] + "\n\nRESPOSTAS:\n" + estado["respostas"])
            else:
                mostrar(estado["perguntas"])

        btn_respostas.connect("clicked", alternar_respostas)

        def salvar():
            if book_id:
                nucleo.EstudoStore.salvar(DADOS_LOCAIS, book_id, estudo)

        def finalizar(ok: bool, resposta: str, tipo: str):
            for b in (btn_resumo, btn_perguntas, btn_glossario):
                b.set_sensitive(True)
            if not ok:
                status.set_text(resposta)
                return False
            status.set_text("Answer received.")
            if tipo == "glossario":
                itens = nucleo.AnaliseIa.parsear_glossario(resposta)
                if itens:
                    existentes = {g.termo.casefold() for g in estudo.glossario}
                    estudo.glossario.extend(
                        i for i in itens if i.termo.casefold() not in existentes
                    )
                    salvar()
                    mostrar(
                        "\n".join(f"- {g.termo}: {g.definicao}" for g in estudo.glossario)
                    )
                else:
                    mostrar(resposta)
            elif tipo == "perguntas":
                perguntas, respostas = nucleo.AnaliseIa.separar_perguntas_respostas(resposta)
                estudo.perguntas[pagina] = resposta
                salvar()
                estado.update(perguntas=perguntas, respostas=respostas, mostrando=False)
                btn_respostas.set_visible(bool(respostas))
                btn_respostas.set_label("SHOW ANSWERS")
                mostrar(perguntas or resposta)
            else:
                estudo.resumos[pagina] = resposta
                salvar()
                mostrar(resposta)
            return False

        def consultar(tipo: str):
            texto = self._texto_pagina_atual()
            if not texto.strip():
                status.set_text("This page has no extractable text.")
                return
            url, token = ia_spook.carregar_config()
            if not url or not token:
                status.set_text(
                    "AI not configured: create ~/.config/spooklit/ia.json with "
                    '{"url": "...", "token": "..."} or set '
                    "SPOOKLIT_IA_URL/SPOOKLIT_IA_TOKEN."
                )
                return
            capitulo = f"page {pagina + 1}"
            if tipo == "resumo":
                pergunta = nucleo.PromptsIa.montar_pergunta_resumo(titulo, capitulo, texto)
            elif tipo == "perguntas":
                pergunta = nucleo.PromptsIa.montar_pergunta_compreensao(
                    titulo, capitulo, texto
                )
            else:
                pergunta = nucleo.PromptsIa.montar_pergunta_glossario(
                    titulo, capitulo, texto
                )
            for b in (btn_resumo, btn_perguntas, btn_glossario):
                b.set_sensitive(False)
            status.set_text("Asking Spook AI...")

            def ao_resultado(ok: bool, resposta: str):
                GLib.idle_add(finalizar, ok, resposta, tipo)

            self.ia_spook.perguntar_async(url, token, pergunta, ao_resultado)

        btn_resumo.connect("clicked", lambda _: consultar("resumo"))
        btn_perguntas.connect("clicked", lambda _: consultar("perguntas"))
        btn_glossario.connect("clicked", lambda _: consultar("glossario"))

        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        box.append(btn_close)

        win.set_child(box)
        win.present()

    # ── ORGANIZAR LIVRO ──

    def _abrir_dialogo_organizar(self, livro: Dict[str, Any]):
        book_id = str(livro.get("bookId") or "")
        if not book_id:
            return
        meta = self.metas.get(book_id) or nucleo.MetaLivro()

        win = Gtk.Window(title="ORGANIZE", transient_for=self.app.janela, modal=True)
        win.set_default_size(420, 420)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        tit = Gtk.Label(label=livro.get("titulo") or "(untitled)", xalign=0)
        tit.add_css_class("spook-loc")
        tit.set_ellipsize(Pango.EllipsizeMode.END)
        box.append(tit)

        rotulo = Gtk.Label(label="STATUS", xalign=0)
        rotulo.add_css_class("spook-status")
        box.append(rotulo)
        opcoes = [("", "No status")] + list(nucleo.STATUS_LIVRO)
        dd_status = Gtk.DropDown.new_from_strings([r for _, r in opcoes])
        dd_status.set_selected(
            next((i for i, (c, _) in enumerate(opcoes) if c == meta.status), 0)
        )
        box.append(dd_status)

        linha_av = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        rot_av = Gtk.Label(label="RATING", xalign=0)
        rot_av.add_css_class("spook-status")
        rot_av.set_hexpand(True)
        linha_av.append(rot_av)
        spin_av = Gtk.SpinButton.new_with_range(0, 5, 1)
        spin_av.set_value(meta.avaliacao)
        linha_av.append(spin_av)
        box.append(linha_av)

        def campo(rotulo_texto: str, valor: str) -> Gtk.Entry:
            lab = Gtk.Label(label=rotulo_texto, xalign=0)
            lab.add_css_class("spook-status")
            box.append(lab)
            entry = Gtk.Entry()
            entry.add_css_class("spook-input")
            entry.set_text(valor)
            box.append(entry)
            return entry

        entry_notas = campo("NOTES", meta.notas)
        entry_estantes = campo("SHELVES (comma separated)", ", ".join(meta.estantes))
        entry_tags = campo("TAGS (comma separated)", ", ".join(meta.tags))

        def limpar_lista(texto: str) -> List[str]:
            vistos = []
            for parte in texto.split(","):
                v = nucleo.normalizar_rotulo(parte)
                if v and v not in vistos:
                    vistos.append(v)
            return vistos

        def salvar():
            nova = nucleo.MetaLivro(
                status=opcoes[int(dd_status.get_selected())][0],
                avaliacao=int(spin_av.get_value()),
                notas=entry_notas.get_text(),
                estantes=limpar_lista(entry_estantes.get_text()),
                tags=limpar_lista(entry_tags.get_text()),
            )
            if nova == nucleo.MetaLivro():
                self.metas.pop(book_id, None)
            else:
                self.metas[book_id] = nova
            nucleo.BibliotecaStore.salvar(DADOS_LOCAIS, self.metas)
            win.close()
            self._carregar_biblioteca()

        linha_botoes = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        btn_salvar = _btn_glyph("\ue5ca", "Save")
        btn_salvar.add_css_class("spook-btn")
        btn_salvar.add_css_class("spook-accent")
        btn_salvar.connect("clicked", lambda _: salvar())
        btn_cancel = _btn_glyph("\ue5cd", "Cancel")
        btn_cancel.add_css_class("spook-btn")
        btn_cancel.connect("clicked", lambda _: win.close())
        linha_botoes.append(btn_salvar)
        linha_botoes.append(btn_cancel)
        box.append(linha_botoes)

        win.set_child(box)
        win.present()

    # ── ESTATISTICAS ──

    def _abrir_dialogo_estatisticas(self):
        est = nucleo.EstatisticasStore.carregar(DADOS_LOCAIS)
        hoje = date.today()
        regras = nucleo.RegrasEstatisticas
        streak = regras.streak_atual(est.dias, est.meta, hoje)
        recorde = regras.recorde_streak(est.dias, est.meta, hoje)
        dia = est.dias.get(hoje.isoformat())
        batida = regras.meta_batida(dia, est.meta)
        por_mes = regras.livros_por_mes(est.concluidos)
        no_ano = regras.livros_no_ano(est.concluidos, hoje.year)
        velocidade = regras.paginas_por_hora(est)

        win = Gtk.Window(title="STATS", transient_for=self.app.janela, modal=True)
        win.set_default_size(460, 520)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")
        box.set_margin_top(12)
        box.set_margin_bottom(12)
        box.set_margin_start(12)
        box.set_margin_end(12)

        titulo = Gtk.Label(label=f"HABIT · {hoje.isoformat()}", xalign=0)
        titulo.add_css_class("spook-title")
        box.append(titulo)

        linhas = [
            (f"🔥 Current streak: {streak} day(s)", "spook-pink"),
            (f"🏆 Record: {recorde} day(s)", "spook-ok"),
            (f"⏱ Today: {nucleo.formatar_duracao(dia.segundos if dia else 0)} · "
             f"{(dia.paginas if dia else 0):.1f} page(s)", ""),
            (f"🎯 Daily goal: {est.meta.diaria_valor} "
             f"{'pages' if est.meta.diaria_tipo == 'paginas' else 'minutes'} "
             f"({'met' if batida else 'not yet'})", ""),
            (f"📚 Books in {hoje.year}: {no_ano} of {est.meta.anual}", ""),
            (f"⚡ Average speed: {velocidade:.1f} pages/hour", ""),
        ]
        for texto, classe in linhas:
            lab = Gtk.Label(label=texto, xalign=0)
            lab.add_css_class("spook-loc")
            if classe:
                lab.add_css_class(classe)
            lab.set_wrap(True)
            box.append(lab)

        if por_mes:
            lab_mes = Gtk.Label(label="BOOKS FINISHED PER MONTH", xalign=0)
            lab_mes.add_css_class("spook-status")
            box.append(lab_mes)
            for mes, qtd in list(por_mes.items())[-6:]:
                item = Gtk.Label(label=f"{mes}: {qtd}", xalign=0)
                item.add_css_class("spook-note")
                box.append(item)

        sep = Gtk.Separator()
        box.append(sep)

        lab_meta = Gtk.Label(label="EDIT GOAL", xalign=0)
        lab_meta.add_css_class("spook-status")
        box.append(lab_meta)

        linha_tipo = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        dd_tipo = Gtk.DropDown.new_from_strings(["minutes", "pages"])
        dd_tipo.set_selected(1 if est.meta.diaria_tipo == "paginas" else 0)
        dd_tipo.set_hexpand(True)
        linha_tipo.append(dd_tipo)
        spin_valor = Gtk.SpinButton.new_with_range(1, 10000, 1)
        spin_valor.set_value(est.meta.diaria_valor)
        linha_tipo.append(spin_valor)
        spin_anual = Gtk.SpinButton.new_with_range(1, 1000, 1)
        spin_anual.set_value(est.meta.anual)
        spin_anual.set_tooltip_text("Yearly book goal")
        linha_tipo.append(spin_anual)
        box.append(linha_tipo)

        def salvar_meta():
            nucleo.EstatisticasStore.definir_meta(
                DADOS_LOCAIS,
                nucleo.MetaLeitura(
                    "paginas" if int(dd_tipo.get_selected()) == 1 else "minutos",
                    int(spin_valor.get_value()),
                    int(spin_anual.get_value()),
                ),
            )
            win.close()
            self._abrir_dialogo_estatisticas()

        btn_salvar = _btn_glyph("\ue5ca", "Save goal")
        btn_salvar.add_css_class("spook-btn")
        btn_salvar.add_css_class("spook-accent")
        btn_salvar.connect("clicked", lambda _: salvar_meta())
        box.append(btn_salvar)

        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        box.append(btn_close)

        win.set_child(box)
        win.present()

    def _abrir_dialogo_pular_pagina(self):
        win = Gtk.Window(title="GO TO PAGE", transient_for=self.app.janela, modal=True)
        win.set_default_size(300, 140)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")

        lab = Gtk.Label(label=f"Enter page number (1 to {self.total_paginas}):", xalign=0)
        lab.add_css_class("spook-note")
        box.append(lab)

        entry = Gtk.Entry()
        entry.add_css_class("spook-input")
        entry.set_text(str(self.pagina_atual + 1))
        box.append(entry)

        row = Gtk.Box(spacing=8)
        btn_ir = _btn_glyph("\ue5cc", "Go")
        btn_ir.add_css_class("spook-btn")
        btn_ir.add_css_class("spook-accent")

        def _pular():
            try:
                val = int(entry.get_text().strip())
                if 1 <= val <= self.total_paginas:
                    self._ir_para_pagina(val - 1)
            except Exception:
                pass
            win.close()

        btn_ir.connect("clicked", lambda _: _pular())
        entry.connect("activate", lambda _: _pular())

        btn_cancel = _btn_glyph("\ue5cd", "Cancel")
        btn_cancel.add_css_class("spook-btn")
        btn_cancel.connect("clicked", lambda _: win.close())

        row.append(btn_ir)
        row.append(btn_cancel)
        box.append(row)

        win.set_child(box)
        win.present()

    def _abrir_sumario(self):
        if self.modo_texto:
            self._abrir_sumario_texto()
            return
        if not self.doc:
            return
        toc = self.doc.get_toc()
        if not toc:
            self._set_status_sync("This document has no table of contents.")
            return

        win = Gtk.Window(title="TABLE OF CONTENTS", transient_for=self.app.janela, modal=True)
        win.set_default_size(500, 450)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")

        lab = Gtk.Label(label="SELECT A CHAPTER:", xalign=0)
        lab.add_css_class("spook-title")
        box.append(lab)

        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_vexpand(True)

        lista_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
        for item in toc:
            # item = [level, title, page_number]
            nivel, titulo, pag = item[0], item[1], item[2]
            indent = "  " * (nivel - 1)
            btn = Gtk.Button(label=f"{indent}• {titulo} (page {pag})")
            btn.add_css_class("spook-btn")
            btn.connect("clicked", lambda _, p=pag: (self._ir_para_pagina(p - 1), win.close()))
            lista_box.append(btn)

        scroll.set_child(lista_box)
        box.append(scroll)

        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        box.append(btn_close)

        win.set_child(box)
        win.present()

    def _abrir_sumario_texto(self):
        win = Gtk.Window(title="TABLE OF CONTENTS", transient_for=self.app.janela, modal=True)
        win.set_default_size(500, 450)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.add_css_class("spook-root")

        lab = Gtk.Label(label="SELECT A CHAPTER:", xalign=0)
        lab.add_css_class("spook-title")
        box.append(lab)

        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_vexpand(True)
        lista_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
        for titulo, pagina in self.texto_capitulos:
            btn = Gtk.Button(label=f"• {titulo} (page {pagina + 1})")
            btn.add_css_class("spook-btn")
            btn.connect(
                "clicked", lambda _, p=pagina: (self._ir_para_pagina(p), win.close())
            )
            lista_box.append(btn)
        scroll.set_child(lista_box)
        box.append(scroll)

        btn_close = _btn_glyph("\ue5cd", "Close")
        btn_close.add_css_class("spook-btn")
        btn_close.connect("clicked", lambda _: win.close())
        box.append(btn_close)

        win.set_child(box)
        win.present()
