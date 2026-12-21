#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Testes dos helpers puros do cliente de IA do desktop."""
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from ia_spook import carregar_config, ferramenta_resultado, resposta_de_evento  # noqa: E402


class RespostaDeEventoTest(unittest.TestCase):
    def test_usa_resposta(self):
        self.assertEqual((True, "ola", "s1"), resposta_de_evento(
            {"ok": True, "resposta": "ola", "sessao_id": "s1"}))

    def test_cai_no_erro_quando_sem_resposta(self):
        self.assertEqual((False, "falhou", ""), resposta_de_evento(
            {"ok": False, "erro": "falhou"}))

    def test_textos_padrao(self):
        self.assertEqual((True, "No AI response.", ""), resposta_de_evento({"ok": True}))
        self.assertEqual((False, "The AI did not respond.", ""), resposta_de_evento({}))
        self.assertEqual((False, "The AI did not respond.", ""), resposta_de_evento(None))


class FerramentaTest(unittest.TestCase):
    def test_responde_id_e_erro(self):
        self.assertEqual(
            {"id": "f1", "resultado": {"ok": False, "erro": "Tool not available in SpookLit"}},
            ferramenta_resultado({"id": "f1", "acao": "celular_contatos"}),
        )

    def test_sem_dados(self):
        self.assertEqual(
            {"id": "", "resultado": {"ok": False, "erro": "Tool not available in SpookLit"}},
            ferramenta_resultado(None),
        )


class ConfigIaTest(unittest.TestCase):
    def test_le_url_e_token_do_arquivo(self):
        with tempfile.TemporaryDirectory() as tmp:
            caminho = Path(tmp) / "ia.json"
            caminho.write_text('{"url": "http://127.0.0.1:18080", "token": "abc"}')
            with mock.patch.dict(os.environ, {}, clear=False):
                os.environ.pop("SPOOKLIT_IA_URL", None)
                os.environ.pop("SPOOKLIT_IA_TOKEN", None)
                self.assertEqual(("http://127.0.0.1:18080", "abc"), carregar_config(caminho))

    def test_ambiente_tem_prioridade(self):
        with tempfile.TemporaryDirectory() as tmp:
            caminho = Path(tmp) / "ia.json"
            caminho.write_text('{"url": "http://arquivo", "token": "do-arquivo"}')
            with mock.patch.dict(
                os.environ,
                {"SPOOKLIT_IA_URL": "http://env", "SPOOKLIT_IA_TOKEN": "do-env"},
            ):
                self.assertEqual(("http://env", "do-env"), carregar_config(caminho))


if __name__ == "__main__":
    unittest.main()
