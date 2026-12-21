"""Armazenamento local dos livros do SpookLit.

Prateleira, arquivos content-addressed (bookId = SHA-256), posicoes por
aparelho e ponteiro global de retomada. Extraido do antigo READER do Spook.
"""
import hashlib
import json
import os
import shutil
import threading
import time
from pathlib import Path

_DADOS = Path(os.environ.get("SPOOKLIT_DADOS", str(Path(__file__).resolve().parent / "data")))
READER_DIR = _DADOS / Path(os.environ.get("SPOOKLIT_READER_DIR", "reader"))
LIVROS_DIR = READER_DIR / Path(os.environ.get("SPOOKLIT_LIVROS_DIR", "livros"))
LIVROS_ARQ_DIR = READER_DIR / Path(os.environ.get("SPOOKLIT_LIVROS_ARQ_DIR", "arquivos"))
READING_DIR = READER_DIR / Path(os.environ.get("SPOOKLIT_READING_DIR", "reading"))
LIVROS_LOCAL_DIR = READER_DIR / Path(os.environ.get("SPOOKLIT_LIVROS_LOCAL_DIR", "livros_local"))
READER_INBOX_DIR = READER_DIR / Path(os.environ.get("SPOOKLIT_READER_INBOX", "inbox"))

for _d in (READER_DIR, LIVROS_DIR, LIVROS_ARQ_DIR, READING_DIR, LIVROS_LOCAL_DIR, READER_INBOX_DIR):
    _d.mkdir(parents=True, exist_ok=True)

_LIV_WRITE_LOCK = threading.RLock()


# ============================ DOCUMENTOS (sincronismo generico) ============================
# Cada documento e um JSON com versao (`em`, em ms) e aparelho de origem. O Hub
# guarda o mais novo (LWW); os apps comparam com o mtime local do arquivo.

DOCS_DIR = _DADOS / Path(os.environ.get("SPOOKLIT_DOCS_DIR", "docs"))
DOCS_DIR.mkdir(parents=True, exist_ok=True)


def _doc_seguro(valor, limite):
    return "".join(c for c in str(valor or "") if c.isalnum() or c in "-_.")[:limite]


def _path_doc(tipo, chave):
    return DOCS_DIR / (_doc_seguro(tipo, 40) or "doc") / f"{_doc_seguro(chave, 160) or 'doc'}.json"


def doc_obter(tipo, chave):
    p = _path_doc(tipo, chave)
    if not p.exists():
        return None
    try:
        return json.loads(p.read_text(encoding="utf-8"))
    except Exception:
        return None


def doc_salvar(tipo, chave, dados, em=0, device=""):
    """Grava se for mais novo (ou igual) ao documento atual do Hub."""
    with _LIV_WRITE_LOCK:
        em = int(em or 0)
        atual = doc_obter(tipo, chave)
        if atual and int(atual.get("em") or 0) > em:
            return atual
        novo = {
            "tipo": _doc_seguro(tipo, 40) or "doc",
            "chave": _doc_seguro(chave, 160) or "doc",
            "em": em,
            "device": str(device or ""),
            "dados": dados,
        }
        _write_json_atomic(_path_doc(tipo, chave), novo)
        return novo


def doc_listar(tipo=None):
    out = []
    if not DOCS_DIR.exists():
        return out
    if tipo:
        pastas = [DOCS_DIR / (_doc_seguro(tipo, 40) or "doc")]
    else:
        pastas = sorted(p for p in DOCS_DIR.iterdir() if p.is_dir())
    for pasta in pastas:
        if not pasta.exists():
            continue
        for p in sorted(pasta.glob("*.json")):
            try:
                d = json.loads(p.read_text(encoding="utf-8"))
                if isinstance(d, dict):
                    out.append(d)
            except Exception:
                continue
    return out



