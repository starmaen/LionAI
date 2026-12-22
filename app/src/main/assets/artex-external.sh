# يُنفَّذ داخل تطبيق Termux الخارجي. المتغيرات ACTION و REPORT و ZIP_* تُضاف قبله من التطبيق.
# قاعدة بيانات ومنفذ خاصان بـ LionAI حتى لا تُمس قاعدة المستخدم.
B="$HOME/lion-artex"
PGD="$B/pgdata"
PGPORT_LION=5434
mkdir -p "$B/data"
say() { [ -n "${REPORT:-}" ] && curl -s -m 5 --data-binary "$1" "$REPORT" >/dev/null 2>&1; echo "$1"; }
die() { say "E|$1"; exit 1; }

if [ "$ACTION" = stop ]; then
  [ -f "$B/artex.pid" ] && kill "$(cat "$B/artex.pid")" 2>/dev/null
  # يشمل أي نسخة ARTEX شُغّلت يدوياً أو بالزر السابق. -x يطابق اسم العملية فقط.
  pkill -x artex 2>/dev/null
  pg_ctl -D "$PGD" stop -m fast >/dev/null 2>&1
  rm -f "$B/artex.pid"
  command -v termux-wake-unlock >/dev/null 2>&1 && termux-wake-unlock
  exit 0
fi

command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock
if ! { initdb --version && unzip -v && command -v proot && [ -f "$PREFIX/etc/resolv.conf" ]; } >/dev/null 2>&1; then
  say "P|تثبيت postgresql و unzip و proot داخل Termux…"
  pkg install -y postgresql unzip proot resolv-conf >"$B/pkg.log" 2>&1 || die "فشل تثبيت الحزم: $(tail -5 "$B/pkg.log")"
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
