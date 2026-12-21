#!/usr/bin/env python3
"""SPOOKLIT // HUB - estante, arquivos e sincronismo de leitura.

Servidor independente do Spook: mesma estrutura de dados que o antigo
READER usava (ficha por livro, bookId = SHA-256 do conteudo), mas com
autenticacao por token unico.

Configuracao (ambiente):
- SPOOKLIT_TOKEN   token de acesso (ou ~/.spooklit/token.txt)
- SPOOKLIT_DADOS   pasta de dados (default: ./data, ao lado deste arquivo)
- SPOOKLIT_HOST / SPOOKLIT_PORTA  (default: 0.0.0.0:5000)
"""
import hmac
import os
import time
from pathlib import Path

from flask import Flask, request, send_file
from flask_socketio import SocketIO, emit

import spooklit_store

try:
    import fitz  # PyMuPDF: texto/busca de PDF servidos pelo Hub (opcional)
except Exception:  # pragma: no cover - sem ele o resto do Hub segue igual
    fitz = None

app = Flask(__name__)
socketio = SocketIO(app, cors_allowed_origins="*")

_DADOS = Path(os.environ.get("SPOOKLIT_DADOS", str(Path(__file__).resolve().parent / "data")))
_DADOS.mkdir(parents=True, exist_ok=True)


def _carregar_token() -> str:
    token = os.environ.get("SPOOKLIT_TOKEN", "").strip()
    if token:
        return token
    for caminho in (Path.home() / ".spooklit" / "token.txt", _DADOS / "token.txt"):
        try:
            if caminho.exists():
                return caminho.read_text(encoding="utf-8").strip()
        except Exception:
            pass
    return ""


TOKEN_SESSAO = _carregar_token()
if not TOKEN_SESSAO:
    print("[AVISO] SPOOKLIT_TOKEN vazio: nenhum aparelho conseguira autenticar", flush=True)


def _token_igual(token) -> bool:
    return bool(TOKEN_SESSAO) and hmac.compare_digest(str(token or ""), str(TOKEN_SESSAO))


def _auth_ok() -> bool:
    auth = request.headers.get("Authorization", "")
    return _token_igual(auth.replace("Bearer ", "").strip())


@socketio.on("connect")
def connect(auth=None):
    token = auth.get("token") if isinstance(auth, dict) else None
    if not token:
        token = request.args.get("token")
    if not _token_igual(token):
        print("[AVISO] conexao recusada: token invalido", flush=True)
        return False
    return True


@app.route("/healthz")
def healthz():
    return "OK"



@app.route('/reading/<path:filename>')
def rota_baixar_reading(filename):
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    nome = os.path.basename(str(filename))
    if not nome or '..' in nome:
        return {'ok': False, 'erro': 'not_found'}, 404
    for cand in (spooklit_store.LIVROS_ARQ_DIR / nome, spooklit_store.READING_DIR / nome):
        if cand.exists() and cand.is_file() and cand.stat().st_size > 0:
            return send_file(str(cand), as_attachment=False, download_name=nome, conditional=True)
    return {'ok': False, 'erro': 'not_found'}, 404

# ============================ LEITURA (sincronismo onde parei) ============================
@socketio.on('leitura_puxar')
def leitura_puxar(dados):
    try:
        d = dados or {}
        token = d.get('token') or request.args.get('token')
        if token and not _token_igual(token):
            emit('leitura_resposta', {'ok': False, 'erro': 'token_invalido'})
            return
        bookId = str(d.get('bookId') or '').strip()
        if not bookId:
            emit('leitura_resposta', {'ok': False, 'erro': 'bookId_obrigatorio'})
            return
        safe = ''.join(c for c in bookId if c.isalnum() or c in '-_')
        res = spooklit_store.obter_leitura(safe)
        if not res:
            emit('leitura_resposta', {'ok': True, 'bookId': safe, 'vazio': True})
            return
        emit('leitura_resposta', {'ok': True, **res})
    except Exception as e:
        try:
            emit('leitura_resposta', {'ok': False, 'erro': str(e)})
        except Exception:
            pass

