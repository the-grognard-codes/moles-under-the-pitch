"""Provision, execute and clean the persistence contract inventory."""
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

HERE = Path(__file__).resolve().parent
INVENTORY = json.loads((HERE / "persistence-contracts.json").read_text())
MIGRATIONS = Path("ffb-server/src/main/resources/local-schema")
SCOPED_GRANT = r"mutp\_ci\_%"


def required(name):
    value = os.environ.get(name)
    if not value or '\n' in value or '\r' in value:
        raise ValueError(f"Missing or invalid {name}")
    return value


def query(user, password, port, sql, schema=None, container=None):
    cmd = ["mariadb", "--no-defaults", "--batch", "--raw", "--skip-column-names", "--connect-timeout=5",
           "--user=" + user]
    if container:
        cmd = ["docker", "exec", "-i", "-e", "MYSQL_PWD", container, *cmd, "--protocol=socket"]
    else:
        cmd += ["--protocol=tcp", "--host=127.0.0.1", "--port=" + port]
    if schema:
        cmd.append(schema)
    result = subprocess.run(cmd, input=sql, env={**os.environ, "MYSQL_PWD": password},
                            capture_output=True, text=True)
    if result.returncode:
        # Diagnostics can echo bootstrap SQL and credentials.
        raise RuntimeError(f"MariaDB operation failed for {user} on {schema or 'service'}")
    return result.stdout.strip()


def verify_grants(grants):
    account = r"`mutp_ci`@`[^`]+`"
    usage = rf"GRANT USAGE ON \*\.\* TO {account}(?: IDENTIFIED BY PASSWORD '[^']+')?"
    scoped = rf"GRANT ALL PRIVILEGES ON `{re.escape(SCOPED_GRANT)}`\.\* TO {account}"
    lines = grants.splitlines()
    if len(lines) != 2 or not any(re.fullmatch(usage, x) for x in lines) or not any(re.fullmatch(scoped, x) for x in lines):
        raise ValueError("mutp_ci must have only USAGE and the escaped mutp_ci_ schema grant")


def setup():
    if required("MARIADB_HOST") != "127.0.0.1":
        raise ValueError("Loopback MariaDB service required")
    port = required("MARIADB_PORT")
    if not port.isdecimal() or not 0 < int(port) <= 65535:
        raise ValueError("Invalid MariaDB port")
    admin, password = required("MARIADB_ADMIN_USER"), required("MARIADB_ADMIN_PASSWORD")
    environment_file = required("GITHUB_ENV")
    if admin != "mutp_ci":
        credential = secrets.token_hex(32)
        print("::add-mask::" + credential, flush=True)
        query(admin, password, port,
              f"CREATE USER 'mutp_ci'@'%' IDENTIFIED BY '{credential}';\n"
              f"GRANT ALL ON `{SCOPED_GRANT}`.* TO 'mutp_ci'@'%';", container=os.getenv("BOOTSTRAP_CONTAINER"))
        password = credential
    else:
        print("::add-mask::" + password, flush=True)
    verify_grants(query("mutp_ci", password, port, "SHOW GRANTS"))
    run = secrets.token_hex(12)
    with open(environment_file, "a") as out:
        for key, value in dict(CONTRACT_USER="mutp_ci", CONTRACT_PASSWORD=password, CONTRACT_PORT=port,
                               CONTRACT_RUN=run).items():
            print(f"{key}={value}", file=out)


def run_id():
    run = required("CONTRACT_RUN")
    if not re.fullmatch("[0-9a-f]{24}", run) or required("CONTRACT_USER") != "mutp_ci":
        raise ValueError("Invalid contract invocation")
    return run


def database(sql, schema=None):
    return query("mutp_ci", required("CONTRACT_PASSWORD"), required("CONTRACT_PORT"), sql, schema)


def schema_for(entry):
    identifier = entry["suite"].split(".")[-1].removesuffix("Test").lower()[:31]
    schema = f"mutp_ci_{run_id()}_{identifier}"
    if len(schema) > 64 or not re.fullmatch("[a-z0-9_]+", schema):
        raise ValueError("Invalid contract schema")
    return schema


def ledger():
    return Path(required("RUNNER_TEMP")) / ("contracts-" + run_id())


