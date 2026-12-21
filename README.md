# SpookLit

Leitor de e-books cross-device do ecossistema Spook, agora **separado** do Spook.
O READER que vivia dentro do app Android do Spook e do overlay GTK foi extraído
para este projeto, com servidor próprio.

- **Android** (`android/`) - app Kotlin + Jetpack Compose
- **Desktop** (`desktop/`) - leitor GTK4
- **Servidor** (`server/`) - Flask + Socket.IO (estante, arquivos e posições)

O Spook continua funcionando sem o READER: o app Android, o overlay e o relay
tiveram a estrutura do leitor removida.

## Identidade

- Nome: **SpookLit**
- Pacote Android: `com.taylor.spooklit`
- Ícone: arte original em `docs/icone-original.jpeg`, ícones redondos
  gerados por `docs/gerar_icones.py` (mipmaps do Android, adaptive icon e
  `desktop/assets/spooklit.png`)

## Servidor

```bash
cd server
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
export SPOOKLIT_TOKEN="um-token-forte"
export SPOOKLIT_DADOS="$HOME/.spooklit/data"   # opcional
python3 spooklit_server.py                     # 0.0.0.0:5000
```

Variáveis: `SPOOKLIT_TOKEN` (ou `~/.spooklit/token.txt`), `SPOOKLIT_DADOS`,
`SPOOKLIT_HOST`, `SPOOKLIT_PORTA`.

Protocolo: o mesmo do antigo READER do Spook (ficha por livro, `bookId` =
SHA-256 do conteúdo, retomada com last-write-wins por aparelho).

Além da estante, o Hub replica documentos locais (organização da estante,
destaques/notas, estudo e vocabulário) pelos eventos `doc_listar`,
`doc_enviar`, `doc_resposta` e `doc_estado`, com LWW pela versão (mtime) de
cada arquivo. O mesmo esquema roda no Android e no desktop, então editar,
apagar ou anotar vale nos dois aparelhos.

## Android

```bash
cd android
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

No primeiro uso, informe a URL do Hub e o token (ou escolha **USAR OFFLINE**,
sem Hub). Há também campos opcionais de **IA do Spook** (URL do relay + token
dele, namespace `/ia`), usados pelo painel Estudo; sem eles o restante do app
continua funcionando normalmente.

## Desktop

```bash
cd desktop
export SPOOKLIT_HUB="http://<IP_DO_HUB>:5000"   # ou ~/.config/spooklit/hosts.json
mkdir -p ~/.spooklit && echo "<token>" > ~/.spooklit/token.txt
python3 spooklit.py
```

Requer GTK4 (PyGObject), PyMuPDF e python-socketio. Abre PDF, EPUB e TXT
(o PDF é renderizado como imagem; EPUB/TXT viram páginas de texto selecionável).

Além do leitor, o desktop tem o **núcleo sem GTK** em `desktop/nucleo.py`
(estatísticas, organização, destaques, estudo, dicionário/SRS, Markdown) e o
cliente da IA do Spook em `desktop/ia_spook.py`. Os dados locais ficam em
`~/.local/share/spooklit` (ou `SPOOKLIT_DADOS_LOCAIS`), no mesmo formato JSON do
Android.

Para usar a IA no desktop, aponte o relay do Spook em
`~/.config/spooklit/ia.json` (`{"url": "http://<IP>:<porta>", "token": "..."}`)
ou defina `SPOOKLIT_IA_URL`/`SPOOKLIT_IA_TOKEN`. Sem isso, o resto continua
funcionando.

Na interface, o chip **SETTINGS** configura Hub, token e IA (como a tela de
configuração do Android) e o botão **Aa** abre os ajustes de leitura (fonte,
tamanho, espaçamento e tema no texto; zoom e modo escuro no PDF).

## Testes

```bash
cd android && ./gradlew :app:testDebugUnitTest
cd server && PYTHONPATH=. pytest tests -q
cd desktop && python3 -m unittest discover -s tests
```

## Funcionalidades (por área)

### Básico
- [x] Importar EPUB, PDF e TXT
- [x] Ajustes de leitura: fonte, tamanho, espaçamento, tema claro/escuro/sépia
- [x] Salvar progresso e retomar de onde parou
- [x] Busca dentro do livro (TXT/EPUB no Android; PDF/TXT/EPUB no desktop)
- [x] Destaques e anotações (TXT/EPUB; nota por página no PDF)
- [x] Desktop: leitura de TXT/EPUB (o PDF já existia), sumário por capítulos e destaques de trecho com cores
- [x] Desktop: tamanho da fonte (zoom) e tema claro/escuro no texto
- [x] Busca dentro de PDF no Android (texto extraído pelo Hub com PyMuPDF)
- [x] Imagens do capítulo no leitor de EPUB (desktop)

### Hábito e motivação (Android)
- [x] Meta diária (páginas ou minutos) e sequência de dias (streak, com recorde)
- [x] Estatísticas: velocidade, tempo total, livros por mês, últimos 7 dias
- [x] Timer de sessão de leitura (só conta tempo com o app em primeiro plano)
- [x] Meta anual de livros
- [x] Lembretes personalizados (notificação local diária; reagenda no boot)
- [x] Desktop: tela de estatísticas (streak, recorde, hoje, meta, livros/ano, velocidade), edição de meta e timer de sessão
- [x] Desktop: lembretes de leitura (enquanto o app estiver aberto; notificação do sistema + aviso na estante)

### Organização (Android)
- [x] Estantes e tags personalizadas (com filtros na estante)
- [x] Status: quero ler, lendo, lido, abandonado (automático ao abrir/concluir)
- [x] Notas e avaliação por livro (0 a 5 estrelas)
- [x] Coleção de citações favoritas (copiar, compartilhar todas)
- [x] Desktop: organizar status/avaliação/notas/estantes/tags e filtrar a estante por status, estante ou tag
- [x] Desktop: coleção de citações de todos os livros (copiar ou exportar Markdown)

### Estudo e aprendizado (Android)
- [x] Dicionário online e tradução ao selecionar a palavra (dictionaryapi.dev + MyMemory, cache local)
- [ ] Dicionário offline empacotado (o cache cobre só o que já foi consultado)
- [x] Vocabulário salvo com revisão por repetição espaçada (flashcards, caixas de 10 min a 35 dias)
- [x] Exportar destaques e notas para Markdown em `Downloads/SpookLit/` (também compartilhar)
- [x] Resumo de capítulo com IA (reaproveitando a IA do Spook via relay `/ia`)
- [x] Glossário de personagens ou termos (manual e gerado por IA)
- [x] Modo de leitura com perguntas de compreensão (IA cria perguntas + ver respostas)
- [x] Desktop: painel Estudo com IA (resumo, perguntas/respostas e glossário por página, salvos por livro)
- [x] Desktop: vocabulário com revisão SRS e consulta ao dicionário; notas por página do PDF com exportação Markdown
- [ ] Levar o restante para o desktop (leitura de EPUB/TXT, destaques de trechos)

### Diferenciais técnicos
- [x] Sincronização entre dispositivos (estante, arquivos, posições, notas, metadados, estudo e vocabulário)
- [x] Funcionar 100% offline
- [x] Acessibilidade: fonte para dislexia (OpenDyslexic) e leitura guiada linha a linha
- [x] Privacidade: dados só locais (o Hub é seu, no Umbrel)

### Social (discutir depois)
- Clubes de leitura com progresso compartilhado
- Compartilhar trechos como imagem
- Recomendações com base no que você leu
- Importar da Goodreads ou StoryGraph

## Licença

MIT - veja `LICENSE`.
