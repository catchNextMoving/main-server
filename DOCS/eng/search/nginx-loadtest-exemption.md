# Development-PC Nginx load-test exemption

The operator runs `tools/loadtest/nginx-exemption.py` with sudo on the server. This exempts one exact private LAN IPv4 address from the ordinary API rate limit, not from OAuth limits, authentication, or account-level search limits. Other addresses retain the existing API limit.

```bash
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py on --ip 172.30.1.9
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py status
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py off

# Optional automatic expiry; there is no 60-minute ceiling.
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py on --ip 172.30.1.9 --minutes 120
```

- `on` enables the exemption, disabling the ordinary API limit only for that address. With no duration it remains until explicit `off` or server reboot. There is no default timer.
- `off` restores ordinary limiting. The operator must run it after testing and before deployment or Nginx changes. Repeating it on an already clean configuration is safe.
- `enable` and `disable` remain aliases. In particular, `enable` without `--minutes` now means manual expiry, not 30 minutes.
- A positive `--minutes` opts into a root-owned systemd restore timer. The timer is installed before the exception activates.
- Repeating `on` with identical IP and duration does not change configuration or extend expiry. Run `off` before changing the IP or expiry mode, including when migrating from old active metadata.
- Old restore timers/services are stopped before a new exception is written. Failure to stop them prevents activation.
- `status` reports disk configuration, not confirmed live Nginx state. From the development PC, verify `X-Catchnext-Loadtest-Exempt: 1` using the real TLS hostname and LAN route before generating load. Never spoof forwarding headers to gain exemption.

The IP rule is under `/run` and disappears on server reboot. The transformed server configuration defaults to no exemption when that rule is absent. After reboot, run `off` to reconcile saved metadata before enabling again. Use the standard server-context optional include, not `geo`/`map` wildcard includes, which are incompatible with the tested Nginx 1.28 behavior.

Do not deploy or edit Nginx while the exception is active, even in manual mode. Restoration detects unrelated configuration changes, removes the exception file and attempts syntax checking/reload, but does not overwrite the other changes. A failed reload may leave old worker configuration live; inspect errors and response headers. An activation failure restores the original configuration where possible, and failed restoration can be retried. Original configuration snapshots remain in the root-only state directory.

Regression coverage includes manual toggles, aliases, long optional expiry, stale timer cancellation, activation rollback, unrelated configuration preservation and reboot behavior. Opt-in Docker tests use the pinned Nginx 1.28.3 image with isolated configuration and no production traffic.
