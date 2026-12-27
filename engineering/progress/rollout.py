"""Back up and operate the two progress schemas with native MySQL 8 clients."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

HERE = Path(__file__).resolve().parent
SCRIPTS = ("prepare", "activate", "verify", "restore-archive", "unprepare")


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main(args):
    sites = {"nova": args.primary, "glows": args.secondary}
    require(
        len(set(sites.values())) == 2
        and all(re.fullmatch("[A-Za-z][A-Za-z0-9_]{0,63}", s) for s in sites.values()),
        "expected distinct site schemas",
    )
    require(re.fullmatch("[0-9a-f]{40}", args.revision), "revision must be a commit ID")
    os.umask(0o077)
    connection = [
        "--defaults-file=" + str(args.defaults_file.resolve()),
        "--protocol=" + ("PIPE" if os.name == "nt" else "SOCKET"),
        "--socket=" + args.socket,
    ]
    mysql = str(args.bin_dir / "mysql")
    dump = str(args.bin_dir / "mysqldump")

    def run(cmd, sql=None, output=subprocess.PIPE):
        res = subprocess.run(cmd, input=sql, stdout=output, stderr=subprocess.PIPE, timeout=45)
        if res.returncode:
            # Never print SQL values or raw diagnostics on a remote command console.
            error = re.search(rb"ERROR (\d+)", res.stderr)
            raise RuntimeError(
                "client error " + (error[1].decode() if error else str(res.returncode))
            )
        return res.stdout

    def query(site, sql):
        return (
            run(
                [
                    mysql,
                    *connection,
                    "--connect-timeout=5",
                    "--batch",
                    "--skip-column-names",
                    "--skip-reconnect",
                    "--database=" + sites[site],
                ],
                sql.encode(),
            )
            .decode()
            .strip()
        )

    def execute(site, name):
        print(site, name, flush=True)
        sql = (HERE / (name + ".sql")).read_text(encoding="utf-8")
        result = query(site, sql.replace("__CATALOG__", args.primary))
        if name == "prepare":
            require(
                re.fullmatch(r"PREPARED\t[0-9]+\t[0-9]+", result),
                "unexpected preparation report",
            )
            print(site, "rows / unchanged", *result.split()[1:], flush=True)
        if name == "verify":
            require(
                result == "PASS progress insert, update, read and rollback", "probe incomplete"
            )
            print(site, result, flush=True)

    # Confirm both connections and the mapping to the intended catalogue before any DDL.
    for site in sites:
        info = query(
            site,
            "SELECT @@port,@@read_only,@@foreign_key_checks,"
            "VERSION(),@@server_uuid,@@skip_networking",
        ).split("\t")
        require(
            len(info) == 6 and info[:3] == [str(args.port), "0", "1"], "wrong server or checks"
        )
        require(
            re.match(r"^8\.0\.(\d+)", info[3])
            and int(info[3].split(".")[2].split("-")[0]) >= 23,
            "expected MySQL 8.0.23 or later 8.0",
        )
        if args.port == 0:
            require(info[5] == "1", "test socket must be network isolated")
        if site == "nova":
            server = info[4]
        require(server == info[4], "different server")
        present = query(
            site,
            "SELECT COUNT(*) FROM information_schema.key_column_usage "
            "WHERE table_schema=DATABASE() AND table_name='nova_catalog_local' "
            "AND column_name='shared_id' AND referenced_table_schema='"
            + args.primary
            + "' AND referenced_table_name='nova_shared_drama' AND referenced_column_name='id'",
        )
        require(present == "1", "wrong shared catalogue")
        missing = query(
            site,
            "SELECT COUNT(*) FROM nova_progress p "
            "LEFT JOIN nova_episode e ON e.drama_id=p.drama_id AND e.number=p.episode_number "
            "LEFT JOIN nova_user u ON u.subject=p.subject "
            "WHERE e.drama_id IS NULL OR u.subject IS NULL",
        )
        require(missing == "0", "progress has unmatched rows")

    if args.action == "verify":
        for site in sites:
            execute(site, "verify")
        return

    folder = args.backup
    require(
        folder.is_absolute() and not folder.is_symlink(), "use a private absolute backup path"
    )
    identity = dict(
        revision=args.revision,
        sites=sites,
        server=server,
        runner=sha(Path(__file__)),
        scripts={n: sha(HERE / (n + ".sql")) for n in SCRIPTS},
    )
    manifest = folder / "manifest.json"
    prepared = folder / "prepared.sha256"
    if args.action == "prepare":
        folder.mkdir(mode=0o700, exist_ok=False)
        for site, schema in sites.items():
            counts = (
                "SELECT (SELECT COUNT(*) FROM nova_catalog_local), COUNT(*) FROM nova_progress"
            )
            before = list(map(int, query(site, counts).split()))
            path = folder / (site + ".sql")
            with path.open("xb") as output:
                run(
                    [
                        dump,
                        *connection,
                        "--single-transaction",
                        "--skip-lock-tables",
                        "--set-gtid-purged=OFF",
                        "--no-tablespaces",
                        "--hex-blob",
                        "--complete-insert",
                        "--skip-extended-insert",
                        "--skip-add-drop-table",
                        "--triggers",
                        schema,
                        "nova_catalog_local",
                        "nova_progress",
                    ],
                    output=output,
                )
                output.flush()
                os.fsync(output.fileno())
            raw = path.read_bytes()
            after = list(map(int, query(site, counts).split()))
            for i, table in enumerate((b"nova_catalog_local", b"nova_progress")):
                quoted = b"`" + table + b"`"
                require(b"CREATE TABLE " + quoted in raw, "missing DDL")
                count = sum(
                    line.startswith(b"INSERT INTO " + quoted) for line in raw.splitlines()
                )
                require(
                    min(before[i], after[i]) <= count <= max(before[i], after[i]),
                    "backup count outside live range",
                )
                print(site, "backup", table.decode(), count, flush=True)
            require(
                b"fk_nova_progress_episode" in raw and b"fk_nova_progress_user" in raw,
                "original progress constraints absent",
            )
        with manifest.open("x") as stream:
            json.dump(
                dict(identity=identity, backups={s: sha(folder / (s + ".sql")) for s in sites}),
                stream,
            )
            stream.flush()
            os.fsync(stream.fileno())

    saved = json.loads(manifest.read_text())
    require(saved["identity"] == identity, "backup belongs to a different deployment")
    for site in sites:
        require(saved["backups"][site] == sha(folder / (site + ".sql")), "backup mismatch")
    print("Verified both backups", args.revision, flush=True)
    if args.action == "prepare":
        for site in ("glows", "nova"):
            execute(site, "prepare")
        with prepared.open("x") as stream:
            stream.write(sha(manifest))
            stream.flush()
            os.fsync(stream.fileno())
        print("Both sites prepared; archive keys retained", flush=True)
    elif args.action == "activate":
        require(prepared.read_text() == sha(manifest), "missing two-site preparation proof")
        for site in sites:
            present = query(
                site,
                "SELECT COUNT(*) FROM information_schema.referential_constraints "
                "WHERE constraint_schema=DATABASE() AND table_name='nova_progress' "
                "AND constraint_name IN ('fk_nova_progress_episode',"
                "'fk_nova_progress_user','fk_progress_mapping','fk_progress_episode')",
            )
            require(present == "4", "both sites must be in prepared state before cutover")
        for site in ("glows", "nova"):
            execute(site, "activate")
            execute(site, "verify")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["prepare", "activate", "verify"])
    parser.add_argument("--primary", required=True)
    parser.add_argument("--secondary", required=True)
    parser.add_argument("--backup", type=Path, required=True)
    parser.add_argument("--revision", required=True)
    parser.add_argument("--socket", required=True)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--bin-dir", type=Path, required=True)
    parser.add_argument("--defaults-file", type=Path, required=True)
    try:
        main(parser.parse_args())
    except RuntimeError as exc:
        sys.exit("STOP " + str(exc))
    except Exception as exc:
        sys.exit("STOP " + type(exc).__name__)
