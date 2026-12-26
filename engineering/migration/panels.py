"""Exercise the provisioned dashboard against local synthetic services only."""
import base64
import json
from pathlib import Path
import sys
import time
import urllib.request


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def verify():
    require(Path("/var/lib/cloud/data/instance-id").read_text().strip() == "isolated-lab-v1",
            "unexpected lab identity")
    require({p.name for p in Path("/sys/class/net").iterdir()} == {"lo"}, "external interface")
    config = Path("/opt/shortdrama-monitoring/private/runtime.env")
    env = dict(line.split("=", 1) for line in config.read_text().splitlines()
               if line and not line.startswith("#"))
    require((env["NOVA_MON_DB"], env["GLOWS_MON_DB"]) == ("lab_nova", "lab_glows"),
            "unexpected databases")
    login = f'{env["GF_SECURITY_ADMIN_USER"]}:{env["GF_SECURITY_ADMIN_PASSWORD"]}'
    headers = {"Authorization": "Basic " + base64.b64encode(login.encode()).decode(),
               "Content-Type": "application/json", "Accept": "application/json"}
    local = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())

    def query(path, data=None):
        body = None if data is None else json.dumps(data).encode()
        req = urllib.request.Request("http://127.0.0.1:19300/api/" + path, body, headers)
        with local.open(req, timeout=30) as response:
            return json.load(response)

    require(query("v1/provisioning/contact-points") == [], "unexpected notification receiver")
    require(query("v1/provisioning/policies")["receiver"] == "empty", "delivery enabled")
    panels = query("dashboards/uid/studio-ops")["dashboard"]["panels"]
    require(len(panels) == 19 and sum(p["type"] == "alertlist" for p in panels) == 1,
            "dashboard layout mismatch")
    end = int(time.time() * 1000)
    expected = {site + offset for site in (10, 20) for offset in range(9)}
    for panel in panels:
        if panel["type"] == "alertlist":
            continue
        pid = panel["id"]
        require(pid in expected and len(panel["targets"]) == 1, "unexpected panel")
        expected.remove(pid)
        model = dict(panel["targets"][0], intervalMs=60000, maxDataPoints=360)
        source = "studio-nova" if pid < 20 else "studio-glows"
        if pid % 10 == 0:
            source = "studio-health"
        require(model["datasource"]["uid"] == source, f"panel {pid} data source")
        result = query("ds/query", {"queries": [model], "from": str(end - 3600000),
                                    "to": str(end)})["results"]["A"]
        require(result and not result.get("error"), f"panel {pid} query failed")
        if pid % 10 < 6:
            value = result["frames"][0]["data"]["values"][-1][-1]
            require(value is not None, f"panel {pid} missing result")
            if pid % 10 == 0:
                require(value == 1, f"site health panel {pid} failed")
    require(not expected, "missing panels")
    groups = query("prometheus/grafana/api/v1/rules")["data"]["groups"]
    rules = [rule for group in groups for rule in group["rules"]]
    require(len(rules) == 8 and all(r.get("health") == "ok" and not r.get("lastError")
                                    and r.get("state") == "inactive" for r in rules),
            "unhealthy or active rule")
    print("PASS 18 queries, 1 alert list, 8 healthy rules, 0 contacts")


if __name__ == "__main__":
    try:
        verify()
    except RuntimeError as exc:
        sys.exit(str(exc))
    except Exception as exc:
        # Do not log API bodies, headers, environment values or credentials.
        sys.exit(f"dashboard verification failed ({type(exc).__name__})")
