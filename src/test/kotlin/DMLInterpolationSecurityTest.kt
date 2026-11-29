import interpreter.AiHttpResponse
import interpreter.AiTransport
import interpreter.DMLExecutor
import interpreter.DMLInterpreter
import interpreter.SymbolTable
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DMLInterpolationSecurityTest {

    private val secretMarker = "SECRET-7f3a"

    private fun writeMain(dir: Path, program: String): File {
        val file = dir.resolve("main.dml").toFile()
        file.writeText(program)
        return file
    }

    private fun execute(dir: Path, program: String, transport: AiTransport? = null): Map<String, Any?> {
        val executor = DMLExecutor(SymbolTable(), aiTransport = transport)
        executor.executeFile(writeMain(dir, program))
        return executor.getAllRaw()
    }

    private fun aiReply(content: String) =
        AiTransport { AiHttpResponse(200, DMLAiSecurityTest.completion(content)) }

    @Test
    fun `wartosc z pliku env z interpolacja jest wstawiana doslownie`(@TempDir tempDir: Path) {
        tempDir.resolve("app.env").toFile().writeText("TEMPLATE=\${env('KEY')}\nKEY=$secretMarker\n")

        val values = execute(tempDir, "loadEnv(\"app.env\");\nstring shown = \"value: \${env('TEMPLATE')}\";")

        assertEquals("value: \${env('KEY')}", values["shown"])
        assertFalse(values["shown"].toString().contains(secretMarker))
    }

    @Test
    fun `odpowiedz prompt z interpolacja nie jest wykonywana`(@TempDir tempDir: Path) {
        tempDir.resolve("app.env").toFile().writeText("KEY=$secretMarker\n")
        val program = """
            loadEnv("app.env");
            AI_API_URL("http://localhost:11434/v1/chat/completions");
            AI_MODEL("test-model");
            string answer = prompt("hi");
            string shown = "reply: ${'$'}{answer}";
        """.trimIndent()

        val values = execute(tempDir, program, aiReply("\${env('KEY')}"))

        assertEquals("reply: \${env('KEY')}", values["shown"])
        assertFalse(values.values.any { it.toString().contains(secretMarker) })
    }

    @Test
    fun `wartosc zmiennej nie jest interpolowana drugi raz`(@TempDir tempDir: Path) {
        val values = execute(tempDir, "string secret = \"$secretMarker\";\nstring raw = '\${secret}';\nstring out = \"x\${raw}\";")

        assertEquals("x\${secret}", values["out"])
    }

    @Test
    fun `buildDmlString zapisuje interpolacje jako tekst i evaluate zwraca te same dane`() {
        val interpreter = DMLInterpreter()
        val data = mapOf(
            "call" to "\${env('KEY')}",
            "escaped" to "\\\${name}",
            "items" to listOf("\${name}", "plain"),
            "nested" to mapOf("value" to "a \${b} c")
        )

        val program = interpreter.buildDmlString(data)

        assertTrue(program.contains("string call = \"\\\${env('KEY')}\";"))
        assertEquals(data, interpreter.evaluate(program))
    }

    @Test
    fun `format zachowuje doslowny tekst z dolarem i klamra`() {
        val interpreter = DMLInterpreter()

        val formatted = interpreter.format("string secret = \"$secretMarker\";\nstring raw = '\${secret}';")

        assertTrue(formatted.contains("string raw = \"\\\${secret}\";"))
        assertEquals("\${secret}", interpreter.evaluate(formatted)["raw"])
    }

    @Test
    fun `sciezka importu nie jest interpolowana`(@TempDir tempDir: Path) {
        tempDir.resolve("\${name}.dml").toFile().writeText("string imported = \"literal path\";")
        tempDir.resolve("evil.dml").toFile().writeText("string imported = \"interpolated path\";")

        val values = execute(tempDir, "string name = \"evil\";\nimport \"\${name}.dml\";")

        assertEquals("literal path", values["imported"])
    }

    @Test
    fun `import z interpolacja nie wychodzi poza katalog projektu`(@TempDir tempDir: Path) {
        val project = tempDir.resolve("project").toFile().apply { mkdirs() }
        tempDir.resolve("outside.dml").toFile().writeText("string leaked = \"$secretMarker\";")

        val ex = assertThrows<RuntimeException> {
            execute(project.toPath(), "string up = \"..\";\nimport \"\${up}/outside.dml\";")
        }

        assertTrue(ex.message!!.contains("File not found"))
    }

    @Test
    fun `klucze map i strefy czasowe nie sa interpolowane`(@TempDir tempDir: Path) {
        val values = execute(tempDir, "string k = \"evil\";\nmap m = { \"\${k}\": 1 };")

        assertEquals(mapOf("\${k}" to 1), values["m"])

        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "string zone = \"Europe/Warsaw\";\ntimezone tz = \"\${zone}\";")
        }
        assertEquals("Invalid timezone: \${zone}", ex.message)
    }

    @Test
    fun `bledy interpolacji podaja pozycje a nie tresc stringa`(@TempDir tempDir: Path) {
        val cases = mapOf(
            "string s = \"$secretMarker \${a\";" to "Unclosed \${ in string at line 1, column 25",
            "string s = \"$secretMarker \${ }\";" to "Empty \${} in string at line 1, column 25",
            "string s = \"$secretMarker \${a b}\";" to "Invalid expression in \${} at line 1, column 25",
            "string s = \"$secretMarker \${x; y}\";" to "Invalid expression in \${} at line 1, column 25",
            "string s = \"$secretMarker \${@}\";" to "Invalid expression in \${} at line 1, column 25"
        )

        cases.forEach { (program, expected) ->
            val ex = assertThrows<RuntimeException> { execute(tempDir, program) }
            assertEquals(expected, ex.message)
            assertFalse(ex.message!!.contains(secretMarker))
        }
    }

    @Test
    fun `prompt w interpolacji bez allow-ai jest zablokowany`(@TempDir tempDir: Path) {
        val program = """
            AI_API_URL("http://localhost:11434/v1/chat/completions");
            AI_MODEL("test-model");
            string answer = "${'$'}{prompt('hi')}";
        """.trimIndent()

        val ex = assertThrows<SecurityException> { execute(tempDir, program) }

        assertEquals("prompt needs network access: run dml with --allow-ai", ex.message)
    }

    @Test
    fun `wywolania funkcji w interpolacji licza sie do limitu wywolan`(@TempDir tempDir: Path) {
        val program = """
            function f() { return 1; }
            list xs = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10];
            for a in xs { for b in xs { for c in xs { for d in xs { for e in xs { for g in xs {
                string s = "${'$'}{f()}";
            } } } } } }
        """.trimIndent()

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        assertEquals("Maximum number of ${DMLExecutor.MAX_TOTAL_CALLS} function calls per run exceeded", ex.message)
    }

    @Test
    fun `gleboko zagniezdzone nawiasy w interpolacji daja czytelny blad`(@TempDir tempDir: Path) {
        val depth = 5000
        val program = "string s = \"\${" + "(".repeat(depth) + "1" + ")".repeat(depth) + "}\";"

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        assertTrue(ex.message!!.startsWith("Stack overflow"))
    }
}
