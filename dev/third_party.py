#!/usr/bin/env python3
"""Collect the licenses and notices of the third-party software a bscode distribution ships.

Writes THIRD-PARTY-NOTICES.md and a third-party/ folder (one subfolder per component) into the distribution.
Every third-party jar must be listed in dev/packaging/third-party.json: a new dependency fails here until
someone has checked its license. Usage: third_party.py <distribution folder> [<Java runtime folder>]
"""
import fnmatch
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
LIST = ROOT / "dev/packaging/third-party.json"
TEXTS = ROOT / "dev/packaging/third-party"
JAR_FOLDERS = ("lib", "lib/javafx", "bundles", "plugins")
# License files inside a jar: META-INF/LICENSE, META-INF/NOTICE.txt, META-INF/FastDoubleParser-LICENSE,
# META-INF/licenses/<project>/LICENSE…
LEGAL = re.compile(r"^META-INF/(?:licenses/.+[^/]|[^/]*(?:LICENSE|NOTICE|COPYING)[^/]*)$", re.IGNORECASE)
VERSION = re.compile(r"-(\d[\w.]*?)(?:-(?:linux|win|mac)(?:-aarch64)?)?\.jar$")


def pom_properties():
    text = (ROOT / "pom.xml").read_text(encoding="utf-8")
    block = re.search(r"<properties>(.*?)</properties>", text, re.S).group(1)
    return dict(re.findall(r"<([\w.-]+)>([^<]*)</\1>", block))


def slug(name):
    return re.sub(r"[^a-z0-9]+", "-", name.lower().split("(")[0]).strip("-")


def runtime_component(runtime):
    """The bundled Java runtime: an OpenJDK build, made smaller with jlink."""
    out = subprocess.run([str(runtime / "bin" / "java"), "-XshowSettings:properties", "-version"],
                         capture_output=True, text=True, check=True).stderr
    props = dict(re.findall(r"^\s+([\w.]+) = (.*)$", out, re.M))
    version = props.get("java.runtime.version", "")
    feature = version.split(".")[0]
    tag = "jdk-" + version.removesuffix("-LTS")
    vendor = " ".join(p for p in (props.get("java.vendor"), props.get("java.vendor.version")) if p)
    return {"name": "Java runtime (OpenJDK" + (", built by " + vendor if vendor else "") + ", reduced with jlink)",
            "version": version, "license": "GPL-2.0 WITH Classpath-exception-2.0", "url": "https://openjdk.org/",
            "source": f"https://github.com/openjdk/jdk{feature}u (tag {tag}); the vendor's source archive",
            "files": ["the legal/ folder of the bundled runtime (one folder per module)"]}


def collect(app, runtime=None):
    app = Path(app)
    data = json.loads(LIST.read_text(encoding="utf-8"))
    props = pom_properties()
    found = {}
    unknown = []
    for folder in JAR_FOLDERS:
        for jar in sorted((app / folder).glob("*.jar")):
            component = next((c for c in data["components"]
                              if any(fnmatch.fnmatch(jar.name, p) for p in c["jars"])), None)
            if component is None:
                if not jar.name.startswith("bscode-"):
                    unknown.append(f"{folder}/{jar.name}")
                continue
            found.setdefault(component["name"], (component, []))[1].append(jar)
    if unknown:
        raise SystemExit("Not in dev/packaging/third-party.json (check the license, then add it): "
                         + ", ".join(unknown))

    out = app / "third-party"
    if out.exists():
        shutil.rmtree(out)
    entries = []
    for component, jars in found.values():
        folder = out / slug(component["name"])
        folder.mkdir(parents=True)
        files = []
        seen = set()
        for jar in jars:
            with zipfile.ZipFile(jar) as archive:
                for entry in archive.namelist():
                    if not LEGAL.match(entry):
                        continue
                    content = archive.read(entry)
                    digest = hashlib.sha256(content).hexdigest()
                    if digest in seen:
                        continue  # the same text in several jars of one project
                    seen.add(digest)
                    target = folder / jar.stem / entry.removeprefix("META-INF/")
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_bytes(content)
                    files.append(target.relative_to(app).as_posix())
        for name in component.get("texts", []):
            for text in sorted((TEXTS / name).iterdir()):
                shutil.copy2(text, folder / text.name)
                files.append((folder / text.name).relative_to(app).as_posix())
        if not files:
            raise SystemExit(f"No license text for {component['name']}: add one under {TEXTS.relative_to(ROOT)}")
        version = component.get("version")
        if version:
            version = re.sub(r"\$\{([\w.-]+)\}", lambda m: props[m.group(1)], version)
        else:
            versions = sorted({m.group(1) for j in jars if (m := VERSION.search(j.name))})
            version = ", ".join(versions)
        entries.append(dict(component, version=version, files=files))
    entries.sort(key=lambda e: e["name"].lower())
    if runtime is not None:
        entries.append(runtime_component(Path(runtime)))

    lines = ["# Third-party software in bscode", "",
             "bscode is licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE). This distribution",
             "also contains the following software, each under its own license. The license and notice files",
             "are in the third-party/ folder next to this file.", "",
             "| Component | Version | License |", "|---|---|---|"]
    for e in entries:
        lines.append(f"| [{e['name']}]({e['url']}) | {e['version']} | {e['license']} |")
    for e in entries:
        lines += ["", f"## {e['name']}", "", f"- Version: {e['version']}", f"- License: {e['license']}",
                  f"- Website: {e['url']}"]
        if e.get("source"):
            lines.append(f"- Source code: {e['source']}")
        lines.append("- License and notice files:")
        lines += [f"  - {f}" for f in e["files"]]
    (app / "THIRD-PARTY-NOTICES.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


if __name__ == "__main__":
    if len(sys.argv) not in (2, 3):
        raise SystemExit(__doc__)
    collect(sys.argv[1], sys.argv[2] if len(sys.argv) == 3 else None)
    print("Wrote THIRD-PARTY-NOTICES.md and third-party/ in", sys.argv[1])