@socketio.on('leitura_atualizar')
def leitura_atualizar(dados):
    try:
        d = dados or {}
        token = d.get('token') or request.args.get('token')
        if token and not _token_igual(token):
            emit('leitura_resposta', {'ok': False, 'erro': 'token_invalido'})
            return
        bookId = str(d.get('bookId') or '').strip()
        if not bookId:
            emit('leitura_resposta', {'ok': False, 'erro': 'bookId_obrigatorio'})
            return
        safe = ''.join(c for c in bookId if c.isalnum() or c in '-_')
        res = spooklit_store.atualizar_leitura(safe, d)
        if res:
            payload = {'ok': True, **res}
            emit('leitura_resposta', payload)
            try:
                socketio.emit('leitura_estado', payload)
            except Exception:
                pass
        else:
            emit('leitura_resposta', {'ok': False, 'erro': 'falha'})
    except Exception as e:
        try:
            emit('leitura_resposta', {'ok': False, 'erro': str(e)})
        except Exception:
            pass

@socketio.on('leitura_listar_drive')
def leitura_listar_drive(dados=None):
    try:
        livros = spooklit_store.listar_livros_drive()
        emit('leitura_listar_drive_resposta', {'ok': True, 'livros': livros})
    except Exception as e:
        emit('leitura_listar_drive_resposta', {'ok': False, 'erro': str(e)})

# ============================ LIVROS v2 (ficha por livro + prateleira) ============================
def _skip_self(evento, payload):
    try:
        socketio.emit(evento, payload, skip_sid=request.sid)
    except Exception:
        pass

@socketio.on('prateleira_listar')
def prateleira_listar(dados=None):
    try:
        emit('prateleira_lista', {'ok': True, 'livros': spooklit_store.listar_livros()})
    except Exception as e:
        emit('prateleira_lista', {'ok': False, 'erro': str(e)})

@socketio.on('livro_puxar')
def livro_puxar(dados):
    try:
        d = dados or {}
        bookId = str(d.get('bookId') or '').strip()
        if not bookId:
            emit('livro_resposta', {'ok': False, 'erro': 'bookId_obrigatorio'})
            return
        rec = spooklit_store.obter_livro(bookId)
        if not rec:
            emit('livro_resposta', {'ok': True, 'vazio': True, 'bookId': bookId, 'livro': None})
            return
        emit('livro_resposta', {'ok': True, 'vazio': False, 'livro': rec})
    except Exception as e:
        emit('livro_resposta', {'ok': False, 'erro': str(e)})

@socketio.on('livro_atualizar')
def livro_atualizar(dados):
    try:
        d = dados or {}
        bookId = str(d.get('bookId') or '').strip()
        if not bookId:
            emit('livro_resposta', {'ok': False, 'erro': 'bookId_obrigatorio'})
            return
        rec = spooklit_store.atualizar_livro(bookId, d)
        if not rec:
            emit('livro_resposta', {'ok': False, 'erro': 'bookId_invalido'})
            return
        emit('livro_resposta', {'ok': True, 'livro': rec})
        _skip_self('livro_estado', {'ok': True, 'livro': rec})
    except Exception as e:
        emit('livro_resposta', {'ok': False, 'erro': str(e)})

@socketio.on('livro_apagar')
def livro_apagar(dados):
    try:
        d = dados or {}
        bookId = str(d.get('bookId') or '').strip()
        if not bookId:
            emit('livro_resposta', {'ok': False, 'erro': 'bookId_obrigatorio'})
            return
        rec = spooklit_store.apagar_livro(bookId, device=str(d.get('deviceId') or ''),
                                     apagar_arquivo=bool(d.get('apagarArquivo')))
        if not rec:
            emit('livro_resposta', {'ok': False, 'erro': 'nao_encontrado'})
            return
        emit('livro_resposta', {'ok': True, 'livro': rec})
        _skip_self('livro_estado', {'ok': True, 'livro': rec})
    except Exception as e:
        emit('livro_resposta', {'ok': False, 'erro': str(e)})

@socketio.on('livro_publicar')
def livro_publicar(dados):
    try:
        d = dados or {}
        bookId = str(d.get('bookId') or '').strip()
        if not bookId:
            emit('livro_resposta', {'ok': False, 'erro': 'bookId_obrigatorio'})
            return
        patch = {k: d.get(k) for k in ('titulo', 'ext', 'tamanho', 'deviceId') if d.get(k) is not None}
        patch['arquivo'] = d.get('arquivo') or {}
        patch['removido'] = False
        patch['removidoEm'] = int(time.time() * 1000)
        rec = spooklit_store.atualizar_livro(bookId, patch)
        if not rec:
            emit('livro_resposta', {'ok': False, 'erro': 'banco'})
            return
        emit('livro_resposta', {'ok': True, 'livro': rec})
        _skip_self('livro_estado', {'ok': True, 'livro': rec})
    except Exception as e:
        emit('livro_resposta', {'ok': False, 'erro': str(e)})

