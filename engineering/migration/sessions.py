"""Create or reuse a synthetic operator session on an offline two-site VM."""
import http.client
from http.cookies import SimpleCookie
import json
import os
from pathlib import Path
import ssl
import sys


NOVA = "novadramasshort.com"
GLOWS = "glowsshort.com"
LAB = Path("/opt/rehearsal")
SESSION = LAB / "private/test-session.json"


def require(value, reason):
    if not value:
        raise RuntimeError(reason)


def run(mode):
    require(mode in ("create", "reuse"), "expected create or reuse")
    require(Path("/var/lib/cloud/data/instance-id").read_text().strip() == "isolated-lab-v1",
            "unexpected instance")
    require({p.name for p in Path("/sys/class/net").iterdir()} == {"lo"}, "external network")
    tls = ssl.create_default_context(cafile=str(LAB / "cert/lab.crt"))
    jar = {}

    def call(route, site=NOVA, host=NOVA, body=None, update=True):
        headers = {"Host": host, "X-Nova-Site": site,
                   "Cookie": "; ".join(f"{k}={v}" for k, v in jar.items())}
        if body is not None:
            headers.update({"Content-Type": "application/json",
                            "X-XSRF-TOKEN": jar["NOVA_XSRF_TOKEN"]})
        # Always use loopback, regardless of the configured site names or DNS.
        conn = http.client.HTTPSConnection("127.0.0.1", 443, context=tls, timeout=35)
        try:
            conn.request("GET" if body is None else "POST", route,
                         None if body is None else json.dumps(body), headers)
            response = conn.getresponse()
            require(response.status == 200, f"unexpected HTTP {response.status} on {route}")
            if update:
                for key, value in response.getheaders():
                    if key.lower() == "set-cookie":
                        for name, item in SimpleCookie(value).items():
                            if name in ("NOVA_SESSION", "NOVA_XSRF_TOKEN"):
                                jar[name] = item.value
            reply = json.load(response)
            require(reply["code"] == 0, f"business result failed on {route}")
            return reply.get("data")
        finally:
            conn.close()

    if mode == "create":
        require(not SESSION.exists(), "session already exists")
        env = dict(line.split("=", 1) for line in (LAB / "private/app.env").read_text().splitlines()
                   if line.startswith(("ADMIN_USERNAME=", "ADMIN_PASSWORD=")))
        require(env["ADMIN_USERNAME"] == "laboperator", "unexpected operator")
        call("/api/auth/csrf")
        call("/api/admin/login", body={"username": env["ADMIN_USERNAME"],
                                       "password": env["ADMIN_PASSWORD"]})
    else:
        jar.update(json.loads(SESSION.read_text()))
    require("NOVA_SESSION" in jar and call("/api/admin/me")["admin"], "session unavailable")
    for site, count in ((NOVA, 1), (GLOWS, 2), (NOVA, 1)):
        require(call("/api/admin/sites", site)["current"] == site, "site selection failed")
        for endpoint in ("logs", "bot-traffic"):
            data = call("/api/admin/" + endpoint + "?page=1&size=5", site)
            require(data["total"] == count, f"{endpoint} fixture mismatch")
    require(not call("/api/admin/me", GLOWS, GLOWS, update=False)["admin"],
            "session leaked to another origin")
    if mode == "create":
        os.umask(0o077)
        with SESSION.open("x") as stream:
            json.dump(jar, stream)
    print("PASS session", mode, "NOVA to GLOWS to NOVA, isolated logs and bot traffic")


if __name__ == "__main__":
    try:
        run(sys.argv[1])
    except RuntimeError as exc:
        sys.exit(str(exc))
    except Exception as exc:
        sys.exit(f"session test failed ({type(exc).__name__})")
