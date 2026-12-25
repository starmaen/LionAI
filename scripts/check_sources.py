#!/usr/bin/env python3
"""فحص حي لخلاصات الأخبار وخوادم MCP البعيدة المعلنة في الكود. تقرير فقط، لا يُفشل البناء."""
import concurrent.futures as cf, json, re, sys, urllib.request, urllib.error

BASE = "app/src/main/java/com/lion/ai/"
UA = "Mozilla/5.0 (Linux; Android 14) LionAI-check"

def fetch(url, data=None, headers=None):
    req = urllib.request.Request(url, data=data, headers={"User-Agent": UA, **(headers or {})})
    with urllib.request.urlopen(req, timeout=25) as r:
        return r.headers, r.read(400_000).decode("utf-8", "replace")

def rpc_result(body):
    for line in body.splitlines():
        if line.startswith("data:"):
            msg = json.loads(line[5:])
            if "result" in msg or "error" in msg:
                return msg
    return json.loads(body)

def feed(item):
    name, url = item
    try:
        _, body = fetch(url)
        n = len(re.findall(r"<(item|entry)[\s>]", body))
        return ("✅" if n else "❌", "feed", name, f"{n} items")
    except Exception as e:
        return ("❌", "feed", name, str(e)[:100])

def mcp(item):
    name, url = item
    h = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream"}
    def call(method, params, i):
        msg = {"jsonrpc": "2.0", "method": method, "params": params}
        if i: msg["id"] = i
        return fetch(url, json.dumps(msg).encode(), h)
    try:
        headers, body = call("initialize", {"protocolVersion": "2025-03-26", "capabilities": {},
                             "clientInfo": {"name": "lion-check", "version": "1"}}, 1)
        rpc_result(body)
        sid = headers.get("mcp-session-id")
        if sid: h["Mcp-Session-Id"] = sid
        call("notifications/initialized", {}, None)
        tools = rpc_result(call("tools/list", {}, 2)[1])["result"]["tools"]
        return ("✅" if tools else "❌", "mcp", name, f"{len(tools)} tools")
    except urllib.error.HTTPError as e:
        return ("🔑" if e.code in (401, 403) else "❌", "mcp", name, f"HTTP {e.code}")
    except Exception as e:
        return ("❌", "mcp", name, str(e)[:100])

src = open(BASE + "web/SourceCatalog.kt", encoding="utf-8").read()
feeds = re.findall(r'Site\("([^"]+)",[^\n]*?\n?\s*"(https?://[^"]+)"\)', src)
cat = open(BASE + "tools/McpCatalog.kt", encoding="utf-8").read()
servers = re.findall(r'"([\w-]+)", "[^"]*", remote = true,\s*target = "([^"]+)"', cat)
if not feeds or not servers:
    sys.exit("parse error: no feeds or servers found")
with cf.ThreadPoolExecutor(8) as ex:
    rows = list(ex.map(feed, feeds)) + list(ex.map(mcp, servers))
for r in rows:
    print(" | ".join(r))
def probe(name, url, needle, data=None, headers=None):
    try:
        req = urllib.request.Request(url, data=data, headers={"User-Agent": "Mozilla/5.0", **(headers or {})})
        body = urllib.request.urlopen(req, timeout=20).read().decode("utf-8", "replace")
        return ("✅" if needle in body else "❌", "media", name, "ok" if needle in body else "no results")
    except Exception as e:
        return ("❌", "media", name, str(e)[:100])

rows.append(probe("itunes-arabic-song", "https://itunes.apple.com/search?media=music&entity=song&limit=3&term=%D9%81%D9%8A%D8%B1%D9%88%D8%B2", "previewUrl"))
rows.append(probe("youtube-search", "https://www.youtube.com/youtubei/v1/search?prettyPrint=false", "videoRenderer",
    data='{"context":{"client":{"clientName":"WEB","clientVersion":"2.20240701.00.00","hl":"ar"}},"query":"فيروز"}'.encode(),
    headers={"Content-Type": "application/json", "Origin": "https://www.youtube.com", "Referer": "https://www.youtube.com/"}))
bad = [f"{r[1]}:{r[2]} ({r[3]})" for r in rows if r[0] != "✅"]
print(f"::notice title=sources::ok={len(rows) - len(bad)}/{len(rows)} | " + " ; ".join(bad)[:3500])
print(f"TOTAL ok={sum(r[0]=='✅' for r in rows)} auth={sum(r[0]=='🔑' for r in rows)} fail={sum(r[0]=='❌' for r in rows)}")