@socketio.on('livros_puxar')
def livros_puxar(dados):
    try:
        d = dados or {}
        deviceId = str(d.get('deviceId') or '').strip()
        if not deviceId:
            emit('livros_resposta', {'ok': False, 'erro': 'deviceId_obrigatorio'})
            return
        livros = spooklit_store.obter_todos_livros(excluir_deviceId=deviceId)
        emit('livros_resposta', {'ok': True, 'deviceId': deviceId, 'livros': livros})
    except Exception as e:
        emit('livros_resposta', {'ok': False, 'erro': str(e)})

@socketio.on('livros_atualizar')
def livros_atualizar(dados):
    try:
        d = dados or {}
        deviceId = str(d.get('deviceId') or '').strip()
        livros = d.get('livros', [])
        if not deviceId:
            emit('livros_resposta', {'ok': False, 'erro': 'deviceId_obrigatorio'})
            return
        if spooklit_store.salvar_livros(deviceId, livros):
            payload = {'ok': True, 'deviceId': deviceId, 'livros': livros}
            emit('livros_resposta', payload)
            try:
                socketio.emit('livros_estado', payload)
            except Exception:
                pass
        else:
            emit('livros_resposta', {'ok': False, 'erro': 'falha'})
    except Exception as e:
        emit('livros_resposta', {'ok': False, 'erro': str(e)})

# ============================ LIVROS (arquivo content-addressed) ============================
_MIME_LIVROS = {'pdf': 'application/pdf', 'epub': 'application/epub+zip', 'txt': 'text/plain'}

@app.route('/livros', methods=['GET'])
def rota_listar_livros():
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    return {'ok': True, 'livros': spooklit_store.listar_livros()}

@app.route('/livros', methods=['POST'])
def rota_publicar_livro():
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    if 'file' not in request.files:
        return {'ok': False, 'erro': 'No file'}, 400
    f = request.files['file']
    nome = os.path.basename(f.filename or 'livro.pdf')
    ext = nome.rsplit('.', 1)[-1].lower() if '.' in nome else ''
    if ext not in ('pdf', 'epub', 'txt'):
        return {'ok': False, 'erro': 'formato_invalido'}, 400
    import tempfile
    tmp = tempfile.NamedTemporaryFile(delete=False, suffix='.' + ext)
    tmp_path = tmp.name
    tmp.close()
    try:
        f.save(tmp_path)
        rec = spooklit_store.publicar_livro(
            tmp_path,
            book_id=request.form.get('bookId'),
            titulo=request.form.get('titulo') or nome.rsplit('.', 1)[0],
            ext=ext,
            device=request.form.get('deviceId') or request.form.get('device') or 'desconhecido',
        )
        if not rec:
            return {'ok': False, 'erro': 'falha_publicar'}, 500
        try:
            socketio.emit('livro_estado', {'ok': True, 'livro': rec})
            socketio.emit('prateleira_lista', {'ok': True, 'livros': spooklit_store.listar_livros()})
        except Exception:
            pass
        return {'ok': True, 'bookId': rec['bookId'], 'livro': rec}
    finally:
        try:
            os.unlink(tmp_path)
        except Exception:
            pass

@app.route('/livros/<bookId>', methods=['GET'])
def rota_obter_livro(bookId):
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    rec = spooklit_store.obter_livro(bookId)
    if not rec:
        return {'ok': True, 'vazio': True, 'bookId': bookId, 'livro': None}
    return {'ok': True, 'vazio': False, 'livro': rec}

@app.route('/livros/<bookId>', methods=['POST'])
def rota_atualizar_livro(bookId):
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    d = request.get_json(silent=True) or {}
    d.pop('bookId', None)
    rec = spooklit_store.atualizar_livro(bookId, d)
    if not rec:
        return {'ok': False, 'erro': 'bookId_invalido'}, 400
    try:
        socketio.emit('livro_estado', {'ok': True, 'livro': rec})
    except Exception:
        pass
    return {'ok': True, 'livro': rec}

