#!/usr/bin/env python3
"""Create a signed plugin catalog and signed JARs using an existing Ed25519 private key."""
import argparse
import base64
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from urllib.parse import quote
import zipfile


def metadata(jar):
    with zipfile.ZipFile(jar) as archive:
        manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8")
    # Unfold continuation lines; inspect only the main manifest section.
    manifest = manifest.replace("\r\n", "\n").replace("\n ", "").split("\n\n", 1)[0]
    headers = dict(line.split(": ", 1) for line in manifest.splitlines() if ": " in line)
    identity = headers["Bundle-SymbolicName"].split(";", 1)[0].strip()
    version = headers["Bundle-Version"]
    name = headers.get("Bundle-Name", "").strip()
    if name.startswith("%") or len(name) > 200 or any(ord(c) < 32 for c in name):
        name = ""
    if not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_.-]*", identity):
        raise ValueError("Invalid bundle symbolic name")
    if not re.fullmatch(r"[0-9]+(?:\.[0-9]+){0,2}(?:\.[A-Za-z0-9_-]+)?", version):
        raise ValueError("Invalid OSGi bundle version")
    return identity, version, name


def sign(key, file):
    result = subprocess.run(["openssl", "pkeyutl", "-sign", "-rawin", "-inkey", str(key), "-in", str(file)],
                            check=True, stdout=subprocess.PIPE)
    if len(result.stdout) != 64:
        raise ValueError("Expected an Ed25519 signature")
    return base64.b64encode(result.stdout).decode("ascii")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--key", required=True, type=Path, help="Existing Ed25519 private PEM key; never copied to output")
    parser.add_argument("--dest", required=True, type=Path, help="New output directory for HTTPS publication")
    parser.add_argument("jars", nargs="+", type=Path)
    args = parser.parse_args()
    if not shutil.which("openssl"):
        parser.error("openssl is required")
    if args.dest.exists():
        parser.error("Use a new output directory to avoid replacing a published repository")
    key = args.key.resolve(strict=True)
    args.dest.parent.mkdir(parents=True, exist_ok=True)
    # Publish only a fully generated set; stage beside the destination for an atomic rename.
    with tempfile.TemporaryDirectory(prefix=".bscode-repository-", dir=args.dest.parent) as temporary:
        stage = Path(temporary)
        releases = []
        identities = set()
        for source in args.jars:
            identity, version, title = metadata(source)
            if identity in identities:
                parser.error("Pass only one version per bundle: " + identity)
            identities.add(identity)
            name = identity + "-" + version + ".jar"
            target = stage / name
            shutil.copyfile(source, target)
            release = dict(id=identity, version=version, url=quote(name), signature=sign(key, target))
            if title:
                release["name"] = title
            releases.append(release)
        index = stage / "index.json"
        index.write_text(json.dumps(dict(format=1, plugins=releases), indent=2) + "\n", encoding="utf-8")
        (stage / "index.json.sig").write_text(sign(key, index) + "\n", encoding="ascii")
        stage.rename(args.dest)
    print("Signed repository created in", args.dest)


if __name__ == "__main__":
    main()
