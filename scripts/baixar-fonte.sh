#!/usr/bin/env bash
# Baixa a fonte Plus Jakarta Sans (licença OFL) para app/src/main/res/font/ e
# confere o SHA-256. Roda igual no CI (.github/workflows/build.yml) e na sua
# máquina:
#
#   bash scripts/baixar-fonte.sh
#
# Por que existe: o app referencia R.font.plus_jakarta_sans, mas o arquivo .ttf
# é binário e não fica no repositório. Sem ele o build falha com
# "Unresolved reference: plus_jakarta_sans".
#
# Idempotente: se a fonte já está lá e o SHA-256 confere, não baixa de novo.
#
# Variáveis opcionais (usadas nos testes do script): FONT_URL, FONT_SHA256, FONT_DEST.
#
# Se o SHA-256 deixar de conferir, a fonte foi atualizada no repositório
# google/fonts: confira o arquivo novo e troque FONT_SHA256_PADRAO abaixo.

set -euo pipefail

FONT_URL_PADRAO='https://github.com/google/fonts/raw/main/ofl/plusjakartasans/PlusJakartaSans%5Bwght%5D.ttf'
FONT_SHA256_PADRAO='89b3fb38aa0d275d7a731d0d817a4f1622b316b4d7fbdedcf02ee9099ff68bc8'

url="${FONT_URL:-$FONT_URL_PADRAO}"
esperado="${FONT_SHA256:-$FONT_SHA256_PADRAO}"
raiz="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
destino="${FONT_DEST:-$raiz/app/src/main/res/font/plus_jakarta_sans.ttf}"

sha256_de() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | cut -d' ' -f1
  else
    shasum -a 256 "$1" | cut -d' ' -f1
  fi
}

if [ -f "$destino" ] && [ "$(sha256_de "$destino")" = "$esperado" ]; then
  echo "Fonte já está em $destino (SHA-256 confere)."
  exit 0
fi

mkdir -p "$(dirname "$destino")"
tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT

echo "Baixando a fonte Plus Jakarta Sans..."
# -f: erro HTTP (404 etc.) derruba o script, em vez de gravar a página de erro como se fosse a fonte.
curl -fsSL --retry 3 --retry-delay 2 -o "$tmp" "$url"

obtido="$(sha256_de "$tmp")"
if [ "$obtido" != "$esperado" ]; then
  {
    echo "ERRO: o SHA-256 da fonte baixada não confere."
    echo "  esperado: $esperado"
    echo "  obtido:   $obtido"
    echo "A fonte pode ter sido atualizada no repositório google/fonts."
    echo "Confira o arquivo e atualize FONT_SHA256_PADRAO em scripts/baixar-fonte.sh."
  } >&2
  exit 1
fi

mv "$tmp" "$destino"
echo "Fonte salva em $destino"
