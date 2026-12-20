package computer.nirvana.moksha.probe.embedded

import androidx.test.core.app.ActivityScenario
import computer.nirvana.moksha.client.ClientFailure
import computer.nirvana.moksha.client.EmbeddedTransport
import computer.nirvana.moksha.client.FrameClient
import computer.nirvana.moksha.client.Transport
import computer.nirvana.moksha.contracts.FailureCode
import computer.nirvana.moksha.contracts.Operation
import computer.nirvana.moksha.contracts.Versions
import computer.nirvana.moksha.runtime.EmbeddedRuntime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class ClientTest {
    private val open = """{"appletId":"main","contracts":[${Versions.SDK_CONTRACT}],"lifetime":"view","features":[]}"""
    private fun <T> CompletableFuture<T>.waitFor() = get(5, TimeUnit.SECONDS)
    private fun failure(request: CompletableFuture<String>, expected: FailureCode) {
        val error = assertThrows(ExecutionException::class.java) { request.waitFor() }
        assertEquals(expected, (error.cause as ClientFailure).code)
    }

    @Test fun roundTripAndLifecycle() {
        val end = CompletableFuture<ClientFailure>()
        lateinit var client: FrameClient
        ActivityScenario.launch(ProbeActivity::class.java).use { scenario ->
            scenario.onActivity {
                val runtime = EmbeddedRuntime(endpointConfig("main"), setOf("edit"))
                val window = runtime.attach(it, "test")
                client = FrameClient(EmbeddedTransport(window), { fail("Unexpected event") }, end::complete)
            }
            val ready = JSONObject(client.request(Operation.open, open).waitFor())
            assertEquals("home", ready.getJSONObject("route").getString("name"))
            val push = """{"mode":"push","destination":{"name":"edit","parameters":{}}}"""
            val route = JSONObject(client.request(Operation.navigate, push).waitFor())
            assertEquals("edit", route.getString("name"))
            assertTrue(JSONObject(client.request(Operation.back, "{}").waitFor()).getBoolean("handled"))
            failure(client.request(Operation.open, open), FailureCode.conflict)
            scenario.recreate()
            assertEquals(FailureCode.contextReplaced, end.waitFor().code)
            failure(client.request(Operation.back, "{}"), FailureCode.contextReplaced)
            client.close()
        }
    }

    @Test fun closingInterruptsUnansweredExchange() {
        val entered = CompletableFuture<Unit>()
        val stalled = CompletableFuture<String>()
        val transport = object : Transport {
            override fun connect(events: (String) -> Unit, retired: () -> Unit) {}
            override fun start() = 0L
            override fun exchange(frame: String, started: Long): CompletableFuture<String> {
                entered.complete(Unit)
                return stalled
            }
            override fun close() {}
        }
        val client = FrameClient(transport, { fail() }, { fail() })
        val opening = client.request(Operation.open, open, 120000)
        entered.waitFor()
        client.close()
        client.close()
        failure(opening, FailureCode.cancelled)
        assertTrue(stalled.isCancelled)
        assertFalse(stalled.complete("{}"))
    }

    @Test fun boundedDeliveryAndStaleReplies() {
        val started = CompletableFuture<Unit>()
        val response = CompletableFuture<String>()
        val end = CompletableFuture<ClientFailure>()
        val transport = object : Transport {
            override fun connect(events: (String) -> Unit, retired: () -> Unit) {}
            override fun start() = 0L
            override fun exchange(frame: String, startedAt: Long): CompletableFuture<String> {
                started.complete(Unit)
                return response
            }
            override fun close() {}
        }
        val client = FrameClient(transport, { fail("Unexpected delivery") }, end::complete)
        try {
            val first = client.request(Operation.open, open)
            started.waitFor()
            val queued = List(63) { client.request(Operation.back, "{}") }
            failure(client.request(Operation.back, "{}"), FailureCode.overload)
            assertTrue(queued.first().cancel(false))
            response.complete("""{"contract":${Versions.SDK_CONTRACT},"kind":"reply","operation":"open","id":"2","body":{"session":"stale"}}""")
            failure(first, FailureCode.outOfSync)
            assertEquals(FailureCode.outOfSync, end.waitFor().code)
            assertTrue(queued.first().isCancelled)
            queued.drop(1).forEach { failure(it, FailureCode.outOfSync) }
            assertTrue(client.isClosed)
        } finally {
            client.close()
        }
    }
}
