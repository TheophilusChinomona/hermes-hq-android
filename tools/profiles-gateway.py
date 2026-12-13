#!/usr/bin/env python3
"""Stand-in Hermes gateway for HQ Android's profile management (More > Bot Profiles).

Stdlib only, loopback only, demo data only. Modelled on hermes-agent's
hermes_cli/web_routers/profiles.py (the /api/profiles routes), hermes_cli/profiles.py
(normalize_profile_name / validate_profile_name, the error texts) and the managed-files
upload the browser Desktop uses to hand an archive to POST /api/profiles/import.

Routes (all need the session cookie except the sign-in ones):
  GET  /api/status, GET /api/auth/providers, POST /auth/password-login, GET /api/auth/me
  GET  /api/profiles                       {"profiles":[...], "unfinished_deletes":[...]}
  POST /api/profiles                       ProfileCreate -> {"ok","name","path",...}
  GET  /api/profiles/active                {"active","current"}
  POST /api/profiles/active {"name"}       {"ok","active"}
  GET  /api/profiles/<n>/setup-command     {"command"}
  PATCH /api/profiles/<n> {"new_name"}     {"ok","name","path"} (default: display_name)
  DELETE /api/profiles/<n>                 {"ok","path"}
  GET/PUT /api/profiles/<n>/soul           {"content","exists"} / {"ok"}
  PUT  /api/profiles/<n>/description       {"ok","description","description_auto":false}
  PUT  /api/profiles/<n>/model             {"ok","provider","model"}
  POST /api/profiles/<n>/describe-auto     {"ok","reason","description","description_auto"}
  POST /api/profiles/<n>/export/download   application/gzip archive (no secrets)
  POST /api/profiles/import {"archive","name"?}  {"ok","name","path","desktop"}
  GET  /api/profiles/<n>/desktop-overlay   {"exists","desktop"}
  GET  /api/files                          {"path": <upload root>}
  POST /api/files/upload-stream            multipart: path, overwrite, file -> {"path"}
  DELETE /api/files {"path","recursive"}   {"ok"}
Test controls (no auth): POST /__profiles/reset, GET /__profiles/state,
  POST /__profiles/unfinished {"name"} (a delete that did not finish).

Usage: profiles-gateway.py [--port 9786] [--credentials FILE]
"""

import argparse
import copy
import io
import json
import re
import secrets
import tarfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlparse

PROFILE_ID_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{0,63}$")
RESERVED = {"hermes", "default", "test", "tmp", "root", "sudo"}
ROOT = "/home/demo/.hermes"
UPLOAD_ROOT = "/home/demo/files"
USERNAME = "demo"
PASSWORD = "demo-password"

SEED = {
    "profiles": {
        "default": {"model": "claude-sonnet-5", "provider": "anthropic", "skill_count": 24, "has_env": True,
                    "description": "General helper", "description_auto": False, "display_name": "",
                    "soul": "# Hermes\n\nYou are Hermes, a helpful assistant.\n", "dist": None},
        "inbox-triage": {"model": "gpt-5.2-mini", "provider": "openai", "skill_count": 12, "has_env": True,
                         "description": "Sorts the example.com inbox", "description_auto": False, "display_name": "",
                         "soul": "# Inbox Triage\n\n**Mission:** Sorts my email\n", "dist": None},
        "research": {"model": "claude-opus-5", "provider": "anthropic", "skill_count": 31, "has_env": False,
                     "description": "", "description_auto": False, "display_name": "",
                     "soul": None, "dist": ("research-kit", "1.2.0", "https://example.com/research-kit.git")},
    },
    "active": "default",
    "unfinished": [],
}


class ApiError(Exception):
    def __init__(self, status, detail):
        super().__init__(detail)
        self.status = status
        self.detail = detail


def normalize(name):
    if not isinstance(name, str):
        raise ApiError(400, f"profile name must be a string, got {type(name).__name__}: {name!r}")
    stripped = name.strip()
    if not stripped:
        raise ApiError(400, "profile name cannot be empty")
    return "default" if stripped.casefold() == "default" else stripped.lower()


def suggest(name):
    candidate = re.sub(r"[^a-z0-9_-]+", "-", name.strip().lower()).strip("-_")[:64]
    return candidate if PROFILE_ID_RE.match(candidate) else "my-work"


