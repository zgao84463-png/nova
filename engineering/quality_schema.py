"""Offline migration for the small, eight-day playback table. Never edits the event table."""

import gzip
import hashlib
import json
import os
from pathlib import Path
import re

TABLE = "nova_playback_quality"
INDEX = "ix_quality_link_time"
LIMIT = 75000
MAX_BYTES = 64 * 1024 * 1024


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def inspect(cur):
    cur.execute(
        "SELECT engine,data_length+index_length,table_rows FROM information_schema.tables "
        "WHERE table_schema=DATABASE() AND table_name='nova_playback_quality'"
    )
    row = cur.fetchone()
    require(
        row and row[0] == "InnoDB" and row[1] < MAX_BYTES and row[2] < LIMIT,
        "Unexpected playback table size or engine",
    )
    cur.execute(
        "SELECT table_name,collation_name,column_type,is_nullable FROM information_schema.columns "
        "WHERE table_schema=DATABASE() AND table_name IN ('nova_ad_event','nova_playback_quality') "
        "AND column_name='visit_id'"
    )
    columns = {r[0]: r[1:] for r in cur.fetchall()}
    origin, target = columns[TABLE][0], columns["nova_ad_event"][0]
    for value in (origin, target):
        require(
            re.fullmatch("utf8mb4_[a-z0-9_]+", value), "Unsupported visit collation"
        )
    require(columns[TABLE][1:] == ("char(32)", "NO"), "Unexpected playback identifier")
    cur.execute(
        "SELECT index_name,GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM "
        "information_schema.statistics WHERE table_schema=DATABASE() AND table_name='nova_playback_quality' "
        "GROUP BY index_name"
    )
    indexes = dict(cur.fetchall())
    require(indexes.get("PRIMARY") == "visit_id", "Unexpected playback primary key")
    require(
        indexes.get(INDEX, "link_id,created_at") == "link_id,created_at",
        "Index name conflict",
    )
    cur.execute(
        "SELECT COUNT(*),COUNT(DISTINCT visit_id COLLATE "
        + target
        + ") FROM nova_playback_quality"
    )
    count, distinct = cur.fetchone()
    require(
        count == distinct and count <= LIMIT,
        "Cannot migrate playback identifiers losslessly",
    )
    has_index = any(
        (cols + ",").startswith("link_id,created_at,") for cols in indexes.values()
    )
    return dict(before=origin, after=target, addIndex=not has_index, rows=count)


def fingerprint(cur):
    cur.execute("SELECT * FROM nova_playback_quality ORDER BY BINARY visit_id")
    data = json.dumps(
        {"columns": [x[0] for x in cur.description], "rows": cur.fetchall()},
        ensure_ascii=False,
        default=str,
        separators=(",", ":"),
    ).encode("utf8")
    return data, hashlib.sha256(data).hexdigest()


def snapshot(cur, folder, site):
    """Use only while the application is stopped, in its private rollback folder."""
    require(site in ("NOVA", "GLOWS"), "Incorrect site label")
    plan = inspect(cur)
    cur.execute("SHOW CREATE TABLE nova_playback_quality")
    definition = cur.fetchone()[1]
    data, plan["sha256"] = fingerprint(cur)
    destination = Path(folder) / (site + "-quality.json.gz")
    envelope = json.dumps(
        dict(plan=plan, create=definition, data=data.decode("utf8")), ensure_ascii=False
    ).encode("utf8")
    with os.fdopen(
        os.open(str(destination), os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), "wb"
    ) as out:
        out.write(gzip.compress(envelope))
        out.flush()
        os.fsync(out.fileno())
    require(
        gzip.decompress(destination.read_bytes()) == envelope,
        "Playback backup verification failed",
    )
    return plan


def backup_plan(folder, site):
    payload = json.loads(
        gzip.decompress(
            (Path(folder) / (site + "-quality.json.gz")).read_bytes()
        ).decode("utf8")
    )
    require(
        hashlib.sha256(payload["data"].encode("utf8")).hexdigest()
        == payload["plan"]["sha256"],
        "Invalid playback backup",
    )
    return payload["plan"]


def change(cur, plan, undo=False):
    current = inspect(cur)
    original, target = plan["before"], plan["after"]
    require(
        current["after"] == target and current["before"] in (original, target),
        "Playback schema drift",
    )
    required = original if undo else target
    require(re.fullmatch("utf8mb4_[a-z0-9_]+", required), "Bad playback collation")
    data, checksum = fingerprint(cur)
    if not undo:
        require(
            current == {k: v for k, v in plan.items() if k != "sha256"}
            and checksum == plan["sha256"],
            "Playback changed after backup",
        )
    clauses = []
    if current["before"] != required:
        cur.execute(
            "SELECT COUNT(DISTINCT visit_id COLLATE "
            + required
            + ") FROM nova_playback_quality"
        )
        require(cur.fetchone()[0] == current["rows"], "Visit identifiers would collide")
        clauses.append(
            "MODIFY COLUMN visit_id CHAR(32) CHARACTER SET utf8mb4 COLLATE "
            + required
            + " NOT NULL"
        )
    if plan["addIndex"]:
        if undo and not current["addIndex"]:
            cur.execute(
                "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() "
                "AND table_name='nova_playback_quality' AND index_name='ix_quality_link_time'"
            )
            require(cur.fetchone()[0] == 2, "Unexpected playback index")
            clauses.append("DROP INDEX ix_quality_link_time")
        elif not undo and current["addIndex"]:
            clauses.append("ADD INDEX ix_quality_link_time(link_id,created_at)")
    if clauses:
        cur.execute("SET SESSION lock_wait_timeout=5")
        cur.execute("ALTER TABLE nova_playback_quality " + ", ".join(clauses))
    result = inspect(cur)
    require(
        result["before"] == required
        and result["addIndex"] == (undo and plan["addIndex"]),
        "Unexpected result of playback migration",
    )
    require(fingerprint(cur)[1] == checksum, "Playback content mismatch after DDL")
    return result["rows"]
