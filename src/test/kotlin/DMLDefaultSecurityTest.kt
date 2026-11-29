import cli.Cli
import interpreter.DMLExecutor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.antlr.v4.runtime.CharStreams
import org.antlr.v4.runtime.CommonTokenStream
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.junit.jupiter.api.io.TempDir
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import parser.DMLLexer
import parser.DMLParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Path
import java.time.Duration
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DMLDefaultSecurityTest {

    private val hostileValue = "q\"t</v><x>: z & a\nb"

    private fun writeMain(dir: Path, program: String, fileName: String = "main.dml"): File {
        val mainFile = dir.resolve(fileName).toFile()
        mainFile.writeText(program)
        return mainFile
    }

    private fun execute(dir: Path, program: String, mode: String? = null): DMLExecutor {
        val executor = DMLExecutor()
        if (mode != null) {
            executor.selectMode(mode)
        }
        executor.executeFile(writeMain(dir, program))
        return executor
    }

    private fun syntaxErrors(code: String): Int {
        val parser = DMLParser(CommonTokenStream(DMLLexer(CharStreams.fromString(code))))
        parser.removeErrorListeners()
        parser.file()
        return parser.numberOfSyntaxErrors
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

    private fun writeHostileDefaultProgram(dir: Path): File {
        dir.resolve(".env").toFile().writeText("NL=\"a\\nb\"\n")
        return writeMain(
            dir,
            """
                loadEnv(".env");
                default = 'q"t</v><x>: z & ' + env("NL");
                string city = town;
            """.trimIndent()
        )
    }

    @Test
    fun `wartosc domyslna ze znakami specjalnymi jest escapowana w json`(@TempDir tempDir: Path) {
        val file = writeHostileDefaultProgram(tempDir)

        val output = runCli("-w", "json", file.path)

        val parsed = Json.parseToJsonElement(output).jsonObject
        assertEquals(setOf("city"), parsed.keys)
        assertEquals(hostileValue, parsed.getValue("city").jsonPrimitive.content)
    }

    @Test
    fun `wartosc domyslna ze znakami specjalnymi nie wstrzykuje kluczy w yaml`(@TempDir tempDir: Path) {
        val file = writeHostileDefaultProgram(tempDir)

        val output = runCli("-w", "yaml", file.path)

        val parsed = Yaml(SafeConstructor(LoaderOptions())).load<Map<String, Any?>>(output)
        assertEquals(setOf("city"), parsed.keys)
        assertTrue((parsed["city"] as String).startsWith("q\"t</v><x>: z & a"), "got: ${parsed["city"]}")
    }

    @Test
    fun `wartosc domyslna ze znakami specjalnymi jest escapowana w xml`(@TempDir tempDir: Path) {
        val file = writeHostileDefaultProgram(tempDir)

        val output = runCli("-w", "xml", file.path)

        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val document = factory.newDocumentBuilder().parse(output.byteInputStream())
        val root = document.documentElement
        assertEquals(0, root.getElementsByTagName("x").length)
        assertEquals(0, root.getElementsByTagName("v").length)
        assertEquals(hostileValue, root.getElementsByTagName("city").item(0).textContent)
    }

    @Test
    fun `default w niewybranym bloku mode nie jest stosowany`(@TempDir tempDir: Path) {
        val program = """
            mode dev {
                default = "dev-only";
            }
            string db = host;
        """.trimIndent()

        val symbols = execute(tempDir, program, "prod").getSymbolTable()

        assertTrue(symbols.containsKey("db"))
        assertNull(symbols["db"])
    }

    @Test
    fun `default bez wybranego trybu nie jest stosowany`(@TempDir tempDir: Path) {
        val program = """
            mode prod {
                default = "prod-only";
            }
            string db = host;
        """.trimIndent()

        val symbols = execute(tempDir, program).getSymbolTable()

        assertNull(symbols["db"])
    }

    @Test
    fun `default wewnatrz funkcji jest odrzucony i nie ustawia wartosci`(@TempDir tempDir: Path) {
        val executor = DMLExecutor()

        val ex = assertThrows<RuntimeException> {
            executor.executeFile(writeMain(tempDir, "function f() { default = \"x\"; return 1; }"))
        }
        executor.executeFile(writeMain(tempDir, "string after = missing;", "after.dml"))

        assertEquals("Function 'f' cannot contain a default declaration", ex.message)
        assertNull(executor.getSymbolTable()["after"])
    }

    @Test
    fun `blad typu dla wartosci domyslnej z env nie zawiera wartosci sekretu`(@TempDir tempDir: Path) {
        tempDir.resolve(".env").toFile().writeText("SECRET=super-secret-value\n")
        val program = """
            loadEnv(".env");
            default = env("SECRET");
            number count = missing;
        """.trimIndent()

        val ex = assertThrows<IllegalArgumentException> { execute(tempDir, program) }

        assertTrue(ex.message?.contains("count") == true, "got: ${ex.message}")
        assertFalse(ex.message?.contains("super-secret-value") == true, "got: ${ex.message}")
    }

    @Test
    fun `nieskonczona rekurencja w wartosci domyslnej konczy sie bledem`(@TempDir tempDir: Path) {
        val program = """
            function loop(x) { return loop(x); }
            default = loop(1);
        """.trimIndent()

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        val message = ex.message.orEmpty()
        assertTrue(message.contains("call depth") || message.contains("Stack overflow"), "got: $message")
    }

    @Test
    fun `wartosc domyslna nie jest eksportowana jako zmienna`(@TempDir tempDir: Path) {
        val executor = execute(tempDir, "default = \"hidden\";\nstring shown = missing;")

        assertEquals(mapOf<String, Any?>("shown" to "hidden"), executor.getSymbolTable())
        assertFalse(executor.getAllRaw().containsKey("default"))
    }

    @Test
    fun `default nie odslania zmiennej prywatnej pod inna nazwa`(@TempDir tempDir: Path) {
        val program = """
            private string token = "secret-token";
            default = "fallback";
            string shown = tokn;
        """.trimIndent()

        val symbols = execute(tempDir, program).getSymbolTable()

        assertEquals(mapOf<String, Any?>("shown" to "fallback"), symbols)
    }

    @Test
    fun `default jest poprawny skladniowo na najwyzszym poziomie i w bloku mode`() {
        assertEquals(0, syntaxErrors("default = \"x\";"))
        assertEquals(0, syntaxErrors("mode dev { default = 0; }"))
    }

    @Test
    fun `default jest slowem zastrzezonym i nie moze byc nazwa zmiennej ani funkcji`() {
        assertTrue(syntaxErrors("string default = \"x\";") > 0)
        assertTrue(syntaxErrors("function default() { return 1; }") > 0)
    }
}
