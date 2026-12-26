"""Offline validation of the two-site Grafana provisioning files. No secrets or network."""

import configparser
import json
import re
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent


def read_yaml(name):
    return yaml.safe_load((ROOT / "provisioning" / name).read_text("utf-8"))


def main():
    config = configparser.RawConfigParser()
    config.read(ROOT / "grafana.ini", encoding="utf-8")
    assert config.get("server", "http_addr") == "127.0.0.1"
    for section, field in (
        ("auth.anonymous", "enabled"),
        ("smtp", "enabled"),
        ("users", "allow_sign_up"),
        ("public_dashboards", "enabled"),
        ("snapshots", "external_enabled"),
        ("analytics", "reporting_enabled"),
        ("plugins", "plugin_admin_enabled"),
    ):
        assert not config.getboolean(section, field)
    assert config.getboolean("unified_alerting", "execute_alerts")
    ds = {
        row["uid"]: row for row in read_yaml("datasources/studio.yaml")["datasources"]
    }
    assert set(ds) == {"studio-nova", "studio-glows", "studio-health"}
    endpoints = {
        "nova": "https://novadramasshort.com/api/health",
        "glows": "https://glowsshort.com/api/health",
    }
    assert set(ds["studio-health"]["jsonData"]["allowedHosts"]) == set(
        endpoints.values()
    )
    for key in endpoints:
        db = ds["studio-" + key]
        assert (
            not db["editable"] and db["type"] == "mysql" and db["url"] == "$STUDIO_SQL"
        )
        assert db["secureJsonData"]["password"] == "$" + key.upper() + "_MON_PASSWORD"
        assert db["jsonData"]["database"] == "$" + key.upper() + "_MON_DB"
        assert db["jsonData"]["maxOpenConns"] <= 2
    board = json.loads((ROOT / "dashboards/studio.json").read_text("utf-8"))
    panels = {panel["id"]: panel for panel in board["panels"]}
    assert len(panels) == len(board["panels"]) == 19
    assert panels[40]["type"] == "alertlist"
    assert board["timezone"] == "Etc/GMT+7" and board["refresh"] == "1m"
    sql = (ROOT / "views.sql").read_text("utf-8")
    names = set(re.findall(r"CREATE SQL SECURITY DEFINER VIEW (\w+)", sql))
    assert len(names) == 3
    assert not re.search(
        r"\b(INSERT|UPDATE|DELETE|ALTER|DROP|TRUNCATE|GRANT)\b", sql, re.I
    )

    def validate(target, key):
        if target["datasource"]["type"] == "mysql":
            assert target["datasource"]["uid"] == "studio-" + key
            text = target["rawSql"]
            assert text.startswith("SELECT ") and ";" not in text
            assert set(re.findall(r"\bFROM (\w+)", text)) <= names
            assert "nova_system_log" not in text and "nova_bot_traffic" not in text
        else:
            assert target["datasource"]["uid"] == "studio-health"
            assert target["url"] == endpoints[key] and target["url_options"] == {
                "method": "GET"
            }
            assert target["parser"] == "jq-backend"

    for panel in panels.values():
        for target in panel.get("targets", []):
            validate(target, "nova" if panel["id"] < 20 else "glows")
    groups = read_yaml("alerting/studio.yaml")["groups"]
    seen = set()
    assert len(groups) == 2
    for group in groups:
        assert group["interval"] == "1m" and len(group["rules"]) == 4
        for rule in group["rules"]:
            assert (
                rule["annotations"]["__dashboardUid__"] == board["uid"]
                and not rule["isPaused"]
            )
            site = rule["labels"]["site"].lower()
            assert (
                panels[int(rule["annotations"]["__panelId__"])]["title"]
                .lower()
                .startswith(site)
            )
            validate(rule["data"][0]["model"], site)
            seen.add((site, rule["labels"]["signal"]))
    assert seen == {
        (s, k) for s in endpoints for k in ["health", "http", "slow", "error"]
    }
    silence = read_yaml("alerting/local-only.yaml")
    assert not silence.get("contactPoints")
    assert silence["policies"][0]["receiver"] == "empty"
    assert silence["policies"][0]["routes"][0]["mute_time_intervals"] == [
        "studio-local-only"
    ]
    assert silence["muteTimes"][0]["time_intervals"][0]["times"] == [
        {"start_time": "00:00", "end_time": "24:00"}
    ]
    print(
        "PASS: 19 panels, 8 alerts, 2 site-scoped MySQL sources, restricted probes, local delivery only"
    )


if __name__ == "__main__":
    main()
