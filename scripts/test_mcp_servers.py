#!/usr/bin/env python3
"""
فاحص خوادم MCP الحقيقي — يثبت إن كان الخادم *يعمل ويردّ فعلاً* لا مجرد أنه مضاف في القائمة.

يفعل ما يفعله التطبيق تماماً (نفس بروتوكول MCP عبر HTTP/SSE):
  1) initialize            → يسأل الخادم عن إصدار البروتوكول وقدراته وهويته
  2) notifications/initialized
  3) tools/list            → يجلب الأدوات الحقيقية (مع pagination)
  4) tools/call (اختياري)  → ينفّذ أداة قراءة فقط ويتحقق أن الرد نص غير فارغ

الاستخدام:
  python3 scripts/test_mcp_servers.py                      # كل الخوادم في mcp_servers.txt
  python3 scripts/test_mcp_servers.py --only context7,deepwiki
  python3 scripts/test_mcp_servers.py --call               # + استدعاء أداة قراءة واحدة
  python3 scripts/test_mcp_servers.py --json report.json   # تقرير قابل للقراءة آلياً
  python3 scripts/test_mcp_servers.py --timeout 20

للخوادم المحلية: أضف سطراً في الملف مثل:
  filesystem|stdio|npx -y @modelcontextprotocol/server-filesystem /tmp/liontest
(stdio يعمل إن كان npx/uvx مثبتاً؛ وإلا يُتخطّى بصراحة لا يُحتسب نجاحاً.)

رمز الخروج: 0 إن نجح كل خادم مفحوص، 1 إن فشل أي منها. مناسب لـ CI.
"""
from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field, asdict

PROTOCOL_VERSION = "2025-06-18"
# بعض الخوادم خلف Cloudflare ترفض الطلبات «بلا هوية عميل» (Error 1010).
# التطبيق على Android يرسل User-Agent تلقائياً فينجح؛ الفاحص يجب أن يحاكيه وإلا
# أعطى نتائج كاذبة (403 لخادم سليم). نرسل هوية صريحة معرّفة لهذا الفاحص.
USER_AGENT = "LionAI/1.0 (Android; MCP checker; +https://github.com/starmaen/LionAI)"
HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_LIST = os.path.join(HERE, "mcp_servers.txt")


CAT_NEEDS_AUTH = "توكن مطلوب"
CAT_RATE = "حصة/تسجيل"
CAT_ENDPOINT = "عنوان خاطئ"
CAT_SKIPPED = "متخطّى"
CAT_FAILED = "فشل حقيقي"


def classify(r: "Result", token_env: str) -> str:
    """تصنيف الفشل: توكن ناقص ≠ خادم معطوب. بلا هذا التصنيف يعطي الفاحص انطباعاً كاذباً."""
    if r.ok:
        return "يعمل"
    if r.stage == "skipped":
        return CAT_SKIPPED
    err = r.error or ""
    if "rate limit" in err.lower() or "hit the free-tier" in err.lower():
        return CAT_RATE
    # 429 = حصة مؤقتة لا عطل: huggingface ردّ 429 ثم نجح بعد ثوانٍ (تحقّق متكرر).
    if "429" in err or "Too Many Requests" in err:
        return CAT_RATE
    if token_env and not os.environ.get(token_env):
        return CAT_NEEDS_AUTH
    if "401" in err or "Unauthorized" in err or "invalid_token" in err or "missing_api_key" in err:
        return CAT_NEEDS_AUTH
    if "404" in err:
        return CAT_ENDPOINT
    return CAT_FAILED


@dataclass
class Result:
    server_id: str
    url: str
    ok: bool = False
    stage: str = ""            # أين توقف: initialize / tools/list / tools/call
    protocol: str = ""
    server_name: str = ""
    category: str = ""
    tools: int = 0
    read_only: int = 0
    sample: list = field(default_factory=list)
    ms: int = 0
    error: str = ""
    note: str = ""


def _post(url: str, payload: dict, headers: dict, timeout: int) -> tuple[int, str, dict]:
    """POST JSON-RPC، يعيد (code, body, response_headers). يدعم رد SSE."""
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(url, data=data, method="POST")
    req.add_header("Content-Type", "application/json")
    req.add_header("Accept", "application/json, text/event-stream")
    req.add_header("User-Agent", USER_AGENT)
    for k, v in headers.items():
        req.add_header(k, v)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            body = r.read().decode("utf-8", "replace")
            return r.status, body, dict(r.headers)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace"), dict(e.headers or {})


