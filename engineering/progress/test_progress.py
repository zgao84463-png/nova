"""Exercise native InnoDB migrations on a network-disabled disposable MySQL 8."""

from pathlib import Path
import argparse
from concurrent.futures import ThreadPoolExecutor
import os
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parent
BACKEND = ROOT.parents[1] / "backend/src/main"
MAPPER = ET.parse(BACKEND / "resources/mapper/LibraryDao.xml").getroot()
UPSERT = MAPPER.find("insert[@id='saveProgress']").text.strip()
ARGS = re.findall(r"#\{(\w+)\}", UPSERT)
MERGE = next(
    line.split('"')[1]
    for line in (BACKEND / "java/com/shortdrama/service/impl/AccountIdentityServiceImpl.java")
    .read_text(encoding="utf-8")
    .splitlines()
    if "INSERT INTO nova_progress(" in line
)
MYSQL = []


def query(sql, database=None, error=None):
    command = MYSQL + (["--database=" + database] if database else [])
    res = subprocess.run(command, input=sql, capture_output=True, text=True, timeout=25)
    if error:
        if res.returncode == 0 or f"ERROR {error} " not in res.stderr:
            raise AssertionError(f"Expected MySQL {error}, got {res.returncode}: {res.stderr}")
    elif res.returncode:
        raise AssertionError(res.stderr)
    return res.stdout.strip()


def save(user, drama, episode, seconds):
    assert ARGS == ["subject", "id", "episode", "seconds"]
    values = dict(subject=f"'{user}'", id=drama, episode=episode, seconds=seconds)
    return re.sub(r"#\{(\w+)\}", lambda m: str(values[m[1]]), UPSERT) + ";"


