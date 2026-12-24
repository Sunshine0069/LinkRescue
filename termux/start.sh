#!/data/data/com.termux/files/usr/bin/bash
set -eu
cd "$(dirname "$0")/.."
umask 077
host=${1:-0.0.0.0}
api=${2:-8000}
rtsp=${3:-8554}
export LINK_DB=${LINK_DB:-"$PWD/linkrescue.sqlite3"}
python - "$host" "$api" "$rtsp" <<'PY'
import ipaddress, sys
ipaddress.IPv4Address(sys.argv[1])
ports = set(map(int, sys.argv[2:]))
if len(ports) != 2 or not all(1024 <= p <= 65535 for p in ports):
    sys.exit("Use two different ports in 1024..65535")
PY

cleanup() {
    trap - EXIT INT TERM
    for pid in ${web:-} ${media:-}; do
        kill "$pid" 2>/dev/null || true
    done
    wait || true
    rm -f "$config"
}
config=$(mktemp "$PWD/.media.XXXXXX.yml")
trap cleanup EXIT
trap 'exit 130' INT TERM
sed "s/^rtspAddress:.*/rtspAddress: $host:$rtsp/" mediamtx/mediamtx.yml > "$config"
echo "Private network only! No login required. Ctrl+C stops both services."
mediamtx "$config" &
media=$!
LINK_DISCOVERY_HOST="$host" LINK_API="$api" LINK_MEDIA="$rtsp" \
    python -m uvicorn server.mobile:app --host "$host" --port "$api" --ws websockets-sansio &
web=$!
probe=$host
if [[ $probe == 0.0.0.0 ]]; then probe=127.0.0.1; fi
for attempt in {1..30}; do
    kill -0 "$web" 2>/dev/null && kill -0 "$media" 2>/dev/null || break
    if curl --noproxy '*' -fs --max-time 1 "http://$probe:$api/health" | grep -q '"ok":true' &&
        (exec 3<>"/dev/tcp/$probe/$rtsp") 2>/dev/null; then
        echo "LinkRescue READY  HTTP $host:$api  RTSP $host:$rtsp"
        wait -n "$web" "$media" || true
        echo "A service exited. Check messages above." >&2
        exit 1
    fi
    sleep 0.5
done
echo "Startup failed. Check ports and dependencies." >&2
exit 1
