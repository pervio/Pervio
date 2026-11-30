"""FCM-only relay. Credentials never leave this server.

The registration token is a delivery capability, as with our APNs relay; there
is no Pervio account. Keep it secret. The server fixes the Firebase project and
the Android package. Callers cannot pick topics, URLs or actions. Separate
bounded rate limits keep this path from consuming APNs slots.

What a notice may carry (2026-11-27, the phone's three notification choices,
the same as the iOS app's):
  * always: the fixed sentence, as before — unless the computer sends words;
  * `thread`: which conversation or workflow it is about, so that a tap opens
    it. A random id of a fixed shape (pervio-run-<hex>, pervio-wf-<id>, …),
    never words anyone typed; checked here character by character;
  * `title` / `body`: only from a computer whose phone chose "full" — the
    project's name and the task's opening words, as Apple's road has always
    carried them. Short, and plain text.
A computer whose scripts are older sends the token alone and gets exactly
what it got before.
"""
import base64
import collections
import hashlib
import ipaddress
import json
import os
import re
import subprocess
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

PROJECT = os.environ.get("PERVIO_FCM_PROJECT", "pervio-b0351")
CREDENTIALS = os.environ.get("PERVIO_FCM_CREDENTIALS", "/etc/pervio-gateway/fcm-service-account.json")
OAUTH_URL = "https://oauth2.googleapis.com/token"
SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
TOKEN_RE = re.compile(r"[A-Za-z0-9_:-]{20,2048}\Z")
THREAD_RE = re.compile(r"pervio-[a-z]{2,16}(-[A-Za-z0-9_-]{1,64})?\Z")
TITLE_MAX = 120
BODY_MAX = 300
# Text a notification may show: no control characters but a line break.
_CONTROL = re.compile(r"[\x00-\x09\x0b-\x1f\x7f]")
_lock = threading.Lock()
_auth_lock = threading.Lock()
_access = ("", 0)
_hits = {}
_global = collections.deque()
_slots = threading.BoundedSemaphore(4)
MAX_KEYS = 10000


def ready():
    # This is configuration readiness, not a claim that delivery was verified.
    return bool(re.fullmatch(r"[a-z][a-z0-9-]{4,62}", PROJECT)) and os.path.isfile(CREDENTIALS)


def valid_token(token):
    return isinstance(token, str) and TOKEN_RE.fullmatch(token) is not None


def valid_thread(thread):
    return isinstance(thread, str) and THREAD_RE.fullmatch(thread) is not None


def valid_text(text, limit):
    return isinstance(text, str) and 0 < len(text) <= limit and _CONTROL.search(text) is None


def _b64(raw):
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def _post(url, obj, bearer=None, form=False):
    body = urllib.parse.urlencode(obj).encode() if form else json.dumps(obj).encode()
    headers = {"Content-Type": "application/x-www-form-urlencoded" if form else "application/json"}
    if bearer:
        headers["Authorization"] = "Bearer " + bearer
    req = urllib.request.Request(url, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=12) as response:
            return response.status, json.loads(response.read(65536))
    except urllib.error.HTTPError as error:
        try:
            try:
                result = json.loads(error.read(65536))
            except (ValueError, OSError):
                result = {}
            return error.code, result
        finally:
            error.close()


def access_token(scope=SCOPE):
    """Short-lived OAuth in memory. Never print credentials or upstream bodies."""
    global _access
    with _auth_lock:
        if scope == SCOPE and _access[1] > time.time() + 120:
            return _access[0]
        with open(CREDENTIALS, encoding="utf-8") as stream:
            key = json.load(stream)
        if key.get("type") != "service_account" or key.get("project_id") != PROJECT:
            raise ValueError("credential project mismatch")
        now = int(time.time())
        header = _b64(json.dumps({"alg": "RS256", "typ": "JWT", "kid": key["private_key_id"]}).encode())
        claims = _b64(json.dumps({"iss": key["client_email"], "scope": scope,
                                 "aud": OAUTH_URL, "iat": now, "exp": now + 3600}).encode())
        signing = (header + "." + claims).encode("ascii")
        # openssl needs a key file. This transient 0600 file is removed even on
        # errors, and systemd PrivateTmp isolates it from other service users.
        with tempfile.NamedTemporaryFile(mode="w", prefix="pervio-fcm-key-") as pem:
            pem.write(key["private_key"])
            pem.flush()
            proc = subprocess.run(["openssl", "dgst", "-sha256", "-sign", pem.name],
                                  input=signing, capture_output=True, timeout=5)
        if proc.returncode:
            raise ValueError("credential signing failed")
        assertion = signing.decode() + "." + _b64(proc.stdout)
        status, data = _post(OAUTH_URL, {"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
                                      "assertion": assertion}, form=True)
        if status != 200 or not isinstance(data.get("access_token"), str):
            raise ValueError("credential exchange failed")
        token = data["access_token"]
        if scope == SCOPE:
            _access = (token, now + min(int(data.get("expires_in", 3600)), 3600))
        return token