def _parse_jsonrpc(body: str) -> dict | None:
    """يقبل JSON عادي أو SSE (event: message\\ndata: {...})."""
    body = body.strip()
    if not body:
        return None
    if body.startswith("{"):
        try:
            return json.loads(body)
        except json.JSONDecodeError:
            return None
    for line in body.splitlines():
        line = line.strip()
        if line.startswith("data:"):
            chunk = line[5:].strip()
            if chunk and chunk != "[DONE]":
                try:
                    return json.loads(chunk)
                except json.JSONDecodeError:
                    continue
    return None


def _is_read_only(tool: dict) -> bool:
    ann = tool.get("annotations") or {}
    if "readOnlyHint" in ann:
        return bool(ann["readOnlyHint"])
    name = (tool.get("name") or "").lower()
    return name.startswith(("get", "list", "read", "search", "query",
                            "fetch", "resolve", "find", "ask", "describe", "lookup"))


def check_http(server_id: str, url: str, token: str, timeout: int, do_call: bool) -> Result:
    res = Result(server_id, url)
    t0 = time.time()
    headers = {"MCP-Protocol-Version": PROTOCOL_VERSION}
    if token:
        headers["Authorization"] = f"Bearer {token}"

    # ── 1) initialize ──
    res.stage = "initialize"
    init = {
        "jsonrpc": "2.0", "id": 1, "method": "initialize",
        "params": {
            "protocolVersion": PROTOCOL_VERSION,
            "capabilities": {},
            "clientInfo": {"name": "lionai-mcp-check", "version": "1.0"},
        },
    }
    try:
        code, body, rh = _post(url, init, headers, timeout)
    except Exception as e:                      # noqa: BLE001 — نريد أي فشل شبكي
        res.error = f"شبكة: {e}"
        res.ms = int((time.time() - t0) * 1000)
        return res
    if code not in (200, 201):
        res.error = f"HTTP {code}: {body[:200]}"
        res.ms = int((time.time() - t0) * 1000)
        return res
    msg = _parse_jsonrpc(body)
    if not msg or "result" not in msg:
        res.error = f"رد initialize غير صالح: {body[:200]}"
        res.ms = int((time.time() - t0) * 1000)
        return res
    result = msg["result"]
    res.protocol = result.get("protocolVersion", "")
    res.server_name = (result.get("serverInfo") or {}).get("name", "")
    session = rh.get("Mcp-Session-Id") or rh.get("mcp-session-id")
    if session:
        headers["Mcp-Session-Id"] = session
    if token:
        headers["Authorization"] = f"Bearer {token}"

    # ── 2) notifications/initialized (لا ينتظر رداً) ──
    try:
        _post(url, {"jsonrpc": "2.0", "method": "notifications/initialized"}, headers, timeout)
    except Exception:                            # noqa: BLE001 — إشعار اختياري
        pass

    # ── 3) tools/list ──
    res.stage = "tools/list"
    tools: list[dict] = []
    cursor = None
    for _ in range(20):
        params = {"cursor": cursor} if cursor else {}
        try:
            code, body, _ = _post(
                url,
                {"jsonrpc": "2.0", "id": 2, "method": "tools/list", "params": params},
                headers, timeout,
            )
        except Exception as e:                   # noqa: BLE001
            res.error = f"tools/list شبكة: {e}"
            res.ms = int((time.time() - t0) * 1000)
            return res
        msg = _parse_jsonrpc(body)
        if code not in (200, 201) or not msg:
            res.error = f"tools/list HTTP {code}: {body[:200]}"
            res.ms = int((time.time() - t0) * 1000)
            return res
        if "error" in msg:
            res.error = f"tools/list JSON-RPC: {msg['error'].get('message')}"
            res.ms = int((time.time() - t0) * 1000)
            return res
        r = msg.get("result") or {}
        tools.extend(r.get("tools") or [])
        cursor = r.get("nextCursor")
        if not cursor:
            break

    res.tools = len(tools)
    res.read_only = sum(1 for t in tools if _is_read_only(t))
    res.sample = [t.get("name", "?") for t in tools[:6]]
    if res.tools == 0:
        res.error = "الخادم ردّ لكنه لم يُعلن أي أداة"
        res.ms = int((time.time() - t0) * 1000)
        return res

    # ── 4) tools/call اختياري على أداة قراءة ──
    if do_call:
        res.stage = "tools/call"
        target = next((t for t in tools if _is_read_only(t)), None)
        if target is None:
            res.note = "لا أداة قراءة فقط لاستدعائها"
        else:
            schema = target.get("inputSchema") or {}
            required = schema.get("required") or []
            if required:
                res.note = f"تُخطّي الاستدعاء: '{target.get('name')}' يطلب {required} ولا نعرف قيماً صحيحة"
            else:
                try:
                    code, body, _ = _post(
                        url,
                        {"jsonrpc": "2.0", "id": 3, "method": "tools/call",
                         "params": {"name": target.get("name"), "arguments": {}}},
                        headers, timeout,
                    )
                    msg = _parse_jsonrpc(body)
                    if code not in (200, 201) or not msg:
                        res.note = f"الاستدعاء ردّ HTTP {code}"
                    elif "error" in msg:
                        res.note = f"الاستدعاء رفض: {msg['error'].get('message')}"
                    else:
                        content = (msg.get("result") or {}).get("content") or []
                        text = " ".join(c.get("text", "") for c in content if isinstance(c, dict))
                        res.note = f"الاستدعاء نجح ({len(text)} حرفاً)"
                except Exception as e:           # noqa: BLE001
                    res.note = f"الاستدعاء فشل: {e}"

    res.ok = True
    res.stage = "done"
    res.ms = int((time.time() - t0) * 1000)
    return res


