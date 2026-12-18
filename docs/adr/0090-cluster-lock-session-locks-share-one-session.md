# ADR-090: The session locks of a replica share one session

**Status**: accepted · 2026-12-18 · changes the `tryLock` part of
[ADR-039](0039-background-work-runs-as-the-platform-with-a-cluster-lock.md)

## Context

ADR-039 gave every `ClusterLock.tryLock` a physical connection of its own, outside the pool, closed when the lease is
released. It accepted the cost of a connection setup per lock. That cost turned out to be a leak as well.

r2dbc-postgresql (1.1.3, and 1.1.4 as well) builds the `TcpClient` of every new connection with
`.resolver(spec -> spec.roundRobinSelection(true))`. Each such call makes a new DNS resolver group, and nothing closes
it: every connection leaves behind a `DnsNameResolver` with its query-id space, about 32 KiB of `short[]`. A pool opens
few connections, so it never shows. caja-backend's outbox loop takes a lock every 10 seconds. In prod it held 9 194
resolvers (301 MiB of a 381 MiB live heap) after 23 hours, and it ended in `OutOfMemoryError: Java heap space` every
two days (2026-12-18, measured with a class histogram and a JFR allocation profile). Every app that runs notification
sources or file cleanup leaks the same way, more slowly.

## Decision

All the session locks of a `ClusterLock`, which means of a replica, live on **one connection**. It is still outside the
pool, opened on the first `tryLock`, and kept until the context closes (`ClusterLock` is `AutoCloseable`).

- **A key this replica holds is refused here.** A session lock is reentrant in PostgreSQL, so the shared session alone
  would grant a held key a second time. `ClusterLock` keeps the leases it holds and answers null for a key already held,
  as another replica's session would.
- **One statement at a time.** A mutex guards the session. Lock and unlock statements are short.
- **A dead session is replaced.** A database restart or an idle timeout can end the kept session. When a statement
  fails on it, the session is closed and the statement is tried once on a new one. A failure there reaches the caller,
  as before.
- **A lease keeps its key until it is released**, even when its session died and the database let the key go: its
  holder may still be working. Its release unlocks nothing on a later session, because each lease remembers which
  session it was taken on.
- **Taking and recording are non-cancellable.** If the caller is cancelled during the statement, a lock could be taken
  on the session but never recorded, and so never released.

## Consequences

- No more connection per lock, and no resolver left behind: a loop may take a lock every few seconds. The advice in
  ADR-039 to take the lock once and hold it for frequent work no longer applies.
- Each replica keeps one more idle connection to the database, from its first `tryLock` until it stops.
- A lease may hold its key in this replica a little longer than the database does, between a lost session and the
  lease's release. Another replica can take the key in that window, as it could under ADR-039.
- The driver bug stays. Anything else that opens connections outside the pool in a loop still leaks.
  `NotificationListener` opens one and keeps it, so it does not.
