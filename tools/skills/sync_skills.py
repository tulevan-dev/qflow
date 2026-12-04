#!/usr/bin/env python3
"""Mirror repo skills from .agents/skills/ to .claude/skills/.

.agents/skills/ is the source of truth (read by Codex and Antigravity).
Claude Code only discovers project skills in .claude/skills/, so this script
copies every skill folder (a direct child that contains SKILL.md) across.

Usage (from the repo root):
    python tools/skills/sync_skills.py          # rewrite .claude/skills/
    python tools/skills/sync_skills.py --check  # fail if the two trees differ
"""

import argparse
import filecmp
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / ".agents" / "skills"
TARGET = ROOT / ".claude" / "skills"


def skill_dirs(base: Path) -> dict[str, Path]:
    if not base.is_dir():
        return {}
    return {p.name: p for p in sorted(base.iterdir()) if p.is_dir() and (p / "SKILL.md").is_file()}


def relative_files(base: Path) -> set[Path]:
    return {p.relative_to(base) for p in base.rglob("*") if p.is_file()}


def differences() -> list[str]:
    problems = []
    source, target = skill_dirs(SOURCE), skill_dirs(TARGET)
    for name in sorted(source.keys() - target.keys()):
        problems.append(f"missing in .claude/skills: {name}")
    for name in sorted(target.keys() - source.keys()):
        problems.append(f"not in .agents/skills: {name}")
    stray = sorted(p.name for p in TARGET.iterdir() if p.name not in target) if TARGET.is_dir() else []
    problems.extend(f"unexpected entry in .claude/skills: {name}" for name in stray)
    for name in sorted(source.keys() & target.keys()):
        src_files, dst_files = relative_files(source[name]), relative_files(target[name])
        for rel in sorted(src_files ^ dst_files):
            problems.append(f"file set differs: {name}/{rel.as_posix()}")
        for rel in sorted(src_files & dst_files):
            if not filecmp.cmp(source[name] / rel, target[name] / rel, shallow=False):
                problems.append(f"content differs: {name}/{rel.as_posix()}")
    return problems


def sync() -> None:
    if TARGET.exists():
        shutil.rmtree(TARGET)
    TARGET.mkdir(parents=True)
    for name, path in skill_dirs(SOURCE).items():
        shutil.copytree(path, TARGET / name)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true", help="only report differences, change nothing")
    args = parser.parse_args()

    if not skill_dirs(SOURCE):
        print(f"No skills found in {SOURCE}", file=sys.stderr)
        return 1

    if args.check:
        problems = differences()
        if problems:
            print(".claude/skills is out of sync with .agents/skills:", file=sys.stderr)
            for line in problems:
                print(f"  - {line}", file=sys.stderr)
            print("Run: python tools/skills/sync_skills.py", file=sys.stderr)
            return 1
        print(f"OK: {len(skill_dirs(SOURCE))} skills in sync.")
        return 0

    sync()
    print(f"Synced {len(skill_dirs(TARGET))} skills to {TARGET.relative_to(ROOT).as_posix()}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
