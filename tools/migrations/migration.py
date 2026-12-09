"""Create and validate QFlow Flyway SQL migrations from the repository root."""

import argparse
import re
import subprocess
import unicodedata
from datetime import datetime, timedelta, timezone
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
LOCATION = "src/main/resources/db/migration"
MIGRATION_PATH = re.compile(rf"services/[^/]+/{LOCATION}/.+")
VERSIONED = re.compile(r"V(.+?)__(.*)\.sql")
DESCRIPTION = re.compile(r"[a-z][a-z0-9]*(?:_[a-z0-9]+)*")
TIMESTAMP = re.compile(r"[0-9]{17}")
# Tolerates small clock skew between developer machines and CI.
MAX_FUTURE = timedelta(hours=24)
# Git records the executable bit, but Flyway ignores it.
REGULAR_MODES = {"100644": "100644", "100755": "100644"}


class MigrationError(ValueError):
    pass


def version_key(raw):
    # Flyway compares numeric components and ignores trailing zero components.
    if not re.fullmatch(r"[0-9]+(?:[._][0-9]+)*", raw):
        raise MigrationError(f"Invalid Flyway version {raw!r}.")
    parts = [int(part) for part in re.split(r"[._]", raw)]
    while len(parts) > 1 and parts[-1] == 0:
        parts.pop()
    return tuple(parts)


def versioned(paths):
    by_service = {}
    for path in sorted(paths):
        name = Path(path).name
        if not name.startswith("V") or not name.lower().endswith(".sql"):
            continue
        match = VERSIONED.fullmatch(name)
        if not match:
            raise MigrationError(f"{path}: expected V<version>__<description>.sql.")
        service = path.split("/")[1]
        versions = by_service.setdefault(service, {})
        version = version_key(match[1])
        if previous := versions.get(version):
            raise MigrationError(
                f"{path}: duplicate Flyway version in {previous}. Rebase and regenerate "
                "the version only if it has never run on a shared database."
            )
        versions[version] = path
    return by_service


def protected(path):
    name = Path(path).name
    return name.startswith(("V", "B")) and name.endswith((".sql", ".sql.conf"))


def parse_timestamp(path, timestamp):
    try:
        # Python 3.14 accepts hour 24, which Flyway users would not expect.
        if not TIMESTAMP.fullmatch(timestamp) or timestamp[8:10] > "23":
            raise ValueError
        return datetime.fromisoformat(
            f"{timestamp[:4]}-{timestamp[4:6]}-{timestamp[6:8]}T"
            f"{timestamp[8:10]}:{timestamp[10:12]}:{timestamp[12:14]}.{timestamp[14:]}+00:00"
        )
    except ValueError:
        raise MigrationError(
            f"{path}: expected a valid 17-digit UTC timestamp yyyyMMddHHmmssSSS."
        ) from None


def validate(target, current, read, now=None):
    """Compare migration snapshots; read(path) returns the bytes of a new file."""
    now = now or datetime.now(timezone.utc)
    for path, blob in target.items():
        if protected(path) and current.get(path) != blob:
            raise MigrationError(
                f"{path}: protected migration was changed, removed or renamed. "
                "Restore the target file and add a new migration."
            )

    for path in current.keys() - target.keys():
        if path.endswith(".sql.conf") and path.removesuffix(".conf") in target and protected(path):
            raise MigrationError(f"{path}: cannot add SQL configuration to a protected migration.")
        if Path(path).name.startswith("B") and path.endswith(".sql"):
            # Flyway runs B on empty databases only, so fresh and upgraded schemas can diverge.
            raise MigrationError(f"{path}: baseline migrations are not supported. Add a V migration.")
        if path.endswith(".sql") and not read(path).strip():
            raise MigrationError(f"{path}: migration is empty. Add SQL before committing.")

    existing = versioned(target)
    for service, versions in versioned(current).items():
        latest = max(existing.get(service, {}), default=())
        for version, path in versions.items():
            if path in target:
                continue
            timestamp, description = VERSIONED.fullmatch(Path(path).name).groups()
            if parse_timestamp(path, timestamp) > now + MAX_FUTURE:
                raise MigrationError(
                    f"{path}: timestamp is more than 24 hours ahead of UTC now. "
                    "Generate the version with the migration CLI."
                )
            if not DESCRIPTION.fullmatch(description):
                raise MigrationError(f"{path}: description must be lowercase ASCII snake_case.")
            if version <= latest:
                raise MigrationError(
                    f"{path}: must be newer than {existing[service][latest]}. "
                    "Rebase and regenerate only if this migration has never run on a shared database."
                )


