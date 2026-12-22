#!/usr/bin/env python3
"""Install the last release's API bundles into the local Maven repository, as the baseline of API checks.

bnd-baseline-maven-plugin (mvn verify) compares each API bundle with its newest earlier version in the Maven
repositories, and skips while there is none. bscode publishes no Maven repository, so this script builds the
newest release tag (v1.2.3) that the current commit contains, in a temporary git worktree, and installs only the
modules that are baselined (and what they need) into ~/.m2. CI runs it before `mvn verify`; run it locally after
a release, or when you want the check before pushing. Nothing happens before the first release.
"""
import argparse
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def run(*command, cwd=ROOT, capture=False):
    return subprocess.run(command, cwd=cwd, check=True, text=True, capture_output=capture).stdout


def last_release():
    """The newest v1.2.3 tag reachable from HEAD, or None."""
    found = subprocess.run(["git", "describe", "--tags", "--abbrev=0", "--match", "v[0-9]*.[0-9]*.[0-9]*", "HEAD"],
                           cwd=ROOT, text=True, capture_output=True)
    return found.stdout.strip() if found.returncode == 0 else None


def baselined_modules(tree):
    """The modules whose POM runs the baseline check, as listed in the root POM of that tree."""
    root = (tree / "pom.xml").read_text(encoding="utf-8")
    modules = re.findall(r"<module>([^<]+)</module>", re.search(r"<modules>(.*?)</modules>", root, re.S).group(1))
    return [m for m in modules if (tree / m / "pom.xml").is_file()
            and "bnd-baseline-maven-plugin" in (tree / m / "pom.xml").read_text(encoding="utf-8")]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", help="the release to install (default: the newest one HEAD contains)")
    parser.add_argument("--maven", default=shutil.which("mvn") or "mvn", help="the Maven command")
    args = parser.parse_args()
    tag = args.tag or last_release()
    if tag is None:
        print("No release tag yet: the API checks skip until the first release")
        return
    version = tag.removeprefix("v")
    current = re.search(r"<artifactId>bscode-parent</artifactId>\s*<version>([^<]+)</version>",
                        (ROOT / "pom.xml").read_text(encoding="utf-8")).group(1)
    if current == version:
        print(f"Building {tag} itself: nothing older to compare with")
        return
    with tempfile.TemporaryDirectory(prefix="bscode-baseline-") as temporary:
        tree = Path(temporary) / "tree"
        run("git", "worktree", "add", "--quiet", "--detach", str(tree), tag)
        try:
            modules = baselined_modules(tree)
            print(f"Installing {tag} as the baseline: {', '.join(modules)}")
            run(args.maven, "-B", "-q", "install", "-DskipTests", "-Dbnd.baseline.skip=true",
                "-pl", ",".join(modules), "-am", cwd=tree)
        finally:
            run("git", "worktree", "remove", "--force", str(tree))
    print(f"Installed {tag}: mvn verify now checks API versions against {version}")


if __name__ == "__main__":
    sys.exit(main())