def message(token, thread="", title="", body=""):
    # The OS renders this even when the app process is not running. Without
    # title/body (every phone but one set to "full") no project name, chat
    # text, path, command or approval action passes through Google — only the
    # fixed sentence, and the thread id a tap opens.
    shown = {"channel_id": "pervio_tasks", "icon": "ic_push"}
    if not body:
        shown["body_loc_key"] = "push_status_updated"
    out = {"token": token, "notification": {"title": title or "Pervio"},
           "android": {"priority": "HIGH", "ttl": "3600s",
                       "restricted_package_name": "app.pervio", "notification": shown}}
    if body:
        out["notification"]["body"] = body
    if thread:
        out["data"] = {"thread": thread}
    return out


def send(token, validate_only=False, thread="", title="", body=""):
    status, data = _post("https://fcm.googleapis.com/v1/projects/" + PROJECT + "/messages:send",
                         {"message": message(token, thread, title, body), "validate_only": validate_only}, access_token())
    error = data.get("error") or {}
    code = error.get("status", "") if isinstance(error, dict) else ""
    for detail in error.get("details", []) if isinstance(error, dict) else []:
        if isinstance(detail, dict) and detail.get("@type", "").endswith("google.firebase.fcm.v1.FcmError"):
            code = detail.get("errorCode", code)
    # Only these safe enum values can leave the server (never an echoed token).
    safe = {"UNREGISTERED", "SENDER_ID_MISMATCH", "INVALID_ARGUMENT", "UNAUTHENTICATED",
            "PERMISSION_DENIED", "RESOURCE_EXHAUSTED", "UNAVAILABLE", "INTERNAL"}
    return status, code if code in safe else ("UPSTREAM_ERROR" if status != 200 else "")


def rate_ok(source, token, now=None):
    now = time.time() if now is None else now
    hashed = hashlib.sha256(token.encode()).hexdigest()
    with _lock:
        for key in [key for key, hits in _hits.items() if not hits or hits[-1] <= now - 3600]:
            del _hits[key]
        for key, limit in (("source:" + source, 600), ("token:" + hashed, 120)):
            hits = [stamp for stamp in _hits.get(key, []) if stamp > now - 3600]
            if len(hits) >= limit or (key not in _hits and len(_hits) >= MAX_KEYS):
                return False
            _hits[key] = hits + [now]
        while _global and _global[0] <= now - 60:
            _global.popleft()
        if len(_global) >= 120:
            return False
        _global.append(now)
        return True


def handle(handler):
    """Handle only POST /v1/fcm/push, leaving the legacy APNs route unchanged."""
    if handler.path.rstrip("/") != "/v1/fcm/push":
        return False
    handler.close_connection = True
    handler.connection.settimeout(10)
    try:
        length = int(handler.headers.get("Content-Length", "0"))
        if not 0 < length <= 4096:
            handler._json(413, {"ok": False, "error": "bad length"})
            return True
        req = json.loads(handler.rfile.read(length))
        if (not isinstance(req, dict) or "token" not in req or not set(req) <= {"token", "thread", "title", "body"}
                or not valid_token(req.get("token"))
                or ("thread" in req and not valid_thread(req["thread"]))
                or ("title" in req and not valid_text(req["title"], TITLE_MAX))
                or ("body" in req and not valid_text(req["body"], BODY_MAX))
                or ("title" in req and "body" not in req)):
            handler._json(400, {"ok": False, "error": "invalid request"})
            return True
        source = (handler.headers.get("X-Forwarded-For") or handler.client_address[0]).split(",")[-1].strip()
        try:
            address = ipaddress.ip_address(source)
            source = str(ipaddress.ip_network(str(address) + "/64", strict=False)) if address.version == 6 else str(address)
        except ValueError:
            source = "unknown"
        if not rate_ok(source, req["token"]):
            handler._json(429, {"ok": False, "error": "rate limited"})
        elif not ready():
            handler._json(503, {"ok": False, "error": "FCM not configured"})
        elif not _slots.acquire(blocking=False):
            handler._json(503, {"ok": False, "error": "relay busy"})
        else:
            try:
                status, code = send(req["token"], thread=req.get("thread", ""),
                                    title=req.get("title", ""), body=req.get("body", ""))
            finally:
                _slots.release()
            handler._json(200 if status == 200 else 502, {"ok": status == 200, "fcm": status, "errorCode": code})
    except (ValueError, TypeError, KeyError):
        handler._json(400, {"ok": False, "error": "invalid request or credentials"})
    except Exception:
        # Do not leak exception strings: libraries can include a URL or token.
        handler._json(502, {"ok": False, "error": "FCM temporarily unavailable"})
    return True
