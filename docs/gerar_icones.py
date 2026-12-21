#!/usr/bin/env python3
"""Gera os icones redondos do SpookLit a partir do JPEG original.

Uso: python3 docs/gerar_icones.py [caminho-da-imagem]

Saida:
- docs/spooklit-icone.png         (master 1024, redondo)
- android/.../mipmap-*/ic_launcher(_round).png
- android/.../drawable-*/ic_launcher_foreground.png (adaptive icon)
- desktop/assets/spooklit.png    (512, para o atalho do desktop)
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw

RAIZ = Path(__file__).resolve().parent.parent
ORIGEM = Path(sys.argv[1]) if len(sys.argv) > 1 else RAIZ / "docs" / "icone-original.jpeg"
ANDROID_RES = RAIZ / "android" / "app" / "src" / "main" / "res"
DESKTOP_ASSETS = RAIZ / "desktop" / "assets"

# densidade -> (icone legado px, foreground adaptive px)
DENSIDADES = {
    "ldpi": (36, 81),
    "mdpi": (48, 108),
    "hdpi": (72, 162),
    "xhdpi": (96, 216),
    "xxhdpi": (144, 324),
    "xxxhdpi": (192, 432),
}

ARTE_REDONDA = 0.80   # arte ocupa 80% do circulo (nada importante e cortado)
ARTE_ADAPTIVE = 0.58  # zona segura do adaptive icon (66dp de 108dp)


def arte_escalada(base: Image.Image, fracao: float) -> Image.Image:
    lado = int(base.width * fracao)
    img = base.resize((lado, lado), Image.LANCZOS)
    fundo = Image.new("RGBA", (base.width, base.height), (0, 0, 0, 255))
    fundo.alpha_composite(img, ((base.width - lado) // 2, (base.height - lado) // 2))
    return fundo


def redondo(base: Image.Image, fracao_arte: float) -> Image.Image:
    arte = arte_escalada(base, fracao_arte)
    mascara = Image.new("L", (base.width, base.height), 0)
    ImageDraw.Draw(mascara).ellipse((0, 0, base.width - 1, base.height - 1), fill=255)
    saida = Image.new("RGBA", (base.width, base.height), (0, 0, 0, 0))
    saida.paste(arte, (0, 0), mascara)
    return saida


def foreground(base: Image.Image) -> Image.Image:
    """Arte com fundo transparente, dentro da zona segura do adaptive icon."""
    arte = arte_escalada(base, ARTE_ADAPTIVE)
    # remove o fundo preto virando alfa por luminosidade? Nao: o icone tem
    # pretos internos (contorno da arte). Entao recorta um circulo da arte.
    mascara = Image.new("L", (base.width, base.height), 0)
    raio = int(base.width * 0.46)
    c = base.width // 2
    ImageDraw.Draw(mascara).ellipse((c - raio, c - raio, c + raio, c + raio), fill=255)
    saida = Image.new("RGBA", (base.width, base.height), (0, 0, 0, 0))
    saida.paste(arte, (0, 0), mascara)
    return saida


def salvar(img: Image.Image, destino: Path, lado: int):
    destino.parent.mkdir(parents=True, exist_ok=True)
    img.resize((lado, lado), Image.LANCZOS).save(destino, optimize=True)


def main():
    base = Image.open(ORIGEM).convert("RGBA")
    icone = redondo(base, ARTE_REDONDA)
    icone.save(RAIZ / "docs" / "spooklit-icone.png")

    for densidade, (legado, adaptive) in DENSIDADES.items():
        pasta = ANDROID_RES / f"mipmap-{densidade}"
        salvar(icone, pasta / "ic_launcher.png", legado)
        salvar(icone, pasta / "ic_launcher_round.png", legado)
        salvar(foreground(base), ANDROID_RES / f"drawable-{densidade}" / "ic_launcher_foreground.png", adaptive)

    salvar(icone, DESKTOP_ASSETS / "spooklit.png", 512)
    print("icones gerados")


if __name__ == "__main__":
    main()
