#!/usr/bin/env bash
# Install once as root from a reviewed commit; never auto-update this privileged script.
set -Eeuo pipefail
umask 077
BASE=/opt/trenday
STATE=/var/lib/trenday-deploy
OVERRIDE=/etc/systemd/system/trenday.service.d/10-release.conf

[[ $(id -u) == 0 ]] || { echo "Run as root"; exit 1; }
cd /
exec 9>/run/lock/trenday-deploy.lock
flock -n 9 || { echo "Deployment already running"; exit 0; }

as_app() { runuser -u trenday -- "$@"; }
valid_release() { [[ $1 =~ ^releases/(bootstrap|[a-f0-9]{40})$ ]]; }
healthy() {
    local i
    for i in {1..15}; do
        if systemctl is-active --quiet trenday.service &&
           curl -fsS --max-time 3 http://127.0.0.1:8000/api/health |
           /usr/bin/python3 -c 'import json,sys; d=json.load(sys.stdin); sys.exit(not (d.get("app")=="TrenDay" and d.get("status")=="online" and d.get("database")=="connected"))' 2>/dev/null; then
            return 0
        fi
        sleep 2
    done
    return 1
}
switch_to() {
    valid_release "$1" || return 1
    as_app bash -c '
        set -eu
        cd /opt/trenday
        test -f "$1/backend/app.py"
        test -x "$1/venv/bin/python"
        tmp=$(mktemp -d .switch.XXXXXX)
        trap '\''rm -rf -- "$tmp"'\'' EXIT
        ln -s "$1" "$tmp/link"
        mv -Tf "$tmp/link" current
    ' _ "$1"
}
save_good() {
    valid_release "$1" || return 1
    printf '%s\n' "$1" > "$STATE/good.tmp"
    mv -f "$STATE/good.tmp" "$STATE/good"
}
mark_failed() { printf '%s\n' "$1" > "$STATE/failed"; }
restore_good() {
    switch_to "$1" && systemctl restart trenday.service && healthy
}
setup() {
    if [[ -e $OVERRIDE || -e $STATE/good ]]; then
        echo "Setup already exists or needs inspection; not overwriting."
        return 1
    fi
    healthy || { echo "Current smoke backend is not healthy"; return 1; }
    install -d -o root -g root -m 700 "$STATE"
    as_app bash -c '
        set -eu
        cd /opt/trenday
        test -f smoke.py
        test -x venv/bin/python
        test ! -e current && test ! -L current
        test ! -e releases/bootstrap
        mkdir -p releases/bootstrap/backend
        cp smoke.py releases/bootstrap/backend/app.py
        ln -s ../../venv releases/bootstrap/venv
    '
    switch_to releases/bootstrap
    install -d -o root -g root -m 755 "$(dirname "$OVERRIDE")"
    cat > "$OVERRIDE" <<'EOF'
[Service]
WorkingDirectory=/opt/trenday/current
ExecStart=
ExecStart=/opt/trenday/current/venv/bin/python -m uvicorn backend.app:app --host 127.0.0.1 --port 8000
EOF
    systemctl daemon-reload
    if ! systemctl restart trenday.service || ! healthy; then
        rm -f "$OVERRIDE"
        systemctl daemon-reload
        systemctl restart trenday.service
        healthy || echo "Original smoke backend health check failed"
        echo "Setup failed; restored original unit. Inspect before retrying."
        return 1
    fi
    save_good releases/bootstrap
    cat > /etc/systemd/system/trenday-deploy.service <<'EOF'
[Unit]
Description=TrenDay verified release deployment
Wants=network-online.target
After=network-online.target postgresql.service

[Service]
Type=oneshot
ExecStart=/usr/local/sbin/trenday-deploy deploy
TimeoutStartSec=15min
EOF
    cat > /etc/systemd/system/trenday-deploy.timer <<'EOF'
[Unit]
Description=Check for verified TrenDay releases

[Timer]
OnBootSec=2min
OnUnitInactiveSec=1min
AccuracySec=10s
Unit=trenday-deploy.service

[Install]
WantedBy=timers.target
EOF
    systemctl daemon-reload
    echo "DEPLOY SETUP OK (timer not enabled yet)"
}
deploy() {
    local good current sha previous_failed
    [[ -f $STATE/good && -f $OVERRIDE ]] || { echo "Setup required"; return 1; }
    good=$(cat "$STATE/good")
    valid_release "$good" || { echo "Invalid last-good state"; return 1; }
    current=$(as_app readlink "$BASE/current" || true)
    if [[ $current != "$good" ]]; then
        echo "Recovering last good release before update"
        restore_good "$good" || { echo "Recovery failed"; return 1; }
    fi
    as_app git -C "$BASE/repository" fetch --no-tags origin refs/heads/deployment:refs/remotes/origin/deployment
    sha=$(as_app git -C "$BASE/repository" rev-parse --verify 'refs/remotes/origin/deployment^{commit}')
    [[ $sha =~ ^[a-f0-9]{40}$ ]] || { echo "Invalid commit"; return 1; }
    if [[ $good == "releases/$sha" ]]; then
        echo "Already deployed $sha"
        return 0
    fi
    if [[ $good != releases/bootstrap ]]; then
        as_app git -C "$BASE/repository" merge-base --is-ancestor "${good#releases/}" "$sha" ||
            { echo "Non-fast-forward release refused"; return 1; }
    fi
    previous_failed=$(cat "$STATE/failed" 2>/dev/null || true)
    if [[ $previous_failed == "$sha" ]]; then
        echo "Previously failed release $sha; waiting for a different verified commit"
        return 0
    fi
    if ! as_app bash -c '
        set -euo pipefail
        base=/opt/trenday
        sha=$1
        final="$base/releases/$sha"
        if [[ -f "$final/.ready" && -x "$final/venv/bin/python" ]]; then exit 0; fi
        if [[ -e "$final" || -L "$final" ]]; then
            echo "Incomplete release directory exists; inspect before retrying"
            exit 1
        fi
        mkdir -m 750 "$final"
        trap '\''rm -rf -- "$final"'\'' EXIT
        git -C "$base/repository" archive "$sha" | tar -xf - -C "$final"
        test -f "$final/backend/app.py"
        python3 -m venv "$final/venv"
        "$final/venv/bin/python" -m pip install --disable-pip-version-check -r "$final/requirements.txt"
        "$final/venv/bin/python" -m compileall -q "$final/backend"
        touch "$final/.ready"
        trap - EXIT
    ' _ "$sha"; then
        mark_failed "$sha"
        echo "Release preparation failed; current backend untouched"
        return 1
    fi
    if switch_to "releases/$sha" && systemctl restart trenday.service && healthy; then
        save_good "releases/$sha"
        rm -f "$STATE/failed"
        echo "DEPLOY OK $sha"
    else
        mark_failed "$sha"
        echo "New release failed; restoring $good"
        if restore_good "$good"; then
            echo "ROLLBACK OK $good"
        else
            echo "ROLLBACK FAILED — inspect trenday.service"
        fi
        return 1
    fi
}
case "${1:-}" in
    setup) setup ;;
    deploy) deploy ;;
    *) echo "Usage: trenday-deploy {setup|deploy}"; exit 2 ;;
esac
