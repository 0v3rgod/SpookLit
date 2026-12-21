"""Smoke tests do servidor do SpookLit (rotas HTTP e Socket.IO)."""
import hashlib
import io
import os
import tempfile

DADOS = tempfile.mkdtemp(prefix="spooklit-teste-")
os.environ["SPOOKLIT_DADOS"] = DADOS
os.environ["SPOOKLIT_TOKEN"] = "teste-token"

import spooklit_server as servidor  # noqa: E402

TOKEN = {"Authorization": "Bearer teste-token"}
CONTEUDO = b"%PDF-1.4 conteudo de teste do spooklit"


def cliente():
    return servidor.app.test_client()


def test_healthz():
    assert cliente().get("/healthz").data == b"OK"


def test_exige_token():
    assert cliente().get("/livros").status_code == 401
    assert cliente().get("/livros", headers={"Authorization": "Bearer errado"}).status_code == 401


def test_publica_lista_baixa_e_apaga_livro():
    c = cliente()
    r = c.post(
        "/livros",
        headers=TOKEN,
        data={"file": (io.BytesIO(CONTEUDO), "teste.pdf"), "titulo": "Teste"},
        content_type="multipart/form-data",
    )
    assert r.status_code == 200, r.data
    book_id = r.get_json()["bookId"]
    assert book_id == hashlib.sha256(CONTEUDO).hexdigest()

    lista = c.get("/livros", headers=TOKEN).get_json()["livros"]
    assert [l["bookId"] for l in lista] == [book_id]

    arquivo = c.get(f"/livros/{book_id}/arquivo", headers=TOKEN)
    assert arquivo.status_code == 200
    assert arquivo.data == CONTEUDO

    r = c.post(f"/livros/{book_id}", headers=TOKEN, json={
        "deviceId": "desktop-teste", "page": 7, "percent": 0.5, "em": 1000,
    })
    assert r.status_code == 200
    ficha = r.get_json()["livro"]
    assert ficha["retomar"]["page"] == 7
    assert ficha["posicoes"]["desktop-teste"]["page"] == 7

    r = c.delete(f"/livros/{book_id}", headers=TOKEN)
    assert r.status_code == 200
    lista = c.get("/livros", headers=TOKEN).get_json()["livros"]
    assert lista == []


def test_baixar_reading():
    c = cliente()
    servidor.spooklit_store.READING_DIR.mkdir(parents=True, exist_ok=True)
    alvo = servidor.spooklit_store.READING_DIR / "trecho-teste.txt"
    alvo.write_bytes(b"conteudo de leitura")
    assert c.get("/reading/trecho-teste.txt").status_code == 401
    r = c.get("/reading/trecho-teste.txt", headers=TOKEN)
    assert r.status_code == 200
    assert r.data == b"conteudo de leitura"
    assert c.get("/reading/nao-existe.txt", headers=TOKEN).status_code == 404


def test_navegar_pasta():
    c = cliente()
    r = c.get("/leitor/navegar", headers=TOKEN)
    assert r.status_code == 200
    dados = r.get_json()
    assert dados["ok"] is True
    assert dados["path"] == "inbox"


def test_socket_autenticado():
    sio = servidor.socketio.test_client(servidor.app, auth={"token": "teste-token"})
    assert sio.is_connected()
    sio.emit("prateleira_listar", {})
    eventos = [e["name"] for e in sio.get_received()]
    assert "prateleira_lista" in eventos
    sio.disconnect()


def test_socket_recusa_token_invalido():
    sio = servidor.socketio.test_client(servidor.app, auth={"token": "errado"})
    assert not sio.is_connected()


def test_texto_e_busca_de_pdf():
    import fitz

    doc = fitz.open()
    for i in range(3):
        pagina = doc.new_page()
        texto = f"Pagina {i + 1}: o tesouro esta aqui" if i == 1 else f"Pagina {i + 1} comum"
        pagina.insert_text((72, 72), texto)
    conteudo = doc.tobytes()
    doc.close()

    c = cliente()
    r = c.post(
        "/livros",
        headers=TOKEN,
        data={"file": (io.BytesIO(conteudo), "texto.pdf"), "titulo": "Texto"},
        content_type="multipart/form-data",
    )
    assert r.status_code == 200, r.data
    book_id = r.get_json()["bookId"]
    try:
        assert c.get(f"/livros/{book_id}/texto").status_code == 401
        r = c.get(f"/livros/{book_id}/texto?page=1", headers=TOKEN)
        assert r.status_code == 200
        d = r.get_json()
        assert d["paginas"] == 3 and d["page"] == 1
        assert "tesouro" in d["texto"]

        r = c.get(f"/livros/{book_id}/buscar?termo=tesouro", headers=TOKEN)
        assert r.status_code == 200
        achados = r.get_json()["achados"]
        assert len(achados) == 1 and achados[0]["page"] == 1
        assert c.get(f"/livros/{book_id}/buscar?termo=", headers=TOKEN).status_code == 400
    finally:
        c.delete(f"/livros/{book_id}", headers=TOKEN)


def test_docs_store_lww_e_listagem():
    loja = servidor.spooklit_store
    antigo = loja.doc_salvar("biblioteca", "livro-a", {"status": "lendo"}, em=100, device="poco")
    assert antigo["dados"] == {"status": "lendo"}
    velho = loja.doc_salvar("biblioteca", "livro-a", {"status": "lido"}, em=50, device="arch")
    assert velho["em"] == 100  # LWW: o mais antigo nao sobrescreve
    novo = loja.doc_salvar("biblioteca", "livro-a", {"status": "lido"}, em=200, device="arch")
    assert novo["em"] == 200
    loja.doc_salvar("vocabulario", "w1", {"termo": "x"}, em=10, device="poco")
    assert len(loja.doc_listar("biblioteca")) == 1
    assert len(loja.doc_listar()) == 2


def test_socket_doc_enviar_e_listar():
    sio = servidor.socketio.test_client(servidor.app, auth={"token": "teste-token"})
    assert sio.is_connected()
    sio.emit("doc_enviar", {
        "tipo": "destaques", "chave": "livro-x", "em": 123,
        "device": "poco", "dados": [{"id": "d1", "texto": "trecho"}],
    })
    recebidos = sio.get_received()
    resposta = next(e for e in recebidos if e["name"] == "doc_resposta")
    assert resposta["args"][0]["ok"] is True
    assert resposta["args"][0]["doc"]["em"] == 123

    sio.emit("doc_listar", {"tipo": "destaques"})
    recebidos = sio.get_received()
    lista = next(e for e in recebidos if e["name"] == "doc_resposta")["args"][0]
    assert any(d["chave"] == "livro-x" for d in lista["docs"])
    sio.disconnect()
