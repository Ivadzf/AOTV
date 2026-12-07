#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Servidor de sinalização da Watch Party do AOTV (CinemaOS 18, lote 19).

Um arquivo, sem dependência: só a biblioteca padrão do Python 3. É a
"caixa de correio" que o anfitrião e os convidados usam para trocar a
oferta/resposta SDP e os candidatos ICE do WebRTC quando estão em redes
diferentes. DEPOIS da sinalização, o vídeo, o áudio e o chat são P2P
diretos entre os aparelhos (DTLS, criptografia do próprio WebRTC) — este
servidor NÃO vê mídia nenhuma, só os envelopes de sinalização.

Fala O MESMO protocolo da caixa LAN do app (PartyLanServer, ver
PartySignaling.kt), com duas diferenças:

  - POST /party/host: o anfitrião REGISTRA a sala antes da caixa existir
    (na LAN o servidor nasce junto com a sala) e recebe o segredo dele.
  - A caixa de uma sala morre depois de ROOM_TTL_S (12 h) sem atividade.

Rotas (o `code` é o código da sessão de 6 caracteres do app):

  GET  /                         → texto de apresentação (o app usa no "Testar")
  POST /party/host               → {code, hostPeerId, hostName, title, tmdbId}
                                    → {ok, secret, hostPeerId}
  GET  /party/info?code=CODE     → {ok, code, title, tmdbId, hostName,
                                    hostPeerId, peers:[{peerId, name}]}
  POST /party/signal?code=CODE   → envelope {from, to, kind, payload}
                                    header x-aotv-peer-secret (menos no 1º hello)
                                    → {ok, seq, secret}
  GET  /party/signal?code=CODE&since=N&peer=ID
        header x-aotv-peer-secret
                                 → {ok, messages:[envelope...]}

Segurança (igual à LAN): o `from` NÃO é confiado. O primeiro hello de um
peer recebe um segredo (secrets.token_hex) e TODO envio/leitura dele
precisa do header `x-aotv-peer-secret`. Sem isso, qualquer um com o código
falaria (ou leria SDP/ICE) como outro peer. Código errado → 403.

