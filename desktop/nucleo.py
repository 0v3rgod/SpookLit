#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""SPOOKLIT - nucleo puro do desktop (sem GTK).

Espelha as regras e o formato JSON do app Android: estatisticas/habito,
organizacao da biblioteca, destaques, estudo, dicionario + SRS, exportacao
Markdown e prompts da IA. Tudo aqui e testavel sem interface grafica.
"""
from __future__ import annotations

import json
import os
import re
import threading
import time
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass, field, replace
from datetime import date, datetime, timezone
from pathlib import Path
from typing import Callable, Dict, List, Optional, Tuple

# ════════════════════════ ESTATISTICAS / HABITO ════════════════════════


@dataclass
class DiaLeitura:
    segundos: int = 0
    paginas: float = 0.0


@dataclass
class MetaLeitura:
    diaria_tipo: str = "minutos"  # "minutos" | "paginas"
    diaria_valor: int = 20
    anual: int = 12


@dataclass
class Estatisticas:
    dias: Dict[str, DiaLeitura] = field(default_factory=dict)
    concluidos: Dict[str, int] = field(default_factory=dict)  # bookId -> ms
    meta: MetaLeitura = field(default_factory=MetaLeitura)


def _agora_ms() -> int:
    return int(time.time() * 1000)


def _chave_data(d: date) -> str:
    return d.isoformat()


def _data_da_chave(chave: str) -> Optional[date]:
    try:
        return date.fromisoformat(chave)
    except ValueError:
        return None


class RegrasEstatisticas:
    """Regras puras de estatisticas/habito (mesmas do Android)."""

    @staticmethod
    def chave_do_dia(ms: int, tz: Optional[timezone] = None) -> str:
        return datetime.fromtimestamp(ms / 1000.0, tz).date().isoformat()

    @staticmethod
    def meta_batida(dia: Optional[DiaLeitura], meta: MetaLeitura) -> bool:
        if dia is None:
            return False
        valor = max(1, meta.diaria_valor)
        if meta.diaria_tipo == "paginas":
            return dia.paginas >= valor
        return dia.segundos >= valor * 60

    @classmethod
    def streak_atual(cls, dias: Dict[str, DiaLeitura], meta: MetaLeitura, hoje: date) -> int:
        """Dias seguidos batendo a meta. Se hoje ainda nao bateu, a sequencia
        de ontem continua valendo (o dia ainda nao acabou)."""
        def batido(d: date) -> bool:
            return cls.meta_batida(dias.get(_chave_data(d)), meta)

        cursor = hoje if batido(hoje) else date.fromordinal(hoje.toordinal() - 1)
        if not batido(cursor):
            return 0
        total = 0
        while batido(cursor):
            total += 1
            cursor = date.fromordinal(cursor.toordinal() - 1)
        return total

    @classmethod
    def recorde_streak(cls, dias: Dict[str, DiaLeitura], meta: MetaLeitura, hoje: date) -> int:
        datas = sorted(
            d for d in (_data_da_chave(k) for k in dias) if d is not None and d <= hoje
        )
        melhor = atual = 0
        anterior: Optional[date] = None
        for d in datas:
            if not cls.meta_batida(dias.get(_chave_data(d)), meta):
                continue
            atual = atual + 1 if anterior is not None and anterior.toordinal() + 1 == d.toordinal() else 1
            anterior = d
            melhor = max(melhor, atual)
        return melhor

    @staticmethod
    def livros_por_mes(concluidos: Dict[str, int], tz: Optional[timezone] = None) -> Dict[str, int]:
        out: Dict[str, int] = {}
        for ms in concluidos.values():
            ym = datetime.fromtimestamp(ms / 1000.0, tz).strftime("%Y-%m")
            out[ym] = out.get(ym, 0) + 1
        return dict(sorted(out.items()))

    @staticmethod
    def livros_no_ano(concluidos: Dict[str, int], ano: int, tz: Optional[timezone] = None) -> int:
        return sum(1 for ms in concluidos.values() if datetime.fromtimestamp(ms / 1000.0, tz).year == ano)

    @staticmethod
    def paginas_por_hora(est: Estatisticas) -> float:
        seg = sum(d.segundos for d in est.dias.values())
        pag = sum(d.paginas for d in est.dias.values())
        if seg < 60:
            return 0.0
        return pag / (seg / 3600.0)


def _meta_de_json(obj: dict) -> MetaLeitura:
    tipo = obj.get("diariaTipo", "minutos")
    return MetaLeitura(
        diaria_tipo="paginas" if tipo == "paginas" else "minutos",
        diaria_valor=min(10000, max(1, int(obj.get("diariaValor", 20) or 20))),
        anual=min(1000, max(1, int(obj.get("anual", 12) or 12))),
    )


class EstatisticasStore:
    """Persistencia local das estatisticas (JSON, mesmo formato do Android)."""

    ARQUIVO = "estatisticas.json"

    @staticmethod
    def _arquivo(pasta: Path) -> Path:
        return Path(pasta) / EstatisticasStore.ARQUIVO

    @staticmethod
    def carregar(pasta: Path) -> Estatisticas:
        f = EstatisticasStore._arquivo(pasta)
        if not f.exists():
            return Estatisticas()
        try:
            raiz = json.loads(f.read_text(encoding="utf-8"))
            dias: Dict[str, DiaLeitura] = {}
            for k, d in (raiz.get("dias") or {}).items():
                if isinstance(d, dict):
                    dias[k] = DiaLeitura(
                        segundos=int(d.get("segundos", 0) or 0),
                        paginas=float(d.get("paginas", 0) or 0),
                    )
            concluidos = {
                k: int(v or 0) for k, v in (raiz.get("concluidos") or {}).items()
            }
            return Estatisticas(
                dias=dias,
                concluidos=concluidos,
                meta=_meta_de_json(raiz.get("meta") or {}),
            )
        except Exception:
            return Estatisticas()

    @staticmethod
    def salvar(pasta: Path, est: Estatisticas) -> None:
        try:
            raiz = {
                "dias": {
                    k: {"segundos": d.segundos, "paginas": d.paginas}
                    for k, d in est.dias.items()
                },
                "concluidos": dict(est.concluidos),
                "meta": {
                    "diariaTipo": est.meta.diaria_tipo,
                    "diariaValor": est.meta.diaria_valor,
                    "anual": est.meta.anual,
                },
            }
            EstatisticasStore._arquivo(pasta).write_text(
                json.dumps(raiz, ensure_ascii=False), encoding="utf-8"
            )
        except Exception:
            pass

    @staticmethod
    def registrar(pasta: Path, book_id: str, segundos: int, paginas: float, agora_ms: Optional[int] = None) -> None:
        """Soma tempo/paginas lidos hoje (um livro por vez)."""
        if segundos <= 0 and paginas <= 0:
            return
        est = EstatisticasStore.carregar(pasta)
        chave = RegrasEstatisticas.chave_do_dia(agora_ms if agora_ms is not None else _agora_ms())
        atual = est.dias.get(chave, DiaLeitura())
        novo = DiaLeitura(
            segundos=atual.segundos + max(0, segundos),
            paginas=atual.paginas + max(0.0, paginas),
        )
        dias = dict(est.dias)
        dias[chave] = novo
        EstatisticasStore.salvar(pasta, replace(est, dias=dias))

    @staticmethod
    def definir_meta(pasta: Path, meta: MetaLeitura) -> None:
        est = EstatisticasStore.carregar(pasta)
        EstatisticasStore.salvar(pasta, replace(est, meta=meta))

    @staticmethod
    def marcar_concluido(pasta: Path, book_id: str, concluido: bool, agora_ms: Optional[int] = None) -> None:
        est = EstatisticasStore.carregar(pasta)
        novo = dict(est.concluidos)
        if concluido:
            novo[book_id] = agora_ms if agora_ms is not None else _agora_ms()
        else:
            novo.pop(book_id, None)
        EstatisticasStore.salvar(pasta, replace(est, concluidos=novo))


class AcumuladorSessao:
    """Conta tempo/paginas da sessao de leitura aberta (mesma regra do Android)."""

    def __init__(self) -> None:
        self.segundos = 0
        self.paginas = 0.0
        self._max_pct = 0.0
        self._iniciado = False

    def retomar(self, progresso: float, total_paginas: int) -> None:
        pct = min(1.0, max(0.0, progresso))
        if not self._iniciado:
            self._max_pct = pct
            self._iniciado = True
        elif pct > self._max_pct:
            # progresso mudou enquanto pausado (ex.: sincronizou de outro
            # aparelho): so move a base.
            self._max_pct = pct

    def amostrar(self, progresso: float, total_paginas: int) -> None:
        pct = min(1.0, max(0.0, progresso))
        if total_paginas > 0 and pct > self._max_pct:
            self.paginas += (pct - self._max_pct) * total_paginas
            self._max_pct = pct

    def zerar(self) -> None:
        self.segundos = 0
        self.paginas = 0.0


def formatar_duracao(segundos: int) -> str:
    s = max(0, int(segundos))
    h, resto = divmod(s, 3600)
    m, seg = divmod(resto, 60)
    return f"{h}:{m:02d}:{seg:02d}" if h > 0 else f"{m:02d}:{seg:02d}"


# ════════════════════════ BIBLIOTECA (organizacao) ════════════════════════

STATUS_LIVRO: List[Tuple[str, str]] = [
    ("quero_ler", "Want to read"),
    ("lendo", "Reading"),
    ("lido", "Read"),
    ("abandonado", "Dropped"),
]


def rotulo_status(codigo: str) -> str:
    for chave, rotulo in STATUS_LIVRO:
        if chave == codigo:
            return rotulo
    return ""


@dataclass
class MetaLivro:
    status: str = ""
    avaliacao: int = 0
    notas: str = ""
    estantes: List[str] = field(default_factory=list)
    tags: List[str] = field(default_factory=list)


def normalizar_rotulo(texto: str) -> str:
    return re.sub(r"\s+", " ", texto.strip())[:32]


class BibliotecaStore:
    """Organizacao por livro: status, avaliacao, notas, estantes e tags."""

    ARQUIVO = "biblioteca.json"

    @staticmethod
    def _arquivo(pasta: Path) -> Path:
        return Path(pasta) / BibliotecaStore.ARQUIVO

    @staticmethod
    def carregar(pasta: Path) -> Dict[str, MetaLivro]:
        f = BibliotecaStore._arquivo(pasta)
        if not f.exists():
            return {}
        try:
            raiz = json.loads(f.read_text(encoding="utf-8"))
            out: Dict[str, MetaLivro] = {}
            for book_id, o in raiz.items():
                if not isinstance(o, dict):
                    continue

                def lista(nome: str) -> List[str]:
                    return [
                        str(v).strip()
                        for v in (o.get(nome) or [])
                        if str(v).strip()
                    ]

                meta = MetaLivro(
                    status=str(o.get("status", "") or ""),
                    avaliacao=min(5, max(0, int(o.get("avaliacao", 0) or 0))),
                    notas=str(o.get("notas", "") or ""),
                    estantes=lista("estantes"),
                    tags=lista("tags"),
                )
                if meta != MetaLivro():
                    out[book_id] = meta
            return out
        except Exception:
            return {}

    @staticmethod
    def salvar(pasta: Path, metas: Dict[str, MetaLivro]) -> None:
        try:
            raiz = {}
            for book_id, m in metas.items():
                if m == MetaLivro():
                    continue
                raiz[book_id] = {
                    "status": m.status,
                    "avaliacao": m.avaliacao,
                    "notas": m.notas,
                    "estantes": list(m.estantes),
                    "tags": list(m.tags),
                }
            BibliotecaStore._arquivo(pasta).write_text(
                json.dumps(raiz, ensure_ascii=False), encoding="utf-8"
            )
        except Exception:
            pass

    @staticmethod
    def todas_estantes(metas: Dict[str, MetaLivro]) -> List[str]:
        return sorted(
            {e.strip() for m in metas.values() for e in m.estantes if e.strip()}
        )

    @staticmethod
    def todas_tags(metas: Dict[str, MetaLivro]) -> List[str]:
        return sorted(
            {t.strip() for m in metas.values() for t in m.tags if t.strip()}
        )


# ════════════════════════ DESTAQUES / ANOTACOES ════════════════════════


@dataclass
class Destaque:
    """Um destaque/anotacao de um livro.

    `capitulo` e o indice do capitulo (texto) ou da pagina (PDF). Para PDF,
    `inicio`/`fim` sao 0 e `texto` fica vazio: e uma nota de pagina.
    """

    id: str = field(default_factory=lambda: str(uuid.uuid4()))
    capitulo: int = 0
    inicio: int = 0
    fim: int = 0
    texto: str = ""
    nota: str = ""
    cor: int = 0
    criado_em: int = field(default_factory=_agora_ms)
    favorito: bool = False

    @property
    def eh_nota_de_pagina(self) -> bool:
        return self.inicio == 0 and self.fim == 0 and not self.texto.strip()


CORES_DESTAQUE = [
    0x665CE1E6,  # ciano
    0x66FF4D9A,  # rosa
    0x66FFC400,  # ambar
    0x669CFF57,  # lima
]


class DestaquesStore:
    """Persistencia local dos destaques, um JSON por livro."""

    @staticmethod
    def _arquivo(pasta: Path, book_id: str) -> Path:
        p = Path(pasta) / "destaques"
        p.mkdir(parents=True, exist_ok=True)
        return p / f"{book_id}.json"

    @staticmethod
    def carregar(pasta: Path, book_id: str) -> List[Destaque]:
        f = DestaquesStore._arquivo(pasta, book_id)
        if not f.exists():
            return []
        try:
            arr = json.loads(f.read_text(encoding="utf-8"))
            return [
                Destaque(
                    id=str(o.get("id") or uuid.uuid4()),
                    capitulo=int(o.get("capitulo", 0) or 0),
                    inicio=int(o.get("inicio", 0) or 0),
                    fim=int(o.get("fim", 0) or 0),
                    texto=str(o.get("texto", "") or ""),
                    nota=str(o.get("nota", "") or ""),
                    cor=int(o.get("cor", 0) or 0),
                    criado_em=int(o.get("criadoEm", 0) or 0),
                    favorito=bool(o.get("favorito", False)),
                )
                for o in arr
                if isinstance(o, dict)
            ]
        except Exception:
            return []

    @staticmethod
    def salvar(pasta: Path, book_id: str, lista: List[Destaque]) -> None:
        try:
            arr = [
                {
                    "id": d.id,
                    "capitulo": d.capitulo,
                    "inicio": d.inicio,
                    "fim": d.fim,
                    "texto": d.texto,
                    "nota": d.nota,
                    "cor": d.cor,
                    "criadoEm": d.criado_em,
                    "favorito": d.favorito,
                }
                for d in lista
            ]
            DestaquesStore._arquivo(pasta, book_id).write_text(
                json.dumps(arr, ensure_ascii=False), encoding="utf-8"
            )
        except Exception:
            pass


# ════════════════════════ ESTUDO (resumos/perguntas/glossario) ════════════════════════


@dataclass
class ItemGlossario:
    termo: str
    definicao: str


@dataclass
class EstudoLivro:
    resumos: Dict[int, str] = field(default_factory=dict)
    perguntas: Dict[int, str] = field(default_factory=dict)
    glossario: List[ItemGlossario] = field(default_factory=list)


class EstudoStore:
    """Material de estudo gerado/guardado por livro."""

    @staticmethod
    def _arquivo(pasta: Path, book_id: str) -> Path:
        p = Path(pasta) / "estudo"
        p.mkdir(parents=True, exist_ok=True)
        return p / f"{book_id}.json"

    @staticmethod
    def carregar(pasta: Path, book_id: str) -> EstudoLivro:
        f = EstudoStore._arquivo(pasta, book_id)
        if not f.exists():
            return EstudoLivro()
        try:
            o = json.loads(f.read_text(encoding="utf-8"))

            def mapa_int(nome: str) -> Dict[int, str]:
                out: Dict[int, str] = {}
                for k, v in (o.get(nome) or {}).items():
                    try:
                        idx = int(k)
                    except (TypeError, ValueError):
                        continue
                    if str(v).strip():
                        out[idx] = str(v)
                return out

            glossario = []
            for g in o.get("glossario") or []:
                if not isinstance(g, dict):
                    continue
                termo = str(g.get("termo", "")).strip()
                definicao = str(g.get("definicao", "")).strip()
                if termo:
                    glossario.append(ItemGlossario(termo, definicao))
            return EstudoLivro(mapa_int("resumos"), mapa_int("perguntas"), glossario)
        except Exception:
            return EstudoLivro()

    @staticmethod
    def salvar(pasta: Path, book_id: str, estudo: EstudoLivro) -> None:
        try:
            o = {
                "resumos": {str(k): v for k, v in estudo.resumos.items()},
                "perguntas": {str(k): v for k, v in estudo.perguntas.items()},
                "glossario": [
                    {"termo": g.termo, "definicao": g.definicao}
                    for g in estudo.glossario
                ],
            }
            EstudoStore._arquivo(pasta, book_id).write_text(
                json.dumps(o, ensure_ascii=False), encoding="utf-8"
            )
        except Exception:
            pass


# ════════════════════════ VOCABULARIO + SRS ════════════════════════


@dataclass
class PalavraVocab:
    id: str = field(default_factory=lambda: str(uuid.uuid4()))
    termo: str = ""
    significado: str = ""
    livro_id: str = ""
    livro_titulo: str = ""
    criado_em: int = field(default_factory=_agora_ms)
    caixa: int = 0
    proxima_revisao: int = field(default_factory=_agora_ms)
    acertos: int = 0
    erros: int = 0


class Srs:
    """Repeticao espacada simples (caixas 0..5, estilo Leitner)."""

    INTERVALOS_MS = [
        10 * 60_000,            # caixa 0: 10 min
        24 * 60 * 60_000,       # caixa 1: 1 dia
        3 * 24 * 60 * 60_000,
        7 * 24 * 60 * 60_000,
        16 * 24 * 60 * 60_000,
        35 * 24 * 60 * 60_000,
    ]

    DE_NOVO = "de_novo"
    DIFICIL = "dificil"
    BOM = "bom"
    FACIL = "facil"

    @classmethod
    def intervalo_ms(cls, caixa: int) -> int:
        return cls.INTERVALOS_MS[min(max(0, caixa), len(cls.INTERVALOS_MS) - 1)]

    @staticmethod
    def vencida(p: PalavraVocab, agora: int) -> bool:
        return p.proxima_revisao <= agora

    @classmethod
    def revisar(cls, p: PalavraVocab, resposta: str, agora: int) -> PalavraVocab:
        if resposta == cls.DE_NOVO:
            nova = 0
        elif resposta == cls.DIFICIL:
            nova = max(0, p.caixa - 1)
        elif resposta == cls.BOM:
            nova = min(5, p.caixa + 1)
        elif resposta == cls.FACIL:
            nova = min(5, p.caixa + 2)
        else:
            nova = p.caixa
        return replace(
            p,
            caixa=nova,
            proxima_revisao=agora + cls.intervalo_ms(nova),
            acertos=p.acertos if resposta == cls.DE_NOVO else p.acertos + 1,
            erros=p.erros + 1 if resposta == cls.DE_NOVO else p.erros,
        )

    @staticmethod
    def rotulo_caixa(caixa: int) -> str:
        return {
            0: "new",
            1: "1 day",
            2: "3 days",
            3: "7 days",
            4: "16 days",
        }.get(min(max(0, caixa), 5), "35 days")

    @staticmethod
    def formatar_espera(ms: int) -> str:
        s = max(0, int(ms)) // 1000
        if s < 60:
            return "less than 1 min"
        if s < 3600:
            return f"{(s + 59) // 60} min"
        if s < 24 * 3600:
            return f"{(s + 3599) // 3600} h"
        dias = (s + 86399) // 86400
        return "1 day" if dias == 1 else f"{dias} days"


class VocabularioStore:
    ARQUIVO = "vocabulario.json"

    @staticmethod
    def _arquivo(pasta: Path) -> Path:
        return Path(pasta) / VocabularioStore.ARQUIVO

    @staticmethod
    def carregar(pasta: Path) -> List[PalavraVocab]:
        f = VocabularioStore._arquivo(pasta)
        if not f.exists():
            return []
        try:
            arr = json.loads(f.read_text(encoding="utf-8"))
            out = []
            for o in arr:
                if not isinstance(o, dict):
                    continue
                termo = str(o.get("termo", "")).strip()
                if not termo:
                    continue
                out.append(
                    PalavraVocab(
                        id=str(o.get("id") or uuid.uuid4()),
                        termo=termo,
                        significado=str(o.get("significado", "") or ""),
                        livro_id=str(o.get("livroId", "") or ""),
                        livro_titulo=str(o.get("livroTitulo", "") or ""),
                        criado_em=int(o.get("criadoEm", 0) or 0),
                        caixa=min(5, max(0, int(o.get("caixa", 0) or 0))),
                        proxima_revisao=int(o.get("proximaRevisao", 0) or 0),
                        acertos=int(o.get("acertos", 0) or 0),
                        erros=int(o.get("erros", 0) or 0),
                    )
                )
            return out
        except Exception:
            return []

    @staticmethod
    def salvar(pasta: Path, lista: List[PalavraVocab]) -> None:
        try:
            arr = [
                {
                    "id": p.id,
                    "termo": p.termo,
                    "significado": p.significado,
                    "livroId": p.livro_id,
                    "livroTitulo": p.livro_titulo,
                    "criadoEm": p.criado_em,
                    "caixa": p.caixa,
                    "proximaRevisao": p.proxima_revisao,
                    "acertos": p.acertos,
                    "erros": p.erros,
                }
                for p in lista
            ]
            VocabularioStore._arquivo(pasta).write_text(
                json.dumps(arr, ensure_ascii=False), encoding="utf-8"
            )
        except Exception:
            pass

    @staticmethod
    def adicionar(pasta: Path, palavra: PalavraVocab) -> List[PalavraVocab]:
        atual = VocabularioStore.carregar(pasta)
        existente = next(
            (p for p in atual if p.termo.lower() == palavra.termo.lower()), None
        )
        if existente is not None:
            nova = [
                replace(
                    p,
                    significado=palavra.significado or p.significado,
                    livro_id=palavra.livro_id or p.livro_id,
                    livro_titulo=palavra.livro_titulo or p.livro_titulo,
                )
                if p.id == existente.id
                else p
                for p in atual
            ]
        else:
            nova = atual + [palavra]
        VocabularioStore.salvar(pasta, nova)
        return nova


# ════════════════════════ DICIONARIO ════════════════════════


@dataclass
class Verbete:
    termo: str
    definicao: str = ""
    traducao: str = ""
    classe: str = ""
    fonte: str = ""
    erro: str = ""

    @property
    def vazio(self) -> bool:
        return not self.definicao.strip() and not self.traducao.strip()


def _abrir_url(url: str) -> Optional[str]:
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "SpookLit/0.1"})
        with urllib.request.urlopen(req, timeout=10) as r:
            if not (200 <= r.status <= 299):
                return None
            return r.read().decode("utf-8", "replace")
    except Exception:
        return None


class Dicionario:
    """Dicionario online (dictionaryapi.dev + MyMemory) com cache local."""

    CACHE = "dicionario_cache.json"

    @staticmethod
    def normalizar(selecao: str) -> str:
        partes = selecao.strip().split()
        primeira = partes[0] if partes else ""

        def podar(s: str) -> str:
            while s and not (s[0].isalpha() or s[0] in "-'"):
                s = s[1:]
            while s and not (s[-1].isalpha() or s[-1] in "-'"):
                s = s[:-1]
            return s

        return podar(primeira)[:48]

    @staticmethod
    def _chave(termo: str) -> str:
        return "v_" + termo.strip().lower()

    @staticmethod
    def _arquivo_cache(pasta: Path) -> Path:
        return Path(pasta) / Dicionario.CACHE

    @staticmethod
    def carregar_cache(pasta: Path, termo: str) -> Optional[Verbete]:
        f = Dicionario._arquivo_cache(pasta)
        if not f.exists():
            return None
        try:
            bruto = json.loads(f.read_text(encoding="utf-8")).get(Dicionario._chave(termo))
            if not bruto:
                return None
            return Verbete(
                termo=str(bruto.get("termo", termo)),
                definicao=str(bruto.get("definicao", "")),
                traducao=str(bruto.get("traducao", "")),
                classe=str(bruto.get("classe", "")),
                fonte="cache local",
            )
        except Exception:
            return None

    @staticmethod
    def _salvar_cache(pasta: Path, v: Verbete) -> None:
        if v.vazio:
            return
        try:
            f = Dicionario._arquivo_cache(pasta)
            dados = {}
            if f.exists():
                dados = json.loads(f.read_text(encoding="utf-8"))
            dados[Dicionario._chave(v.termo)] = {
                "termo": v.termo,
                "definicao": v.definicao,
                "traducao": v.traducao,
                "classe": v.classe,
            }
            f.write_text(json.dumps(dados, ensure_ascii=False), encoding="utf-8")
        except Exception:
            pass

    @staticmethod
    def consultar(
        pasta: Path,
        selecao: str,
        abrir: Callable[[str], Optional[str]] = _abrir_url,
    ) -> Verbete:
        termo = Dicionario.normalizar(selecao)
        if not termo:
            return Verbete(selecao, erro="Select a word.")
        cache = Dicionario.carregar_cache(pasta, termo)
        if cache is not None:
            return cache

        definicao = traducao = classe = erro = ""
        achou_algo = False

        # 1) Ingles: definicao + traducao para pt-BR
        verbete_en = Dicionario._buscar_dictionary_api(termo, abrir)
        if verbete_en is not None:
            achou_algo = True
            definicao, classe = verbete_en
            tr = Dicionario._my_memory(termo, "en", "pt-BR", abrir)
            if tr:
                traducao = tr
        else:
            # 2) Talvez seja portugues: traduz para ingles e busca definicao
            en = Dicionario._my_memory(termo, "pt-BR", "en", abrir)
            if en and en.lower() != termo.lower():
                achou_algo = True
                traducao = f"in English: {en}"
                achado = Dicionario._buscar_dictionary_api(en, abrir)
                if achado is not None:
                    definicao = f"{achado[0]} ({achado[1]})".strip()
                    classe = achado[1]

        if not achou_algo:
            erro = "Word not found (or no connection to look it up online)."
        v = Verbete(
            termo=termo,
            definicao=definicao,
            traducao=traducao,
            classe=classe,
            fonte="dictionaryapi.dev + MyMemory",
            erro=erro,
        )
        if not v.vazio:
            Dicionario._salvar_cache(pasta, v)
        return v

    @staticmethod
    def _buscar_dictionary_api(
        palavra: str, abrir: Callable[[str], Optional[str]]
    ) -> Optional[Tuple[str, str]]:
        enc = urllib.parse.quote(palavra, safe="")
        txt = abrir(f"https://api.dictionaryapi.dev/api/v2/entries/en/{enc}")
        if not txt:
            return None
        try:
            arr = json.loads(txt)
            primeiro = arr[0]
            significados = primeiro.get("meanings") or []
            defs: List[str] = []
            classe = ""
            for m in significados[:2]:
                if not classe:
                    classe = str(m.get("partOfSpeech", ""))
                for d in (m.get("definitions") or [])[:2]:
                    texto = str(d.get("definition", "")).strip()
                    if texto and texto not in defs:
                        defs.append(texto)
            return ("; ".join(defs), classe) if defs else None
        except Exception:
            return None

    @staticmethod
    def _my_memory(
        texto: str, de: str, para: str, abrir: Callable[[str], Optional[str]]
    ) -> Optional[str]:
        try:
            q = urllib.parse.quote(texto, safe="")
            par = urllib.parse.quote(f"{de}|{para}", safe="")
            txt = abrir(f"https://api.mymemory.translated.net/get?q={q}&langpair={par}")
            if not txt:
                return None
            bruto = str(
                (json.loads(txt).get("responseData") or {}).get("translatedText", "")
            )
            if not bruto.strip() or "MYMEMORY WARNING" in bruto.upper():
                return None
            return bruto.strip()
        except Exception:
            return None


# ════════════════════════ EXPORTAR MARKDOWN ════════════════════════


class ExportarMarkdown:
    """Geracao do Markdown de destaques/anotacoes (puro)."""

    @staticmethod
    def nome_arquivo(titulo: str) -> str:
        base = titulo.strip() or "spooklit"
        base = re.sub(r'[\\/:*?"<>|\x00-\x1f\x7f-\x9f]', "_", base)
        base = re.sub(r"\s+", " ", base).strip()[:60].strip() or "spooklit"
        return f"{base} - destaques.md"

    @staticmethod
    def gerar(
        titulo: str,
        capitulo_eh_pagina: bool,
        titulo_unidade: Callable[[int], Optional[str]],
        destaques: List[Destaque],
        somente_favoritos: bool = False,
    ) -> str:
        partes: List[str] = [f"# {titulo.strip() or 'Book'}\n\n"]
        lista = sorted(
            (d for d in destaques if not somente_favoritos or d.favorito),
            key=lambda d: (d.capitulo, d.criado_em),
        )
        if not lista:
            partes.append("_No highlights yet._\n")
            return "".join(partes)
        unidade_atual = -1
        for d in lista:
            if d.capitulo != unidade_atual:
                unidade_atual = d.capitulo
                nome = (titulo_unidade(d.capitulo) or "").strip()
                rotulo = "Page" if capitulo_eh_pagina else "Chapter"
                partes.append(f"## {rotulo} {d.capitulo + 1}")
                if nome:
                    partes.append(f" — {nome}")
                partes.append("\n\n")
            texto = d.texto.strip()
            if texto:
                for linha in texto.splitlines():
                    partes.append(f"> {linha.strip()}\n")
                partes.append("\n")
            nota = d.nota.strip()
            if nota:
                if texto:
                    partes.append(f"**Note:** {nota.replace(chr(10), ' ')}\n\n")
                else:
                    partes.append(f"- {nota.replace(chr(10), ' ')}\n")
            elif d.eh_nota_de_pagina:
                continue
            if d.favorito:
                partes.append("*★ favorite*\n\n")
        return "".join(partes).rstrip() + "\n"


# ════════════════════════ IA (prompts + parsing) ════════════════════════


def limpar_texto(texto: str, limite: int) -> str:
    colapsado = re.sub(r"\s+", " ", texto).strip()
    return colapsado if len(colapsado) <= limite else colapsado[:limite] + "…"


class PromptsIa:
    """Prompts de estudo enviados ao relay do Spook (namespace /ia)."""

    @staticmethod
    def montar_pergunta_resumo(livro: str, capitulo: str, texto: str) -> str:
        trecho = limpar_texto(texto, 3400)
        return (
            "Voce e um assistente de estudos de literatura. Resuma em portugues do Brasil, "
            f"em ate 5 frases, o capitulo \"{capitulo[:120]}\" do livro \"{livro[:120]}\". "
            "Destaque os acontecimentos principais e o que mudou na historia. "
            "Use somente informacoes do texto; nao invente. Responda so com o resumo, sem titulo.\n\n"
            f"TEXTO DO CAPITULO:\n{trecho}"
        )

    @staticmethod
    def montar_pergunta_compreensao(livro: str, capitulo: str, texto: str) -> str:
        trecho = limpar_texto(texto, 3200)
        return (
            "Voce e um professor de literatura. Com base no capitulo "
            f"\"{capitulo[:120]}\" do livro \"{livro[:120]}\", crie 3 perguntas de "
            "compreensao em portugues do Brasil, de dificuldade media, que possam ser "
            "respondidas usando so o texto. Responda EXATAMENTE neste formato, sem markdown:\n"
            "PERGUNTAS:\n1. ...\n2. ...\n3. ...\nRESPOSTAS:\n1. ...\n2. ...\n3. ...\n\n"
            f"TEXTO DO CAPITULO:\n{trecho}"
        )

    @staticmethod
    def montar_pergunta_glossario(livro: str, capitulo: str, texto: str) -> str:
        trecho = limpar_texto(texto, 3400)
        return (
            "Liste as personagens, lugares e termos importantes do capitulo "
            f"\"{capitulo[:120]}\" do livro \"{livro[:120]}\". Use o formato "
            "'Termo: descricao curta em uma frase', um por linha, em portugues do Brasil, "
            "sem markdown, sem numeracao, no maximo 10 itens. "
            "Use somente informacoes do texto.\n\n"
            f"TEXTO DO CAPITULO:\n{trecho}"
        )


class AnaliseIa:
    """Separacao das perguntas/respostas e do glossario devolvidos pela IA."""

    _RESPOSTAS = re.compile(r"^\s*RESPOSTAS\s*:\s*$", re.IGNORECASE | re.MULTILINE)

    @staticmethod
    def separar_perguntas_respostas(texto: str) -> Tuple[str, str]:
        limpo = texto.strip()
        m = AnaliseIa._RESPOSTAS.search(limpo)
        if m is None:
            return limpo, ""
        perguntas = "\n".join(
            linha
            for linha in limpo[: m.start()].strip().splitlines()
            if linha.strip().casefold() != "perguntas:"
        ).strip()
        respostas = limpo[m.end():].strip()
        return perguntas, respostas

    @staticmethod
    def parsear_glossario(texto: str) -> List[ItemGlossario]:
        itens: List[ItemGlossario] = []
        for bruta in texto.splitlines():
            linha = bruta.strip()
            if not linha:
                continue
            linha = re.sub(r"^[-*•]+\s*", "", linha)
            linha = re.sub(r"^\d+[.)]\s*", "", linha)
            linha = linha.replace("**", "").replace("__", "").strip()
            if ":" in linha:
                sep = ":"
            elif " — " in linha:
                sep = " — "
            elif " - " in linha:
                sep = " - "
            else:
                continue
            termo, _, definicao = linha.partition(sep)
            termo = termo.strip().strip("\"'*").strip()
            definicao = definicao.strip()
            if not termo or not definicao:
                continue
            if any(i.termo.casefold() == termo.casefold() for i in itens):
                continue
            itens.append(ItemGlossario(termo[:80], definicao[:300]))
            if len(itens) >= 12:
                break
        return itens


# ════════════════════════ TEXTO (TXT/EPUB) ════════════════════════


def normalizar_texto(texto: str) -> str:
    texto = (texto or "").replace("\r\n", "\n").replace("\r", "\n")
    texto = "\n".join(linha.rstrip() for linha in texto.split("\n"))
    texto = re.sub(r"\n{3,}", "\n\n", texto)
    return texto.strip()


def paginar_texto(texto: str, tamanho: int = 3000) -> List[str]:
    """Divide o texto em paginas de ate `tamanho` caracteres, cortando de
    preferencia em quebra de linha e, se nao houver, em espaco."""
    texto = normalizar_texto(texto)
    if not texto:
        return [""]
    paginas: List[str] = []
    resto = texto
    while len(resto) > tamanho:
        corte = resto.rfind("\n", 0, tamanho)
        if corte < tamanho // 2:
            corte = resto.rfind(" ", 0, tamanho)
        if corte < tamanho // 2:
            corte = tamanho
        paginas.append(resto[:corte].strip("\n"))
        resto = resto[corte:].lstrip("\n")
    paginas.append(resto)
    return paginas


def paginar_capitulos(
    capitulos: List[Tuple[str, str]], tamanho: int = 3000
) -> Tuple[List[str], List[Tuple[str, int]]]:
    """Pagina capitulo a capitulo e devolve (paginas, [(titulo, pagina)])."""
    paginas: List[str] = []
    marcadores: List[Tuple[str, int]] = []
    for titulo, texto in capitulos:
        marcadores.append((titulo, len(paginas)))
        paginas.extend(paginar_texto(texto, tamanho))
    if not paginas:
        paginas = [""]
    return paginas, marcadores


def decodificar_txt(dados: bytes) -> str:
    for codificacao in ("utf-8-sig", "utf-8"):
        try:
            return normalizar_texto(dados.decode(codificacao))
        except UnicodeDecodeError:
            continue
    return normalizar_texto(dados.decode("latin-1", "replace"))


class _ExtratorHtml:
    """Remove o HTML de um capitulo de EPUB preservando paragrafos."""

    BLOCO = {
        "p", "div", "br", "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr",
        "section", "article", "header", "footer", "blockquote", "pre", "hr",
    }
    IGNORAR = {"script", "style", "head", "title"}

    def __init__(self):
        from html.parser import HTMLParser

        partes: List[str] = []
        ignorar = [0]

        class _Parser(HTMLParser):
            def __init__(self):
                super().__init__(convert_charrefs=True)

            def handle_starttag(self, tag, attrs):
                if tag in _ExtratorHtml.IGNORAR:
                    ignorar[0] += 1
                if tag in _ExtratorHtml.BLOCO:
                    partes.append("\n")

            def handle_endtag(self, tag):
                if tag in _ExtratorHtml.IGNORAR:
                    ignorar[0] = max(0, ignorar[0] - 1)
                if tag in _ExtratorHtml.BLOCO:
                    partes.append("\n")

            def handle_data(self, data):
                if not ignorar[0]:
                    partes.append(data)

        self._parser = _Parser()
        self._partes = partes

    def extrair(self, markup: str) -> str:
        try:
            self._parser.feed(markup)
            self._parser.close()
        except Exception:
            pass
        return normalizar_texto("".join(self._partes))


def texto_de_html(markup: str) -> str:
    return _ExtratorHtml().extrair(markup)


def _titulo_do_html(markup: str) -> str:
    m = re.search(r"<h[1-3][^>]*>(.*?)</h[1-3]>", markup, re.S | re.I)
    if m:
        titulo = texto_de_html(m.group(1))
        if titulo:
            return titulo[:120]
    m = re.search(r"<title[^>]*>(.*?)</title>", markup, re.S | re.I)
    if m:
        return texto_de_html(m.group(1))[:120]
    return ""


def ler_epub(
    caminho: Path,
) -> Tuple[str, List[Tuple[str, str, List[Tuple[str, bytes]]]]]:
    """(titulo, [(capitulo, texto, [(nome, bytes)])]) de um EPUB, so stdlib."""
    import posixpath
    import urllib.parse
    import xml.etree.ElementTree as ET
    import zipfile

    caminho = Path(caminho)
    with zipfile.ZipFile(caminho) as z:
        nomes = set(z.namelist())

        def ler(nome: str) -> bytes:
            return z.read(nome)

        opf_path = ""
        container = "META-INF/container.xml"
        if container in nomes:
            try:
                raiz = ET.fromstring(ler(container))
                for el in raiz.iter():
                    if el.tag.split("}")[-1] == "rootfile":
                        opf_path = el.attrib.get("full-path", "")
                        break
            except Exception:
                opf_path = ""
        if not opf_path:
            opf_path = next((n for n in nomes if n.lower().endswith(".opf")), "")
        if not opf_path or opf_path not in nomes:
            return caminho.stem, []

        try:
            opf = ET.fromstring(ler(opf_path))
        except Exception:
            return caminho.stem, []

        base = posixpath.dirname(opf_path)
        titulo = ""
        manifesto: Dict[str, str] = {}
        spine: List[str] = []
        for el in opf.iter():
            tag = el.tag.split("}")[-1]
            if tag == "title" and not titulo:
                titulo = (el.text or "").strip()
            elif tag == "item":
                mid = el.attrib.get("id")
                href = el.attrib.get("href")
                tipo = (el.attrib.get("media-type") or "").lower()
                if mid and href and (
                    "html" in tipo or href.lower().endswith((".xhtml", ".html", ".htm"))
                ):
                    manifesto[mid] = href
            elif tag == "itemref":
                idref = el.attrib.get("idref")
                if idref:
                    spine.append(idref)

        capitulos: List[Tuple[str, str, List[Tuple[str, bytes]]]] = []
        vistos = set()
        for idref in spine:
            href = manifesto.get(idref)
            if not href:
                continue
            href = urllib.parse.unquote(href.split("#")[0])
            nome = posixpath.normpath(posixpath.join(base, href)) if base else posixpath.normpath(href)
            if nome in vistos or nome not in nomes:
                continue
            vistos.add(nome)
            try:
                markup = ler(nome).decode("utf-8", "replace")
            except Exception:
                continue
            texto = texto_de_html(markup)
            if not texto.strip():
                continue
            imagens: List[Tuple[str, bytes]] = []
            vistos_img = set()
            for src in re.findall(
                r"<(?:img|image)[^>]+(?:src|href)=[\"']([^\"']+)[\"']", markup, re.I
            ):
                if len(imagens) >= 30:
                    break
                alvo = urllib.parse.unquote(src.split("#")[0]).split("?")[0]
                if not alvo:
                    continue
                img_nome = posixpath.normpath(
                    posixpath.join(posixpath.dirname(nome), alvo)
                )
                if img_nome in vistos_img or img_nome not in nomes:
                    continue
                vistos_img.add(img_nome)
                try:
                    if z.getinfo(img_nome).file_size > 12 * 1024 * 1024:
                        continue
                    imagens.append((img_nome, ler(img_nome)))
                except Exception:
                    continue
            capitulos.append(
                (_titulo_do_html(markup) or f"Chapter {len(capitulos) + 1}", texto, imagens)
            )

    return titulo or caminho.stem, capitulos


def extrair_epub(caminho: Path) -> Tuple[str, List[Tuple[str, str]]]:
    """(titulo, [(capitulo, texto)]) de um EPUB, usando so a stdlib."""
    titulo, capitulos = ler_epub(caminho)
    return titulo, [(t, texto) for t, texto, _imagens in capitulos]


# ════════════════════════ SINCRONISMO DE DOCUMENTOS ════════════════════════


class DocsSync:
    """Sincroniza os dados locais (estante, destaques, estudo, vocabulario)
    com o Hub usando o mtime do arquivo como versao (last-write-wins).

    O Hub guarda um JSON por documento: {tipo, chave, em, device, dados}.
    `em` e em milissegundos; ao aplicar um documento remoto o mtime local
    vira `em`, para o mesmo conteudo nao ser reenviado em loop.
    """

    TIPOS = ("biblioteca", "destaques", "estudo", "vocabulario")
    CHAVE_ESTANTE = "estante"
    CHAVE_VOCAB = "lista"
    _LOCK = threading.RLock()

    def __init__(self, pasta: Path):
        self.pasta = Path(pasta)

    def _mapa(self) -> Dict[Tuple[str, str], Path]:
        out: Dict[Tuple[str, str], Path] = {}
        p = self.pasta / "biblioteca.json"
        if p.exists():
            out[("biblioteca", self.CHAVE_ESTANTE)] = p
        p = self.pasta / "vocabulario.json"
        if p.exists():
            out[("vocabulario", self.CHAVE_VOCAB)] = p
        for sub, tipo in (("destaques", "destaques"), ("estudo", "estudo")):
            raiz = self.pasta / sub
            if not raiz.exists():
                continue
            for f in sorted(raiz.glob("*.json")):
                out[(tipo, f.stem)] = f
        return out

    @staticmethod
    def _em(caminho: Path) -> int:
        try:
            return int(caminho.stat().st_mtime_ns // 1_000_000)
        except Exception:
            return 0

    def coletar(self) -> List[dict]:
        docs: List[dict] = []
        for (tipo, chave), caminho in self._mapa().items():
            try:
                dados = json.loads(caminho.read_text(encoding="utf-8"))
            except Exception:
                continue
            docs.append(
                {"tipo": tipo, "chave": chave, "em": self._em(caminho), "dados": dados}
            )
        return docs

    def caminho_doc(self, tipo: str, chave: str) -> Optional[Path]:
        if tipo in ("biblioteca", "vocabulario"):
            return self.pasta / f"{tipo}.json"
        if tipo in ("destaques", "estudo") and chave:
            return self.pasta / tipo / f"{chave}.json"
        return None

    def aplicar(self, doc: dict) -> bool:
        """Grava o documento remoto se ele for mais novo que o arquivo local."""
        tipo = str(doc.get("tipo") or "")
        chave = str(doc.get("chave") or "")
        em = int(doc.get("em") or 0)
        if tipo not in self.TIPOS or not chave or em <= 0:
            return False
        caminho = self.caminho_doc(tipo, chave)
        if caminho is None:
            return False
        with self._LOCK:
            if self._em(caminho) >= em:
                return False
            caminho.parent.mkdir(parents=True, exist_ok=True)
            temporario = caminho.with_suffix(
                f"{caminho.suffix}.{os.getpid()}.{threading.get_ident()}.tmp"
            )
            temporario.write_text(
                json.dumps(doc.get("dados"), ensure_ascii=False), encoding="utf-8"
            )
            os.replace(temporario, caminho)
            ns = em * 1_000_000
            try:
                os.utime(caminho, ns=(ns, ns))
            except Exception:
                pass
            return True


# ════════════════════════ LEMBRETES ════════════════════════


class LembretesStore:
    """Horarios de lembrete de leitura (lista de 'HH:MM')."""

    ARQUIVO = "lembretes.json"

    @staticmethod
    def _arquivo(pasta: Path) -> Path:
        return Path(pasta) / LembretesStore.ARQUIVO

    @staticmethod
    def carregar(pasta: Path) -> List[str]:
        try:
            dados = json.loads(LembretesStore._arquivo(pasta).read_text(encoding="utf-8"))
            out: List[str] = []
            for h in dados or []:
                n = normalizar_hora(str(h))
                if n and n not in out:
                    out.append(n)
            return sorted(out)
        except Exception:
            return []

    @staticmethod
    def salvar(pasta: Path, horarios: List[str]) -> None:
        try:
            validos = sorted({normalizar_hora(h) for h in horarios if normalizar_hora(h)})
            LembretesStore._arquivo(pasta).write_text(
                json.dumps(validos), encoding="utf-8"
            )
        except Exception:
            pass

    @staticmethod
    def adicionar(pasta: Path, hora: str) -> List[str]:
        atual = LembretesStore.carregar(pasta)
        n = normalizar_hora(hora)
        if n and n not in atual:
            atual.append(n)
        LembretesStore.salvar(pasta, atual)
        return LembretesStore.carregar(pasta)

    @staticmethod
    def remover(pasta: Path, hora: str) -> List[str]:
        atual = [h for h in LembretesStore.carregar(pasta) if h != hora]
        LembretesStore.salvar(pasta, atual)
        return LembretesStore.carregar(pasta)


def lembretes_da_agora(horarios: List[str], agora: datetime) -> List[str]:
    """Horarios que batem com o minuto atual (HH:MM)."""
    atual = agora.strftime("%H:%M")
    return [h for h in horarios if h == atual]


def normalizar_hora(texto: str) -> Optional[str]:
    m = re.match(r"^\s*(\d{1,2})[:h.,](\d{2})\s*$", texto)
    if m is None:
        return None
    h, minuto = int(m.group(1)), int(m.group(2))
    if not (0 <= h <= 23 and 0 <= minuto <= 59):
        return None
    return f"{h:02d}:{minuto:02d}"