@app.route('/livros/<bookId>/arquivo')
def rota_arquivo_livro(bookId):
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    rec = spooklit_store.obter_livro(bookId)
    if not rec:
        return {'ok': False, 'erro': 'nao_encontrado'}, 404
    caminho = spooklit_store.baixar_arquivo_livro(rec['bookId'])
    if not caminho:
        return {'ok': False, 'erro': 'arquivo_indisponivel'}, 404
    mime = _MIME_LIVROS.get((rec.get('ext') or '').lower(), 'application/octet-stream')
    return send_file(str(caminho), mimetype=mime, as_attachment=False,
                     download_name=(rec.get('arquivo') or {}).get('nome') or caminho.name,
                     conditional=True)


# ============================ TEXTO/BUSCA DE PDF (PyMuPDF no Hub) ============================
# O Android nao tem extrator de PDF; o Hub faz isso por ele quando tem PyMuPDF.

@app.route('/livros/<bookId>/texto', methods=['GET'])
def rota_texto_livro(bookId):
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    if fitz is None:
        return {'ok': False, 'erro': 'pdf_text_unavailable'}, 501
    caminho = spooklit_store.caminho_arquivo_livro(bookId)
    if not caminho or not Path(caminho).is_file():
        return {'ok': False, 'erro': 'nao_encontrado'}, 404
    try:
        pagina = int(request.args.get('page', 0))
    except Exception:
        pagina = 0
    try:
        with fitz.open(str(caminho)) as doc:
            total = len(doc)
            pagina = min(max(0, pagina), max(0, total - 1))
            texto = doc[pagina].get_text('text') if total else ''
        return {'ok': True, 'texto': texto or '', 'page': pagina, 'paginas': total}
    except Exception as e:
        return {'ok': False, 'erro': str(e)}, 500


@app.route('/livros/<bookId>/buscar', methods=['GET'])
def rota_buscar_livro(bookId):
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    termo = (request.args.get('termo') or '').strip()
    if not termo:
        return {'ok': False, 'erro': 'termo_obrigatorio'}, 400
    if fitz is None:
        return {'ok': False, 'erro': 'pdf_text_unavailable'}, 501
    caminho = spooklit_store.caminho_arquivo_livro(bookId)
    if not caminho or not Path(caminho).is_file():
        return {'ok': False, 'erro': 'nao_encontrado'}, 404
    achados = []
    alvo = termo.lower()
    try:
        with fitz.open(str(caminho)) as doc:
            for i, page in enumerate(doc):
                if len(achados) >= 200:
                    break
                texto = page.get_text('text') or ''
                baixo = texto.lower()
                inicio = 0
                while len(achados) < 200:
                    pos = baixo.find(alvo, inicio)
                    if pos < 0:
                        break
                    trecho = texto[max(0, pos - 40): pos + len(termo) + 40].replace('\n', ' ')
                    achados.append({'page': i, 'trecho': trecho})
                    inicio = pos + max(1, len(alvo))
        return {'ok': True, 'achados': achados, 'termo': termo}
    except Exception as e:
        return {'ok': False, 'erro': str(e)}, 500

@app.route('/livros/<bookId>', methods=['DELETE'])
def rota_apagar_livro(bookId):
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    rec = spooklit_store.apagar_livro(bookId, device=request.args.get('device') or 'http',
                                 apagar_arquivo=request.args.get('arquivo') == '1')
    if not rec:
        return {'ok': False, 'erro': 'nao_encontrado'}, 404
    try:
        socketio.emit('livro_estado', {'ok': True, 'livro': rec})
    except Exception:
        pass
    return {'ok': True, 'livro': rec}


# ============================ READER (server folder) ============================
def _reader_root():
    return spooklit_store.READER_DIR.resolve()


def _reader_target(rel):
    """Resolve a relative path inside data/reader without escaping its root."""
    root = _reader_root()
    rel = (rel or '').strip().replace('\\', '/').lstrip('/')
    alvo = (root / rel).resolve()
    try:
        alvo.relative_to(root)
    except ValueError:
        return None
    return alvo


def _reader_rel(alvo):
    try:
        return str(alvo.relative_to(_reader_root())).replace('\\', '/')
    except Exception:
        return ''


