# يُنفَّذ داخل تطبيق Termux الخارجي. المتغيرات ACTION و REPORT و ZIP_* تُضاف قبله من التطبيق.
# قاعدة بيانات ومنفذ خاصان بـ LionAI حتى لا تُمس قاعدة المستخدم.
B="$HOME/lion-artex"
PGD="$B/pgdata"
PGPORT_LION=5434
mkdir -p "$B/data"
say() { [ -n "${REPORT:-}" ] && curl -s -m 5 --data-binary "$1" "$REPORT" >/dev/null 2>&1; echo "$1"; }
die() { say "E|$1"; exit 1; }

# يقتل كل عملية اسمها name عبر مسح /proc مباشرة: Termux لا يثبّت pkill/pgrep (procps)
# افتراضياً، وكان سبب فشل الإيقاف الصامت سابقاً.
kill_by_name() {
  for p in /proc/[0-9]*; do
    [ -r "$p/comm" ] || continue
    [ "$(cat "$p/comm" 2>/dev/null)" = "$1" ] || continue
    kill "${p#/proc/}" 2>/dev/null
  done
}

kill_all() {
  [ -f "$B/artex.pid" ] && kill "$(cat "$B/artex.pid")" 2>/dev/null
  kill_by_name artex
  pg_ctl -D "$PGD" stop -m fast >/dev/null 2>&1
  kill_by_name postgres   # قاعدة من محاولة سابقة فشل إيقافها بلطف
  rm -f "$B/artex.pid"
}

if [ "$ACTION" = stop ]; then
  kill_all
  sleep 1
  if curl -s -o /dev/null -m 2 http://127.0.0.1:8787/; then
    die "ARTEX ما يزال يستجيب على 8787 (نسخة تعمل خارج Lion تماماً). نفّذ يدوياً في Termux: kill -9 \$(cat /proc/[0-9]*/stat 2>/dev/null | awk '\$2==\"(artex)\"{print \$1}')"
  fi
  command -v termux-wake-unlock >/dev/null 2>&1 && termux-wake-unlock
  say "OK|"
  exit 0
fi

if [ "$ACTION" = diag ]; then
  {
    echo "== المنفذ 8787 =="
    curl -s -o /dev/null -w 'HTTP %{http_code}\n' -m 3 http://127.0.0.1:8787/ || echo "لا يستجيب"
    echo "== عمليات artex حيّة =="
    found=0
    for p in /proc/[0-9]*; do
      [ -r "$p/comm" ] || continue
      [ "$(cat "$p/comm" 2>/dev/null)" = artex ] || continue
      found=1
      echo "pid ${p#/proc/}: $(tr '\0' ' ' <"$p/cmdline" 2>/dev/null)"
    done
    [ "$found" = 0 ] && echo "لا توجد"
    echo "== PostgreSQL =="
    pg_ctl -D "$PGD" status 2>&1
    echo "== آخر أسطر artex.log =="
    tail -n 25 "$B/artex.log" 2>/dev/null
    echo "== آخر أسطر postgresql.log =="
    tail -n 15 "$B/postgresql.log" 2>/dev/null
  } >"$B/diag.txt" 2>&1
  say "D|$(cat "$B/diag.txt")"
  exit 0
fi

command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock
# بداية نظيفة دائماً: يزيل أي نسخة قديمة/عالقة (يدوية أو من محاولة سابقة) قبل التشغيل،
# فلا يُفحص بطريق الخطأ خادم غريب يستجيب على 8787 بقاعدة بيانات غير قاعدتنا.
kill_all
sleep 1
if ! { initdb --version && unzip -v && command -v proot && command -v nmap && command -v python3 \
     && [ -f "$PREFIX/etc/resolv.conf" ]; } >/dev/null 2>&1; then
  say "P|تثبيت postgresql وnmap وpython وأدوات مساعدة داخل Termux…"
  # nmap وpython: مهامّ ARTEX الشائعة (فحص المنافذ والخدمات) تستدعيهما، وتفشل بصمت بلا شرح
  # واضح إن غابا.
  pkg install -y postgresql unzip proot resolv-conf nmap python >"$B/pkg.log" 2>&1 ||
    die "فشل تثبيت الحزم: $(tail -5 "$B/pkg.log")"
