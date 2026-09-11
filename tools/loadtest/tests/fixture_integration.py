"""Disposable Docker integration check; never connects to the operating database."""
from pathlib import Path
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parents[3]


def main():
    prefix = "weasel-fixture-it-" + uuid.uuid4().hex[:10]
    containers = []

    def docker(*args, check=True):
        result = subprocess.run(["docker", *map(str, args)], capture_output=True, text=True)
        if check and result.returncode:
            raise RuntimeError(result.stderr or result.stdout)
        return result

    def start(suffix, *args):
        name = prefix + "-" + suffix
        docker("run", "-d", "--name", name, "--network", prefix, "--label", "purpose=" + prefix, *args)
        containers.append(name)
        return name

    docker("network", "create", "--label", "purpose=" + prefix, prefix)
    try:
        db = start("db", "-e", "POSTGRES_PASSWORD=fixture-only", "pgvector/pgvector:pg18")
        start("redis", "redis:8.2-alpine", "redis-server", "--requirepass", "fixture-only")
        runner = start("java", "-e", "LOAD_TEST_FIXTURE_ACK=YES", "-e", "DB_PROD_URL=jdbc:postgresql://" + db + "/postgres",
                       "-e", "DB_PROD_USERNAME=postgres", "-e", "DB_PROD_PASSWORD=fixture-only",
                       "-e", "REDIS_HOST=" + prefix + "-redis", "-e", "REDIS_PASSWORD=fixture-only",
                       "eclipse-temurin:21-jre", "sleep", "600")
        for _ in range(60):
            if docker("exec", db, "pg_isready", "-U", "postgres", check=False).returncode == 0:
                break
            time.sleep(1)
        else:
            raise RuntimeError("Disposable database did not become ready")

        def sql(command):
            return docker("exec", db, "psql", "-U", "postgres", "-At", "-v", "ON_ERROR_STOP=1", "-c", command).stdout.strip()

        docker("cp", ROOT / "weasel-core/src/main/resources/db/migration/V1__create_user_domain_tables.sql", db + ":/tmp/schema.sql")
        docker("exec", db, "psql", "-U", "postgres", "-v", "ON_ERROR_STOP=1", "-f", "/tmp/schema.sql")
        docker("cp", ROOT / "weasel-api/build/libs/weasel-load-fixture.jar", runner + ":/tmp/fixture.jar")

        def fixture(action, check=True):
            return docker("exec", runner, "java", "-jar", "/tmp/fixture.jar", action,
                          "integration-01", "4", "/tmp/accounts.json", check=check)

        fixture("provision")
        assert sql("select count(distinct google_sub) from user_account where role='ADMIN'") == "4"
        assert docker("exec", runner, "stat", "-c", "%a", "/tmp/accounts.json").stdout.strip() == "600"
        assert fixture("provision", check=False).returncode != 0, "Must not overwrite an existing manifest"
        sql("create table fixture_activity (user_id bigint references user_account(id)); insert into fixture_activity select min(id) from user_account")
        assert fixture("purge-empty", check=False).returncode != 0, "Must not purge accounts with activity"
        assert sql("select count(*) from user_account") == "4", "Deletion must roll back as one transaction"
        assert sql("select count(*) from user_credit_wallet") == "4"
        sql("delete from fixture_activity")
        fixture("purge-empty")
        assert sql("select count(*) from user_account") == "0"
        assert sql("select count(*) from user_credit_wallet") == "0"
        print("PASS: 4 distinct fixtures, 0600 manifest, duplicate refusal, FK rollback, exact empty cleanup")
    finally:
        for name in reversed(containers):
            docker("rm", "-f", "-v", name, check=False)
        docker("network", "rm", prefix, check=False)


if __name__ == "__main__":
    main()
