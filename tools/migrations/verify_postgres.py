"""Test Flyway on disposable PostgreSQL databases inside a private Docker network."""

import argparse
import subprocess
import tempfile
import time
import uuid
from contextlib import contextmanager
from pathlib import Path

from migration import LOCATION, ROOT, MigrationError, check, git


FLYWAY_IMAGE = "redgate/flyway:12.4.0"
POSTGRES_IMAGE = "postgres:16"
# One Flyway command; keeps a blocked migration from consuming the whole CI job.
FLYWAY_TIMEOUT_SECONDS = 300


def docker(*args, **kwargs):
    subprocess.run(["docker", *args], check=True, **kwargs)


@contextmanager
def postgres():
    network = "qflow-flyway-" + uuid.uuid4().hex
    container = network + "-pg"
    password = uuid.uuid4().hex
    docker("network", "create", "--internal", network)
    try:
        docker(
            "run", "--detach", "--rm", "--name", container, "--network", network,
            "--env", f"POSTGRES_PASSWORD={password}", "--env", "TZ=UTC", POSTGRES_IMAGE,
        )
        try:
            for _ in range(60):
                result = subprocess.run(
                    ["docker", "exec", container, "pg_isready", "-h", "127.0.0.1", "-U", "postgres"],
                    stdout=subprocess.DEVNULL,
                )
                if result.returncode == 0:
                    break
                time.sleep(1)
            else:
                docker("logs", container)
                raise MigrationError("Disposable PostgreSQL did not become ready within 60 seconds.")
            yield network, container
        finally:
            docker("rm", "-fv", container)
    finally:
        docker("network", "rm", network)


def flyway(server, database, owner, password, directory, command):
    network, container = server
    name = f"{network}-flyway-{uuid.uuid4().hex[:8]}"
    try:
        run_flyway(name, network, container, database, owner, password, directory, command)
    except subprocess.TimeoutExpired:
        subprocess.run(["docker", "rm", "-f", name], stdout=subprocess.DEVNULL, check=False)
        raise MigrationError(
            f"Flyway {command} on {database} exceeded {FLYWAY_TIMEOUT_SECONDS} seconds. "
            "Check for lock waits in the migration."
        ) from None


def run_flyway(name, network, container, database, owner, password, directory, command):
    docker(
        "run", "--rm", "--name", name, "--network", network,
        "--mount", f"type=bind,source={directory},target=/flyway/sql,readonly",
        "--env", f"FLYWAY_URL=jdbc:postgresql://{container}:5432/{database}",
        "--env", f"FLYWAY_USER={owner}", "--env", f"FLYWAY_PASSWORD={password}",
        "--env", "FLYWAY_LOCATIONS=filesystem:/flyway/sql",
        "--env", "FLYWAY_DEFAULT_SCHEMA=public",
        "--env", "FLYWAY_SCHEMAS=public",
        "--env", "FLYWAY_TABLE=flyway_schema_history",
        "--env", "FLYWAY_VALIDATE_ON_MIGRATE=true",
        "--env", "FLYWAY_OUT_OF_ORDER=false",
        "--env", "FLYWAY_CLEAN_DISABLED=true",
        "--env", "FLYWAY_VALIDATE_MIGRATION_NAMING=true",
        "--env", "FLYWAY_BASELINE_ON_MIGRATE=false",
        # Matches spring.flyway.postgresql.transactional-lock; required by CREATE INDEX CONCURRENTLY.
        "--env", "FLYWAY_POSTGRESQL_TRANSACTIONAL_LOCK=false",
        "--env", "FLYWAY_INIT_SQL=SET TIME ZONE 'UTC'",
        FLYWAY_IMAGE, command,
        timeout=FLYWAY_TIMEOUT_SECONDS,
    )


def verify(base):
    target, current = check(ROOT, base)
    services = sorted({path.split("/")[1] for path in target.keys() | current.keys()})
    if not services:
        raise MigrationError("No Flyway migration locations found.")

    with tempfile.TemporaryDirectory(prefix="qflow-flyway-") as temporary, postgres() as server:
        for index, service in enumerate(services):
            previous = Path(temporary) / service
            previous.mkdir()
            prefix = f"services/{service}/{LOCATION}/"
            for path, (mode, blob) in target.items():
                if path.startswith(prefix):
                    if mode != "100644":
                        raise MigrationError(f"{path}: expected a regular migration file.")
                    file = previous / path.removeprefix(prefix)
                    file.parent.mkdir(parents=True, exist_ok=True)
                    file.write_bytes(git(ROOT, "cat-file", "blob", blob))

            candidate = ROOT / prefix
            owner = f"migration_owner_{index}"
            password = uuid.uuid4().hex
            docker(
                "exec", server[1], "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", "postgres",
                "-c", f"CREATE ROLE {owner} LOGIN PASSWORD '{password}'",
            )
            for scenario in ("fresh", "upgrade"):
                print(f"Testing {service}: {scenario}", flush=True)
                database = f"{scenario}_{index}"
                docker("exec", server[1], "createdb", "-U", "postgres", "-O", owner, database)
                if scenario == "upgrade":
                    flyway(server, database, owner, password, previous, "migrate")
                flyway(server, database, owner, password, candidate, "migrate")
                flyway(server, database, owner, password, candidate, "validate")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True)
    args = parser.parse_args()
    try:
        verify(args.base)
    except (MigrationError, OSError) as error:
        parser.exit(1, f"Migration verification failed: {error}\n")
    except subprocess.CalledProcessError as error:
        # Docker arguments include the disposable database password.
        parser.exit(1, f"Migration verification command failed (exit {error.returncode}). See logs above.\n")


if __name__ == "__main__":
    main()
