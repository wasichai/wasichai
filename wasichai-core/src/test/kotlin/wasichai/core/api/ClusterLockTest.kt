package wasichai.core.api

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.r2dbc.connection.SingleConnectionFactory
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import reactor.core.publisher.Mono
import wasichai.core.platform.ClusterLock
import wasichai.core.platform.Connections
import wasichai.test.WasichaiIntegrationTest
import java.util.Collections

// ADR-039: one holder per database. ADR-090: the session locks of a replica share one session, and a key it holds is
// refused to a second caller here as another replica's session would be; "another replica" below is a connection of
// the test's own, outside the pool.
class ClusterLockTest : WasichaiIntegrationTest() {
    @Autowired
    private lateinit var locks: ClusterLock

    @Autowired
    private lateinit var transactions: TransactionalOperator

    @Autowired
    private lateinit var db: DatabaseClient

    @Test
    fun `a held key is refused to every other session until it is released`(): Unit =
        runBlocking {
            val key = uniqueName("lock")
            val first = locks.tryLock(key)!!

            assertThat(locks.tryLock(key)).isNull()
            assertThat(locks.tryLock(key)).isNull()
            // another key is another lock
            locks.tryLock(uniqueName("other"))!!.release()

            first.release()
            first.release()
            val second = locks.tryLock(key)
            assertThat(second).isNotNull()
            second!!.release()
        }

    @Test
    fun `use releases the lease when the block throws`(): Unit =
        runBlocking {
            val key = uniqueName("lock")

            assertThatThrownBy { runBlocking { locks.tryLock(key)!!.use { error("publisher failed") } } }
                .hasMessageContaining("publisher failed")

            val again = locks.tryLock(key)
            assertThat(again).isNotNull()
            assertThat(again!!.use { "published" }).isEqualTo("published")
            // and use released this one too
            locks.tryLock(key)!!.release()
        }

    @Test
    fun `a transaction lock keeps sessions out while its block runs, and goes with the commit`(): Unit =
        runBlocking {
            val key = uniqueName("lock")

            val seen = locks.withXactLock(key) { locks.tryLock(key) }

            assertThat(seen).isNull()
            locks.tryLock(key)!!.release()
        }

    @Test
    fun `a transaction lock joins the caller's transaction and lasts until it commits`(): Unit =
        runBlocking {
            val key = uniqueName("lock")

            val afterBlock =
                transactions.executeAndAwait {
                    locks.withXactLock(key) { "locked" }
                    // the block is over, the caller's transaction is not: still held
                    locks.tryLock(key)
                }

            assertThat(afterBlock).isNull()
            locks.tryLock(key)!!.release()
        }

    @Test
    fun `transaction locks on one key run one at a time`(): Unit =
        runBlocking {
            val key = uniqueName("lock")
            val order = Collections.synchronizedList(mutableListOf<String>())
            val firstIn = CompletableDeferred<Unit>()
            val letFirstGo = CompletableDeferred<Unit>()

            val first =
                async {
                    locks.withXactLock(key) {
                        order += "first in"
                        firstIn.complete(Unit)
                        letFirstGo.await()
                        order += "first out"
                    }
                }
            firstIn.await()
            val second = async { locks.withXactLock(key) { order += "second in" } }
            // the second waits on the database, not here. without a lock it would just finish
            withTimeout(30_000) { while (!second.isCompleted && !waitingOn(key)) delay(50) }
            order += "released"
            letFirstGo.complete(Unit)
            withTimeout(10_000) {
                first.await()
                second.await()
            }

            assertThat(order).containsExactly("first in", "released", "first out", "second in")
        }

    @Test
    fun `a key another replica holds is refused until it lets go`(): Unit =
        runBlocking {
            val key = uniqueName("lock")
            val (connection, replica) = anotherReplica()
            try {
                replica
                    .sql("SELECT pg_advisory_lock(:id)")
                    .bind("id", ClusterLock.lockId(key))
                    .then()
                    .awaitFirstOrNull()

                assertThat(locks.tryLock(key)).isNull()

                replica
                    .sql("SELECT pg_advisory_unlock(:id)")
                    .bind("id", ClusterLock.lockId(key))
                    .then()
                    .awaitFirstOrNull()
                locks.tryLock(key)!!.release()
            } finally {
                Mono.from(connection.close()).awaitFirstOrNull()
            }
        }

    // the leak this replaced: a connection per lease left a DNS resolver behind each time (ADR-090)
    @Test
    fun `every lease of a replica is held on one session`(): Unit =
        runBlocking {
            val first = locks.tryLock(uniqueName("lock"))!!
            val second = locks.tryLock(uniqueName("lock"))!!
            val sessions = setOf(holder(first.key), holder(second.key))
            first.release()
            second.release()
            val later = locks.tryLock(uniqueName("lock"))!!
            val laterSession = holder(later.key)
            later.release()

            assertThat(sessions).hasSize(1)
            assertThat(laterSession).isEqualTo(sessions.single())
        }

    @Test
    fun `a session the database dropped is replaced on the next lock, and a lease on it keeps its key until released`(): Unit =
        runBlocking {
            val key = uniqueName("lock")
            val lost = locks.tryLock(key)!!
            val pid = holder(key)!!
            db
                .sql("SELECT pg_terminate_backend(:pid)")
                .bind("pid", pid)
                .then()
                .awaitFirstOrNull()
            withTimeout(10_000) { while (holder(key) != null) delay(50) }

            val other = locks.tryLock(uniqueName("other"))!!
            assertThat(holder(other.key)).isNotNull().isNotEqualTo(pid)
            // its holder may still be working: here the key stays taken until it lets go
            assertThat(locks.tryLock(key)).isNull()
            lost.release()
            // and letting go unlocked nothing on the new session
            assertThat(holder(other.key)).isNotNull()
            locks.tryLock(key)!!.release()
            other.release()
        }

    // a connection outside the pool, as another replica's session would be
    private suspend fun anotherReplica(): Pair<io.r2dbc.spi.Connection, DatabaseClient> {
        val factory = Connections.unpooled(db.connectionFactory)
        val connection = Mono.from(factory.create()).awaitSingle()
        return connection to DatabaseClient.create(SingleConnectionFactory(connection, factory.metadata, true))
    }

    // the backend pid that holds key, or null when nobody does
    private suspend fun holder(key: String): Int? {
        val id = ClusterLock.lockId(key)
        return db
            .sql(
                """
                SELECT pid FROM pg_locks
                WHERE locktype = 'advisory' AND granted AND objsubid = 1
                  AND classid = CAST(:high AS bigint)::oid AND objid = CAST(:low AS bigint)::oid
                """.trimIndent()
            ).bind("high", id ushr 32)
            .bind("low", id and 0xffffffffL)
            .map { row, _ -> row.get("pid", Int::class.javaObjectType)!! }
            .all()
            .collectList()
            .awaitSingle()
            .singleOrNull()
    }

    // pg_locks splits a bigint advisory key: high half in classid, low half in objid
    private suspend fun waitingOn(key: String): Boolean {
        val id = ClusterLock.lockId(key)
        return db
            .sql(
                """
                SELECT count(*) AS n FROM pg_locks
                WHERE locktype = 'advisory' AND NOT granted AND objsubid = 1
                  AND classid = CAST(:high AS bigint)::oid AND objid = CAST(:low AS bigint)::oid
                """.trimIndent()
            ).bind("high", id ushr 32)
            .bind("low", id and 0xffffffffL)
            .map { row, _ -> row.get("n", Long::class.javaObjectType)!! }
            .one()
            .awaitSingle() > 0
    }
}
