#!/usr/bin/python3
"""Prune only ready TrenDay release trees, preserving current + two backups."""
import fcntl
import os
from pathlib import Path
import pwd
import re
import shutil

SHA = re.compile(r"[0-9a-f]{40}")
BASE = Path("/opt/trenday")
LOCK = Path("/run/lock/trenday-deploy.lock")
GOOD = Path("/var/lib/trenday-deploy/good")

def prune(base, last_good):
    root = base / "releases"
    if root.resolve(strict=True) != root:
        raise RuntimeError("Unexpected release directory")
    if last_good == "releases/bootstrap":
        print("Bootstrap active; skipping cleanup")
        return
    if not re.fullmatch(r"releases/[0-9a-f]{40}", last_good):
        raise RuntimeError("Invalid last-good state")
    current = (base / "current").resolve(strict=True)
    expected = base / last_good
    if current != expected or current.parent != root or current.is_symlink():
        raise RuntimeError("Current and last-good releases disagree")
    def ready(p):
        marker = p / ".ready"
        return (SHA.fullmatch(p.name) and not p.is_symlink() and p.is_dir()
                and marker.is_file() and not marker.is_symlink())
    if not ready(current):
        raise RuntimeError("Current release not ready")
    releases = sorted((p for p in root.iterdir() if ready(p)),
                      key=lambda p: (p / ".ready").stat().st_mtime_ns, reverse=True)
    keep = {current, *[p for p in releases if p != current][:2]}
    for p in releases:
        if p not in keep:
            shutil.rmtree(p)
            print("Pruned", p.name)
    print("CLEANUP OK; retained", len(keep))

def main():
    if os.geteuid() != 0:
        raise RuntimeError("Run as root")
    with LOCK.open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            print("Deployment active; skipping cleanup")
            return
        last_good = GOOD.read_text().strip()
        app = pwd.getpwnam("trenday")
        os.initgroups(app.pw_name, app.pw_gid)
        os.setgid(app.pw_gid)
        os.setuid(app.pw_uid)
        prune(BASE, last_good)

if __name__ == "__main__":
    main()
