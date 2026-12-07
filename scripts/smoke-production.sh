#!/bin/sh
# Ephemeral local/CI stack only. Never accepts a production project, env file or database.
set -eu
if [ "$#" -ne 1 ]; then
    echo 'Usage: scripts/smoke-production.sh TESTED_API_IMAGE' >&2
    exit 2
fi
for tool in docker curl openssl; do command -v "$tool" >/dev/null; done
project_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$project_root"
project="oma-smoke-$(date -u '+%Y%m%d%H%M%S')-$$"
step=configuration
work=$(mktemp -d "${TMPDIR:-/tmp}/oma-smoke.XXXXXXXX")
umask 077
: > "$work/empty.env"
export API_IMAGE="$1" POSTGRES_IMAGE=postgres:17-alpine POSTGRES_DB=oma_smoke POSTGRES_USER=smoke_app
export POSTGRES_ADMIN_USER=postgres SERVER_PORT=0 ORDER_EXPIRATION_ENABLED=false
export BOOTSTRAP_ADMIN_ENABLED=false BOOTSTRAP_ADMIN_EMAIL= BOOTSTRAP_ADMIN_PASSWORD=
POSTGRES_PASSWORD=$(openssl rand -hex 32)
POSTGRES_ADMIN_PASSWORD=$(openssl rand -hex 32)
JWT_SECRET_BASE64=$(openssl rand -base64 32 | tr -d '\r\n')
export POSTGRES_PASSWORD POSTGRES_ADMIN_PASSWORD JWT_SECRET_BASE64

compose() { docker compose --env-file "$work/empty.env" -f compose.production.yaml -p "$project" "$@"; }
cleanup() {
    result=$?
    trap - 0 1 2 15
    if [ "$result" -ne 0 ]; then
        echo "Production smoke failed at $step; container statuses follow (no environment or secret dump)." >&2
        compose ps --all >&2 || true
    fi
    # Only the project generated above is ever removed; no operator-supplied project/volume is accepted.
    compose down --volumes --remove-orphans >/dev/null 2>&1 || true
    rm -f "$work/empty.env" "$work/body" "$work/stop.log" "$work/restore.dump"
    if [ -n "${backup_file:-}" ]; then rm -f "$backup_file"; fi
    rmdir "$work/backups" "$work" 2>/dev/null || true
    exit "$result"
}
trap cleanup 0
trap 'exit 130' 1 2 15
sql() {
    compose exec -T postgres sh -c 'exec psql --no-psqlrc --set=ON_ERROR_STOP=1 --tuples-only --no-align --username "$APP_DB_USER" --dbname "$POSTGRES_DB"'
}
expect_status() {
    expected=$1
    path=$2
    actual=$(curl --silent --show-error --output "$work/body" --write-out '%{http_code}' "$base_url$path")
    if [ "$actual" != "$expected" ]; then
        echo "Unexpected HTTP status for $path: $actual (expected $expected)" >&2
        exit 1
    fi
}

compose config --quiet
step=startup
compose up -d --wait --wait-timeout 180
step=runtime_uid
address=$(compose port api 8080 | tr -d '\r')
case "$address" in 127.0.0.1:*) ;; *) echo 'API must bind only to loopback.' >&2; exit 1 ;; esac
base_url="http://$address"
test "$(compose exec -T api id -u | tr -d '\r')" = 10001
step=readonly_root
test "$(docker inspect --format '{{.HostConfig.ReadonlyRootfs}}' "$(compose ps -q api | tr -d '\r')" | tr -d '\r')" = true
step=private_database
# Inspect actual bindings: some Compose versions print ':0' for an exposed but unpublished port.
test "$(docker inspect --format '{{len .HostConfig.PortBindings}}' "$(compose ps -q postgres | tr -d '\r')" | tr -d '\r')" = 0
step=endpoint_exposure
expect_status 200 /actuator/health/readiness
expect_status 200 /actuator/health/liveness
expect_status 404 /v3/api-docs
expect_status 404 /swagger-ui/index.html
expect_status 401 /actuator/metrics
expect_status 401 /actuator/env
expect_status 200 /api/products
step=migrations_and_roles
test "$(printf '%s\n' 'SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;' | sql | tr -d '\r')" = 18
test "$(printf '%s\n' 'SELECT rolsuper OR rolcreatedb OR rolcreaterole FROM pg_roles WHERE rolname=current_user;' | sql | tr -d '\r')" = f
test "$(printf '%s\n' 'SELECT count(*) FROM app_users;' | sql | tr -d '\r')" = 0
# Synthetic data exists only in this disposable smoke database, never seeded by the application.
printf '%s\n' "WITH p AS (INSERT INTO products(name) VALUES ('Smoke persistence fixture') RETURNING id) INSERT INTO product_variants(product_id,sku,price,stock_quantity) SELECT id,'SMOKE-PERSISTENCE',1,0 FROM p;" | sql >/dev/null

step=graceful_shutdown
compose stop api
stop_code=$(docker inspect --format '{{.State.ExitCode}}' "$(compose ps --all -q api | tr -d '\r')" | tr -d '\r')
case "$stop_code" in 0|143) ;; *) echo "Unexpected stop exit code: $stop_code" >&2; exit 1 ;; esac
compose logs --no-color api > "$work/stop.log"
grep -q 'Graceful shutdown complete' "$work/stop.log"
step=backup_and_restore
backup_file=$(sh scripts/backup-db.sh "$work/empty.env" "$work/backups" "$project")
test -s "$backup_file"
printf '%s\n' 'CREATE DATABASE restore_check OWNER smoke_app;' | compose exec -T postgres \
    sh -c 'exec psql --no-psqlrc --set=ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB"' >/dev/null
compose exec -T postgres sh -c 'exec pg_restore --exit-on-error --no-owner --no-acl --role "$APP_DB_USER" --username "$POSTGRES_USER" --dbname restore_check' < "$backup_file"
test "$(compose exec -T postgres sh -c 'exec psql --no-psqlrc --tuples-only --no-align --username "$APP_DB_USER" --dbname restore_check --command "SELECT count(*) FROM products;"' | tr -d '\r')" = 1

# down without --volumes retains the named volume; next startup must preserve data and migrations.
step=persistence_after_recreation
compose down
compose up -d --wait --wait-timeout 180
test "$(printf '%s\n' 'SELECT count(*) FROM products;' | sql | tr -d '\r')" = 1
test "$(printf '%s\n' 'SELECT count(*) FROM flyway_schema_history WHERE success;' | sql | tr -d '\r')" = 18
address=$(compose port api 8080 | tr -d '\r')
base_url="http://$address"
expect_status 200 /actuator/health/readiness
echo 'PASS: non-root/read-only API, private DB, prod endpoints, fresh/repeated Flyway, graceful stop, persistence and backup/restore.'