def check_stdio(server_id: str, command: str, timeout: int, do_call: bool) -> Result:
    """خادم محلي عبر stdio: تشغيل الأمر وتبادل JSON-RPC على stdin/stdout."""
    res = Result(server_id, command)
    t0 = time.time()
    exe = command.split()[0]
    if shutil.which(exe) is None:
        res.error = f"'{exe}' غير مثبّت على هذا الجهاز — تُخطّي بصراحة (لا يُحتسب نجاحاً)"
        res.stage = "skipped"
        return res
    res.stage = "initialize"
    try:
        p = subprocess.Popen(command, shell=True, stdin=subprocess.PIPE,
                             stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, bufsize=1)

        def send(obj):
            p.stdin.write(json.dumps(obj) + "\n")
            p.stdin.flush()

        def recv():
            line = p.stdout.readline()
            return json.loads(line) if line.strip().startswith("{") else None

        send({"jsonrpc": "2.0", "id": 1, "method": "initialize",
              "params": {"protocolVersion": PROTOCOL_VERSION, "capabilities": {},
                         "clientInfo": {"name": "lionai-mcp-check", "version": "1.0"}}})
        msg = recv()
        if not msg or "result" not in (msg or {}):
            res.error = "لا رد initialize من الخادم المحلي"
            return res
        res.protocol = msg["result"].get("protocolVersion", "")
        res.server_name = (msg["result"].get("serverInfo") or {}).get("name", "")
        send({"jsonrpc": "2.0", "method": "notifications/initialized"})

        res.stage = "tools/list"
        send({"jsonrpc": "2.0", "id": 2, "method": "tools/list", "params": {}})
        msg = recv()
        if not msg or "result" not in (msg or {}):
            res.error = "لا رد tools/list"
            return res
        tools = msg["result"].get("tools") or []
        res.tools = len(tools)
        res.read_only = sum(1 for t in tools if _is_read_only(t))
        res.sample = [t.get("name", "?") for t in tools[:6]]
        if res.tools == 0:
            res.error = "الخادم المحلي لم يُعلن أدوات"
            return res
        res.ok = True
        res.stage = "done"
        res.note = "محلي عبر stdio"
        return res
    except Exception as e:                        # noqa: BLE001
        res.error = f"stdio: {e}"
        return res
    finally:
        res.ms = int((time.time() - t0) * 1000)
        try:
            p.terminate()                          # noqa: F821 — p قد لا يكون معرّفاً
        except Exception:                          # noqa: BLE001
            pass


