package interpreter

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.net.URI

class AiClient(private val transport: AiTransport?) {

    companion object {
        const val MAX_AI_REQUESTS = 20
        const val MAX_MODEL_LENGTH = 200
        const val MAX_KEY_LENGTH = 1000
        const val MAX_PROMPT_LENGTH = DMLExecutor.MAX_INPUT_LENGTH
        private val MODEL_PATTERN = Regex("[A-Za-z0-9._:/-]+")
        private val KEY_PATTERN = Regex("[\\x21-\\x7E]+")
    }

    private var endpoint: URI? = null
    private var model: String? = null
    private var apiKey: String? = null
    private var requestCount = 0

    fun setUrl(args: List<Any?>): Any? {
        val url = args.singleOrNull() as? String
            ?: throw RuntimeException("AI_API_URL expects 1 argument: the URL of the AI server")
        endpoint = AiEndpoint.parse(url)
        return null
    }

    fun setModel(args: List<Any?>): Any? {
        val name = args.singleOrNull() as? String
            ?: throw RuntimeException("AI_MODEL expects 1 argument: the name of the model")
        if (name.length > MAX_MODEL_LENGTH || !MODEL_PATTERN.matches(name)) {
            throw RuntimeException(
                "AI_MODEL expects a name of 1 to $MAX_MODEL_LENGTH characters: letters, digits and . _ : / -"
            )
        }
        model = name
        return null
    }

    fun setKey(args: List<Any?>): Any? {
        val key = args.singleOrNull() as? String
            ?: throw RuntimeException("AI_API_KEY expects 1 argument: the API key")
        if (key.length > MAX_KEY_LENGTH || !KEY_PATTERN.matches(key)) {
            throw RuntimeException("AI_API_KEY expects a key of 1 to $MAX_KEY_LENGTH visible ASCII characters")
        }
        apiKey = key
        return null
    }

    fun prompt(args: List<Any?>): String {
        val text = args.singleOrNull() as? String
            ?: throw RuntimeException("prompt expects 1 argument: the text sent to the AI")
        val activeTransport = transport
            ?: throw SecurityException("prompt needs network access: run dml with --allow-ai")
        val uri = endpoint
            ?: throw RuntimeException("prompt needs an AI server: call AI_API_URL(...) first")
        val modelName = model
            ?: throw RuntimeException("prompt needs a model: call AI_MODEL(...) first")
        if (text.isBlank()) {
            throw RuntimeException("prompt text must not be empty")
        }
        if (text.length > MAX_PROMPT_LENGTH) {
            throw RuntimeException("prompt text is too long (maximum $MAX_PROMPT_LENGTH characters)")
        }
        if (++requestCount > MAX_AI_REQUESTS) {
            throw RuntimeException("Maximum number of $MAX_AI_REQUESTS AI requests per run exceeded")
        }

        val response = activeTransport.post(AiHttpRequest(uri, headers(), requestBody(modelName, text)))
        if (response.status !in 200..299) {
            throw RuntimeException("AI request failed with HTTP ${response.status}")
        }
        return contentOf(response.body)
    }

    private fun headers(): Map<String, String> {
        val headers = linkedMapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json"
        )
        apiKey?.let { headers["Authorization"] = "Bearer $it" }
        return headers
    }

    private fun requestBody(modelName: String, text: String): String =
        buildJsonObject {
            put("model", modelName)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", text)
                }
            }
            put("stream", false)
        }.toString()

    private fun contentOf(body: String): String {
        val content = try {
            Json.parseToJsonElement(body).jsonObject["choices"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")?.jsonObject?.get("content") as? JsonPrimitive
        } catch (e: Exception) {
            null
        } catch (e: StackOverflowError) {
            null
        }
        if (content == null || !content.isString) {
            throw RuntimeException("AI response has an unexpected format")
        }
        return content.content.trim()
    }
}
