package app.tiviate.player

/**
 * Neighbour-channel warm-up for zapping (TV): once a channel is playing steadily, the channels
 * CH+/CH- would land on have their host names resolved and their now/next loaded, so the banner
 * and the first connection don't wait on DNS or the guide query.
 *
 * Deliberately NOT a stream pre-open and NOT an FCC/multicast pre-join: many providers allow a
 * single connection, and opening (or joining) the neighbour early can kick the channel being
 * watched or double the multicast bandwidth on a low-end box. DNS plus a bare TCP connect
 * (no HTTP request, closed at once) is the part that is free: it warms the route/NAT/ARP
 * path a zap's first connection then reuses, without a stream session the provider can count.
 * A real FCC client also needs the provider's FCC server parameters and protocol, which differ
 * per operator; without a sample list carrying them there is nothing safe to preserve or speak.
 */
object NeighborWarm {

    /** Host of an http/https link, lower-cased; null for multicast, stalker, local or malformed links. */
    fun hostOf(url: String): String? {
        val scheme = url.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") return null
        val authority = url.substringAfter("://").substringBefore('/').substringBefore('?')
        val hostPort = authority.substringAfterLast('@').trim()
        // An IPv6 literal keeps its colons inside the brackets; stripping at
        // the first ':' left "[" and such neighbours were never warmed.
        val host = if (hostPort.startsWith("[")) hostPort.substringBefore(']').removePrefix("[")
            else hostPort.substringBefore(':')
        val lower = host.lowercase()
        // An IP literal or a name with a dot; a bare word is a malformed link, not a host to resolve.
        return lower.takeIf { it.isNotEmpty() && ('.' in it || ':' in it || it == "localhost") && it.none { c -> c.isWhitespace() } }
    }

    /** Neighbour hosts worth resolving: distinct, and not the playing channel's own (already resolved). */
    fun hostsToWarm(currentUrl: String, neighbourUrls: List<String>): List<String> {
        val current = hostOf(currentUrl)
        return neighbourUrls.mapNotNull(::hostOf).filter { it != current }.distinct()
    }

    /** Resolves [hosts] into the system DNS cache. Blocking: call on an IO dispatcher. Failures are silent. */
    fun resolve(hosts: List<String>) = inParallel(hosts) { host ->
        runCatching { java.net.InetAddress.getAllByName(host) }
    }

    /**
     * The neighbours warm at once, not one after another: serially, two dead
     * endpoints held the warm-up for their full timeouts and a zap inside that
     * window paid the DNS/connect the warm-up existed to save (and the
     * blocking calls outlived the cancelled warm job into the next tune).
     * Total wait is capped; a straggler thread is a daemon and finishes alone.
     */
    private fun <T> inParallel(items: List<T>, work: (T) -> Unit) {
        if (items.size <= 1) {
            items.forEach(work)
            return
        }
        val threads = items.map { item ->
            Thread { work(item) }.apply { isDaemon = true; start() }
        }
        val deadline = System.currentTimeMillis() + 1_500
        for (thread in threads) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) break
            runCatching { thread.join(left) }
        }
    }

    /** Host and port of an http/https link (scheme default port when none is written); null otherwise. */
    fun endpointOf(url: String): Pair<String, Int>? {
        val scheme = url.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host = hostOf(url) ?: return null
        val authority = url.substringAfter("://").substringBefore('/').substringBefore('?')
            .substringAfterLast('@')
        val portText = if (authority.startsWith("[")) {
            authority.substringAfter("]:", "")
        } else {
            authority.substringAfter(':', "")
        }
        val port = portText.toIntOrNull() ?: if (scheme == "https") 443 else 80
        return if (port in 1..65535) host to port else null
    }

    /** Neighbour endpoints worth a bare TCP warm-up: distinct, not the playing channel's own endpoint. */
    fun endpointsToWarm(currentUrl: String, neighbourUrls: List<String>): List<Pair<String, Int>> {
        val current = endpointOf(currentUrl)
        return neighbourUrls.mapNotNull(::endpointOf).filter { it != current }.distinct()
    }

    /**
     * Bare TCP connect to each endpoint, closed immediately -- no HTTP request,
     * so no stream session is opened on a single-connection provider; only the
     * network path (route, NAT, ARP) is warmed for the zap that follows.
     * Blocking: call on an IO dispatcher. Failures are silent.
     */
    fun preconnect(endpoints: List<Pair<String, Int>>) = inParallel(endpoints) { (host, port) ->
        runCatching {
            java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, port), 700) }
        }
    }
}
