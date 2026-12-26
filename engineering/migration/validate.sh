#!/usr/bin/env bash
# This is a verification tool for the offline guest, never a deployment command.
set -euo pipefail
cd -- "$(dirname -- "$0")"
export PATH=/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin
export LC_ALL=C
refuse() { printf 'REFUSED: %s\n' "$1" >&2; exit 2; }
[[ $(id -u) = 0 && -r /opt/rehearsal/private/client.cnf ]] || refuse 'missing lab context'
[[ $(cat /var/lib/cloud/data/instance-id) = isolated-lab-v1 ]] || refuse 'unknown instance'
[[ $(ls -1 /sys/class/net) = lo ]] || refuse 'guest has a non-loopback interface'
[[ -S /opt/shortdrama-mysql/run/mysql.sock ]] || refuse 'missing isolated database socket'
# getent ahostsv4 can filter out loopback on a guest without physical NICs.
# Explicitly use no AI_ADDRCONFIG flag and check every address family.
python3 -I - <<'PY' || refuse 'unexpected site resolution'
import socket
import sys
for site in ("novadramasshort.com", "glowsshort.com"):
    addresses = socket.getaddrinfo(site, 443, socket.AF_UNSPEC, socket.SOCK_STREAM, 0, 0)
    if {item[4][0] for item in addresses} != {"127.0.0.1"}:
        sys.exit(1)
PY
[[ -s /opt/rehearsal/sites.sha256 && -s /opt/rehearsal/cert/lab.crt ]] || refuse 'missing fixtures'
[[ -f ./fixtures.yaml && -f ./database.yaml && -f ./schema.sql ]] || refuse 'incomplete suite'
(( $# <= 1 )) || refuse 'unexpected arguments'
case "${1:-full}" in
    database|fingerprint) suite=database.yaml ;;
    full) suite=goss.yaml ;;
    *) refuse 'expected database, fingerprint or full' ;;
esac
run_suite() {
    env -i PATH="$PATH" HOME=/nonexistent LC_ALL=C.UTF-8 \
        goss --gossfile "$suite" --vars fixtures.yaml validate --format documentation --max-concurrent 2
}
if [[ ${1:-full} != fingerprint ]]; then
    run_suite
    exit
fi

# Compare two idle, synthetic MySQL instances. Never print table contents or credentials.
for name in shortdrama nova-monitor; do
    [[ $(systemctl show -p ActiveState --value "$name.service") = inactive ]] || refuse 'stop lab writers first'
done
run_suite >&2
sql() {
    env -i PATH="$PATH" HOME=/nonexistent LC_ALL=C.UTF-8 \
        mysql --defaults-file=/opt/rehearsal/private/client.cnf --protocol=socket \
        --socket=/opt/shortdrama-mysql/run/mysql.sock --batch --skip-column-names "$@"
}
schemas="table_schema IN ('lab_nova','lab_glows')"
objects="FROM information_schema.tables WHERE $schemas AND table_type='BASE TABLE'"
[[ $(sql -e "SELECT COUNT(*) $objects AND table_name NOT REGEXP '^[a-zA-Z0-9_]+$'") = 0 ]] || refuse 'unsafe table name'
tables=$(sql -e "SELECT COUNT(*) $objects")
views=$(sql -e "SELECT COUNT(*) FROM information_schema.views WHERE $schemas")
[[ $tables -gt 0 && $views = 24 ]] || refuse 'incomplete object list'
row_digest=$(
    sql -e "SELECT CONCAT('CHECKSUM TABLE ',table_schema,'.',table_name,' EXTENDED;') $objects ORDER BY table_schema,table_name" |
        sql | awk -v expected="$tables" 'NF != 2 || $2 !~ /^[0-9]+$/ {exit 1} {print} END {if (NR != expected) exit 1}' |
        sha256sum | cut -d' ' -f1
)
view_digest=$(
    sql -e "SELECT table_schema,table_name,definer,is_updatable,security_type,SHA2(view_definition,256)
            FROM information_schema.views WHERE $schemas ORDER BY table_schema,table_name" |
        sha256sum | cut -d' ' -f1
)
printf 'tables %s %s\nviews %s %s\n' "$tables" "$row_digest" "$views" "$view_digest"
