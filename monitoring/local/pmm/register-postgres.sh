#!/bin/sh
set -eu

# The official entrypoint starts the agent asynchronously before this script.
attempt=0
until inventory=$(pmm-admin list 2>/dev/null); do
  attempt=$((attempt + 1))
  if [ "$attempt" -ge 30 ]; then
    echo 'PMM agent did not become ready for PostgreSQL registration.' >&2
    exit 1
  fi
  sleep 1
done

# Keep the registered node and service across restarts.
if printf '%s\n' "$inventory" | grep -q 'weasel-local-postgresql'; then
  exit 0
fi

# Push mode does not require inbound exporter ports on the Windows host.
pmm-admin add postgresql \
  --username=weasel_monitor \
  --password="$POSTGRES_MONITOR_PASSWORD" \
  --host="$MONITORING_DB_HOST" \
  --port="$MONITORING_DB_PORT" \
  --database=postgres \
  --query-source=pgstatements \
  --disable-collectors=database \
  --metrics-mode=push \
  --environment=local \
  --service-name=weasel-local-postgresql