@app.route('/leitor/navegar', methods=['GET'])
def rota_leitor_navegar():
    """Browse the Umbrel books folder for the overlay OPEN FILE button."""
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    rel = request.args.get('path') or 'inbox'
    alvo = _reader_target(rel)
    if alvo is None or not alvo.is_dir():
        alvo = _reader_target('inbox')
        rel = 'inbox'
    if alvo is None:
        return {'ok': False, 'erro': 'pasta_invalida'}, 400

    pastas = []
    arquivos = []
    try:
        entradas = sorted(alvo.iterdir(), key=lambda p: (not p.is_dir(), p.name.lower()))
    except Exception:
        entradas = []
    for p in entradas:
        if p.name.startswith('.'):
            continue
        try:
            if p.is_dir():
                pastas.append({'name': p.name, 'path': _reader_rel(p)})
            elif p.is_file() and p.suffix.lower() in ('.pdf', '.epub', '.txt'):
                st = p.stat()
                arquivos.append({
                    'name': p.name,
                    'path': _reader_rel(p),
                    'ext': p.suffix.lower().lstrip('.'),
                    'bytes': int(st.st_size),
                    'mtime': int(st.st_mtime * 1000),
                })
        except Exception:
            continue

    raiz = _reader_root()
    pai = ''
    if alvo != raiz:
        pai = _reader_rel(alvo.parent)
    return {
        'ok': True,
        'path': _reader_rel(alvo),
        'parent': pai,
        'root': str(raiz),
        'dirs': pastas,
        'files': arquivos,
    }


@app.route('/leitor/importar', methods=['POST'])
def rota_leitor_importar():
    """Import a PDF/EPUB already on the Umbrel disk into the shelf."""
    if not _auth_ok():
        return {'ok': False, 'erro': 'Unauthorized'}, 401
    d = request.get_json(silent=True) or {}
    alvo = _reader_target(d.get('path') or '')
    if alvo is None or not alvo.is_file():
        return {'ok': False, 'erro': 'arquivo_invalido'}, 400
    ext = alvo.suffix.lower().lstrip('.')
    if ext not in ('pdf', 'epub', 'txt'):
        return {'ok': False, 'erro': 'formato_invalido'}, 400
    rec = spooklit_store.publicar_livro(
        str(alvo),
        titulo=(d.get('titulo') or alvo.stem),
        ext=ext,
        device=(d.get('deviceId') or d.get('device') or 'arch-desktop'),
    )
    if not rec:
        return {'ok': False, 'erro': 'falha_publicar'}, 500
    try:
        socketio.emit('livro_estado', {'ok': True, 'livro': rec})
        socketio.emit('prateleira_lista', {'ok': True, 'livros': spooklit_store.listar_livros()})
    except Exception:
        pass
    return {'ok': True, 'bookId': rec['bookId'], 'livro': rec}


# ============================ DOCUMENTOS (sincronismo generico) ============================

@socketio.on('doc_listar')
def doc_listar(dados=None):
    try:
        d = dados or {}
        tipo = str(d.get('tipo') or '').strip() or None
        emit('doc_resposta', {'ok': True, 'docs': spooklit_store.doc_listar(tipo)})
    except Exception as e:
        emit('doc_resposta', {'ok': False, 'erro': str(e)})


@socketio.on('doc_enviar')
def doc_enviar(dados):
    try:
        d = dados or {}
        tipo = str(d.get('tipo') or '').strip()
        chave = str(d.get('chave') or '').strip()
        if not tipo or not chave:
            emit('doc_resposta', {'ok': False, 'erro': 'tipo_e_chave_obrigatorios'})
            return
        doc = spooklit_store.doc_salvar(
            tipo, chave, d.get('dados'), d.get('em', 0), d.get('device', '')
        )
        emit('doc_resposta', {'ok': True, 'doc': doc})
        _skip_self('doc_estado', {'ok': True, 'doc': doc})
    except Exception as e:
        emit('doc_resposta', {'ok': False, 'erro': str(e)})


if __name__ == "__main__":
    _host = os.environ.get("SPOOKLIT_HOST", "0.0.0.0")
    _porta = int(os.environ.get("SPOOKLIT_PORTA", "5000"))
    socketio.run(app, host=_host, port=_porta, allow_unsafe_werkzeug=True)
