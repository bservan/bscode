#!/usr/bin/env python3
"""Build a self-contained app image or native installer on its target operating system from the Maven distribution."""
import argparse
from pathlib import Path
import platform
import re
import shutil
import subprocess
import tempfile

import third_party

# The JDK modules the app needs. jdeps finds the first line; the second is loaded at run time, out of its
# sight: locale data for the translations, elliptic-curve TLS, more charsets, zip file systems, JNDI, socket
# options. Missing one fails only when it's used, so check the app (chat, settings, a TLS server) after a change.
MODULES = ("java.base,java.desktop,java.logging,java.management,java.net.http,java.sql,java.xml,jdk.unsupported,"
           "jdk.localedata,jdk.crypto.ec,jdk.charsets,jdk.zipfs,java.naming,jdk.net")
# Java Sound links libasound (libasound2t64 on newer distributions, so the package would install only there);
# bscode plays no sound.
EXCLUDED_FILES = "glob:**/*jsound*"
# Locale data only for the languages bscode is translated into (all locales are ~40 MB).
LOCALES = "en,tr,de,fr,es"
# The dist's start scripts; an installed app starts through jpackage's launcher.
SCRIPTS = ("bscode.sh", "bscode.cmd")
ROOT = Path(__file__).resolve().parents[1]
# Secrets go to the Secret Service through secret-tool (bscode-secret-keychain); without it the app still runs,
# with env:NAME secrets only. So it's recommended (installed by default, can be left out), not required. The deb
# names Debian's package in dev/packaging/linux/control; the rpm names the file, which every distribution's
# package manager resolves whatever the package is called there.
RPM_RECOMMENDS = "Recommends: /usr/bin/secret-tool"


def rpm_spec(jpackage):
    """jpackage's own spec template with our Recommends line, or None when it can't be read from the JDK.

    jpackage takes a spec from --resource-dir only as a whole file; taking it from the JDK that builds the package
    keeps it in step with that jpackage (and keeps OpenJDK's file out of this repository)."""
    jdk = Path(jpackage).resolve().parents[1]
    jimage = jdk / "bin" / "jimage"
    with tempfile.TemporaryDirectory(prefix="bscode-spec-") as temporary:
        found = subprocess.run([str(jimage), "extract", "--dir", temporary, "--include",
                                "regex:.*/jdk/jpackage/internal/resources/template\\.spec", str(jdk / "lib" / "modules")],
                               capture_output=True, text=True)
        specs = list(Path(temporary).rglob("template.spec"))
        if found.returncode != 0 or len(specs) != 1:
            return None
        spec = specs[0].read_text(encoding="utf-8")
    anchor = "Autoreq: 0\n"
    if spec.count(anchor) != 1:
        return None
    return spec.replace(anchor, anchor + RPM_RECOMMENDS + "\n")


def project_version():
    """The root POM's version without -SNAPSHOT (jpackage takes numbers only)."""
    text = (ROOT / "pom.xml").read_text(encoding="utf-8")
    match = re.search(r"<artifactId>bscode-parent</artifactId>\s*<version>([^<]+)</version>", text)
    return match.group(1).removesuffix("-SNAPSHOT") if match else "0.1.0"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    system = platform.system()
    formats = {"Linux": ("deb", "rpm"), "Windows": ("msi", "exe"), "Darwin": ("dmg", "pkg")}
    if system not in formats:
        parser.error("Unsupported operating system: " + system)
    parser.add_argument("--type", choices=("app-image",) + formats[system], default=formats[system][0])
    parser.add_argument("--version", default=project_version(),
                        help="Numeric version for jpackage (default: the POM's, without -SNAPSHOT)")
    parser.add_argument("--input", type=Path, default=Path(__file__).resolve().parents[1] / "bscode-dist/target/bscode")
    parser.add_argument("--dest", type=Path, default=Path(__file__).resolve().parents[1] / "bscode-dist/target/installers")
    parser.add_argument("--copyright", default="Copyright (C) 2026 The bscode authors", help="Copyright line")
    parser.add_argument("--about-url", default="https://github.com/bservan/bscode")
    parser.add_argument("--verbose", action="store_true", help="Show jpackage's steps and the resources it uses")
    args = parser.parse_args()
    if not re.fullmatch(r"[0-9]+(?:\.[0-9]+){0,2}", args.version):
        parser.error("Use a numeric version such as 1.0.0")
    if system == "Darwin" and int(args.version.split(".")[0]) < 1:
        parser.error("macOS needs a version of 1.0 or higher (jpackage refuses a first number of 0)")
    tools = ["jpackage", "jlink"] + ({"deb": ["fakeroot", "dpkg-deb"], "rpm": ["rpmbuild"]}.get(args.type, []))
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
               "--java-options", "--module-path $APPDIR/../payload/lib/javafx",
               "--java-options", "--add-modules javafx.controls",
               # Lets the launcher name the app "bscode" (the windows' class on Linux; see StartupScreen).
               "--java-options", "--add-exports javafx.graphics/com.sun.glass.ui=ALL-UNNAMED",
               "--java-options", "-Dbscode.home=$APPDIR/../payload",
               "--java-options", "-Dbscode.packaged=true"]
    if args.copyright:
        command += ["--copyright", args.copyright]
    if (ROOT / "LICENSE").is_file():
        command += ["--license-file", str(ROOT / "LICENSE")]
    if args.about_url and args.type != "app-image":
        command += ["--about-url", args.about_url]
    if system == "Linux" and args.type != "app-image":
        # The libraries the runtime links are found by jpackage itself; JavaFX loads GTK at run time, out of
        # its sight. dev/packaging/linux holds the menu entry (StartupWMClass ties windows to it) and the deb's
        # control file (with its Maintainer).
        command += ["--linux-shortcut", "--linux-menu-group", "Development", "--linux-package-name", "bscode",
                    "--linux-app-category", "devel", "--resource-dir", "RESOURCES",
                    "--linux-package-deps", "libgtk-3-0" if args.type == "deb" else "gtk3"]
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
        shutil.copytree(source, payload, ignore=lambda folder, names: [n for n in names
                        if Path(folder) == source and n in SCRIPTS])
        command[command.index("--input") + 1] = str(boot.parent)
        if "--resource-dir" in command:
            resources = stage / "resources"
            shutil.copytree(ROOT / "dev/packaging/linux", resources)
            if args.type == "rpm":
                spec = rpm_spec(shutil.which("jpackage"))
                if spec is None:
                    print("Warning: jpackage's spec template was not found; the rpm won't recommend secret-tool")
                else:
                    (resources / "bscode.spec").write_text(spec, encoding="utf-8")
            command[command.index("--resource-dir") + 1] = str(resources)
        command += ["--app-content", str(payload)]
        # Our own runtime with only the modules the app needs (jpackage would otherwise take the whole JDK).
        runtime = stage / "runtime"
        subprocess.run(["jlink", "--add-modules", MODULES, "--include-locales=" + LOCALES, "--compress=zip-6",
                        "--strip-debug", "--no-header-files", "--no-man-pages",
                        "--exclude-files=" + EXCLUDED_FILES, "--output", str(runtime)], check=True)
        command += ["--runtime-image", str(runtime)]
        # bscode's license and the licenses of everything it ships (fails on a jar not checked yet).
        for name in ("LICENSE", "NOTICE"):
            shutil.copy2(ROOT / name, payload / name)
        third_party.collect(payload, runtime)
        subprocess.run(command + (["--verbose"] if args.verbose else []), check=True)
    print(f"Created {args.type} in {args.dest.resolve()}")


if __name__ == "__main__":
    main()