def create(root, service, description, now=None):
    if not re.fullmatch(r"[a-z0-9][a-z0-9-]*", service):
        raise MigrationError(f"Invalid service: {service!r}.")
    directory = root / "services" / service / LOCATION
    if not directory.is_dir():
        raise MigrationError(f"Service has no Flyway SQL location: {directory}.")

    description = description.strip().lower().replace("đ", "d")
    description = "".join(
        letter for letter in unicodedata.normalize("NFKD", description)
        if not unicodedata.combining(letter)
    )
    description = re.sub(r"[\s_-]+", "_", description).strip("_")
    if not DESCRIPTION.fullmatch(description):
        raise MigrationError("Invalid description. Use words starting with a letter, e.g. add_user_email.")

    # Serialize generators in the same directory, including different descriptions.
    lock = directory / ".create-migration.lock"
    try:
        lock.mkdir()
    except FileExistsError:
        raise MigrationError(
            f"Migration generator is locked in {directory}. Retry after it finishes. "
            "If interrupted, remove the empty lock directory after confirming no generator is active."
        ) from None
    try:
        if now is None:
            now = datetime.now(timezone.utc)
        timestamp = now.astimezone(timezone.utc).isoformat(timespec="milliseconds")
        timestamp = re.sub(r"\D", "", timestamp[:23])
        version = version_key(timestamp)
        versions = versioned(
            path.relative_to(root).as_posix() for path in directory.rglob("*.sql")
            if path.is_file()
        ).get(service, {})
        if version in versions:
            raise MigrationError(f"Timestamp has a duplicate version in {versions[version]}. Retry.")
        if versions and version <= max(versions):
            raise MigrationError(
                f"UTC timestamp must be newer than {versions[max(versions)]}. "
                "Check the system clock and rebase onto the target branch."
            )
        path = directory / f"V{timestamp}__{description}.sql"
        with path.open("x", encoding="utf-8"):
            pass
        return path
    finally:
        lock.rmdir()


def git(root, *args):
    return subprocess.check_output(["git", *args], cwd=root)


def target_snapshot(root, base):
    entries = {}
    for entry in git(root, "ls-tree", "-rz", base, "--", "services").decode().split("\0"):
        if entry:
            metadata, path = entry.split("\t", 1)
            if MIGRATION_PATH.fullmatch(path):
                mode, _, blob = metadata.split()
                entries[path] = (REGULAR_MODES.get(mode, mode), blob)
    return entries


def working_snapshot(root):
    entries = {}
    for directory in root.glob(f"services/*/{LOCATION}"):
        for file in directory.rglob("*"):
            path = file.relative_to(root).as_posix()
            if file.is_symlink():
                raise MigrationError(f"{path}: symlinks are unsupported in migration locations.")
            if file.is_file():
                blob = git(root, "hash-object", f"--path={path}", "--", path).decode().strip()
                entries[path] = ("100644", blob)
    return entries


def check(root, base):
    """Validate the working tree against a Git ref and return both snapshots."""
    commit = git(root, "rev-parse", "--verify", "--end-of-options", base + "^{commit}")
    target = target_snapshot(root, commit.decode().strip())
    current = working_snapshot(root)
    validate(target, current, lambda path: (root / path).read_bytes())
    return target, current


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    generator = commands.add_parser("create")
    generator.add_argument("service")
    generator.add_argument("description")
    validator = commands.add_parser("check")
    validator.add_argument("--base", required=True, help="Target branch or commit to compare against")
    args = parser.parse_args()
    try:
        if args.command == "create":
            print(create(ROOT, args.service, args.description).relative_to(ROOT).as_posix())
        else:
            check(ROOT, args.base)
            print("Flyway migration checks passed.")
    except (MigrationError, OSError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Migration error: {error}\n")


if __name__ == "__main__":
    main()