class Progress(unittest.TestCase):
    def setUp(self):
        # No fixed names, no remote connection, no deletion of a preexisting schema.
        self.assertEqual(query("SELECT @@skip_networking, @@foreign_key_checks"), "1\t1")
        suffix = secrets.token_hex(6)
        self.a, self.b = ("test_prog_" + site + suffix for site in ("a", "b"))
        self.sites = [self.a, self.b]
        for schema in self.sites:
            query("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4")
            self.addCleanup(query, "DROP DATABASE " + schema)
        query(
            """
            CREATE TABLE nova_shared_drama (id INT PRIMARY KEY) ENGINE=InnoDB;
            CREATE TABLE nova_shared_episode (
                id INT AUTO_INCREMENT PRIMARY KEY, drama_id INT NOT NULL,
                number INT NOT NULL, UNIQUE KEY uk_nova_episode (drama_id,number),
                FOREIGN KEY (drama_id) REFERENCES nova_shared_drama(id) ON DELETE CASCADE
            ) ENGINE=InnoDB;
            INSERT INTO nova_shared_drama VALUES (10),(20),(30),(40);
            INSERT INTO nova_shared_episode(drama_id,number)
                VALUES (10,1),(10,2),(20,1),(20,2),(20,3),(30,1),(40,2);
        """,
            self.a,
        )
        for schema, mapping in zip(
            self.sites, ("(10,10),(20,20),(30,30),(40,40)", "(10,20),(20,10),(30,40),(40,30)")
        ):
            query(
                f"""
                CREATE TABLE nova_user (subject VARCHAR(255) PRIMARY KEY) ENGINE=InnoDB;
                INSERT INTO nova_user VALUES ('guest'),('member');
                CREATE TABLE nova_catalog_local (
                  id INT PRIMARY KEY, shared_id INT NOT NULL UNIQUE, published BOOLEAN DEFAULT TRUE,
                  FOREIGN KEY (shared_id) REFERENCES {self.a}.nova_shared_drama(id)
                ) ENGINE=InnoDB;
                INSERT INTO nova_catalog_local(id, shared_id) VALUES {mapping};
                CREATE TABLE nova_catalog_archive_episode (
                  drama_id INT NOT NULL, number INT NOT NULL, UNIQUE(drama_id,number)
                ) ENGINE=InnoDB;
                INSERT INTO nova_catalog_archive_episode VALUES (10,1),(20,1),(30,2);
                CREATE VIEW nova_episode AS
                  SELECT l.id drama_id, e.number FROM nova_catalog_local l
                  JOIN {self.a}.nova_shared_episode e ON l.shared_id=e.drama_id;
                CREATE TABLE nova_progress (
                  subject VARCHAR(255) NOT NULL, drama_id INT NOT NULL,
                  episode_number INT NOT NULL, seconds DOUBLE NOT NULL DEFAULT 0,
                  updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                  PRIMARY KEY (subject,drama_id),
                  CONSTRAINT fk_nova_progress_user FOREIGN KEY(subject) REFERENCES nova_user(subject),
                  CONSTRAINT fk_nova_progress_episode FOREIGN KEY(drama_id,episode_number)
                    REFERENCES nova_catalog_archive_episode(drama_id,number)
                ) ENGINE=InnoDB;
                INSERT INTO nova_progress VALUES ('member',10,1,7.5,'2021-05-06 07:08:09');
            """,
                schema,
            )

    def stage(self, name, sites=None, error=None):
        sql = (
            (ROOT / (name + ".sql")).read_text(encoding="utf-8").replace("__CATALOG__", self.a)
        )
        for site in sites or self.sites:
            query(sql, site, error)

    def snapshot(self):
        return [
            query("SELECT * FROM nova_progress ORDER BY subject,drama_id", s)
            for s in self.sites
        ]

    def test_player_and_merge(self):
        before = self.snapshot()
        for site in self.sites:
            query(save("member", 10, 2, 30), site, 1452)
        self.stage("activate", error=3819)
        self.stage("prepare")
        self.assertEqual(self.snapshot(), before)
        # Writes between the phases get mapped; the old key still rejects live-only rows.
        for site in self.sites:
            query(save("guest", 20, 1, 8), site)
            query(save("guest", 10, 2, 9), site, 1452)
        self.stage("activate")
        pre_probe = self.snapshot()
        self.stage("verify")
        self.assertEqual(self.snapshot(), pre_probe)
        query(save("member", 10, 2, 12.25), self.a)
        query(save("member", 10, 3, 32.25), self.b)
        query(save("guest", 30, 1, 10), self.a)
        query(save("guest", 40, 1, 11), self.b)
        query(save("guest", 30, 2, 22), self.b)
        query(save("guest", 40, 2, 33), self.a)
        query(save("member", 10, 3, 0), self.a, 1452)
        query(save("guest", 30, 1, 0), self.b, 1452)
        query(save("guest", 30, 2, 0), self.a, 1452)
        query(save("missing", 10, 1, 0), self.a, 1452)
        query(save("member", 999, 1, 0), self.a, 1048)
        query("UPDATE nova_progress SET catalog_drama_id=20 WHERE drama_id=10", self.a, 1452)
        query("UPDATE nova_progress SET episode_number=99 WHERE drama_id=10", self.a, 1452)
        query("DELETE FROM nova_shared_episode WHERE drama_id=20 AND number=3", self.a, 1451)
        query("DELETE FROM nova_catalog_local WHERE id=10", self.a, 1451)
        lookup = (
            "SELECT drama_id,catalog_drama_id,episode_number,seconds FROM nova_progress "
            "WHERE subject='member' AND drama_id=10"
        )
        self.assertEqual(query(lookup, self.a), "10\t10\t2\t12.25")
        self.assertEqual(query(lookup, self.b), "10\t20\t3\t32.25")
        # Exercise the real guest merge, including its updated_at arbitration.
        merge = MERGE.replace("?", "'member'", 1).replace("?", "'guest'", 1)
        query(
            save("guest", 10, 1, 51)
            + "UPDATE nova_progress SET updated_at='2020-01-01' WHERE subject='guest';"
            + merge,
            self.a,
        )
        self.assertEqual(query(lookup, self.a), "10\t10\t2\t12.25")
        query(
            "UPDATE nova_progress SET updated_at='2019-01-01' WHERE subject='member';" + merge,
            self.a,
        )
        self.assertEqual(query(lookup, self.a), "10\t10\t1\t51")
        self.assertEqual(query(lookup, self.b), "10\t20\t3\t32.25")
        self.assertEqual(
            query("SELECT COUNT(*) FROM nova_progress WHERE subject='member'", self.a), "4"
        )
        frozen = self.snapshot()
        self.stage("restore-archive", error=1452)
        self.stage("unprepare", error=3819)
        self.stage("prepare", error=3819)
        self.assertEqual(self.snapshot(), frozen)

    def test_reversible_before_new_data(self):
        before = self.snapshot()
        self.stage("prepare")
        self.stage("activate")
        self.stage("verify")
        self.assertEqual(before, self.snapshot())
        self.stage("restore-archive")
        self.stage("unprepare")
        self.assertEqual(before, self.snapshot())
        for site in self.sites:
            query(save("guest", 10, 2, 1), site, 1452)
        self.stage("prepare")
        self.stage("unprepare")
        self.assertEqual(before, self.snapshot())

    def test_preflight_blocks_stale_catalogue(self):
        query(save("guest", 30, 2, 1), self.a)
        before = self.snapshot()
        self.stage("prepare", [self.a], 3819)
        self.assertEqual(before, self.snapshot())
        self.assertEqual(
            query(
                "SELECT COUNT(*) FROM information_schema.statistics "
                "WHERE table_schema=DATABASE() AND index_name='uq_progress_mapping'",
                self.a,
            ),
            "0",
        )

    def test_reject_wrong_parent_and_missing_trigger(self):
        # A secondary schema may also expose the shared table under a view alias.
        query(
            f"CREATE VIEW nova_shared_episode AS SELECT * FROM {self.a}.nova_shared_episode",
            self.b,
        )
        sql = (ROOT / "prepare.sql").read_text(encoding="utf-8").replace("__CATALOG__", self.b)
        query(sql, self.b, 3819)
        self.stage("prepare")
        query("DROP TRIGGER nova_progress_map_insert", self.a)
        self.stage("activate", [self.a], 3819)
        query(save("guest", 10, 2, 3), self.a, 1452)

    def test_new_episode_and_unpublished_probe_scope(self):
        self.stage("prepare")
        self.stage("activate")
        query("INSERT INTO nova_shared_episode(drama_id,number) VALUES (10,7)", self.a)
        query(save("guest", 10, 7, 51), self.a)
        query(save("guest", 20, 7, 61), self.b)
        query(save("guest", 10, 7, 51), self.b, 1452)
        query("UPDATE nova_catalog_local SET published=0", self.b)
        before = self.snapshot()
        self.stage("verify", [self.b], 3819)
        self.assertEqual(before, self.snapshot())

    def test_saves_during_ddl(self):
        # Autocommit writes on the old-and-new overlap must survive every phase.
        def writes(site, start):
            sql = "\n".join(
                save("member", 10, 1, start + i) + " DO SLEEP(0.025);" for i in range(40)
            )
            query(sql, site)

        with ThreadPoolExecutor(max_workers=2) as pool:
            pending = [pool.submit(writes, site, i * 100) for i, site in enumerate(self.sites)]
            self.stage("prepare")
            self.stage("activate")
            for result in pending:
                result.result()
        for site, expected in zip(self.sites, ("10\t39", "20\t139")):
            self.assertEqual(
                query(
                    "SELECT catalog_drama_id, seconds FROM nova_progress "
                    "WHERE subject='member' AND drama_id=10",
                    site,
                ),
                expected,
            )
        self.stage("verify")

    def test_empty_site_and_rollback_transaction(self):
        query("DELETE FROM nova_progress", self.b)
        before = self.snapshot()
        self.stage("prepare")
        self.stage("activate")
        self.stage("verify")
        for site in self.sites:
            query("START TRANSACTION;" + save("guest", 10, 2, 1) + "ROLLBACK;", site)
        self.assertEqual(self.snapshot(), before)

    def test_mvc_release(self):
        if not options.mvc_jar:
            self.skipTest("Pass --mvc-jar and --spring-test to exercise the running version")
        self.assertEqual(os.name, "nt", "This JDBC probe needs a Windows named pipe")
        self.assertTrue(options.spring_test and options.spring_test.is_file())
        self.stage("prepare")
        self.stage("activate")
        for schema in self.sites:
            query(
                f"""
                ALTER TABLE nova_user
                  ADD COLUMN display_name VARCHAR(255),
                  ADD COLUMN email VARCHAR(255),
                  ADD COLUMN avatar VARCHAR(255),
                  ADD COLUMN status VARCHAR(20) DEFAULT 'ACTIVE',
                  ADD COLUMN account_kind VARCHAR(20);
                CREATE TABLE nova_guest_identity(
                  token_hash CHAR(64) PRIMARY KEY, subject VARCHAR(255) NOT NULL,
                  expires_at DATETIME NOT NULL, claimed BOOLEAN NOT NULL DEFAULT 0
                ) ENGINE=InnoDB;
                CREATE OR REPLACE VIEW nova_episode AS
                  SELECT e.id, l.id drama_id, e.number, 'Fixture' title,
                         '/fixture.mp4' video_url, 1 sample
                  FROM nova_catalog_local l JOIN {self.a}.nova_shared_episode e
                    ON l.shared_id=e.drama_id;
            """,
                schema,
            )
        with tempfile.TemporaryDirectory(prefix="progress_mvc_") as temp:
            folder = Path(temp)
            # Load only compiled classes, dependencies and the mapper from a trusted Boot JAR.
            with zipfile.ZipFile(options.mvc_jar) as archive:
                for path in archive.namelist():
                    if (
                        re.fullmatch(r"BOOT-INF/lib/[\w.+-]+\.jar", path)
                        or re.fullmatch(r"BOOT-INF/classes/com/shortdrama/[\w/$]+\.class", path)
                        or path == "BOOT-INF/classes/mapper/LibraryDao.xml"
                    ):
                        archive.extract(path, folder)
            classpath = os.pathsep.join(
                [".", "BOOT-INF/classes", "BOOT-INF/lib/*", str(options.spring_test.resolve())]
            )
            commands = [
                [
                    "javac",
                    "-encoding",
                    "UTF-8",
                    "-cp",
                    classpath,
                    "-d",
                    ".",
                    str(ROOT / "ProgressMvcProbe.java"),
                ],
                ["java", "-cp", classpath, "ProgressMvcProbe", options.socket, self.a, self.b],
            ]
            for command in commands:
                result = subprocess.run(command, cwd=folder, capture_output=True, timeout=75)
                self.assertEqual(
                    result.returncode,
                    0,
                    (result.stderr or result.stdout).decode("utf8", "replace")[-1900:],
                )
            self.assertIn(b"PASS MVC primary", result.stdout)
            self.assertIn(b"PASS MVC secondary", result.stdout)

    def test_native_backup_and_release(self):
        with tempfile.TemporaryDirectory(prefix="progress_sql_") as temp:
            root = Path(temp).resolve()
            conf = root / "mysql.cnf"
            conf.write_text("[client]\nuser=root\n", encoding="ascii")
            target = root / "backup"
            args = [
                "--primary",
                self.a,
                "--secondary",
                self.b,
                "--backup",
                str(target),
                "--revision",
                "a" * 40,
                "--socket",
                options.socket,
                "--port",
                "0",
                "--bin-dir",
                str(Path(shutil.which("mysql")).parent),
                "--defaults-file",
                str(conf),
            ]

            def deploy(action, should_pass=True):
                res = subprocess.run(
                    [sys.executable, "-IB", str(ROOT / "rollout.py"), action, *args],
                    capture_output=True,
                    text=True,
                    timeout=55,
                )
                self.assertEqual(res.returncode == 0, should_pass, res.stdout + res.stderr)
                return res.stdout

            before = self.snapshot()
            deploy("activate", False)
            self.assertIn("Verified both backups", deploy("prepare"))
            deploy("prepare", False)
            marker = target / "prepared.sha256"
            proof = marker.read_text()
            marker.write_text("incomplete")
            deploy("activate", False)
            marker.write_text(proof)
            saved = (target / "glows.sql").read_bytes()
            self.assertIn(b"fk_nova_progress_episode", saved)
            self.assertIn(b"INSERT INTO `nova_progress`", saved)
            (target / "glows.sql").write_bytes(saved[:-16])
            deploy("activate", False)
            query(save("guest", 10, 2, 1), self.b, 1452)
            (target / "glows.sql").write_bytes(saved)
            self.assertEqual(deploy("activate").count("PASS progress"), 2)
            self.assertEqual(deploy("verify").count("PASS progress"), 2)
            self.assertEqual(before, self.snapshot())
            # Verify a native dump restores the original rows and old constraint.
            self.stage("restore-archive")
            self.stage("unprepare")
            for site, label in zip(self.sites, ["nova", "glows"]):
                query("DROP TABLE nova_progress; DROP TABLE nova_catalog_local;", site)
                query((target / (label + ".sql")).read_text(encoding="utf-8"), site)
                query(save("guest", 10, 2, 1), site, 1452)
            self.assertEqual(before, self.snapshot())


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--socket", required=True, help="Local test-only socket or Windows pipe name"
    )
    parser.add_argument("--mvc-jar", type=Path)
    parser.add_argument("--spring-test", type=Path)
    options, tests = parser.parse_known_args()
    MYSQL[:] = [
        "mysql",
        "--no-defaults",
        "--protocol=" + ("PIPE" if os.name == "nt" else "SOCKET"),
        "--socket=" + options.socket,
        "--user=root",
        "--skip-reconnect",
        "--batch",
        "--skip-column-names",
        "--raw",
        "--default-character-set=utf8mb4",
    ]
    unittest.main(argv=["test_progress", *tests], verbosity=2)
