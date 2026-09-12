# Nginx load-test exemption ownership

The central deployment repository owns the host Nginx exemption script, its on/off and restore operations, and its Nginx-specific tests and CI.

Follow the [central operating procedure](https://github.com/catchNextMoving/deployment/blob/main/docs/nginx-loadtest-exemption.md). Do not keep a second implementation or operator-script copy in main-server. The new path becomes available only after the central change is integrated and installed.

This repository continues to own synthetic account provisioning, API/SSE load generation, search-owned data cleanup, and checking the response exemption header. Turn the exemption off before deployment or Nginx changes.
