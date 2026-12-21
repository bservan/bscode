#!/usr/bin/env python3
"""Linux convenience entry point for the native jpackage builder."""
import platform
import runpy
from pathlib import Path
if platform.system() != "Linux":
    raise SystemExit("Use package.py on the target operating system.")
runpy.run_path(str(Path(__file__).with_name("package.py")), run_name="__main__")