def _write_json_atomic(path: Path, data, indent=None):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(f"{path.suffix}.{os.getpid()}.{threading.get_ident()}.tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=indent), encoding="utf-8")
    os.replace(tmp, path)


# ============================ LIVROS (prateleira + posicoes) ============================

def _book_id_ok(book_id):
    b = str(book_id or "").strip().lower()
    if len(b) != 64:
        return None
    if any(c not in "0123456789abcdef" for c in b):
        return None
    return b


def _mime_de(ext):
    return {
        "pdf": "application/pdf",
        "epub": "application/epub+zip",
        "txt": "text/plain",
    }.get((ext or "").lower(), "application/octet-stream")


def _sha256_arquivo(caminho):
    h = hashlib.sha256()
    with open(caminho, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def _path_livro(book_id):
    return LIVROS_DIR / f"{book_id}.json"


def _registro_novo(book_id):
    return {
        "schema": 2,
        "bookId": book_id,
        "titulo": "",
        "ext": "",
        "mimeType": "",
        "tamanho": 0,
        "criadoEm": 0,
        "criadoPor": "",
        "atualizadoEm": 0,
        "done": False,
        "doneEm": 0,
        "donePor": "",
        "removido": False,
        "removidoEm": 0,
        "removidoPor": "",
        "arquivo": {"noDrive": False, "nome": None, "tamanho": 0, "enviadoEm": 0},
        "posicoes": {},
        "retomar": {"page": 0, "offsetY": 0.0, "percent": 0.0, "device": "", "em": 0},
    }


def obter_livro(book_id):
    b = _book_id_ok(book_id)
    if not b:
        return None
    try:
        p = _path_livro(b)
        if not p.exists():
            return None
        r = json.loads(p.read_text(encoding="utf-8"))
        base = _registro_novo(b)
        base.update(r or {})
        base["arquivo"] = {**_registro_novo(b)["arquivo"], **(r.get("arquivo") or {})}
        base["retomar"] = {**_registro_novo(b)["retomar"], **(r.get("retomar") or {})}
        base["posicoes"] = r.get("posicoes") or {}
        base["bookId"] = b
        return base
    except Exception:
        return None


def _gravar_livro(rec, forcar_espelho=False):
    b = rec["bookId"]
    p = _path_livro(b)
    with _LIV_WRITE_LOCK:
        _write_json_atomic(p, rec, indent=2)
    return rec


def listar_livros(incluir_removidos=False):
    out = []
    try:
        for p in LIVROS_DIR.glob("*.json"):
            r = obter_livro(p.stem)
            if not r:
                continue
            if not incluir_removidos and r.get("removido"):
                continue
            disp = bool(caminho_arquivo_livro(r["bookId"]))
            r["disponivel"] = disp
            r["noDrive"] = disp or bool((r.get("arquivo") or {}).get("noDrive"))
            out.append(r)
    except Exception:
        return []
    out.sort(key=lambda x: (x.get("retomar") or {}).get("em") or x.get("atualizadoEm") or 0, reverse=True)
    return out


def _posicao_ou_zero(d):
    return {
        "page": int(d.get("page") or 0),
        "offsetY": float(d.get("offsetY") or 0.0),
        "percent": float(d.get("percent") or 0.0),
        "em": int(d.get("em") or 0),
    }


def atualizar_livro(book_id, patch):
    b = _book_id_ok(book_id)
    if not b:
        return None
    d = patch or {}
    with _LIV_WRITE_LOCK:
        rec = obter_livro(b) or _registro_novo(b)
        agora = int(time.time() * 1000)
        device = str(d.get("deviceId") or d.get("dispositivo") or "").strip()[:48]

        for campo in ("titulo", "ext", "mimeType"):
            if d.get(campo) and not rec.get(campo):
                rec[campo] = str(d[campo])[:400]
        if d.get("tamanho") and not rec.get("tamanho"):
            try:
                rec["tamanho"] = int(d["tamanho"])
            except Exception:
                pass
        if not rec.get("mimeType") and rec.get("ext"):
            rec["mimeType"] = _mime_de(rec["ext"])
        if not rec.get("criadoEm"):
            rec["criadoEm"] = agora
            rec["criadoPor"] = device

        if "done" in d:
            done_em = int(d.get("doneEm") or agora)
            if done_em >= int(rec.get("doneEm") or 0):
                rec["done"] = bool(d.get("done"))
                rec["doneEm"] = done_em
                rec["donePor"] = str(d.get("donePor") or device)

        if "removido" in d:
            rem_em = int(d.get("removidoEm") or agora)
            if rem_em >= int(rec.get("removidoEm") or 0):
                rec["removido"] = bool(d.get("removido"))
                rec["removidoEm"] = rem_em
                rec["removidoPor"] = str(d.get("removidoPor") or device)

        arq = d.get("arquivo")
        if isinstance(arq, dict) and arq.get("nome"):
            base_arq = rec.get("arquivo") or {}
            if (not base_arq.get("noDrive")) or arq.get("noDrive"):
                rec["arquivo"] = {**base_arq, **arq}
                if not rec.get("ext"):
                    nome_arq = str(arq.get("nome"))
                    if "." in nome_arq:
                        rec["ext"] = nome_arq.rsplit(".", 1)[-1].lower()
                        rec["mimeType"] = _mime_de(rec["ext"])

        if device and d.get("page") is not None:
            em = int(d.get("em") or agora)
            if em <= 0 or em > agora + 300_000:
                em = agora
            ant = (rec.get("posicoes") or {}).get(device) or {}
            if em >= int(ant.get("em") or 0):
                rec.setdefault("posicoes", {})[device] = _posicao_ou_zero({**d, "em": em})
                origem = str(d.get("origem") or "leitura")
                ret = rec.get("retomar") or {}
                if origem != "restaurado" and em > int(ret.get("em") or 0):
                    rec["retomar"] = {**_posicao_ou_zero({**d, "em": em}), "device": device}

        rec["atualizadoEm"] = agora
        return _gravar_livro(rec, forcar_espelho=True)


def publicar_livro(origem, book_id=None, titulo="", ext="", device="", forcar_upload=True):
    try:
        p = Path(origem)
        if not p.exists() or p.stat().st_size == 0:
            return None
        ext = (ext or p.suffix.lstrip(".")).lower()
        if ext not in ("pdf", "epub", "txt"):
            return None
        b = _sha256_arquivo(p)
        dest = LIVROS_ARQ_DIR / f"{b}.{ext}"
        if p.resolve() != dest.resolve():
            shutil.copyfile(p, dest)

        agora = int(time.time() * 1000)
        with _LIV_WRITE_LOCK:
            rec = obter_livro(b) or _registro_novo(b)
            rec["titulo"] = rec.get("titulo") or titulo or p.stem
            rec["ext"] = ext
            rec["mimeType"] = _mime_de(ext)
            rec["tamanho"] = dest.stat().st_size
            rec["arquivo"] = {
                "noDrive": True,
                "nome": f"{b}.{ext}",
                "tamanho": dest.stat().st_size,
                "enviadoEm": agora,
            }
            rec["removido"] = False
            rec["removidoEm"] = agora
            rec["removidoPor"] = device
            if not rec.get("criadoEm"):
                rec["criadoEm"] = agora
                rec["criadoPor"] = device
            rec["atualizadoEm"] = agora
            _gravar_livro(rec, forcar_espelho=True)
        return rec
    except Exception:
        return None


def caminho_arquivo_livro(book_id):
    b = _book_id_ok(book_id)
    if not b:
        return None
    try:
        for f in LIVROS_ARQ_DIR.glob(f"{b}.*"):
            if f.is_file() and f.stat().st_size > 0:
                return f
    except Exception:
        pass
    return None


def baixar_arquivo_livro(book_id):
    b = _book_id_ok(book_id)
    if not b:
        return None
    local = caminho_arquivo_livro(b)
    if local:
        return local
    rec = obter_livro(b) or {}
    ext = (rec.get("ext") or "").lower()
    nome = (rec.get("arquivo") or {}).get("nome") or (f"{b}.{ext}" if ext else "")
    if not nome:
        return None
    for cand in (LIVROS_ARQ_DIR / nome, READING_DIR / nome):
        if cand.exists() and cand.stat().st_size > 0:
            return cand
    return None


def apagar_livro(book_id, device="", apagar_arquivo=False):
    with _LIV_WRITE_LOCK:
        rec = obter_livro(book_id)
        if not rec:
            return None
        agora = int(time.time() * 1000)
        rec["removido"] = True
        rec["removidoEm"] = agora
        rec["removidoPor"] = str(device)
        rec["atualizadoEm"] = agora
        if apagar_arquivo:
            try:
                nome = (rec.get("arquivo") or {}).get("nome")
                local = caminho_arquivo_livro(book_id)
                if local:
                    local.unlink(missing_ok=True)
                rec["arquivo"] = {"noDrive": False, "nome": nome, "tamanho": 0, "enviadoEm": 0}
            except Exception:
                pass
        return _gravar_livro(rec, forcar_espelho=True)


# ---------- compatibilidade com o protocolo antigo (leitura_* / livros_*) ----------

def obter_leitura(book_id):
    rec = obter_livro(book_id)
    if not rec:
        return None
    r = rec.get("retomar") or {}
    return {
        "bookId": rec["bookId"],
        "title": rec.get("titulo", ""),
        "mimeType": rec.get("mimeType", ""),
        "devices": {
            k: {"page": v.get("page"), "offsetY": v.get("offsetY"),
                "percent": v.get("percent"), "updatedAt": v.get("em")}
            for k, v in (rec.get("posicoes") or {}).items()
        },
        "lastPage": r.get("page", 0),
        "lastOffsetY": r.get("offsetY", 0.0),
        "lastPercent": r.get("percent", 0.0),
        "lastDevice": r.get("device", ""),
        "createdAt": rec.get("criadoEm", 0),
        "updatedAt": rec.get("atualizadoEm", 0),
        "done": rec.get("done", False),
        "removido": rec.get("removido", False),
    }


def atualizar_leitura(book_id, dados):
    rec = atualizar_livro(book_id, dados or {})
    return obter_leitura(rec["bookId"]) if rec else None


def obter_todos_livros(excluir_deviceId=None):
    out = []
    for r in listar_livros():
        out.append({
            "bookId": r["bookId"],
            "titulo": r.get("titulo", ""),
            "mimeType": r.get("mimeType", ""),
            "tamanho": r.get("tamanho", 0),
            "ext": r.get("ext", ""),
            "done": r.get("done", False),
            "caminho": None,
            "noDrive": bool(r.get("disponivel") or (r.get("arquivo") or {}).get("noDrive")),
        })
    return out


def salvar_livros(device_id, livros):
    try:
        safe = "".join(c for c in str(device_id) if c.isalnum() or c in "-_")
        snap_dir = LIVROS_LOCAL_DIR
        snap_dir.mkdir(parents=True, exist_ok=True)
        snap = snap_dir / (safe + ".json")
        anteriores = set()
        estado_anterior = {}
        try:
            if snap.exists():
                arr = json.loads(snap.read_text(encoding="utf-8"))
                anteriores = {l.get("bookId") for l in arr if isinstance(l, dict)}
                estado_anterior = {l.get("bookId"): bool(l.get("done")) for l in arr if isinstance(l, dict)}
        except Exception:
            anteriores = set()
            estado_anterior = {}
        agora = int(time.time() * 1000)
        vistos = set()
        for l in (livros or []):
            if not isinstance(l, dict):
                continue
            bid = _book_id_ok(l.get("bookId"))
            if not bid:
                continue
            vistos.add(bid)
            patch = {
                "titulo": l.get("titulo", ""),
                "ext": l.get("ext", ""),
                "tamanho": l.get("tamanho", 0),
                "deviceId": device_id,
            }
            if bid not in estado_anterior or estado_anterior[bid] != bool(l.get("done")):
                patch["done"] = bool(l.get("done"))
                patch["doneEm"] = agora
            atualizar_livro(bid, patch)
        for antigo in anteriores - vistos:
            apagar_livro(antigo, device=device_id)
        _write_json_atomic(snap, livros)
        return True
    except Exception:
        return False


def listar_livros_prateleira():
    out = []
    for r in listar_livros():
        nome = (r.get("arquivo") or {}).get("nome") or f"{r['bookId']}.{r.get('ext', 'pdf')}"
        out.append({
            "bookId": r["bookId"],
            "titulo": r.get("titulo", ""),
            "nome_arquivo": nome,
            "tamanho": r.get("tamanho", 0),
            "ext": r.get("ext", "pdf"),
            "modificado": "",
            "done": r.get("done", False),
            "noDrive": bool(r.get("disponivel") or (r.get("arquivo") or {}).get("noDrive")),
        })
    return out

# O protocolo antigo chamava a prateleira de "livros_drive".
listar_livros_drive = listar_livros_prateleira
