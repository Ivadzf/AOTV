#!/usr/bin/env python3
"""Atualiza o updates.json com o APK da release publicada (roda no Actions).

Uso: python3 scripts/atualizar-feed.py <tag>

Por que existe: o feed updates.json precisa ser reescrito a cada release
(versão, changelog e, por asset, url + sha256 + size). Sem isso ele fica
desatualizado e o atualizador do app cai para a API de releases do GitHub,
que NÃO devolve sha256 — aí o download confere só o tamanho. Este script
faz o mesmo trabalho que era feito à mão, direto da release publicada:

- Baixa cada asset .apk da release (API do GitHub, token do Actions em
  GH_TOKEN) em streaming e calcula SHA-256 + tamanho de verdade.
- Mapeia a ABI pelo nome do arquivo (arm64-v8a / armeabi-v7a; sem os dois,
  o asset é o universal).
- version/versionCode vêm do app/build.gradle.kts DA TAG (2º argumento;
  padrão: app/build.gradle.kts) — a fonte da verdade é o build que gerou o
  APK da release, NÃO a main atual (que pode já estar adiante da tag).
- `latest` só é trocado quando a tag publicada for >= ao `latest` atual;
  a entrada da tag em `versions` é sempre substituída (ou inserida no topo).
- Sem asset .apk na release, o feed NÃO muda (erro, sem meia atualização).
"""

import hashlib
import json
import os
import re
import sys
import urllib.request

REPO = "Ivadzf/AOTV"
FEED = "updates.json"
GRADLE = "app/build.gradle.kts"
ABIS = ("arm64-v8a", "armeabi-v7a")


def gh_get(url, timeout):
    req = urllib.request.Request(url, headers={
        "Authorization": f"Bearer {os.environ['GH_TOKEN']}",
        "Accept": "application/vnd.github+json",
        "User-Agent": "aotv-feed",
    })
    return urllib.request.urlopen(req, timeout=timeout)


def gh_json(url):
    with gh_get(url, 120) as r:
        return json.loads(r.read())


def sha256_e_tamanho(url):
    digest = hashlib.sha256()
    size = 0
    with gh_get(url, 1800) as r:
        while True:
            chunk = r.read(1 << 20)
            if not chunk:
                break
            digest.update(chunk)
            size += len(chunk)
    return digest.hexdigest(), size


def abi_do_asset(nome):
    for abi in ABIS:
        if abi in nome:
            return abi
    return "universal"


def versao_do_gradle(caminho_gradle):
    text = open(caminho_gradle, encoding="utf-8").read()
    code = re.search(r"versionCode\s*=\s*(\d+)", text)
    name = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    if not code or not name:
        sys.exit(f"versionCode/versionName não achados em {GRADLE}")
    return name.group(1), int(code.group(1))


def versao_da_tag(tag):
    clean = tag.strip().lstrip("vV").split("-")[0].split("+")[0].strip()
    nums = [int(p) for p in clean.split(".") if p.isdigit()]
    while len(nums) < 3:
        nums.append(0)
    return tuple(nums[:3])


def entrada_da_release(tag, body, published_at, assets, caminho_gradle):
    version, version_code = versao_do_gradle(caminho_gradle)
    by_abi = {}
    for a in assets:
        if not a["name"].lower().endswith(".apk"):
            continue
        digest, size = sha256_e_tamanho(a["url"])
        by_abi[abi_do_asset(a["name"])] = {
            "sha256": digest,
            "size": size,
            "url": a["url"],
        }
    if not by_abi:
        sys.exit(f"A release {tag} não tem asset .apk — o feed não muda.")
    return {
        "assets": by_abi,
        "changelog": body or "",
        "published_at": published_at,
        "tag": tag,
        "version": version,
        "versionCode": version_code,
    }


def main():
    if len(sys.argv) not in (2, 3):
        sys.exit("uso: atualizar-feed.py <tag> [caminho/app/build.gradle.kts]")
    tag = sys.argv[1]
    caminho_gradle = sys.argv[2] if len(sys.argv) == 3 else GRADLE
    release = gh_json(f"https://api.github.com/repos/{REPO}/releases/tags/{tag}")
    assets = [
        {"name": a["name"], "url": a["browser_download_url"]}
        for a in release.get("assets", [])
    ]
    nova = entrada_da_release(tag, release.get("body", ""), release.get("published_at", ""), assets, caminho_gradle)

    with open(FEED, encoding="utf-8") as f:
        feed = json.load(f)

    atual = feed.get("latest", {}).get("tag", "")
    if atual and versao_da_tag(tag) < versao_da_tag(atual):
        print(f"{tag} é mais antiga que {atual}: `latest` fica como está.")
    else:
        feed["latest"] = nova

    versions = [v for v in feed.get("versions", []) if v.get("tag") != tag]
    versions.insert(0, nova)
    feed["versions"] = versions

    with open(FEED, "w", encoding="utf-8") as f:
        json.dump(feed, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print(f"updates.json atualizado: {tag} ({', '.join(nova['assets'])}).")


if __name__ == "__main__":
    main()