Rodar:  python3 servidor-sinalizacao.py   (porta 8095, mudável abaixo)
Docker opcional: expor a porta 8095/TCP. O endereço que vai no app é o
seu (ex.: http://192.168.1.10:8095 ou https://seu-dominio).
"""

import hmac
import json
import secrets
import threading
import time
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

# ── Configuração ─────────────────────────────────────────────────────────
PORT = 8095            # porta de escuta
MAILBOX_MAX = 500      # envelopes guardados por sala (as velhas caem fora)
ROOM_TTL_S = 12 * 3600  # sala sem atividade é apagada (12 h)
MAX_BODY = 64 * 1024   # mesmo teto da caixa LAN (SDP + ICE cabe folgado)

# Mesmo alfabeto do app (sem 0/O, 1/I/L — não confundem ao ditar).
CODE_ALPHABET = set("ABCDEFGHJKMNPQRSTUVWXYZ23456789")

# ── Estado (só memória: reiniciar o servidor apaga as salas) ─────────────
_LOCK = threading.Lock()
_ROOMS = {}  # code -> dict da sala


def _valid_code(code):
    return isinstance(code, str) and len(code) == 6 and all(c in CODE_ALPHABET for c in code)


def _room_alive(room, now):
    return now - room["lastSeen"] < ROOM_TTL_S


def _touch(room, now):
    room["lastSeen"] = now


def _sweep(now):
    # Acesso com a trava lá fora: apaga salas vencidas.
    dead = [c for c, r in _ROOMS.items() if not _room_alive(r, now)]
    for c in dead:
        _ROOMS.pop(c, None)


def _new_secret():
    return secrets.token_hex(16)


def _secret_ok(received, expected):
    if not expected or not received:
        return False
    return hmac.compare_digest(received.encode("utf-8"), expected.encode("utf-8"))


def _store(room, env):
    # Mesma semântica da LAN: hello (re)entra na lista de peers e limpa as
    # sinalizações velhas endereçadas a ele (voltou com o mesmo id, nada velho).
    stored = dict(env)
    room["nextSeq"] += 1
    stored["seq"] = room["nextSeq"]
    room["mailbox"].append(stored)
    while len(room["mailbox"]) > MAILBOX_MAX:
        room["mailbox"].popleft()
    if env.get("kind") == "hello":
        room["peers"][env["from"]] = env.get("payload", "")
        room["mailbox"] = deque(
            m for m in room["mailbox"] if not (m["to"] == env["from"] and m["seq"] < stored["seq"])
        )
    return stored


class Handler(BaseHTTPRequestHandler):
    server_version = "AotvPartySignaling/1.0"

    # ── utilitários de resposta ──────────────────────────────────────────
    def _json(self, obj, status=200):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _text(self, msg, status=200):
        body = msg.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _body(self):
        length = int(self.headers.get("Content-Length", "0") or "0")
        if length > MAX_BODY:
            return None
        raw = self.rfile.read(length) if length > 0 else b""
        try:
            return json.loads(raw.decode("utf-8")) if raw else None
        except (ValueError, UnicodeDecodeError):
            return None

    def log_message(self, fmt, *args):  # log enxuto, uma linha por pedido
        print("[%s] %s" % (time.strftime("%H:%M:%S"), fmt % args))

    # ── rotas ────────────────────────────────────────────────────────────
    def do_GET(self):
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        query = parse_qs(parsed.query)
        now = time.time()
        with _LOCK:
            _sweep(now)
        if path == "/":
            return self._text("AOTV Watch Party")
        if path == "/party/info":
            return self._party_info(query, now)
        if path == "/party/signal":
            return self._poll_signal(query, now)
        return self._text("Não encontrado.", status=404)

    def do_POST(self):
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        query = parse_qs(parsed.query)
        now = time.time()
        with _LOCK:
            _sweep(now)
        if path == "/party/host":
            return self._party_host(now)
        if path == "/party/signal":
            return self._post_signal(query, now)
        return self._text("Não encontrado.", status=404)

    # ── POST /party/host: o anfitrião registra a sala ────────────────────
    def _party_host(self, now):
        data = self._body()
        if data is None:
            return self._text("Corpo inválido ou grande demais.", status=400)
        code = data.get("code", "")
        if not _valid_code(code):
            return self._text("Código inválido.", status=403)
        host_peer_id = str(data.get("hostPeerId", "")).strip()
        if not host_peer_id:
            return self._text("hostPeerId obrigatório.", status=400)
        with _LOCK:
            room = _ROOMS.get(code)
            if room is None:
                room = {
                    "code": code,
                    "hostPeerId": host_peer_id,
                    "hostName": str(data.get("hostName", "")),
                    "title": str(data.get("title", "")),
                    "tmdbId": int(data.get("tmdbId", 0) or 0),
                    "peers": {},       # peerId -> nome (alimenta o /party/info)
                    "secrets": {},     # peerId -> segredo
                    "mailbox": deque(),
                    "nextSeq": 0,
                    "lastSeen": now,
                }
                _ROOMS[code] = room
            else:
                # Sala já registrada: só o MESMO anfitrião pode reconectar.
                # O código da sala é compartilhado com os convidados, então
                # um peer diferente NÃO pode tomar a sala re-registrando.
                if room["hostPeerId"] != host_peer_id:
                    return self._text("Sala já registrada por outro anfitrião.", status=409)
                # O anfitrião reconectou — atualiza o cartaz e renova o TTL.
                # O segredo do anfitrião NÃO muda (se mudasse, as sinalizações
                # em voo do peer antigo morriam).
                room["hostName"] = str(data.get("hostName", ""))
                room["title"] = str(data.get("title", ""))
                room["tmdbId"] = int(data.get("tmdbId", 0) or 0)
                _touch(room, now)
            secret = room["secrets"].get(host_peer_id)
            if not secret:
                secret = _new_secret()
                room["secrets"][host_peer_id] = secret
        return self._json({
            "ok": True,
            "secret": secret,
            "hostPeerId": host_peer_id,
        })

    # ── GET /party/info: o convidado confere a sala antes de entrar ──────
    def _party_info(self, query, now):
        code = (query.get("code", [""])[0] or "").strip().upper()
        if not _valid_code(code):
            return self._text("Código inválido.", status=403)
        with _LOCK:
            room = _ROOMS.get(code)
            if room is None or not _room_alive(room, now):
                _ROOMS.pop(code, None)
                return self._text("Sala não encontrada (o anfitrião abriu?).", status=404)
            _touch(room, now)
            peers = [{"peerId": pid, "name": name} for pid, name in room["peers"].items()]
            info = {
                "ok": True,
                "code": code,
                "title": room["title"],
                "tmdbId": room["tmdbId"],
                "hostName": room["hostName"],
                "hostPeerId": room["hostPeerId"],
                "peers": peers,
            }
        return self._json(info)

    # ── POST /party/signal: manda um envelope para a caixa ───────────────
    def _post_signal(self, query, now):
        code = (query.get("code", [""])[0] or "").strip().upper()
        if not _valid_code(code):
            return self._text("Código inválido.", status=403)
        data = self._body()
        if data is None:
            return self._text("Corpo inválido ou grande demais.", status=400)
        env = {
            "from": str(data.get("from", "")),
            "to": str(data.get("to", "")),
            "kind": str(data.get("kind", "")),
            "payload": str(data.get("payload", "")),
        }
        if not env["from"] or not env["kind"]:
            return self._text("Envelope inválido.", status=400)
        received_secret = self.headers.get("x-aotv-peer-secret")
        with _LOCK:
            room = _ROOMS.get(code)
            if room is None or not _room_alive(room, now):
                _ROOMS.pop(code, None)
                return self._text("Sala não encontrada.", status=404)
            _touch(room, now)
            known = room["secrets"].get(env["from"])
            if env["kind"] == "hello" and known is None:
                # Primeiro hello deste peer: registra e emite o segredo dele.
                fresh = _new_secret()
                room["secrets"][env["from"]] = fresh
                stored = _store(room, env)
                posted = (fresh, stored["seq"])
            elif _secret_ok(received_secret, known):
                stored = _store(room, env)
                posted = (known, stored["seq"])
            else:
                return self._text("Peer não autenticado.", status=403)
        return self._json({"ok": True, "seq": posted[1], "secret": posted[0]})

    # ── GET /party/signal: lê os envelopes novos (seq > since) ───────────
    def _poll_signal(self, query, now):
        code = (query.get("code", [""])[0] or "").strip().upper()
        if not _valid_code(code):
            return self._text("Código inválido.", status=403)
        try:
            since = int((query.get("since", ["0"])[0] or "0"))
        except ValueError:
            since = 0
        peer = (query.get("peer", [""])[0] or "").strip()
        received_secret = self.headers.get("x-aotv-peer-secret")
        if not peer:
            return self._text("Peer obrigatório.", status=400)
        with _LOCK:
            room = _ROOMS.get(code)
            if room is None or not _room_alive(room, now):
                _ROOMS.pop(code, None)
                return self._text("Sala não encontrada.", status=404)
            _touch(room, now)
            if not _secret_ok(received_secret, room["secrets"].get(peer)):
                return self._text("Peer não autenticado.", status=403)
            messages = [m for m in room["mailbox"] if m["seq"] > since and m["to"] in (peer, "*")]
        return self._json({"ok": True, "messages": messages})


def main():
    server = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    print("AOTV Watch Party — servidor de sinalização na porta %d" % PORT)
    print("Caixa por sala: %d envelopes · sala vence em %d h sem atividade" % (MAILBOX_MAX, ROOM_TTL_S // 3600))
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nEncerrado.")


if __name__ == "__main__":
    main()
