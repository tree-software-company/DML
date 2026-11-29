package interpreter

import java.net.URI
import java.net.URISyntaxException

object AiEndpoint {
    const val MAX_URL_LENGTH = 2048
    private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "[::1]")

    fun parse(url: String): URI {
        if (url.isBlank() || url.length > MAX_URL_LENGTH) {
            throw RuntimeException("AI_API_URL expects a URL of 1 to $MAX_URL_LENGTH characters")
        }

        val uri = try {
            URI(url)
        } catch (e: URISyntaxException) {
            throw RuntimeException("AI_API_URL is not a valid URL")
        }

        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            throw RuntimeException("AI_API_URL must start with https:// or http://")
        }
        val host = uri.host?.lowercase()
            ?: throw RuntimeException("AI_API_URL must name a host")
        if (uri.rawUserInfo != null) {
            throw RuntimeException("AI_API_URL must not contain a user name or password")
        }
        if (uri.rawFragment != null) {
            throw RuntimeException("AI_API_URL must not contain a #fragment")
        }
        if (scheme == "http" && host !in LOOPBACK_HOSTS) {
            throw RuntimeException("AI_API_URL must use https; http is allowed only for localhost, 127.0.0.1 and [::1]")
        }

        return uri
    }
}
