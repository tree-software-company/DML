import cli.Cli
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import interpreter.AiClient
import interpreter.AiHttpRequest
import interpreter.AiHttpResponse
import interpreter.AiTransport
import interpreter.DMLExecutor
import interpreter.DMLInterpreter
import interpreter.HttpAiTransport
import interpreter.SymbolTable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DMLAiSecurityTest {

    private class RecordedRequest(val path: String, val authorization: String?, val body: String)

    private class StubAiServer : AutoCloseable {
        private val threads: ExecutorService = Executors.newCachedThreadPool()
        private val server: HttpServer =
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        var respond: (HttpExchange) -> Unit = { reply(it, 200, completion("ok")) }

        init {
            server.createContext("/") { exchange ->
                requests.add(
                    RecordedRequest(
                        exchange.requestURI.path,
                        exchange.requestHeaders.getFirst("Authorization"),
                        exchange.requestBody.readAllBytes().decodeToString()
                    )
                )
                try {
                    respond(exchange)
                } catch (ignored: Exception) {
                    exchange.close()
                }
            }
            server.executor = threads
            server.start()
        }

        val base: String get() = "http://127.0.0.1:${server.address.port}"
        val url: String get() = "$base/v1/chat/completions"

        override fun close() {
            server.stop(0)
            threads.shutdownNow()
        }
    }

    private class CountingTransport(private val response: AiHttpResponse) : AiTransport {
        val requests = mutableListOf<AiHttpRequest>()

        override fun post(request: AiHttpRequest): AiHttpResponse {
            requests.add(request)
            return response
        }
    }

    companion object {
        fun completion(content: String): String = buildJsonObject {
            putJsonArray("choices") {
                addJsonObject {
                    putJsonObject("message") {
                        put("role", "assistant")
                        put("content", content)
                    }
                }
            }
        }.toString()

        fun reply(exchange: HttpExchange, status: Int, body: String, headers: Map<String, String> = emptyMap()) {
            val bytes = body.toByteArray()
            headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isEmpty()) {
                exchange.close()
            } else {
                exchange.responseBody.use { it.write(bytes) }
            }
        }
    }

    private val stub = StubAiServer()

    @AfterEach
    fun stopStub() {
        stub.close()
    }

    private fun okTransport(content: String = "ok") = CountingTransport(AiHttpResponse(200, completion(content)))

    private fun config(url: String = stub.url, model: String = "test-model") =
        "AI_API_URL(\"$url\");\nAI_MODEL(\"$model\");\n"

    private fun writeMain(dir: Path, program: String): File {
        val file = dir.resolve("main.dml").toFile()
        file.writeText(program)
        return file
    }

    private fun run(dir: Path, program: String, transport: AiTransport?): DMLExecutor {
        val executor = DMLExecutor(SymbolTable(), aiTransport = transport)
        executor.executeFile(writeMain(dir, program))
        return executor
    }

    private fun runCli(vararg args: String): String {
        val originalOut = System.out
        val captured = ByteArrayOutputStream()
        System.setOut(PrintStream(captured, true))
        try {
            Cli().run(arrayOf(*args))
        } finally {
            System.setOut(originalOut)
        }
        return captured.toString()
    }

    @Test
    fun `prompt zwraca odpowiedz serwera do zmiennej string`(@TempDir tempDir: Path) {
        stub.respond = { reply(it, 200, completion("  DML is a typed configuration language.  ")) }

        val executor = run(
            tempDir,
            config() + "string answer = prompt(\"Describe \" + \"DML\");",
            HttpAiTransport()
        )

        assertEquals("DML is a typed configuration language.", executor.getSymbolTable()["answer"])
        val request = stub.requests.single()
        assertEquals("/v1/chat/completions", request.path)
        val body = Json.parseToJsonElement(request.body).jsonObject
        assertEquals("test-model", body["model"]?.jsonPrimitive?.content)
        assertEquals("false", body["stream"]?.jsonPrimitive?.content)
        val message = body["messages"]!!.jsonArray.single().jsonObject
        assertEquals("user", message["role"]?.jsonPrimitive?.content)
        assertEquals("Describe DML", message["content"]?.jsonPrimitive?.content)
    }

    @Test
    fun `prompt wysyla klucz tylko po AI_API_KEY`(@TempDir tempDir: Path) {
        run(
            tempDir,
            config() + """
                string first = prompt("one");
                AI_API_KEY("sk-test-123");
                string second = prompt("two");
            """.trimIndent(),
            HttpAiTransport()
        )

        assertEquals(2, stub.requests.size)
        assertNull(stub.requests[0].authorization)
        assertEquals("Bearer sk-test-123", stub.requests[1].authorization)
    }

    @Test
    fun `prompt bez allow-ai jest zablokowany i nie laczy sie z serwerem`(@TempDir tempDir: Path) {
        val ex = assertThrows<SecurityException> {
            run(tempDir, config() + "string answer = prompt(\"hi\");", null)
        }

        assertEquals("prompt needs network access: run dml with --allow-ai", ex.message)
        assertTrue(stub.requests.isEmpty())
    }

    @Test
    fun `DMLInterpreter evaluate nie ma dostepu do sieci`() {
        val ex = assertThrows<SecurityException> {
            DMLInterpreter().evaluate(config() + "string answer = prompt(\"hi\");")
        }

        assertEquals("prompt needs network access: run dml with --allow-ai", ex.message)
        assertTrue(stub.requests.isEmpty())
    }

    @Test
    fun `cli z allow-ai wypisuje odpowiedz a bez flagi blad`(@TempDir tempDir: Path) {
        stub.respond = { reply(it, 200, completion("Hello from the AI")) }
        val file = writeMain(tempDir, config() + "string answer = prompt(\"hi\");").path

        val allowed = runCli("-r", "dml", file, "--allow-ai")
        val blocked = runCli("-r", "dml", file)

        assertEquals("answer = Hello from the AI", allowed.trim())
        assertEquals("Error: prompt needs network access: run dml with --allow-ai", blocked.trim())
        assertEquals(1, stub.requests.size)
    }

    @Test
    fun `cli odrzuca allow-ai przy konwersji do dml`(@TempDir tempDir: Path) {
        val json = tempDir.resolve("data.json").toFile()
        json.writeText("{\"name\": \"Ala\"}")

        val output = runCli("-r", "json", json.path, "--allow-ai")

        assertEquals("Error: --allow-ai works only when running a .dml file", output.trim())
    }

    @Test
    fun `AI_API_URL odrzuca niebezpieczne adresy przed polaczeniem`(@TempDir tempDir: Path) {
        val rejected = mapOf(
            "http://example.com/v1/chat/completions" to "must use https",
            "http://localhost.example.com/v1/chat/completions" to "must use https",
            "http://127.0.0.1.example.com/v1/chat/completions" to "must use https",
            "ftp://example.com/v1" to "must start with https:// or http://",
            "file:///etc/passwd" to "must start with https:// or http://",
            "https://user:pass@example.com/v1" to "must not contain a user name or password",
            "https://example.com/v1#part" to "must not contain a #fragment",
            "https:///v1" to "must name a host",
            "https://example.com/v1 x" to "is not a valid URL",
            "" to "expects a URL of 1 to 2048 characters",
            "https://example.com/" + "a".repeat(2048) to "expects a URL of 1 to 2048 characters"
        )
        val transport = okTransport()

        rejected.forEach { (url, expected) ->
            val ex = assertThrows<RuntimeException>(url) {
                run(tempDir, "AI_API_URL(\"$url\");\nAI_MODEL(\"m\");\nstring a = prompt(\"hi\");", transport)
            }
            assertTrue(ex.message!!.contains(expected), "$url: ${ex.message}")
            assertFalse(ex.message!!.contains("example.com"), "$url: ${ex.message}")
        }
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun `AI_API_URL przyjmuje loopback przez http i inne hosty przez https`(@TempDir tempDir: Path) {
        listOf(
            "http://localhost:11434/v1/chat/completions",
            "http://127.0.0.1:1234/v1/chat/completions",
            "http://[::1]:8080/v1/chat/completions",
            "HTTP://LOCALHOST:11434/v1/chat/completions",
            "https://api.example.com/v1/chat/completions"
        ).forEach { url ->
            assertDoesNotThrow(url) { run(tempDir, "AI_API_URL(\"$url\");", null) }
        }
    }

    @Test
    fun `prompt bez adresu modelu albo z niepoprawnym tekstem nie laczy sie z serwerem`(@TempDir tempDir: Path) {
        val cases = mapOf(
            "AI_MODEL(\"m\");\nstring a = prompt(\"hi\");" to
                "prompt needs an AI server: call AI_API_URL(...) first",
            "AI_API_URL(\"${stub.url}\");\nstring a = prompt(\"hi\");" to
                "prompt needs a model: call AI_MODEL(...) first",
            config() + "string a = prompt(\"   \");" to "prompt text must not be empty",
            config() + "string a = prompt(\"${"a".repeat(10_001)}\");" to
                "prompt text is too long (maximum 10000 characters)",
            config() + "string a = prompt(\"a\", \"b\");" to "prompt expects 1 argument: the text sent to the AI",
            config() + "string a = prompt(5);" to "prompt expects 1 argument: the text sent to the AI",
            config() + "string a = prompt();" to "prompt expects 1 argument: the text sent to the AI"
        )
        val transport = okTransport()

        cases.forEach { (program, expected) ->
            val ex = assertThrows<RuntimeException>(expected) { run(tempDir, program, transport) }
            assertEquals(expected, ex.message)
        }
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun `AI_MODEL i AI_API_KEY odrzucaja niepoprawne wartosci bez ich ujawniania`(@TempDir tempDir: Path) {
        listOf("", "bad model", "a".repeat(201), "model;rm").forEach { model ->
            val ex = assertThrows<RuntimeException>(model) { run(tempDir, "AI_MODEL(\"$model\");", null) }
            assertEquals(
                "AI_MODEL expects a name of 1 to 200 characters: letters, digits and . _ : / -",
                ex.message
            )
        }
        listOf("", "has space", "k".repeat(1001)).forEach { key ->
            val ex = assertThrows<RuntimeException>(key) { run(tempDir, "AI_API_KEY(\"$key\");", null) }
            assertEquals("AI_API_KEY expects a key of 1 to 1000 visible ASCII characters", ex.message)
        }
        val headerInjection = assertThrows<RuntimeException> {
            AiClient(null).setKey(listOf("sk-secret\r\nX-Injected: 1"))
        }
        assertFalse(headerInjection.message!!.contains("sk-secret"))
    }

    @Test
    fun `prompt w petli jest przerwany po 20 zapytaniach`(@TempDir tempDir: Path) {
        val transport = okTransport()
        val items = (1..25).joinToString(", ", "[", "]")

        val ex = assertThrows<RuntimeException> {
            run(
                tempDir,
                config() + "list items = $items;\nfor item in items { string a = prompt(\"q\"); }",
                transport
            )
        }

        assertEquals("Maximum number of 20 AI requests per run exceeded", ex.message)
        assertEquals(20, transport.requests.size)
    }

    @Test
    fun `przekierowanie nie jest sledzone`(@TempDir tempDir: Path) {
        stub.respond = { exchange ->
            if (exchange.requestURI.path == "/target") {
                reply(exchange, 200, completion("redirected"))
            } else {
                reply(exchange, 302, "", mapOf("Location" to "${stub.base}/target"))
            }
        }

        val ex = assertThrows<RuntimeException> {
            run(tempDir, config() + "string a = prompt(\"hi\");", HttpAiTransport())
        }

        assertEquals("AI request failed with HTTP 302", ex.message)
        assertTrue(stub.requests.none { it.path == "/target" })
    }

    @Test
    fun `blad http nie ujawnia tresci odpowiedzi ani adresu`(@TempDir tempDir: Path) {
        listOf(401, 500).forEach { status ->
            stub.respond = { reply(it, status, "{\"error\": \"SECRET-BODY-123\"}") }

            val ex = assertThrows<RuntimeException> {
                run(tempDir, config() + "string a = prompt(\"PRIVATE-PROMPT\");", HttpAiTransport())
            }

            assertEquals("AI request failed with HTTP $status", ex.message)
        }
    }

    @Test
    fun `zbyt dlugie zapytanie jest przerwane limitem czasu`(@TempDir tempDir: Path) {
        stub.respond = { exchange ->
            Thread.sleep(5_000)
            reply(exchange, 200, completion("late"))
        }

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(4)) {
            assertThrows<RuntimeException> {
                run(tempDir, config() + "string a = prompt(\"hi\");", HttpAiTransport(Duration.ofSeconds(1)))
            }
        }

        assertEquals("AI request timed out after 1 seconds", ex.message)
    }

    @Test
    fun `odpowiedz wieksza niz 1 MiB jest odrzucona`(@TempDir tempDir: Path) {
        stub.respond = { reply(it, 200, completion("x".repeat(HttpAiTransport.MAX_RESPONSE_BYTES))) }

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertThrows<RuntimeException> {
                run(tempDir, config() + "string a = prompt(\"hi\");", HttpAiTransport())
            }
        }

        assertEquals("AI response is larger than 1 MiB", ex.message)
    }

    @Test
    fun `niepoprawna odpowiedz daje blad formatu bez jej tresci`(@TempDir tempDir: Path) {
        listOf(
            "SECRET not json",
            "{}",
            "{\"choices\": []}",
            "{\"choices\": [{\"message\": {\"content\": 5}}]}",
            "{\"choices\": [{\"message\": {\"content\": null}}]}",
            "{\"choices\": \"SECRET\"}",
            "[".repeat(50_000) + "]".repeat(50_000),
            "{\"a\":".repeat(20_000) + "1" + "}".repeat(20_000)
        ).forEach { body ->
            val transport = CountingTransport(AiHttpResponse(200, body))

            val ex = assertThrows<RuntimeException>(body.take(40)) {
                run(tempDir, config() + "string a = prompt(\"hi\");", transport)
            }

            assertEquals("AI response has an unexpected format", ex.message)
        }
    }

    @Test
    fun `brak serwera daje blad polaczenia bez adresu`(@TempDir tempDir: Path) {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

        val ex = assertThrows<RuntimeException> {
            run(
                tempDir,
                config(url = "http://127.0.0.1:$port/v1/chat/completions") + "string a = prompt(\"hi\");",
                HttpAiTransport()
            )
        }

        assertEquals("AI request failed: could not connect to the AI server", ex.message)
    }

    @Test
    fun `klucz api nie trafia do wyniku ani do eksportu`(@TempDir tempDir: Path) {
        stub.respond = { reply(it, 200, completion("fine")) }
        tempDir.resolve(".env").toFile().writeText("AI_KEY=sk-secret-value-42\n")
        val file = writeMain(
            tempDir,
            "loadEnv(\".env\");\nAI_API_KEY(env(\"AI_KEY\"));\n" + config() + "string answer = prompt(\"hi\");"
        ).path

        val text = runCli("-r", "dml", file, "--allow-ai")
        val json = runCli("-w", "json", file, "--allow-ai")
        val yaml = runCli("-w", "yaml", file, "--allow-ai")

        listOf(text, json, yaml).forEach { output ->
            assertTrue(output.contains("fine"), output)
            assertFalse(output.contains("sk-secret-value-42"), output)
        }
        assertTrue(stub.requests.all { it.authorization == "Bearer sk-secret-value-42" })
    }

    @Test
    fun `odpowiedz ai jest tylko danymi`(@TempDir tempDir: Path) {
        val hostile = "he said \"hi\"\n\"; string injected = \"1\"; \\ end"
        stub.respond = { reply(it, 200, completion(hostile)) }
        val file = writeMain(tempDir, config() + "string answer = prompt(\"hi\");").path

        val json = Json.parseToJsonElement(runCli("-w", "json", file, "--allow-ai")).jsonObject

        assertEquals(setOf("answer"), json.keys)
        assertEquals(hostile, json["answer"]?.jsonPrimitive?.content)
    }

    @Test
    fun `funkcja uzytkownika prompt zastepuje wbudowana bez sieci`(@TempDir tempDir: Path) {
        val transport = okTransport()

        val executor = run(
            tempDir,
            config() + "function prompt(text) { return \"local \" + text; }\nstring a = prompt(\"x\");",
            transport
        )

        assertEquals("local x", executor.getSymbolTable()["a"])
        assertTrue(transport.requests.isEmpty())
    }
}
