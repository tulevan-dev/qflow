import subprocess
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

from migration import MigrationError, check, create, validate


FOLDER = "services/hello/src/main/resources/db/migration/"
LEGACY = FOLDER + "V1__baseline.sql"
NOW = datetime(2026, 12, 9, 8, 30, 0, 123456, tzinfo=timezone.utc)
VERSION = "20261209083000123"


def check_snapshots(target, current, contents=None):
    contents = contents or {}
    validate(target, current, lambda path: contents.get(path, b"SELECT 1;"), NOW)


class MigrationTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        (self.root / FOLDER).mkdir(parents=True)

    def test_generator_normalizes_description_and_truncates_milliseconds(self):
        path = create(self.root, "hello", "Tạo bảng Users", NOW)
        self.assertEqual(path.name, f"V{VERSION}__tao_bang_users.sql")
        self.assertTrue(path.is_file())

    def test_generator_refuses_same_timestamp_with_other_description(self):
        original = create(self.root, "hello", "first", NOW)
        original.write_text("SELECT 1;", encoding="utf-8")
        with self.assertRaisesRegex(MigrationError, "duplicate"):
            create(self.root, "hello", "second", NOW)
        self.assertEqual(list(original.parent.iterdir()), [original])
        self.assertEqual(original.read_text(encoding="utf-8"), "SELECT 1;")

    def test_generator_refuses_clock_behind_repository(self):
        (self.root / FOLDER / "V20261210083000123__future.sql").touch()
        with self.assertRaisesRegex(MigrationError, "newer"):
            create(self.root, "hello", "test", NOW)

    def test_generator_rejects_invalid_description(self):
        for description in ("---", "../drop_users", "123", "users.sql"):
            with self.subTest(description=description), self.assertRaisesRegex(
                MigrationError, "description"
            ):
                create(self.root, "hello", description, NOW)

    def test_rejects_duplicate_under_flyway_comparison(self):
        target = {LEGACY: "a"}
        for alias in ("01", "1.0", "1_0"):
            current = target | {FOLDER + f"V{alias}__other.sql": "b"}
            with self.subTest(alias=alias), self.assertRaisesRegex(MigrationError, "duplicate"):
                check_snapshots(target, current)

    def test_rejects_invalid_timestamp_or_description(self):
        for name, error in (
            ("V20260230083000123__valid.sql", "timestamp"),
            ("V20261209243000123__valid.sql", "timestamp"),
            ("V20261209240000000__valid.sql", "timestamp"),
            ("V2026120908300012__valid.sql", "timestamp"),
            (f"V{VERSION}__Bad_Name.sql", "description"),
            (f"V{VERSION}__bad__name.sql", "description"),
        ):
            with self.subTest(name=name), self.assertRaisesRegex(MigrationError, error):
                check_snapshots({}, {FOLDER + name: "a"})

    def test_rejects_timestamp_far_in_the_future(self):
        with self.assertRaisesRegex(MigrationError, "24 hours"):
            check_snapshots({}, {FOLDER + "V20261210083000124__too_early.sql": "a"})
        check_snapshots({}, {FOLDER + "V20261210083000123__clock_skew.sql": "a"})

    def test_rejects_empty_migration(self):
        path = FOLDER + f"V{VERSION}__empty.sql"
        for content in (b"", b" \r\n\t"):
            with self.subTest(content=content), self.assertRaisesRegex(MigrationError, "empty"):
                check_snapshots({}, {path: "a"}, {path: content})

    def test_rejects_new_baseline_migration(self):
        with self.assertRaisesRegex(MigrationError, "baseline"):
            check_snapshots({LEGACY: "a"}, {LEGACY: "a", FOLDER + f"B{VERSION}__baseline.sql": "b"})

    def test_rejects_late_migration(self):
        target = {FOLDER + "V20261209083000124__already_merged.sql": "a"}
        with self.assertRaisesRegex(MigrationError, "newer"):
            check_snapshots(target, target | {FOLDER + f"V{VERSION}__late.sql": "b"})

    def test_protects_baseline_and_its_sql_configuration(self):
        sidecar = LEGACY + ".conf"
        target = {LEGACY: "a", sidecar: "b"}
        for current in ({}, {LEGACY: "other", sidecar: "b"}, {LEGACY: "a"}, {
            LEGACY: "a", sidecar: "changed",
        }):
            with self.assertRaisesRegex(MigrationError, "protected"):
                check_snapshots(target, current)
        with self.assertRaisesRegex(MigrationError, "protected"):
            check_snapshots({LEGACY: "a"}, target)

    def test_preserves_legacy_and_allows_repeatable_and_service_local_versions(self):
        repeatable = FOLDER + "R__refresh_view.sql"
        target = {LEGACY: "a", repeatable: "before"}
        check_snapshots(target, target | {
            repeatable: "after",
            FOLDER + f"V{VERSION}__add_index.sql": "x",
            FOLDER.replace("hello", "identity") + f"V{VERSION}__add_column.sql": "y",
        })


class GitSnapshotTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.git("init", "-q")
        (self.root / FOLDER).mkdir(parents=True)
        (self.root / LEGACY).write_bytes(b"SELECT 1;\n")

    def git(self, *args):
        subprocess.run(
            ["git", "-c", "user.name=test", "-c", "user.email=test@example.invalid",
             "-c", "core.autocrlf=false", *args],
            cwd=self.root, check=True, stdout=subprocess.DEVNULL,
        )

    def test_unchanged_executable_migration_is_not_reported_as_changed(self):
        self.git("add", ".")
        self.git("update-index", "--chmod=+x", LEGACY)
        self.git("commit", "-qm", "executable migration")
        check(self.root, "HEAD")

    def test_detects_edited_migration(self):
        self.git("add", ".")
        self.git("commit", "-qm", "baseline")
        (self.root / LEGACY).write_bytes(b"SELECT 2;\n")
        with self.assertRaisesRegex(MigrationError, "protected"):
            check(self.root, "HEAD")


if __name__ == "__main__":
    unittest.main()
