#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""SPOOKLIT - cliente da IA do Spook para o desktop.

Mesmo caminho do Android: conecta no relay do Spook (namespace /ia) com o
token de pareamento, pergunta via `chat_ia_perguntar` e responde
`ia_ferramenta_resultado` quando o relay pede uma ferramenta do aparelho.

A parte de mensagens (helpers puros) nao depende de socket e e testavel.
"""
from __future__ import annotations

import json
import os
import threading
from pathlib import Path
from typing import Callable, Optional, Tuple

try:
    import socketio
except Exception:  # pragma: no cover - sem a dependencia o app segue local
    socketio = None

USUARIO = "taylor"

CONFIG_IA = Path.home() / ".config" / "spooklit" / "ia.json"


def carregar_config(caminho: Optional[Path] = None) -> Tuple[str, str]:
    """(url, token) da IA do Spook.

    Prioridade: variaveis de ambiente SPOOKLIT_IA_URL/SPOOKLIT_IA_TOKEN e,
    depois, o arquivo ~/.config/spooklit/ia.json com {"url": ..., "token": ...}.
    """
    url = os.environ.get("SPOOKLIT_IA_URL", "").strip()
    token = os.environ.get("SPOOKLIT_IA_TOKEN", "").strip()
    if url and token:
        return url, token
    try:
        dados = json.loads(Path(caminho or CONFIG_IA).read_text(encoding="utf-8"))
        url = url or str(dados.get("url") or "").strip()
        token = token or str(dados.get("token") or "").strip()
    except Exception:
        pass
    return url, token


def salvar_config(url: str, token: str, caminho: Optional[Path] = None) -> None:
    """Grava a configuracao da IA em ~/.config/spooklit/ia.json (0600)."""
    alvo = Path(caminho or CONFIG_IA)
    alvo.parent.mkdir(parents=True, exist_ok=True)
    alvo.write_text(
        json.dumps({"url": url.strip(), "token": token.strip()}), encoding="utf-8"
    )
    try:
        os.chmod(alvo, 0o600)
    except Exception:
        pass


def resposta_de_evento(dados: Optional[dict]) -> Tuple[bool, str, str]:
    """(ok, texto, sessao_id) de um evento `chat_ia_resposta`."""
    dados = dados or {}
    ok = bool(dados.get("ok", False))
    texto = str(dados.get("resposta") or "") or str(dados.get("erro") or "")
    if not texto:
        texto = "No AI response." if ok else "The AI did not respond."
    return ok, texto, str(dados.get("sessao_id") or "")


def ferramenta_resultado(dados: Optional[dict]) -> dict:
    """Resposta para `ia_ferramenta_celular`: o SpookLit nao executa
    ferramentas do aparelho, mas responde para o relay nao ficar esperando."""
    dados = dados or {}
    return {
        "id": str(dados.get("id") or ""),
        "resultado": {"ok": False, "erro": "Tool not available in SpookLit"},
    }


class IaSpook:
    """Cliente Socket.IO do namespace /ia (uma consulta por conexao)."""

    USUARIO = USUARIO

    def __init__(self) -> None:
        self.sessao_id = ""

    def perguntar_async(
        self,
        url: str,
        token: str,
        pergunta: str,
        ao_resultado: Callable[[bool, str], None],
    ) -> threading.Thread:
        t = threading.Thread(
            target=self.perguntar,
            args=(url, token, pergunta, ao_resultado),
            daemon=True,
        )
        t.start()
        return t

    def perguntar(
        self,
        url: str,
        token: str,
        pergunta: str,
        ao_resultado: Callable[[bool, str], None],
        timeout_s: float = 180.0,
    ) -> None:
        if socketio is None:
            ao_resultado(False, "python-socketio is not installed on the desktop.")
            return
        sio = socketio.Client(reconnection=False, request_timeout=30)
        finalizado = threading.Event()
        estado = {"ok": False, "texto": ""}

        def finalizar(ok: bool, texto: str) -> None:
            if finalizado.is_set():
                return
            estado["ok"], estado["texto"] = ok, texto
            finalizado.set()

        @sio.on("connect", namespace="/ia")
        def _conectado(_auth=None) -> None:
            envio = {"pergunta": pergunta, "usuario": self.USUARIO}
            if self.sessao_id:
                envio["sessao_id"] = self.sessao_id
            sio.emit("chat_ia_perguntar", envio, namespace="/ia")

        @sio.on("ia_ferramenta_celular", namespace="/ia")
        def _ferramenta(dados=None) -> None:
            try:
                sio.emit(
                    "ia_ferramenta_resultado",
                    ferramenta_resultado(dados),
                    namespace="/ia",
                )
            except Exception:
                pass

        @sio.on("chat_ia_resposta", namespace="/ia")
        def _resposta(dados=None) -> None:
            ok, texto, sid = resposta_de_evento(dados)
            if sid:
                self.sessao_id = sid
            finalizar(ok, texto)

        @sio.on("disconnect", namespace="/ia")
        def _desconectou(_motivo=None) -> None:
            finalizar(False, "AI connection closed before the answer.")

        @sio.on("connect_error", namespace="/ia")
        def _erro(dados=None) -> None:
            detalhe = str(dados or "").strip()
            finalizar(
                False,
                "AI offline (Spook relay unreachable)."
                if not detalhe
                else f"AI offline (Spook relay unreachable): {detalhe}",
            )

        try:
            sio.connect(
                url,
                auth={"token": token},
                namespaces=["/ia"],
                wait_timeout=10,
            )
        except Exception as e:
            ao_resultado(False, f"Failed to connect to AI: {e}")
            try:
                sio.disconnect()
            except Exception:
                pass
            return

        if not finalizado.wait(timeout=timeout_s):
            finalizar(False, "Timed out waiting for Spook AI.")
        try:
            if sio.connected:
                sio.disconnect()
        except Exception:
            pass
        ao_resultado(estado["ok"], estado["texto"])
