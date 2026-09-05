#!/bin/sh
set -eu

# The image starts with an empty config. A successful setup persists the agent ID.
# Re-running setup creates another registration or fails on an existing node name.
if [ -s "$PMM_AGENT_CONFIG_FILE" ]; then
  export PMM_AGENT_SETUP=0
else
  export PMM_AGENT_SETUP=1
fi
exec /usr/local/percona/pmm/bin/pmm-agent-entrypoint