def validate(name):
    if name == "default":
        return
    if not PROFILE_ID_RE.match(name):
        s = suggest(name)
        raise ApiError(400, f"{name!r} is not a valid profile name. Use lowercase letters, numbers, '-' or '_', "
                            f"starting with a letter or number, up to 64 characters (for example: {s}). "
                            f"Then run `hermes profile create {s}`.")
    if name in RESERVED:
        raise ApiError(400, f"Profile name {name!r} is reserved — it collides with either the Hermes installation "
                            "itself or a common system binary.  Pick a different name.")


def canon_valid(name):
    c = normalize(name)
    validate(c)
    return c


def path_of(name):
    return ROOT if name == "default" else f"{ROOT}/profiles/{name}"


class State:
    def __init__(self):
        self.lock = threading.Lock()
        self.tokens = set()
        self.reset()

    def reset(self):
        self.profiles = copy.deepcopy(SEED["profiles"])
        self.active = SEED["active"]
        self.unfinished = list(SEED["unfinished"])
        self.files = {}
        self.writes = []

    def row(self, name):
        p = self.profiles[name]
        dist = p.get("dist")
        return {
            "name": name, "path": path_of(name), "is_default": name == "default",
            "model": p["model"], "provider": p["provider"], "has_env": p["has_env"],
            "skill_count": p["skill_count"], "gateway_running": False,
            "description": p["description"], "description_auto": p["description_auto"],
            "display_name": p["display_name"], "bot_title": "", "ui_meta": {},
            "distribution_name": dist[0] if dist else None,
            "distribution_version": dist[1] if dist else None,
            "distribution_source": dist[2] if dist else None,
            "has_alias": name != "default",
        }

    def existing(self, name):
        # _resolve_profile_dir: validate as given (no normalising), then exists.
        validate(name)
        if name not in self.profiles:
            raise ApiError(404, f"Profile '{name}' does not exist.")
        return name


STATE = State()


def unfinished_message(name):
    return (f"Deletion of profile '{name}' did not finish: {path_of(name)} still holds its files. "
            f"Keep it with `hermes profile rename {name} <new-name>`, or finish deleting it with "
            f"`hermes profile delete {name}`.")


def exists_error(canon):
    if canon in STATE.unfinished:
        return ApiError(400, unfinished_message(canon))
    return ApiError(400, f"A profile named '{canon}' already exists. Switch to it with `hermes profile use {canon}`, "
                         "see all profiles with `hermes profile list`, or choose a different name.")


def build_archive(name):
    """A profile tree without its private stores (.env, auth.json are never exported)."""
    p = STATE.profiles[name]
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz") as tar:
        def add(rel, text):
            data = text.encode("utf-8")
            info = tarfile.TarInfo(f"{name}/{rel}")
            info.size = len(data)
            info.mtime = int(time.time())
            tar.addfile(info, io.BytesIO(data))
        add("config.yaml", f"model:\n  default: {p['model']}\n  provider: {p['provider']}\n")
        if p["soul"] is not None:
            add("SOUL.md", p["soul"])
        add("profile.yaml", f"description: {json.dumps(p['description'])}\n")
    return buf.getvalue()


def archive_root(data):
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tar:
        roots = {m.name.split("/", 1)[0] for m in tar.getmembers() if m.name}
        soul = None
        for m in tar.getmembers():
            if m.name.endswith("/SOUL.md") and m.isfile():
                soul = tar.extractfile(m).read().decode("utf-8")
    return roots, soul


def parse_multipart(body, boundary):
    fields, file_data = {}, None
    for part in body.split(b"--" + boundary.encode()):
        if not part or part in (b"--\r\n", b"--"):
            continue
        head, _, value = part.lstrip(b"\r\n").partition(b"\r\n\r\n")
        value = value[:-2] if value.endswith(b"\r\n") else value
        m = re.search(rb'name="([^"]+)"', head)
        if not m:
            continue
        if b"filename=" in head:
            file_data = value
        else:
            fields[m.group(1).decode()] = value.decode()
    return fields, file_data


