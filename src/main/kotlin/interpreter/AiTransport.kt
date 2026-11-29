package interpreter

import java.net.URI

class AiHttpRequest(val uri: URI, val headers: Map<String, String>, val body: String)

class AiHttpResponse(val status: Int, val body: String)

fun interface AiTransport {
    fun post(request: AiHttpRequest): AiHttpResponse
}
