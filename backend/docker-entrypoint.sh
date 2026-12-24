#!/bin/sh
set -eu

if [ "${TRACEMIND_RELEASE_MAINTENANCE:-false}" = "true" ]; then
    exec java --add-modules jdk.httpserver -cp /app ReleaseMaintenanceServer
fi

SOCKET="/var/run/tailscale/tailscaled.sock"
AUTH_FILE="/tmp/tailscale-authkey"
LOG_FILE="/tmp/tailscaled.log"

if [ -z "${TS_AUTHKEY:-}" ]; then
    echo "ERROR: TS_AUTHKEY is required." >&2
    exit 1
fi

mkdir -p /var/run/tailscale
umask 077
printf '%s' "$TS_AUTHKEY" > "$AUTH_FILE"
unset TS_AUTHKEY

tailscaled \
    --tun=userspace-networking \
    --socks5-server=127.0.0.1:1055 \
    --state=mem: \
    --socket="$SOCKET" \
    >"$LOG_FILE" 2>&1 &

TAILSCALED_PID=$!

attempt=0
until [ -S "$SOCKET" ]; do
    if ! kill -0 "$TAILSCALED_PID" 2>/dev/null; then
        echo "ERROR: Tailscale daemon stopped." >&2
        cat "$LOG_FILE" >&2
        rm -f "$AUTH_FILE"
        exit 1
    fi

    attempt=$((attempt + 1))
    if [ "$attempt" -ge 30 ]; then
        echo "ERROR: Timed out waiting for Tailscale socket." >&2
        cat "$LOG_FILE" >&2
        rm -f "$AUTH_FILE"
        exit 1
    fi

    sleep 1
done

if ! tailscale --socket="$SOCKET" up \
    --auth-key="file:$AUTH_FILE" \
    --hostname=tracemind-render \
    --accept-dns=false; then
    echo "ERROR: Tailscale authentication failed." >&2
    cat "$LOG_FILE" >&2
    rm -f "$AUTH_FILE"
    exit 1
fi

rm -f "$AUTH_FILE"

if ! tailscale --socket="$SOCKET" ip -4 >/dev/null 2>&1; then
    echo "ERROR: Tailscale did not obtain an IPv4 address." >&2
    exit 1
fi

echo "Tailscale connected; SOCKS5 proxy listening on 127.0.0.1:1055."

exec java -Dserver.port="${PORT:-8080}" -jar /app/app.jar