class Handler(BaseHTTPRequestHandler):
    server_version = "HermesProfilesFixture/1"

    def log_message(self, fmt, *args):  # quiet; never prints bodies
        pass

    # ---- plumbing ----
    def send_json(self, status, obj):
        data = json.dumps(obj).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(n) if n else b""

    def json_body(self):
        raw = self.body()
        try:
            return json.loads(raw or b"{}")
        except ValueError:
            raise ApiError(422, "invalid JSON body")

    def authed(self):
        cookie = self.headers.get("Cookie") or ""
        m = re.search(r"hermes_session=([A-Za-z0-9_-]+)", cookie)
        return bool(m and m.group(1) in STATE.tokens)

    def route(self, method):
        url = urlparse(self.path)
        path = url.path
        try:
            if path == "/__profiles/reset" and method == "POST":
                with STATE.lock:
                    STATE.reset()
                return self.send_json(200, {"ok": True})
            if path == "/__profiles/state" and method == "GET":
                with STATE.lock:
                    return self.send_json(200, {"profiles": {n: {k: v for k, v in p.items()} for n, p in STATE.profiles.items()},
                                                "active": STATE.active, "unfinished": STATE.unfinished,
                                                "files": sorted(STATE.files), "writes": STATE.writes})
            if path == "/__profiles/unfinished" and method == "POST":
                with STATE.lock:
                    STATE.unfinished.append(self.json_body()["name"])
                return self.send_json(200, {"ok": True})
            if path == "/api/status":
                return self.send_json(200, {"version": "0.30.0", "release_date": "2026-12-01"})
            if path == "/api/auth/providers":
                return self.send_json(200, {"providers": [{"name": "basic", "display_name": "Password", "supports_password": True}]})
            if path == "/auth/password-login" and method == "POST":
                b = self.json_body()
                if b.get("username") != USERNAME or b.get("password") != PASSWORD:
                    return self.send_json(401, {"detail": "Invalid credentials"})
                token = secrets.token_urlsafe(24)
                STATE.tokens.add(token)
                data = json.dumps({"ok": True}).encode()
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Set-Cookie", f"hermes_session={token}; Path=/; HttpOnly; SameSite=Lax")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return
            if not self.authed():
                return self.send_json(401, {"detail": "Not authenticated"})
            if path == "/api/auth/me":
                return self.send_json(200, {"user": USERNAME, "provider": "basic"})
            with STATE.lock:
                return self.dispatch(method, path)
        except ApiError as e:
            return self.send_json(e.status, {"detail": e.detail})

    def dispatch(self, method, path):
        s = STATE
        if path == "/api/files" and method == "GET":
            return self.send_json(200, {"path": UPLOAD_ROOT})
        if path == "/api/files" and method == "DELETE":
            folder = self.json_body().get("path", "")
            for k in [k for k in s.files if k == folder or k.startswith(folder.rstrip("/") + "/")]:
                del s.files[k]
            return self.send_json(200, {"ok": True})
        if path == "/api/files/upload-stream" and method == "POST":
            ctype = self.headers.get("Content-Type", "")
            m = re.search(r"boundary=(.+)$", ctype)
            if not m:
                raise ApiError(400, "multipart body required")
            fields, data = parse_multipart(self.body(), m.group(1))
            dest = fields.get("path", "")
            if not dest.startswith(UPLOAD_ROOT + "/") or data is None:
                raise ApiError(403, "Path outside the files root")
            if dest in s.files and fields.get("overwrite") != "true":
                raise ApiError(409, "File exists")
            s.files[dest] = data
            return self.send_json(200, {"ok": True, "path": dest, "size": len(data)})

        if path == "/api/profiles" and method == "GET":
            return self.send_json(200, {"profiles": [s.row(n) for n in s.profiles],
                                        "unfinished_deletes": [{"name": n, "path": path_of(n), "message": unfinished_message(n)}
                                                               for n in s.unfinished]})
        if path == "/api/profiles" and method == "POST":
            return self.create(self.json_body())
        if path == "/api/profiles/active" and method == "GET":
            return self.send_json(200, {"active": s.active, "current": "default"})
        if path == "/api/profiles/active" and method == "POST":
            canon = canon_valid(self.json_body().get("name", ""))
            if canon != "default" and canon not in s.profiles:
                raise ApiError(404, f"Profile '{canon}' does not exist. Create it with: hermes profile create {canon}")
            s.active = canon
            s.writes.append(f"POST /api/profiles/active {canon}")
            return self.send_json(200, {"ok": True, "active": canon})
        if path == "/api/profiles/import" and method == "POST":
            return self.import_profile(self.json_body())

        m = re.match(r"^/api/profiles/([^/]+)(/.*)?$", path)
        if not m:
            raise ApiError(404, "Not Found")
        name, rest = unquote(m.group(1)), m.group(2) or ""
        if rest == "" and method == "PATCH":
            return self.rename(name, self.json_body().get("new_name", ""))
        if rest == "" and method == "DELETE":
            canon = normalize(name)
            if canon == "default":
                raise ApiError(400, "Cannot delete the default profile (~/.hermes).\nTo remove everything, use: hermes uninstall")
            canon = canon_valid(canon)
            if canon not in s.profiles:
                raise ApiError(404, f"No profile named '{canon}'. See your profiles with: hermes profile list")
            del s.profiles[canon]
            if s.active == canon:
                s.active = "default"
            s.writes.append(f"DELETE /api/profiles/{canon}")
            return self.send_json(200, {"ok": True, "path": path_of(canon)})
        if rest == "/setup-command" and method == "GET":
            s.existing(name)
            return self.send_json(200, {"command": "hermes setup" if name == "default" else f"{name} setup"})
        if rest == "/soul" and method == "GET":
            p = s.profiles[s.existing(name)]
            return self.send_json(200, {"content": p["soul"] or "", "exists": p["soul"] is not None})
        if rest == "/soul" and method == "PUT":
            p = s.profiles[s.existing(name)]
            p["soul"] = self.json_body().get("content", "")
            s.writes.append(f"PUT /api/profiles/{name}/soul")
            return self.send_json(200, {"ok": True})
        if rest == "/description" and method == "PUT":
            p = s.profiles[s.existing(name)]
            text = (self.json_body().get("description") or "").strip()
            p["description"], p["description_auto"] = text, False
            return self.send_json(200, {"ok": True, "description": text, "description_auto": False})
        if rest == "/model" and method == "PUT":
            p = s.profiles[s.existing(name)]
            b = self.json_body()
            provider, model = (b.get("provider") or "").strip(), (b.get("model") or "").strip()
            if not provider or not model:
                raise ApiError(400, "provider and model are required")
            p["provider"], p["model"] = provider, model
            return self.send_json(200, {"ok": True, "provider": provider, "model": model})
        if rest == "/describe-auto" and method == "POST":
            p = s.profiles[s.existing(name)]
            overwrite = bool(self.json_body().get("overwrite"))
            if p["description"] and not p["description_auto"] and not overwrite:
                return self.send_json(200, {"ok": False, "reason": "has a user-authored description (use overwrite)",
                                            "description": p["description"], "description_auto": False})
            p["description"], p["description_auto"] = f"Helps with {name.replace('-', ' ')} work.", True
            return self.send_json(200, {"ok": True, "reason": "", "description": p["description"], "description_auto": True})
        if rest == "/export/download" and method == "POST":
            s.existing(name)
            self.json_body()
            data = build_archive(name)
            self.send_response(200)
            self.send_header("Content-Type", "application/gzip")
            self.send_header("Content-Disposition", f'attachment; filename="{name}.tar.gz"')
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
            return
        if rest == "/desktop-overlay" and method == "GET":
            s.existing(name)
            return self.send_json(200, {"exists": False, "desktop": None})
        raise ApiError(405, "Method Not Allowed")

    def create(self, b):
        s = STATE
        name = b.get("name", "")
        explicit = (b.get("clone_from") or "").strip()
        clone_all = bool(b.get("clone_all"))
        if explicit:
            clone_from = explicit
        elif clone_all:
            clone_from = "default"
        else:
            clone_from = "default" if b.get("clone_from_default") else None
        if b.get("no_skills") and (clone_from is not None or clone_all):
            raise ApiError(400, "--no-skills is mutually exclusive with --clone / --clone-from / --clone-all "
                                "(cloning explicitly copies skills from the source profile).")
        canon = canon_valid(name)
        if canon == "default":
            raise ApiError(400, "Cannot create a profile named 'default' — it is the built-in profile (~/.hermes).")
        if canon in s.profiles or canon in s.unfinished:
            raise exists_error(canon)
        if clone_from is not None:
            src_name = normalize(clone_from)
            if src_name not in s.profiles:
                raise ApiError(400, f"Source profile '{clone_from}' does not exist at {path_of(src_name)}")
            src = s.profiles[src_name]
            new = copy.deepcopy(src)
            new["display_name"] = ""
            if not clone_all:
                new["dist"] = src.get("dist")
        else:
            new = {"model": None, "provider": None, "skill_count": 0 if b.get("no_skills") else 18, "has_env": True,
                   "description": "", "description_auto": False, "display_name": "", "soul": None, "dist": None}
        if b.get("description") is not None:
            new["description"] = (b.get("description") or "").strip()
        soul = b.get("soul")
        if isinstance(soul, str) and soul.strip():
            new["soul"] = soul
        s.profiles[canon] = new
        s.writes.append(f"POST /api/profiles {canon} clone_from={clone_from} clone_all={clone_all}")
        return self.send_json(200, {"ok": True, "name": name, "path": path_of(canon), "model_set": False,
                                    "model_error": None, "mcp_written": [], "skills_disabled": [], "hub_installs": [],
                                    "soul_set": soul is not None, "warnings": []})

    def rename(self, name, new_name):
        s = STATE
        old = canon_valid(name)
        if old == "default":
            if not (new_name or "").strip():
                raise ApiError(400, "Display name cannot be empty.")
            s.profiles["default"]["display_name"] = new_name.strip()
            return self.send_json(200, {"ok": True, "name": "default", "display_name": new_name.strip(), "path": ROOT})
        new = canon_valid(new_name)
        if new == "default":
            raise ApiError(400, "Cannot rename to 'default' — it is reserved.")
        if old not in s.profiles:
            raise ApiError(404, f"No profile named '{old}'. See your profiles with: hermes profile list")
        if new in s.profiles or new in s.unfinished:
            raise exists_error(new)
        s.profiles[new] = s.profiles.pop(old)
        if s.active == old:
            s.active = new
        s.writes.append(f"PATCH /api/profiles/{old} -> {new}")
        return self.send_json(200, {"ok": True, "name": new, "path": path_of(new)})

    def import_profile(self, b):
        s = STATE
        archive = (b.get("archive") or "").strip()
        if not archive:
            raise ApiError(400, "archive path is required")
        data = s.files.get(archive)
        if data is None:
            raise ApiError(404, f"Archive not found: {archive}")
        try:
            roots, soul = archive_root(data)
        except (tarfile.TarError, OSError):
            raise ApiError(500, "not a gzip file")
        root = roots.pop() if len(roots) == 1 else None
        inferred = (b.get("name") or "").strip() or root
        if not inferred:
            raise ApiError(400, "Cannot determine profile name from archive. "
                                "Specify it explicitly: hermes profile import <archive> --name <name>")
        if root is None:
            raise ApiError(400, "Profile archive must contain exactly one top-level directory.")
        canon = canon_valid(inferred)
        if canon == "default":
            raise ApiError(400, "Cannot import as 'default' — that is the built-in root profile (~/.hermes). "
                                "Specify a different name: hermes profile import <archive> --name <name>")
        if canon in s.profiles or canon in s.unfinished:
            raise exists_error(canon)
        s.profiles[canon] = {"model": None, "provider": None, "skill_count": 0, "has_env": False, "description": "",
                             "description_auto": False, "display_name": "", "soul": soul, "dist": None}
        s.writes.append(f"POST /api/profiles/import {canon}")
        return self.send_json(200, {"ok": True, "name": canon, "path": path_of(canon), "desktop": None})

    def do_GET(self):
        self.route("GET")

    def do_POST(self):
        self.route("POST")

    def do_PUT(self):
        self.route("PUT")

    def do_PATCH(self):
        self.route("PATCH")

    def do_DELETE(self):
        self.route("DELETE")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=9778)
    ap.add_argument("--credentials", help="write {url, username, password} here")
    args = ap.parse_args()
    server = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    url = f"http://127.0.0.1:{server.server_address[1]}"
    if args.credentials:
        with open(args.credentials, "w", encoding="utf-8") as f:
            json.dump({"url": url, "username": USERNAME, "password": PASSWORD}, f)
    print(f"profiles fixture on {url}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
