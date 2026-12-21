#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Testes do nucleo puro do desktop (sem GTK).

Roda com o python do sistema:  python3 -m unittest discover -s tests -v
"""
import os
import sys
import tempfile
import unittest
from datetime import date, datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import nucleo  # noqa: E402
from nucleo import (  # noqa: E402
    AcumuladorSessao,
    AnaliseIa,
    BibliotecaStore,
    Destaque,
    DestaquesStore,
    Dicionario,
    DiaLeitura,
    Estatisticas,
    EstatisticasStore,
    EstudoLivro,
    EstudoStore,
    ExportarMarkdown,
    ItemGlossario,
    MetaLeitura,
    MetaLivro,
    PalavraVocab,
    RegrasEstatisticas,
    Srs,
    VocabularioStore,
    formatar_duracao,
    normalizar_hora,
)


class EstatisticasRegrasTest(unittest.TestCase):
    meta_min = MetaLeitura("minutos", 20, 12)
    meta_pag = MetaLeitura("paginas", 10, 12)
    hoje = date(2026, 12, 20)

    def chave(self, d: date) -> str:
        return d.isoformat()

    def dias_antes(self, n: int) -> date:
        return date.fromordinal(self.hoje.toordinal() - n)

    def test_streak_conta_dias_consecutivos_e_inclui_hoje(self):
        dias = {
            self.chave(self.hoje): DiaLeitura(segundos=25 * 60),
            self.chave(self.dias_antes(1)): DiaLeitura(segundos=20 * 60),
            self.chave(self.dias_antes(2)): DiaLeitura(segundos=40 * 60),
            self.chave(self.dias_antes(4)): DiaLeitura(segundos=60 * 60),
        }
        self.assertEqual(3, RegrasEstatisticas.streak_atual(dias, self.meta_min, self.hoje))
        self.assertEqual(3, RegrasEstatisticas.recorde_streak(dias, self.meta_min, self.hoje))

    def test_streak_de_ontem_continua_se_hoje_ainda_nao_bateu(self):
        dias = {
            self.chave(self.dias_antes(1)): DiaLeitura(segundos=30 * 60),
            self.chave(self.dias_antes(2)): DiaLeitura(segundos=30 * 60),
            self.chave(self.hoje): DiaLeitura(segundos=5 * 60),
        }
        self.assertEqual(2, RegrasEstatisticas.streak_atual(dias, self.meta_min, self.hoje))

    def test_streak_zera_quando_dia_anterior_nao_bateu(self):
        dias = {self.chave(self.dias_antes(2)): DiaLeitura(segundos=30 * 60)}
        self.assertEqual(0, RegrasEstatisticas.streak_atual(dias, self.meta_min, self.hoje))
        self.assertEqual(1, RegrasEstatisticas.recorde_streak(dias, self.meta_min, self.hoje))

    def test_meta_por_paginas(self):
        dias = {
            self.chave(self.hoje): DiaLeitura(paginas=12.0),
            self.chave(self.dias_antes(1)): DiaLeitura(paginas=9.9),
        }
        self.assertEqual(1, RegrasEstatisticas.streak_atual(dias, self.meta_pag, self.hoje))
        self.assertTrue(RegrasEstatisticas.meta_batida(dias[self.chave(self.hoje)], self.meta_pag))
        self.assertFalse(
            RegrasEstatisticas.meta_batida(dias[self.chave(self.dias_antes(1))], self.meta_pag)
        )

    def test_conta_livros_por_mes_e_ano(self):
        def ts(iso: str) -> int:
            return int(datetime.fromisoformat(iso.replace("Z", "+00:00")).timestamp() * 1000)

        concluidos = {
            "a": ts("2026-12-01T10:00:00Z"),
            "b": ts("2026-12-15T10:00:00Z"),
            "c": ts("2026-11-20T10:00:00Z"),
            "d": ts("2025-12-20T10:00:00Z"),
        }
        por_mes = RegrasEstatisticas.livros_por_mes(concluidos, timezone.utc)
        self.assertEqual(2, por_mes["2026-12"])
        self.assertEqual(1, por_mes["2026-11"])
        self.assertEqual(1, por_mes["2025-12"])
        self.assertEqual(3, RegrasEstatisticas.livros_no_ano(concluidos, 2026, timezone.utc))

    def test_velocidade_media(self):
        est = Estatisticas(
            dias={
                "2026-12-19": DiaLeitura(segundos=1800, paginas=15.0),
                "2026-12-20": DiaLeitura(segundos=1800, paginas=25.0),
            }
        )
        self.assertAlmostEqual(40.0, RegrasEstatisticas.paginas_por_hora(est), places=2)


class ExportarMarkdownTest(unittest.TestCase):
    destaques = [
        Destaque(
            id="1",
            capitulo=1,
            inicio=0,
            fim=5,
            texto="Segundo capítulo",
            nota="Importante",
            favorito=True,
            criado_em=10,
        ),
        Destaque(
            id="2", capitulo=0, inicio=0, fim=5, texto="Primeiro capítulo", criado_em=20
        ),
        Destaque(
            id="3", capitulo=2, inicio=0, fim=0, texto="", nota="Revisar isso", criado_em=30
        ),
    ]
    titulos = {0: "O Início", 1: "O Meio"}

    def test_agrupa_por_capitulo_e_inclui_nota_e_favorito(self):
        md = ExportarMarkdown.gerar(
            "Meu Livro", False, lambda i: self.titulos.get(i), self.destaques
        )
        self.assertTrue(md.startswith("# Meu Livro\n"))
        self.assertIn("## Chapter 1 — O Início", md)
        self.assertIn("> Primeiro capítulo", md)
        self.assertIn("## Chapter 2 — O Meio", md)
        self.assertIn("> Segundo capítulo", md)
        self.assertIn("**Note:** Importante", md)
        self.assertIn("*★ favorite*", md)
        self.assertIn("## Chapter 3\n\n- Revisar isso", md)
        self.assertLess(md.index("Primeiro capítulo"), md.index("Segundo capítulo"))

    def test_somente_favoritos_filtra(self):
        md = ExportarMarkdown.gerar(
            "Meu Livro", False, lambda i: self.titulos.get(i), self.destaques, True
        )
        self.assertIn("Segundo capítulo", md)
        self.assertNotIn("Primeiro capítulo", md)
        self.assertNotIn("Revisar isso", md)

    def test_formato_de_pagina_para_pdf(self):
        md = ExportarMarkdown.gerar("PDF Teste", True, lambda i: None, self.destaques)
        self.assertIn("## Page 2\n\n> Segundo capítulo", md)
        self.assertIn("## Page 3\n\n- Revisar isso", md)

    def test_sem_destaques_gera_cabecalho(self):
        md = ExportarMarkdown.gerar("Vazio", False, lambda i: None, [])
        self.assertIn("# Vazio", md)
        self.assertIn("No highlights", md)

    def test_nome_de_arquivo_sanitizado(self):
        self.assertEqual("Meu_ Livro - destaques.md", ExportarMarkdown.nome_arquivo("Meu: Livro"))
        self.assertTrue(ExportarMarkdown.nome_arquivo("   ").endswith(" - destaques.md"))
        self.assertNotIn("/", ExportarMarkdown.nome_arquivo("a/b\\c"))


class SrsTest(unittest.TestCase):
    @staticmethod
    def palavra(caixa: int = 0, proxima: int = 0) -> PalavraVocab:
        return PalavraVocab(id="1", termo="ephemeral", significado="efêmero",
                            caixa=caixa, proxima_revisao=proxima)

    def test_bom_sobe_uma_caixa_e_agenda_pelo_intervalo(self):
        agora = 1_000_000
        r = Srs.revisar(self.palavra(caixa=0), Srs.BOM, agora)
        self.assertEqual(1, r.caixa)
        self.assertEqual(agora + 24 * 60 * 60_000, r.proxima_revisao)
        self.assertEqual(1, r.acertos)
        self.assertEqual(0, r.erros)

    def test_facil_sobe_duas_caixas_e_limita_no_topo(self):
        r1 = Srs.revisar(self.palavra(caixa=1), Srs.FACIL, 0)
        self.assertEqual(3, r1.caixa)
        self.assertEqual(7 * 24 * 60 * 60_000, r1.proxima_revisao)
        r2 = Srs.revisar(self.palavra(caixa=5), Srs.FACIL, 0)
        self.assertEqual(5, r2.caixa)
        self.assertEqual(35 * 24 * 60 * 60_000, r2.proxima_revisao)

    def test_de_novo_volta_para_caixa_zero_e_conta_erro(self):
        r = Srs.revisar(self.palavra(caixa=4), Srs.DE_NOVO, 500)
        self.assertEqual(0, r.caixa)
        self.assertEqual(500 + 10 * 60_000, r.proxima_revisao)
        self.assertEqual(1, r.erros)
        self.assertEqual(0, r.acertos)

    def test_dificil_desce_uma_caixa_sem_passar_de_zero(self):
        self.assertEqual(2, Srs.revisar(self.palavra(caixa=3), Srs.DIFICIL, 0).caixa)
        self.assertEqual(0, Srs.revisar(self.palavra(caixa=0), Srs.DIFICIL, 0).caixa)

    def test_formata_espera_ate_proxima_revisao(self):
        self.assertEqual("less than 1 min", Srs.formatar_espera(30_000))
        self.assertEqual("10 min", Srs.formatar_espera(10 * 60_000))
        self.assertEqual("2 h", Srs.formatar_espera(2 * 3600_000))
        self.assertEqual("24 h", Srs.formatar_espera(24 * 3600_000 - 2_000))
        self.assertEqual("1 day", Srs.formatar_espera(24 * 3600_000))
        self.assertEqual("3 days", Srs.formatar_espera(3 * 24 * 3600_000))
        self.assertEqual("2 days", Srs.formatar_espera(30 * 3600_000))
        self.assertEqual("less than 1 min", Srs.formatar_espera(-5))

    def test_vencida_quando_proxima_revisao_ja_passou(self):
        self.assertTrue(Srs.vencida(self.palavra(proxima=100), 100))
        self.assertTrue(Srs.vencida(self.palavra(proxima=100), 200))
        self.assertFalse(Srs.vencida(self.palavra(proxima=300), 200))


class AnaliseIaTest(unittest.TestCase):
    def test_separa_perguntas_e_respostas(self):
        texto = (
            "PERGUNTAS:\n1. Quem é o narrador?\n2. Onde se passa a história?\n"
            "3. Qual é o conflito?\n\nRESPOSTAS:\n1. Um menino.\n"
            "2. Numa cidade pequena.\n3. A busca pelo pai."
        )
        perguntas, respostas = AnaliseIa.separar_perguntas_respostas(texto)
        self.assertTrue(perguntas.startswith("1. Quem é o narrador?"))
        self.assertNotIn("PERGUNTAS:", perguntas)
        self.assertNotIn("RESPOSTAS:", perguntas)
        self.assertTrue(respostas.startswith("1. Um menino."))
        self.assertIn("A busca pelo pai.", respostas)

    def test_sem_secao_de_respostas_mantem_tudo_nas_perguntas(self):
        p, r = AnaliseIa.separar_perguntas_respostas("1. Pergunta única?")
        self.assertEqual("1. Pergunta única?", p)
        self.assertEqual("", r)

    def test_parseia_glossario_em_formatos_variados(self):
        texto = (
            "- **Ana**: a protagonista da história\n"
            "2. Bento - o irmão mais velho\n"
            "* Casa Velha — cenário principal\n"
            "linha sem separador\n"
            "Ana: duplicada deve ser ignorada\n"
            ":: sem termo"
        )
        itens = AnaliseIa.parsear_glossario(texto)
        self.assertEqual(3, len(itens))
        self.assertEqual(ItemGlossario("Ana", "a protagonista da história"), itens[0])
        self.assertEqual(ItemGlossario("Bento", "o irmão mais velho"), itens[1])
        self.assertEqual(ItemGlossario("Casa Velha", "cenário principal"), itens[2])

    def test_normaliza_palavra_do_dicionario(self):
        self.assertEqual("Coração", Dicionario.normalizar("  “Coração”,  "))
        self.assertEqual("ephemeral", Dicionario.normalizar("ephemeral something else"))
        self.assertEqual("well-known", Dicionario.normalizar("(well-known)"))
        self.assertEqual("", Dicionario.normalizar("... !!!"))

    def test_normaliza_hora_de_lembrete(self):
        self.assertEqual("20:30", normalizar_hora("20:30"))
        self.assertEqual("08:05", normalizar_hora("8h05"))
        self.assertEqual("07:00", normalizar_hora("7.00"))
        self.assertIsNone(normalizar_hora("25:00"))
        self.assertIsNone(normalizar_hora("abc"))


class StoresTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.pasta = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_estatisticas_round_trip(self):
        EstatisticasStore.registrar(self.pasta, "livro", 90, 2.5, agora_ms=0)
        EstatisticasStore.registrar(self.pasta, "livro", 30, 1.0, agora_ms=0)
        EstatisticasStore.definir_meta(self.pasta, MetaLeitura("paginas", 8, 20))
        EstatisticasStore.marcar_concluido(self.pasta, "livro", True, agora_ms=123)
        est = EstatisticasStore.carregar(self.pasta)
        chave = RegrasEstatisticas.chave_do_dia(0)
        self.assertEqual(120, est.dias[chave].segundos)
        self.assertAlmostEqual(3.5, est.dias[chave].paginas)
        self.assertEqual(MetaLeitura("paginas", 8, 20), est.meta)
        self.assertEqual(123, est.concluidos["livro"])
        EstatisticasStore.marcar_concluido(self.pasta, "livro", False)
        self.assertNotIn("livro", EstatisticasStore.carregar(self.pasta).concluidos)

    def test_biblioteca_round_trip_e_listas(self):
        metas = {
            "a": MetaLivro(status="lendo", avaliacao=4, notas="otimo",
                           estantes=["Ficcao"], tags=["favorito"]),
            "b": MetaLivro(estantes=["Ficcao", "Tecnico"]),
            "c": MetaLivro(),  # padrao nao e gravado
        }
        BibliotecaStore.salvar(self.pasta, metas)
        carregado = BibliotecaStore.carregar(self.pasta)
        self.assertEqual({"a", "b"}, set(carregado))
        self.assertEqual(4, carregado["a"].avaliacao)
        self.assertEqual(["Ficcao", "Tecnico"], BibliotecaStore.todas_estantes(carregado))
        self.assertEqual(["favorito"], BibliotecaStore.todas_tags(carregado))

    def test_destaques_round_trip(self):
        lista = [
            Destaque(id="1", capitulo=2, inicio=10, fim=20, texto="trecho", nota="nota",
                     favorito=True, criado_em=5),
            Destaque(id="2", capitulo=3),
        ]
        DestaquesStore.salvar(self.pasta, "livro", lista)
        carregado = DestaquesStore.carregar(self.pasta, "livro")
        self.assertEqual(2, len(carregado))
        self.assertEqual("trecho", carregado[0].texto)
        self.assertTrue(carregado[0].favorito)
        self.assertTrue(carregado[1].eh_nota_de_pagina)

    def test_estudo_round_trip(self):
        estudo = EstudoLivro(
            resumos={0: "resumo", 3: "outro"},
            perguntas={1: "PERGUNTAS:\n1. ...\nRESPOSTAS:\n1. ..."},
            glossario=[ItemGlossario("Ana", "protagonista")],
        )
        EstudoStore.salvar(self.pasta, "livro", estudo)
        carregado = EstudoStore.carregar(self.pasta, "livro")
        self.assertEqual({0: "resumo", 3: "outro"}, carregado.resumos)
        self.assertIn("RESPOSTAS:", carregado.perguntas[1])
        self.assertEqual([ItemGlossario("Ana", "protagonista")], carregado.glossario)

    def test_vocabulario_adicionar_deduplica(self):
        VocabularioStore.adicionar(self.pasta, PalavraVocab(termo="Ephemeral"))
        lista = VocabularioStore.adicionar(
            self.pasta, PalavraVocab(termo="ephemeral", significado="efêmero")
        )
        self.assertEqual(1, len(lista))
        self.assertEqual("efêmero", lista[0].significado)

    def test_dicionario_cache_e_consulta(self):
        def abrir(url: str):
            if "dictionaryapi.dev" in url:
                return ('[{"meanings": [{"partOfSpeech": "adjective", '
                        '"definitions": [{"definition": "short-lived"}]}]}]')
            return '{"responseData": {"translatedText": "efêmero"}}'

        v = Dicionario.consultar(self.pasta, "ephemeral", abrir=abrir)
        self.assertEqual("short-lived", v.definicao)
        self.assertEqual("efêmero", v.traducao)
        self.assertEqual("adjective", v.classe)
        # segunda consulta vem do cache (nao chama a rede)
        def falhar(url: str):
            raise AssertionError("nao deveria consultar a rede")

        cache = Dicionario.consultar(self.pasta, "ephemeral", abrir=falhar)
        self.assertEqual("cache local", cache.fonte)

    def test_acumulador_sessao(self):
        acc = AcumuladorSessao()
        acc.retomar(0.1, 100)
        acc.amostrar(0.2, 100)
        self.assertAlmostEqual(10.0, acc.paginas)
        acc.amostrar(0.2, 100)  # sem avanco, nao soma
        self.assertAlmostEqual(10.0, acc.paginas)
        acc.retomar(0.5, 100)  # pulou por sincronismo: so move a base
        acc.amostrar(0.6, 100)
        self.assertAlmostEqual(20.0, acc.paginas)
        acc.segundos = 42
        acc.zerar()
        self.assertEqual(0, acc.segundos)
        self.assertEqual(0.0, acc.paginas)

    def test_formatar_duracao(self):
        self.assertEqual("00:42", formatar_duracao(42))
        self.assertEqual("02:03", formatar_duracao(123))
        self.assertEqual("1:01:05", formatar_duracao(3665))


class TextoTest(unittest.TestCase):
    def test_paginar_respeita_tamanho_e_preserva_conteudo(self):
        texto = "\n\n".join(f"Paragrafo {i} " + "palavra " * 20 for i in range(10))
        paginas = nucleo.paginar_texto(texto, tamanho=500)
        self.assertGreater(len(paginas), 1)
        for p in paginas:
            self.assertLessEqual(len(p), 500)
        self.assertEqual(" ".join(texto.split()), " ".join(" ".join(paginas).split()))

    def test_paginar_texto_vazio(self):
        self.assertEqual([""], nucleo.paginar_texto("   \n\n "))

    def test_paginar_capitulos_marca_inicio(self):
        paginas, marcas = nucleo.paginar_capitulos(
            [("A", "a " * 400), ("B", "b " * 400)], tamanho=300
        )
        self.assertEqual(("A", 0), marcas[0])
        self.assertGreater(marcas[1][1], 0)
        self.assertEqual(("B", marcas[1][1]), marcas[1])
        self.assertEqual(len(paginas), len([p for p in paginas]))

    def test_decodificar_txt_utf8_e_latin1(self):
        self.assertEqual("coração", nucleo.decodificar_txt("coração".encode("utf-8")))
        self.assertEqual("café", nucleo.decodificar_txt("café".encode("latin-1")))

    def test_texto_de_html(self):
        texto = nucleo.texto_de_html(
            "<html><head><title>x</title></head><body><h1>Titulo</h1>"
            "<p>Ola <b>mundo</b>.</p><script>ruim()</script></body></html>"
        )
        self.assertIn("Titulo", texto)
        self.assertIn("Ola mundo.", texto)
        self.assertNotIn("ruim()", texto)

    def test_extrair_epub(self):
        import zipfile

        with tempfile.TemporaryDirectory() as tmp:
            caminho = Path(tmp) / "livro.epub"
            with zipfile.ZipFile(caminho, "w") as z:
                z.writestr("mimetype", "application/epub+zip")
                z.writestr(
                    "META-INF/container.xml",
                    '<?xml version="1.0"?><container version="1.0" '
                    'xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
                    '<rootfiles><rootfile full-path="OEBPS/content.opf" '
                    'media-type="application/oebps-package+xml"/></rootfiles></container>',
                )
                z.writestr(
                    "OEBPS/content.opf",
                    '<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" '
                    'version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
                    "<dc:title>Meu EPUB</dc:title></metadata><manifest>"
                    '<item id="c1" href="cap1.xhtml" media-type="application/xhtml+xml"/>'
                    '<item id="c2" href="cap2.xhtml" media-type="application/xhtml+xml"/>'
                    "</manifest><spine><itemref idref=\"c1\"/><itemref idref=\"c2\"/>"
                    "</spine></package>",
                )
                z.writestr(
                    "OEBPS/cap1.xhtml",
                    "<html><head><title>t</title></head><body><h1>Primeiro</h1>"
                    "<p>Ola <b>mundo</b>.</p><script>x()</script></body></html>",
                )
                z.writestr(
                    "OEBPS/cap2.xhtml",
                    "<html><body><h2>Segundo</h2><p>Mais texto.</p></body></html>",
                )
            titulo, capitulos = nucleo.extrair_epub(caminho)
        self.assertEqual("Meu EPUB", titulo)
        self.assertEqual(2, len(capitulos))
        self.assertEqual("Primeiro", capitulos[0][0])
        self.assertIn("Ola mundo.", capitulos[0][1])
        self.assertNotIn("x()", capitulos[0][1])
        self.assertEqual("Segundo", capitulos[1][0])

    def test_ler_epub_traz_imagens_do_capitulo(self):
        import zipfile

        with tempfile.TemporaryDirectory() as tmp:
            caminho = Path(tmp) / "livro.epub"
            with zipfile.ZipFile(caminho, "w") as z:
                z.writestr(
                    "META-INF/container.xml",
                    '<?xml version="1.0"?><container version="1.0" '
                    'xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
                    '<rootfiles><rootfile full-path="OEBPS/content.opf" '
                    'media-type="application/oebps-package+xml"/></rootfiles></container>',
                )
                z.writestr(
                    "OEBPS/content.opf",
                    '<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" '
                    'version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
                    "<dc:title>Com Imagem</dc:title></metadata><manifest>"
                    '<item id="c1" href="cap1.xhtml" media-type="application/xhtml+xml"/>'
                    "</manifest><spine><itemref idref=\"c1\"/></spine></package>",
                )
                z.writestr(
                    "OEBPS/cap1.xhtml",
                    '<html><body><h1>Um</h1><p>Texto.</p>'
                    '<img src="fig/quadro.png"/></body></html>',
                )
                z.writestr("OEBPS/fig/quadro.png", b"\x89PNG-fake")
            titulo, capitulos = nucleo.ler_epub(caminho)
        self.assertEqual("Com Imagem", titulo)
        self.assertEqual(1, len(capitulos))
        tit, texto, imagens = capitulos[0]
        self.assertEqual("Um", tit)
        self.assertIn("Texto.", texto)
        self.assertEqual(1, len(imagens))
        self.assertEqual("OEBPS/fig/quadro.png", imagens[0][0])
        self.assertEqual(b"\x89PNG-fake", imagens[0][1])

    def test_lembretes_store_e_horario(self):
        with tempfile.TemporaryDirectory() as tmp:
            pasta = Path(tmp)
            self.assertEqual([], nucleo.LembretesStore.carregar(pasta))
            nucleo.LembretesStore.adicionar(pasta, "8h05")
            nucleo.LembretesStore.adicionar(pasta, "20:30")
            nucleo.LembretesStore.adicionar(pasta, "25:00")  # invalido
            self.assertEqual(["08:05", "20:30"], nucleo.LembretesStore.carregar(pasta))
            agora = datetime(2026, 12, 20, 20, 30)
            self.assertEqual(
                ["20:30"],
                nucleo.lembretes_da_agora(nucleo.LembretesStore.carregar(pasta), agora),
            )
            self.assertEqual(
                ["20:30"], nucleo.LembretesStore.remover(pasta, "08:05")
            )


class DocsSyncTest(unittest.TestCase):
    def test_coletar_e_aplicar_lww(self):
        import json
        import os

        with tempfile.TemporaryDirectory() as tmp:
            pasta = Path(tmp)
            (pasta / "destaques").mkdir()
            (pasta / "biblioteca.json").write_text('{"a": {"status": "lendo"}}')
            alvo = pasta / "destaques" / "livro1.json"
            alvo.write_text("[]")
            os.utime(alvo, ns=(5_000_000_000, 5_000_000_000))  # 5 s -> em=5000

            ds = nucleo.DocsSync(pasta)
            docs = {(d["tipo"], d["chave"]): d for d in ds.coletar()}
            self.assertIn(("biblioteca", "estante"), docs)
            self.assertEqual(5000, docs[("destaques", "livro1")]["em"])

            novo = {"tipo": "destaques", "chave": "livro1", "em": 9000,
                    "dados": [{"id": "x"}]}
            self.assertTrue(ds.aplicar(novo))
            self.assertEqual('[{"id": "x"}]', alvo.read_text())
            self.assertEqual(9000, ds._em(alvo))
            self.assertFalse(ds.aplicar(novo))  # mesmo em: nao reaplica
            self.assertFalse(ds.aplicar({**novo, "em": 8000}))  # antigo nao volta

            os.utime(pasta / "biblioteca.json", ns=(1_000_000_000, 1_000_000_000))
            self.assertTrue(
                ds.aplicar({"tipo": "biblioteca", "chave": "estante",
                            "em": 9000, "dados": {"b": 1}})
            )
            self.assertEqual({"b": 1}, json.loads((pasta / "biblioteca.json").read_text()))
            # tipo desconhecido e ignorado
            self.assertFalse(ds.aplicar({"tipo": "outro", "chave": "x", "em": 9999, "dados": 1}))


if __name__ == "__main__":
    unittest.main()
