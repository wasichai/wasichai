package wasichai.core.platform

import io.r2dbc.spi.Connection
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.springframework.r2dbc.connection.SingleConnectionFactory
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import reactor.core.publisher.Mono
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One holder per database, whatever the number of replicas, over PostgreSQL advisory locks (ADR-039).
 * A key is any non-blank string; [lockId] turns it into the same bigint everywhere.
 *
 * Every session lock of this replica lives on one connection of its own, outside the pool, opened on first use and
 * kept (ADR-090). A connection per lease leaked: r2dbc-postgresql gives every new connection a DNS resolver group
 * that nothing closes, and a loop that locks every few seconds filled caja-backend's heap in two days.
 *
 * [transactions] is resolved on first use: an app with no transaction manager can still [tryLock].
 */
class ClusterLock(
    private val db: DatabaseClient,
    transactions: () -> TransactionalOperator
) : AutoCloseable {
    private val operator by lazy(transactions)

    // guards everything below: one statement at a time on the shared session
    private val guard = Mutex()
    private var connection: Connection? = null
    private var session: DatabaseClient? = null

    // which session this is: a lease taken on an earlier one has nothing to unlock on this one
    private var generation = 0L

    // the leases this replica holds, by key. a session lock is reentrant in PostgreSQL, so the session alone would hand
    // a held key to a second caller here: this refuses it, as another replica's session would be refused. a lease keeps
    // its key here until it is released, even when the database dropped its session: its holder may still be working
    private val held = HashMap<Long, Lease>()

    /**
     * Session lock, without waiting. Null when another holder, here or in another replica, has [key]. Held until
     * [Lease.release]. Use it as `tryLock("outbox")?.use { publish() }`.
     */
    suspend fun tryLock(key: String): Lease? {
        val id = lockId(key)
        // non-cancellable: a lock taken on the session but not recorded would never be released
        return withContext(NonCancellable) {
            guard.withLock {
                if (id in held) return@withLock null
                val taken =
                    onSession { session ->
                        session
                            .sql("SELECT pg_try_advisory_lock(:id) AS acquired")
                            .bind("id", id)
                            .map { row, _ -> row.get("acquired", java.lang.Boolean::class.java)?.booleanValue() == true }
                            .one()
                            .awaitSingle()
                    }
                if (taken) Lease(key, id, generation, this@ClusterLock).also { held[id] = it } else null
            }
        }
    }

    /**
     * Transaction lock, waiting for it: [block] runs while this transaction holds [key], and the lock
     * goes with the commit or rollback. Joins the caller's transaction when there is one (ADR-038), so
     * the lock lasts until that one ends; opens one otherwise.
     */
    suspend fun <T> withXactLock(
        key: String,
        block: suspend () -> T
    ): T {
        val id = lockId(key)
        return operator.executeAndAwait {
            db
                .sql("SELECT pg_advisory_xact_lock(:id)")
                .bind("id", id)
                .then()
                .awaitFirstOrNull()
            block()
        }
    }

    // gives the session back at shutdown: the database drops its locks with it. Spring calls it on the bean
    override fun close() {
        val open = connection ?: return
        connection = null
        session = null
        held.clear()
        runCatching { Mono.from(open.close()).block(Duration.ofSeconds(5)) }
    }

    // a lease being released: unlock, unless the session it was taken on is already gone (and the lock with it)
    private suspend fun unlock(lease: Lease) {
        withContext(NonCancellable) {
            guard.withLock {
                if (!held.remove(lease.id, lease)) return@withLock
                val current = session
                if (current == null || lease.generation != generation) return@withLock
                try {
                    current
                        .sql("SELECT pg_advisory_unlock(:id)")
                        .bind("id", lease.id)
                        .then()
                        .awaitFirstOrNull()
                } catch (_: Exception) {
                    // the session broke: closing it frees whatever it still held
                    drop()
                }
            }
        }
    }

    // runs [statement] on the session, opening it if needed. a kept session may have died since (a database restart,
    // an idle timeout): then its locks are gone too, and the statement is tried once more on a new one
    private suspend fun <T> onSession(statement: suspend (DatabaseClient) -> T): T {
        val kept = session
        if (kept != null) {
            try {
                return statement(kept)
            } catch (_: Exception) {
                drop()
            }
        }
        val fresh = open()
        return try {
            statement(fresh)
        } catch (e: Exception) {
            drop()
            throw e
        }
    }

    private suspend fun open(): DatabaseClient {
        // a pooled connection would outlive a lease and keep its lock: go under the pool
        val factory = Connections.unpooled(db.connectionFactory)
        val opened = Mono.from(factory.create()).awaitSingle()
        connection = opened
        generation++
        return DatabaseClient.create(SingleConnectionFactory(opened, factory.metadata, true)).also { session = it }
    }

    // forget the session: its locks are gone, or go now. its leases stay held here until released
    private suspend fun drop() {
        val open = connection
        connection = null
        session = null
        if (open != null) runCatching { Mono.from(open.close()).awaitFirstOrNull() }
    }

    /** A held session lock. Release it once; a second release does nothing. */
    class Lease internal constructor(
        val key: String,
        internal val id: Long,
        internal val generation: Long,
        private val owner: ClusterLock
    ) {
        private val released = AtomicBoolean(false)

        suspend fun release() {
            if (released.compareAndSet(false, true)) owner.unlock(this)
        }

        // releases even when the block throws or is cancelled
        suspend fun <T> use(block: suspend () -> T): T =
            try {
                block()
            } finally {
                release()
            }
    }

    companion object {
        /** First eight bytes of the key's SHA-256: stable across JVMs, replicas and PostgreSQL versions. */
        fun lockId(key: String): Long {
            require(key.isNotBlank()) { "A cluster lock key must not be blank" }
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            return ByteBuffer.wrap(digest, 0, Long.SIZE_BYTES).long
        }
    }
}
