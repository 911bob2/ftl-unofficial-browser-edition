# Security hardening behavior

The server keeps separate EF contexts for cookie-store operations.
Renewal uses a conditional SQL update: revoked or expired sessions cannot be
recreated, an older refresh cannot overwrite a newer one, and the absolute lifetime
is 180 days (sign-in is persistent and slides forward 30 days while the account is
used). Expired-session cleanup rechecks the persisted expiry, and a periodic purge
(every 15 minutes) removes expired or over-age session rows, long-expired play
leases (save model 1) and save tombstones older than 90 days, so abandoned sessions
never accumulate. Invalid
security stamps and disabled accounts clear cookies; password-attempt lockout blocks
new sign-ins while preserving established sessions.

`TRUSTED_PROXIES` accepts comma-separated IP addresses and CIDR networks. Empty
development configuration disables forwarded-header processing. Production still
requires explicit trust; invalid values and universal `/0` networks fail startup.
IPv4-mapped IPv6 addresses work with IPv4 trust entries. IPv4 and IPv6 loopback
addresses are distinct; only the addresses listed are trusted as the proxy.
Only the client IP and scheme are forwarded. The public Host check remains active.
A trusted subnet extends that trust to every peer on it.

Save locks ([SAVES.md](SAVES.md)) are per save and name the game instance that holds them
(`X-FTL-Instance`), so tabs sharing the authentication cookie are told apart. Another instance needs an explicit
override; the override is recorded and the displaced instance's next lock refresh, upload or restore gets
`409 lock_overridden` instead of overwriting the new holder. Save revisions (`If-Match`), snapshots and the account
storage limit are checked in one transaction. SQLite contention returns a retryable 503; disk and other storage
failures retain error logging instead of masquerading as revision conflicts.

Diagnostic exports pin immutable chunks before releasing the logging gate. Delete
and quota eviction remove session visibility but defer physical deletion of pinned
chunks until downloads finish. Those bytes remain charged against quotas. Streaming
never holds the logging gate. Limits are one export per account, two per process,
and five minutes per download. Checkpoint reconstruction scans at most 256 Mi
characters; if it reaches that limit, `export-status.json` explicitly reports partial
reconstruction while all retained compressed log chunks remain included. Cancellation
releases pins and export slots. Disk deletion failures stay charged and are retried.

Server diagnostic payloads use the same property redaction as browser records.
Free-form message strings are not filtered for credentials. XML save
validation prohibits DTDs and external resolution, limits size and nesting, and
requires the expected unqualified root. Audio manifests and persisted chunk names
accept fixed filename components, excluding traversal, alternate streams and encoded
path separators. HSTS keeps its host scope.

The packaged Security suite includes `tests/server-security`, a standalone .NET
regression executable, followed by the HTTP security tests. The backend checks run with:

```sh
dotnet run --project tests/server-security/Ftl.SecurityTests.csproj --no-launch-profile
```

The HTTP suite uses fresh disposable fixtures and real cookie/session expiry. It
does not weaken the login limiter to run its assertions. Test-run starts are limited
to five requests per account per five minutes, in addition to the single
active server-job guard.

Mods. Mod files come only from the operator's mods directory, only after their size and
SHA-256 match the pinned catalogue (file names are validated; ids that are not in the catalogue are 404), and the
server applies the role rule per request (Multiverse files get 403 for every role; they are not hosted here); two concurrent downloads per account. The CSP's `connect-src` adds only
MEGA's API and storage hosts for the browser's own MEGA reader.

Cloud saves (save model 3). Saves, snapshots, tombstones and lock overrides are keyed by account:
another account's id is simply absent (404), and the same id in two accounts is two saves. Limits: 30 saves, 10
snapshots per save, names of 1 to 40 characters, meta of at most 8 KiB, 64 mods per setup, runs and profiles
validated by `SaveValidation` (16 Mi and 4 Mi characters, no DTD, depth 64, a profile's elements and attributes), and 256 MiB
per account in total (runs, profiles, meta and snapshots), checked in the write transaction. Mod archives never reach
the server; a setup only names them. Account deletion and `reset-game-progress` remove all of it. The save model 1
endpoints answer `410 saves_v2`; their tables stay, read-only, for the startup migration, which first writes a
SQLite backup to `<data>/backups/pre-saves2-<UTC time>/`.

