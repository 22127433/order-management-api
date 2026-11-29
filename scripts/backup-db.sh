#!/bin/sh
# Read-only logical backup. Arguments: protected env file, backup directory, optional Compose project.
set -eu
if [ "$#" -lt 2 ] || [ "$#" -gt 3 ]; then
    echo 'Usage: scripts/backup-db.sh ENV_FILE BACKUP_DIRECTORY [PROJECT_NAME]' >&2
    exit 2
fi
env_file=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
mkdir -p "$2"
backup_dir=$(cd "$2" && pwd)
project=${3:-order-management-prod}
project_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$project_root"
umask 077
chmod 700 "$backup_dir"
backup_file="$backup_dir/order-management-$(date -u '+%Y%m%dT%H%M%SZ')-$$.dump"
if docker compose --env-file "$env_file" -f compose.production.yaml -p "$project" exec -T postgres \
    sh -c 'exec pg_dump --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --format=custom --no-owner --no-acl' \
    > "$backup_file.tmp"; then
    mv "$backup_file.tmp" "$backup_file"
    printf '%s\n' "$backup_file"
else
    rm -f "$backup_file.tmp"
    echo 'Backup failed; partial archive removed.' >&2
    exit 1
fi
