package io.horizontalsystems.bitcoincore.apisync

/**
 * Settings for the requests the kits make to api.blocksdecoded.com: the block hash lookup and
 * the Blockchair proxy. The host is the same for every kit in the process, so its key is set
 * here once by the app and not passed to each kit.
 */
object HsApi {
    const val URL = "https://api.blocksdecoded.com/v1"

    /** Sent as X-API-Key with every request to [URL]; none is sent while it is null. */
    @Volatile
    var apiKey: String? = null

    // Read for each request, so a key set after a kit was created still applies.
    internal val headers: () -> Map<String, String> = {
        apiKey?.let { mapOf("X-API-Key" to it) } ?: emptyMap()
    }
}