def fixture(schema, marker):
    # Reuse the exact DDL for the marker exercised by the consumer.
    database("CREATE TABLE ffb_local_schema (version INT NOT NULL PRIMARY KEY); INSERT INTO ffb_local_schema VALUES (6)", schema)
    for path in sorted(MIGRATIONS.glob("[0-9]*.sql")):
        version = int(path.name[:3])
        if version > marker or path.name == "006-spectator-consent.sql":
            continue
        sql = path.read_text()
        if version == 4:
            constraint = database("SELECT CONSTRAINT_NAME FROM information_schema.CHECK_CONSTRAINTS "
                                  "WHERE CONSTRAINT_SCHEMA=DATABASE() AND TABLE_NAME='ffb_prepared_matches' "
                                  "AND CHECK_CLAUSE LIKE '%65536%'", schema)
            if not re.fullmatch("[A-Za-z0-9_]+", constraint):
                raise ValueError("Missing original match size constraint")
            sql = sql.replace("${sizeConstraint}", constraint)
        database(sql, schema)


def report(path, suite, methods):
    root = ET.parse(path).getroot()
    cases = root.findall("testcase")
    if root.tag != "testsuite" or root.get("name") != suite:
        raise ValueError(f"Unexpected Surefire suite for {suite}")
    if not cases or len(cases) != int(root.attrib["tests"]):
        raise ValueError(f"Missing contract test cases: {suite}")
    if any(root.get(k) != "0" for k in ("errors", "failures", "skipped")):
        raise ValueError(f"Failed or skipped contract: {suite}")
    for case in cases:
        if case.get("classname") != suite or any(case.find(k) is not None for k in ("failure", "error", "skipped")):
            raise ValueError(f"Unexpected or unsuccessful case in {suite}: {case.get('name')}")
    if methods and sorted(c.get("name") for c in cases) != sorted(methods):
        raise ValueError(f"Missing or unexpected selected case: {suite}")
    return len(cases)


def run():
    schemas = [schema_for(entry) for entry in INVENTORY]
    if not schemas or len(set(schemas)) != len(schemas):
        raise ValueError("Contract inventory must assign a distinct schema to every suite")
    with ledger().open("x") as created, tempfile.NamedTemporaryFile(dir=required("RUNNER_TEMP")) as secret:
        secret.write(required("CONTRACT_PASSWORD").encode())
        secret.flush()
        for entry, schema in zip(INVENTORY, schemas):
            suite = entry["suite"]
            database(f"CREATE DATABASE `{schema}`")
            print(schema, file=created, flush=True)
            print(f"Running {suite} on fresh schema {schema}", flush=True)
            if "marker" in entry:
                fixture(schema, entry["marker"])
            methods = entry.get("cases", [])
            path = Path(entry["module"], "target/surefire-reports", f"TEST-{suite}.xml")
            path.unlink(missing_ok=True)
            env = {**os.environ, "CONTRACT_SCHEMA": schema,
                   "JAVA_TOOL_OPTIONS": os.getenv("JAVA_TOOL_OPTIONS", "") + " -Xmx1200m",
                   entry["url"]: f"jdbc:mariadb://127.0.0.1:{required('CONTRACT_PORT')}/{schema}",
                   entry["password"]: secret.name if entry["password"].endswith("_FILE") else required("CONTRACT_PASSWORD")}
            subprocess.run(["pwsh", "-NoProfile", "-File", "tools/target-build.ps1", "test", "-Module", entry["module"],
                            "-Test", suite + ("#" + "+".join(methods) if methods else "")], env=env, check=True)
            count = report(path, suite, methods)
            message = f"PASS {suite}: {count} tests, zero skips"
            print(message, flush=True)
            if os.getenv("GITHUB_STEP_SUMMARY"):
                with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
                    print("- " + message, file=summary)


def cleanup():
    if not os.getenv("CONTRACT_RUN") or not ledger().exists():
        return
    allowed = {schema_for(entry) for entry in INVENTORY}
    owned = ledger().read_text().splitlines()
    if not set(owned).issubset(allowed):
        raise ValueError("Unexpected schema in contract cleanup ledger")
    failed = []
    for schema in owned:
        try:
            database(f"DROP DATABASE IF EXISTS `{schema}`")
            print("Dropped " + schema)
        except RuntimeError:
            failed.append(schema)
    if failed:
        raise RuntimeError("Could not drop contract schemas: " + ", ".join(failed))
    ledger().unlink()


if __name__ == "__main__":
    {"setup": setup, "run": run, "cleanup": cleanup}[sys.argv[1]]()
