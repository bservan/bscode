#!/usr/bin/env python3
"""Cut a release locally, and the small helpers the release workflow uses.

  release.py prepare 0.1.0 [--next 0.2.0] [--dry-run]
      On a clean main at 0.1.0-SNAPSHOT (or a lower snapshot, to skip ahead): set every POM to 0.1.0, move the changelog's [Unreleased] entries under
      "## [0.1.0] - <today>", commit, tag v0.1.0, then set the next version (0.2.0-SNAPSHOT) and commit.
      Nothing is pushed: check the two commits, then `git push origin main v0.1.0`. Pushing the tag starts
      .github/workflows/release.yml, which builds the installers and drafts a GitHub release.
  release.py version          the project version in the root POM
  release.py notes 0.1.0      the changelog entries of a version (the release's description)

A released version is the baseline of API checks from then on (dev/install-baseline.py), so bump the next
version's API packages with @Version as usual.
"""
import argparse
import datetime
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
CHANGELOG = ROOT / "docs/CHANGELOG.md"
RELEASE = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+")
UNRELEASED = "## [Unreleased]"


def git(*args, capture=False):
    result = subprocess.run(["git", *args], cwd=ROOT, check=True, text=True,
                            capture_output=capture)
    return result.stdout.strip() if capture else None


def project_version():
    text = (ROOT / "pom.xml").read_text(encoding="utf-8")
    # The root POM's own <version>: the first one after its artifactId (it has no parent).
    match = re.search(r"<artifactId>bscode-parent</artifactId>\s*<version>([^<]+)</version>", text)
    if not match:
        sys.exit("No version found in pom.xml")
    return match.group(1)


def poms():
    """Every POM in the repository (the root build and the optional plugins/ build)."""
    return [ROOT / name for name in git("ls-files", "pom.xml", "*/pom.xml", capture=True).splitlines()]


def set_version(old, new, dry_run):
    """Replace the project version in every POM: the parent's own and each module's <parent> reference."""
    tag = re.compile(r"<version>" + re.escape(old) + r"</version>")
    changed = 0
    for pom in poms():
        text = pom.read_text(encoding="utf-8")
        updated, count = tag.subn(f"<version>{new}</version>", text)
        if count:
            changed += 1
            if not dry_run:
                pom.write_text(updated, encoding="utf-8")
    print(f"{old} -> {new} in {changed} POMs")
    if changed == 0:
        sys.exit("No POM has the version " + old)


def numbers(version):
    return tuple(int(part) for part in version.split("."))


def section(text, version):
    """The entries under "## [version]" (up to the next "## " heading), without the heading."""
    match = re.search(r"^## \[" + re.escape(version) + r"\][^\n]*\n(.*?)(?=^## |\Z)", text, re.S | re.M)
    return match.group(1).strip() if match else None


def prepare(args):
    version = args.version
    if not RELEASE.fullmatch(version):
        sys.exit("Use a version such as 0.1.0")
    major, minor, _ = (int(part) for part in version.split("."))
    following = args.next or f"{major}.{minor + 1}.0"
    if not RELEASE.fullmatch(following):
        sys.exit("Use a next version such as 0.2.0")
    current = project_version()
    base = current.removesuffix("-SNAPSHOT")
    if base == current or not RELEASE.fullmatch(base):
        sys.exit(f"The POMs say {current}; a release starts from a -SNAPSHOT version")
    if numbers(version) < numbers(base):
        sys.exit(f"The POMs say {current}: release {base} or a higher version, not {version}")
    branch = git("rev-parse", "--abbrev-ref", "HEAD", capture=True)
    if branch != "main" and not args.any_branch:
        sys.exit(f"On {branch}: releases are cut from main (or pass --any-branch)")
    if git("status", "--porcelain", "--untracked-files=no", capture=True):
        sys.exit("Commit or stash the changes to tracked files first")
    tag = "v" + version
    if git("tag", "--list", tag, capture=True):
        sys.exit(f"The tag {tag} exists already")
    changelog = CHANGELOG.read_text(encoding="utf-8")
    if changelog.count(UNRELEASED) != 1:
        sys.exit(f"{CHANGELOG.relative_to(ROOT)} needs one '{UNRELEASED}' heading")
    if not section(changelog, "Unreleased"):
        sys.exit(f"Nothing is listed under {UNRELEASED} in {CHANGELOG.relative_to(ROOT)}")

    today = datetime.date.today().isoformat()
    set_version(current, version, args.dry_run)
    print(f"Changelog: [Unreleased] -> [{version}] - {today}")
    if args.dry_run:
        print(f"Would commit 'chore(release): {version}', tag {tag}, set {following}-SNAPSHOT and commit")
        return
    CHANGELOG.write_text(changelog.replace(UNRELEASED, f"{UNRELEASED}\n\n## [{version}] - {today}", 1),
                         encoding="utf-8")
    git("commit", "--quiet", "--all", "--message", f"chore(release): {version}")
    git("tag", "--annotate", tag, "--message", f"bscode {version}")
    set_version(version, following + "-SNAPSHOT", False)
    git("commit", "--quiet", "--all", "--message", f"chore: start {following} development")
    print(f"\nTagged {tag}. Check the last two commits (git log -2 -p --stat), then push both:\n"
          f"  git push origin {branch} {tag}")


def notes(args):
    text = section(CHANGELOG.read_text(encoding="utf-8"), args.version)
    if text is None:
        sys.exit(f"No '## [{args.version}]' section in {CHANGELOG.relative_to(ROOT)}")
    print(text)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    cut = commands.add_parser("prepare", help="set the version, update the changelog, commit and tag")
    cut.add_argument("version")
    cut.add_argument("--next", help="the next version (default: the next minor version)")
    cut.add_argument("--dry-run", action="store_true", help="only say what would change")
    cut.add_argument("--any-branch", action="store_true", help="allow a branch other than main")
    cut.set_defaults(run=prepare)
    commands.add_parser("version", help="print the project version").set_defaults(
        run=lambda _: print(project_version()))
    show = commands.add_parser("notes", help="print a version's changelog entries")
    show.add_argument("version")
    show.set_defaults(run=notes)
    args = parser.parse_args()
    args.run(args)


if __name__ == "__main__":
    main()