fi

if [ ! -x "$B/$ZIP_DIR/artex" ]; then
  say "P|تنزيل ARTEX…"
  curl -fsSL --retry 3 -o "$B/artex.zip" "$ZIP_URL" || die "فشل تنزيل ARTEX"
  echo "$ZIP_SHA  $B/artex.zip" | sha256sum -c - >/dev/null 2>&1 || die "بصمة ملف ARTEX غير مطابقة"
  unzip -o -q "$B/artex.zip" -d "$B" || die "فشل فك الضغط"
  chmod +x "$B/$ZIP_DIR/artex"
fi

if [ ! -s "$PGD/global/pg_control" ]; then
  say "P|تهيئة قاعدة البيانات (أول مرة)…"
  [ -d "$PGD" ] && mv "$PGD" "$PGD.broken.$$"
  initdb -D "$PGD" --no-locale --encoding=UTF8 >"$B/initdb.log" 2>&1 || die "فشل initdb: $(tail -8 "$B/initdb.log")"
fi
say "P|تشغيل PostgreSQL…"
pg_ctl -D "$PGD" status >/dev/null 2>&1 ||
  pg_ctl -D "$PGD" -o "-p $PGPORT_LION" -l "$B/postgresql.log" -w start >/dev/null 2>&1 ||
  die "فشل تشغيل PostgreSQL: $(tail -8 "$B/postgresql.log")"
psql -p $PGPORT_LION -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname='artex'" | grep -q 1 ||
  createuser -p $PGPORT_LION -s artex || die "فشل إنشاء مستخدم القاعدة"
psql -p $PGPORT_LION -d postgres -c "ALTER USER artex WITH PASSWORD 'artex123'" >/dev/null 2>&1
psql -p $PGPORT_LION -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname='artex'" | grep -q 1 ||
  createdb -p $PGPORT_LION -O artex artex || die "فشل إنشاء القاعدة"

export ARTEX_PG_HOST=127.0.0.1 ARTEX_PG_PORT=$PGPORT_LION ARTEX_PG_USER=artex ARTEX_PG_PASSWORD=artex123
export ARTEX_PG_DBNAME=artex ARTEX_PG_SSLMODE=disable ARTEX_SANDBOX=off ARTEX_ALLOW_UNISOLATED=1
export SSL_CERT_FILE="$PREFIX/etc/tls/cert.pem"
say "P|تشغيل ARTEX…"
cd "$B/$ZIP_DIR" || die "مجلد ARTEX مفقود"
# ملف Go الثابت يحتاج /etc/resolv.conf لحل أسماء المواقع.
nohup proot -b "$PREFIX/etc/resolv.conf:/etc/resolv.conf" ./artex -addr 127.0.0.1:8787 -data "$B/data" >"$B/artex.log" 2>&1 &
PID=$!
echo $PID >"$B/artex.pid"
i=0
while [ $i -lt 90 ]; do
  if curl -s -o /dev/null -m 3 http://127.0.0.1:8787/; then
    TOKEN=$(sed -n 's/.*Setup token for the \/setup page:[[:space:]]*\([^[:space:]]*\).*/\1/p' "$B/artex.log" | tail -1)
    [ -n "$TOKEN" ] && say "T|$TOKEN"
    say "OK|"
    exit 0
  fi
  kill -0 $PID 2>/dev/null || die "توقف ARTEX: $(tail -8 "$B/artex.log")"
  sleep 2
  i=$((i + 1))
done
die "لم يستجب ARTEX: $(tail -8 "$B/artex.log")"