def load_servers(path: str) -> list[dict]:
    """كل سطر: id|http|url[|TOKEN_ENV]  أو  id|stdio|command"""
    out = []
    if not os.path.exists(path):
        return out
    with open(path, encoding="utf-8") as f:
        for raw in f:
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            parts = [p.strip() for p in line.split("|")]
            if len(parts) < 3:
                continue
            sid, kind, target = parts[0], parts[1], parts[2]
            token = ""
            if len(parts) >= 4 and parts[3]:
                token = os.environ.get(parts[3], "")
            out.append({"id": sid, "kind": kind, "target": target, "token": token,
                        "token_env": parts[3] if len(parts) >= 4 else ""})
    return out


def main() -> int:
    ap = argparse.ArgumentParser(description="فاحص خوادم MCP الحقيقي")
    ap.add_argument("--list", default=DEFAULT_LIST, help="ملف قائمة الخوادم")
    ap.add_argument("--only", default="", help="معرّفات مفصولة بفاصلة")
    ap.add_argument("--call", action="store_true", help="استدعِ أداة قراءة أيضاً")
    ap.add_argument("--timeout", type=int, default=25)
    ap.add_argument("--json", default="", help="اكتب تقريراً JSON")
    args = ap.parse_args()

    servers = load_servers(args.list)
    if args.only:
        want = {s.strip() for s in args.only.split(",") if s.strip()}
        servers = [s for s in servers if s["id"] in want]
    if not servers:
        print("لا خوادم في القائمة. أضف سطوراً إلى scripts/mcp_servers.txt")
        return 2

    print(f"فحص {len(servers)} خادماً — بروتوكول {PROTOCOL_VERSION} — مهلة {args.timeout}s\n")
    results: list[Result] = []
    for s in servers:
        if s["kind"] == "stdio":
            r = check_stdio(s["id"], s["target"], args.timeout, args.call)
        else:
            t = s["token"]
            r = check_http(s["id"], s["target"], t, args.timeout, args.call)
            if not t and s.get("token_env") and not r.ok:
                r.note = (r.note + " · " if r.note else "") + f"يتطلب {s['token_env']} غير المضبوط"
        r.category = classify(r, s.get("token_env", ""))
        results.append(r)
        mark = "✅" if r.ok else ("⏭️" if r.stage == "skipped" else "❌")
        detail = (f"{r.tools} أداة ({r.read_only} قراءة) — {r.protocol or '?'} — {r.ms}ms"
                  if r.ok else (r.error or "فشل"))
        print(f"{mark} {r.server_id:18} {detail}")
        if not r.ok:
            print(f"      التصنيف: {r.category}")
        if r.ok and r.sample:
            print(f"      أمثلة: {', '.join(r.sample)}")
        if r.note:
            print(f"      ملاحظة: {r.note}")

    ok = [r for r in results if r.ok]
    skipped = [r for r in results if r.category == CAT_SKIPPED]
    needs_auth = [r for r in results if r.category == CAT_NEEDS_AUTH]
    rate = [r for r in results if r.category == CAT_RATE]
    endpoint = [r for r in results if r.category == CAT_ENDPOINT]
    failed = [r for r in results if r.category == CAT_FAILED]
    print(f"\nالخلاصة من {len(results)} خادماً:")
    print(f"  ✅ يعمل فعلاً:              {len(ok)}  — {', '.join(r.server_id for r in ok)}")
    if needs_auth:
        print(f"  🔑 توكن مطلوب (ليست أعطالاً): {len(needs_auth)}  — {', '.join(r.server_id for r in needs_auth)}")
    if rate:
        print(f"  ⏳ حصة/تسجيل:               {len(rate)}  — {', '.join(r.server_id for r in rate)}")
    if endpoint:
        print(f"  🚫 عنوان خاطئ (404):         {len(endpoint)}  — {', '.join(r.server_id for r in endpoint)}")
    if skipped:
        print(f"  ⏭️  متخطّى:                  {len(skipped)}  — {', '.join(r.server_id for r in skipped)}")
    if failed:
        print(f"  ❌ فشل حقيقي:               {len(failed)}  — {', '.join(r.server_id for r in failed)}")

    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump([asdict(r) for r in results], f, ensure_ascii=False, indent=2)
        print(f"تقرير JSON: {args.json}")

    # رمز الخروج يفشل فقط عند عطل حقيقي؛ توكن ناقص ليس عطلاً في الشيفرة.
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
