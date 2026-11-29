import cli.Cli
import interpreter.AiHttpResponse
import interpreter.AiTransport
import interpreter.DMLExecutor
import interpreter.SymbolTable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.junit.jupiter.api.io.TempDir
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DMLNullSafetySecurityTest {

    private val hostileValue = "q\"t</v><x>: z & a\nb"
    private val secretMarker = "super-secret-value"

    private fun writeMain(dir: Path, program: String, fileName: String = "main.dml"): File {
        val mainFile = dir.resolve(fileName).toFile()
        mainFile.writeText(program)
        return mainFile
    }

    private fun execute(dir: Path, program: String, transport: AiTransport? = null): Map<String, Any?> {
        val executor = DMLExecutor(SymbolTable(), Clock.systemDefaultZone(), transport)
        executor.executeFile(writeMain(dir, program))
        return executor.getAllRaw()
    }

    private fun runCli(vararg arguments: String): String {
        val originalOut = System.out
        val captured = ByteArrayOutputStream()
        System.setOut(PrintStream(captured, true))
        try {
            Cli().run(arrayOf(*arguments))
        } finally {
            System.setOut(originalOut)
        }
        return captured.toString()
    }

    private fun countingTransport(calls: AtomicInteger) = AiTransport {
        calls.incrementAndGet()
        AiHttpResponse(200, DMLAiSecurityTest.completion("from-ai"))
    }

    private fun writeHostileProgram(dir: Path): File {
        dir.resolve(".env").toFile().writeText("NL=\"a\\nb\"\n")
        return writeMain(
            dir,
            """
                loadEnv(".env");
                private map config = { "value": 'q"t</v><x>: z & ' + env("NL") };
                string city = config?.value;
                string fallback = missing ?? config?.value;
            """.trimIndent()
        )
    }

    @Test
    fun `prawa strona operatora coalesce nie laczy sie z ai gdy lewa ma wartosc`(@TempDir tempDir: Path) {
        val calls = AtomicInteger()
        val program = """
            AI_API_URL("http://localhost:11434/v1/chat/completions");
            AI_MODEL("test-model");
            string kept = "set" ?? prompt("hi");
            string asked = missing ?? prompt("hi");
        """.trimIndent()

        val values = execute(tempDir, program, countingTransport(calls))

        assertEquals("set", values["kept"])
        assertEquals("from-ai", values["asked"])
        assertEquals(1, calls.get())
    }

    @Test
    fun `prompt po prawej stronie coalesce bez allow-ai jest zablokowany tylko gdy jest liczony`(@TempDir tempDir: Path) {
        val values = execute(tempDir, "string kept = \"set\" ?? prompt(\"hi\");")

        val ex = assertThrows<SecurityException> {
            execute(tempDir, "string asked = missing ?? prompt(\"hi\");")
        }

        assertEquals("set", values["kept"])
        assertEquals("prompt needs network access: run dml with --allow-ai", ex.message)
    }

    @Test
    fun `coalesce nie omija limitu glebokosci wywolan`(@TempDir tempDir: Path) {
        val program = """
            function loop(x) { return loop(x) ?? 1; }
            number n = loop(1);
        """.trimIndent()

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        val message = ex.message.orEmpty()
        assertTrue(message.contains("call depth") || message.contains("Stack overflow"), "got: $message")
    }

    @Test
    fun `blad bezpiecznego dostepu do wartosci innej niz mapa nie zawiera sekretu`(@TempDir tempDir: Path) {
        tempDir.resolve(".env").toFile().writeText("SECRET=$secretMarker\n")
        val program = """
            loadEnv(".env");
            string secret = env("SECRET");
            string field = secret?.host;
        """.trimIndent()

        val ex = assertThrows<IllegalStateException> { execute(tempDir, program) }

        assertEquals("Cannot access field host with ?. because the value is String, not a map", ex.message)
        assertFalse(ex.message.orEmpty().contains(secretMarker))
    }

    @Test
    fun `wartosc z bezpiecznego dostepu jest escapowana w json`(@TempDir tempDir: Path) {
        val file = writeHostileProgram(tempDir)

        val output = runCli("-w", "json", file.path)

        val parsed = Json.parseToJsonElement(output).jsonObject
        assertEquals(setOf("city", "fallback"), parsed.keys)
        assertEquals(hostileValue, parsed.getValue("city").jsonPrimitive.content)
        assertEquals(hostileValue, parsed.getValue("fallback").jsonPrimitive.content)
    }

    @Test
    fun `wartosc z bezpiecznego dostepu nie wstrzykuje kluczy w yaml`(@TempDir tempDir: Path) {
        val file = writeHostileProgram(tempDir)

        val output = runCli("-w", "yaml", file.path)

        val parsed = Yaml(SafeConstructor(LoaderOptions())).load<Map<String, Any?>>(output)
        assertEquals(setOf("city", "fallback"), parsed.keys)
        assertTrue((parsed["fallback"] as String).startsWith("q\"t</v><x>: z & a"), "got: ${parsed["fallback"]}")
    }

    @Test
    fun `wartosc z bezpiecznego dostepu jest escapowana w xml`(@TempDir tempDir: Path) {
        val file = writeHostileProgram(tempDir)

        val output = runCli("-w", "xml", file.path)

        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val document = factory.newDocumentBuilder().parse(output.byteInputStream())
        val root = document.documentElement
        assertEquals(0, root.getElementsByTagName("x").length)
        assertEquals(0, root.getElementsByTagName("v").length)
        assertEquals(hostileValue, root.getElementsByTagName("fallback").item(0).textContent)
    }

    @Test
    fun `dlugie lancuchy coalesce i bezpiecznego dostepu koncza sie w limicie czasu`(@TempDir tempDir: Path) {
        val operands = 5_000
        val coalesceChain = List(operands) { "missing$it" }.joinToString(" ?? ") + " ?? \"end\""
        val accessChain = "config" + List(operands) { "?.field$it" }.joinToString("")
        val program = "string chosen = $coalesceChain;\nstring reached = $accessChain;"

        val values = assertTimeoutPreemptively(Duration.ofSeconds(10)) { execute(tempDir, program) }

        assertEquals("end", values["chosen"])
        assertTrue(values.containsKey("reached"))
        assertNull(values["reached"])
    }

    @Test
    fun `gleboko zagniezdzone nawiasy przed coalesce nie koncza sie przepelnieniem stosu`(@TempDir tempDir: Path) {
        val depth = 200
        val program = "string chosen = ${"(".repeat(depth)}missing${")".repeat(depth)} ?? \"x\";"

        val values = assertTimeoutPreemptively(Duration.ofSeconds(10)) { execute(tempDir, program) }

        assertEquals("x", values["chosen"])
    }

    @Test
    fun `wartosc z pliku env z coalesce w interpolacji jest wstawiana doslownie`(@TempDir tempDir: Path) {
        tempDir.resolve("app.env").toFile().writeText("TEMPLATE=\${missing ?? env('KEY')}\nKEY=$secretMarker\n")

        val values = execute(tempDir, "loadEnv(\"app.env\");\nstring shown = \"value: \${env('TEMPLATE')}\";")

        assertEquals("value: \${missing ?? env('KEY')}", values["shown"])
        assertFalse(values["shown"].toString().contains(secretMarker))
    }
}
