#!/usr/bin/env python3
"""Summarize the combined test coverage report, or check that the coverage module lists every module.

After `mvn verify -Pcoverage`: `python3 dev/coverage.py` prints line and branch coverage per module and in total
(`--markdown` for a GitHub job summary). `--check` only compares bscode-coverage/pom.xml with the root POM's modules.
"""
import argparse
import csv
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
REPORT = ROOT / "bscode-coverage/target/site/jacoco-aggregate/jacoco.csv"
# Modules the coverage module leaves out: the distribution has no classes, and coverage is itself.
NOT_COVERED = {"bscode-dist", "bscode-coverage"}


def check():
    modules = re.findall(r"<module>([^<]+)</module>",
                         re.search(r"<modules>(.*?)</modules>", (ROOT / "pom.xml").read_text(encoding="utf-8"), re.S)
                         .group(1))
    listed = set(re.findall(r"<artifactId>([^<]+)</artifactId>",
                            re.search(r"<dependencies>(.*?)</dependencies>",
                                      (ROOT / "bscode-coverage/pom.xml").read_text(encoding="utf-8"), re.S).group(1)))
    missing = [m for m in modules if m not in NOT_COVERED and m not in listed]
    unknown = sorted(listed - set(modules))
    for module in missing:
        print(f"bscode-coverage/pom.xml does not list the module {module}")
    for module in unknown:
        print(f"bscode-coverage/pom.xml lists {module}, which is not a module of the root POM")
    return 1 if missing or unknown else 0


def percent(covered, missed):
    total = covered + missed
    return 100.0 * covered / total if total else 0.0


def summary(markdown):
    if not REPORT.is_file():
        print(f"No report at {REPORT.relative_to(ROOT)}: run mvn verify -Pcoverage first", file=sys.stderr)
        return 1
    modules = {}
    with REPORT.open(encoding="utf-8", newline="") as file:
        for row in csv.DictReader(file):
            # GROUP is "bscode-coverage/<module>" (or just the module).
            module = row["GROUP"].split("/")[-1]
            counts = modules.setdefault(module, [0, 0, 0, 0])
            counts[0] += int(row["LINE_COVERED"])
            counts[1] += int(row["LINE_MISSED"])
            counts[2] += int(row["BRANCH_COVERED"])
            counts[3] += int(row["BRANCH_MISSED"])
    total = [sum(c[i] for c in modules.values()) for i in range(4)]
    rows = sorted(modules.items(), key=lambda item: percent(item[1][0], item[1][1]))
    if markdown:
        print(f"### Test coverage: {percent(total[0], total[1]):.1f}% of lines, "
              f"{percent(total[2], total[3]):.1f}% of branches\n")
        print("<details><summary>Per module (lowest first)</summary>\n")
        print("| Module | Lines | Branches | Lines covered |")
        print("|---|---:|---:|---:|")
        for module, c in rows:
            print(f"| {module} | {percent(c[0], c[1]):.1f}% | {percent(c[2], c[3]):.1f}% | {c[0]} / {c[0] + c[1]} |")
        print("\n</details>")
    else:
        width = max(len(m) for m in modules)
        for module, c in rows:
            print(f"{module:<{width}}  lines {percent(c[0], c[1]):5.1f}%  branches {percent(c[2], c[3]):5.1f}%")
        print(f"{'total':<{width}}  lines {percent(total[0], total[1]):5.1f}%  branches {percent(total[2], total[3]):5.1f}%")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true", help="only check that bscode-coverage lists every module")
    parser.add_argument("--markdown", action="store_true", help="print a Markdown table (for a GitHub job summary)")
    args = parser.parse_args()
    sys.exit(check() if args.check else summary(args.markdown))


if __name__ == "__main__":
    main()
