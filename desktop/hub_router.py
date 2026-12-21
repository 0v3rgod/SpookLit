#!/usr/bin/env python3
"""Hub do SpookLit: um unico endereco, lido de ~/.config/spooklit/hosts.json.

Mantem a mesma interface que o antigo hub_router do Spook usava no leitor
(get_hub_url / set_failover_callback / mark_hub_unhealthy), mas sem failover:
o SpookLit tem um Hub so.

Precedencia: SPOOKLIT_HUB (env) > hosts.json > http://127.0.0.1:5000
"""
import json
import os
from pathlib import Path

PADRAO = "http://127.0.0.1:5000"


def _config_path() -> Path:
    return Path(os.environ.get(
        "SPOOKLIT_HOSTS", str(Path.home() / ".config" / "spooklit" / "hosts.json")))


def hub_url() -> str:
    env = os.environ.get("SPOOKLIT_HUB", "").strip()
    if env:
        return env.rstrip("/")
    try:
        dados = json.loads(_config_path().read_text(encoding="utf-8"))
        for chave in ("hub", "url", "servidor", "umbrel", "primary"):
            valor = str(dados.get(chave) or "").strip()
            if valor:
                return valor.rstrip("/")
    except Exception:
        pass
    return PADRAO


def salvar_hub_url(url: str) -> None:
    caminho = _config_path()
    caminho.parent.mkdir(parents=True, exist_ok=True)
    caminho.write_text(json.dumps({"hub": url.strip().rstrip("/")}, indent=2), encoding="utf-8")


# ---- compatibilidade com a interface antiga ----

def get_hub_url() -> str:
    return hub_url()


def set_failover_callback(_callback=None) -> None:
    """Sem failover no SpookLit; mantido para compatibilidade."""


def mark_hub_unhealthy() -> None:
    """Sem failover no SpookLit; mantido para compatibilidade."""
