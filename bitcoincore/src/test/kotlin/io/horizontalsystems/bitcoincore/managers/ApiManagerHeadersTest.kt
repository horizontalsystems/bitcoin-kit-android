package io.horizontalsystems.bitcoincore.managers

import io.horizontalsystems.bitcoincore.apisync.HsApi
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApiManagerHeadersTest {

    private val server = MockWebServer().apply { start() }
    private val host = server.url("/").toString().trimEnd('/')

    @After
    fun tearDown() {
        HsApi.apiKey = null
        server.shutdown()
    }

    private fun apiKeyOfNextRequest(): String? = server.takeRequest().getHeader("X-API-Key")

    @Test
    fun bothKindsOfGetRequestCarryTheHeaders() {
        val apiManager = ApiManager(host) { mapOf("X-API-Key" to "key") }
        repeat(2) { server.enqueue(MockResponse().setBody("{}")) }

        apiManager.doOkHttpGet("hashes")
        assertEquals("key", apiKeyOfNextRequest())

        apiManager.get("hashes")?.close()
        assertEquals("key", apiKeyOfNextRequest())
    }

    @Test
    fun requestWithoutHeadersCarriesNone() {
        val apiManager = ApiManager(host)
        server.enqueue(MockResponse().setBody("{}"))

        apiManager.doOkHttpGet("hashes")

        assertNull(apiKeyOfNextRequest())
    }

    @Test
    fun keySetAfterTheManagerWasCreatedIsSent() {
        val apiManager = ApiManager(host, HsApi.headers)
        repeat(2) { server.enqueue(MockResponse().setBody("{}")) }

        apiManager.doOkHttpGet("hashes")
        assertNull(apiKeyOfNextRequest())

        HsApi.apiKey = "key"
        apiManager.doOkHttpGet("hashes")
        assertEquals("key", apiKeyOfNextRequest())
    }
}
