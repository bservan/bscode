#!/usr/bin/env python3
"""Build a self-contained app image or native installer on its target operating system from the Maven distribution."""
import argparse
from pathlib import Path
import platform
import re
import shutil
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    system = platform.system()
    formats = {"Linux": ("deb", "rpm"), "Windows": ("msi", "exe"), "Darwin": ("dmg", "pkg")}
    if system not in formats:
        parser.error("Unsupported operating system: " + system)
    parser.add_argument("--type", choices=("app-image",) + formats[system], default=formats[system][0])
    parser.add_argument("--version", default="0.1.0", help="Numeric release version for jpackage")
    parser.add_argument("--input", type=Path, default=Path(__file__).resolve().parents[1] / "bscode-dist/target/bscode")
    parser.add_argument("--dest", type=Path, default=Path(__file__).resolve().parents[1] / "bscode-dist/target/installers")
    args = parser.parse_args()
    if not re.fullmatch(r"[0-9]+(?:\.[0-9]+){0,2}", args.version):
        parser.error("Use a numeric version such as 0.1.0")
    tools = ["jpackage"] + ({"deb": ["fakeroot", "dpkg-deb"], "rpm": ["rpmbuild"]}.get(args.type, []))
    for tool in tools:
        if not shutil.which(tool):
            parser.error(f"Required tool is missing: {tool}")
    source = args.input.resolve()
    launchers = list((source / "lib").glob("bscode-launcher-*.jar"))
    if len(launchers) != 1 or not (source / "bundles").is_dir():
        parser.error("Build a clean distribution first: mvn clean verify")
    args.dest.mkdir(parents=True, exist_ok=True)
    icon = source / "artwork" / {"Linux": "bscode.png", "Windows": "bscode.ico", "Darwin": "bscode.icns"}[system]
    command = ["jpackage", "--type", args.type, "--name", "bscode", "--app-version", args.version,
               "--vendor", "bscode", "--description", "Desktop AI client with projects and plugins",
               "--icon", str(icon),
               "--input", str(source), "--dest", str(args.dest.resolve()),
               "--main-jar", str(launchers[0].relative_to(source)), "--main-class", "dev.bscode.launcher.Main",
               "--add-modules", "ALL-MODULE-PATH",
               "--java-options", "--module-path $APPDIR/../payload/lib/javafx",
               "--java-options", "--add-modules javafx.controls",
               "--java-options", "-Dbscode.home=$APPDIR/../payload",
               "--java-options", "-Dbscode.packaged=true"]
    if system == "Linux" and args.type != "app-image":
        command += ["--linux-shortcut", "--linux-menu-group", "Development", "--linux-package-name", "bscode",
                    "--linux-app-category", "devel", "--linux-package-deps",
                    "libgtk-3-0, libxtst6, libxi6, libxrender1" if args.type == "deb" else "gtk3, libXtst, libXi, libXrender"]
    if system == "Windows" and args.type != "app-image":
        command += ["--win-menu", "--win-shortcut", "--win-dir-chooser"]
    # jpackage adds every jar under --input to the launcher classpath. Keep OSGi bundles
    # and JavaFX out of that input and carry them as additional application content.
    with tempfile.TemporaryDirectory(prefix="bscode-package-") as temporary:
        stage = Path(temporary)
        boot = stage / "input" / "lib"
        boot.mkdir(parents=True)
        for jar in (source / "lib").glob("*.jar"):
            shutil.copy2(jar, boot / jar.name)
        payload = stage / "payload"
        shutil.copytree(source, payload)
        command[command.index("--input") + 1] = str(boot.parent)
        command += ["--app-content", str(payload)]
        subprocess.run(command, check=True)
    print(f"Created {args.type} in {args.dest.resolve()}")


if __name__ == "__main__":
    main()
