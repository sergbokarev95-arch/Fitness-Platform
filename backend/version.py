"""One release number shared by web, native APK and API diagnostics."""
from pathlib import Path
import re

VERSION = (Path(__file__).resolve().parent.parent / "shared/version.txt").read_text(encoding="utf-8").strip()
if not re.fullmatch(r"0\.0\.[1-9][0-9]*", VERSION):
    raise RuntimeError("Invalid TrenDay release version")
