import interpreter.DMLExecutor
import org.antlr.v4.runtime.CharStreams
import org.antlr.v4.runtime.CommonTokenStream
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.junit.jupiter.api.io.TempDir
import parser.DMLLexer
import parser.DMLParser
import java.io.File
import java.nio.file.Path
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DMLIfSecurityTest {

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

    private fun nestedIfs(levels: Int): String = buildString {
        repeat(levels) { append("if (true) {\n") }
        append("string deep = \"x\";\n")
        repeat(levels) { append("}\n") }
    }

    @Test
    fun `import w if wewnatrz funkcji jest odrzucony i plik nie jest wczytany`(@TempDir tempDir: Path) {
        tempDir.resolve("lib.dml").toFile().writeText("string leaked = \"x\";")
        val executor = DMLExecutor()

        val ex = assertThrows<RuntimeException> {
            executor.executeFile(
                writeMain(tempDir, "function load() { if (true) { import \"lib.dml\"; } return 1; }\nnumber n = load();")
            )
        }

        assertEquals("Function 'load' cannot contain an import statement", ex.message)
        assertFalse(executor.getAllRaw().containsKey("leaked"))
    }

    @Test
    fun `default w zagniezdzonym if wewnatrz funkcji jest odrzucony`(@TempDir tempDir: Path) {
        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "function f() { if (true) { if (false) { } else { default = \"x\"; } } return 1; }")
        }

        assertEquals("Function 'f' cannot contain a default declaration", ex.message)
    }

    @Test
    fun `deklaracja funkcji w galezi else if wewnatrz funkcji jest odrzucona`(@TempDir tempDir: Path) {
        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "function f() { if (false) { } else if (true) { function g() { return 1; } } return 2; }")
        }

        assertTrue(ex.message?.contains("cannot declare another function") == true, "got: ${ex.message}")
    }

    @Test
    fun `if zagniezdzony 100 poziomow dziala a 101 poziomow daje czytelny blad`(@TempDir tempDir: Path) {
        val allowed = execute(tempDir, nestedIfs(DMLExecutor.MAX_IF_DEPTH))
        assertEquals("x", allowed.getSymbolTable()["deep"])

        val ex = assertThrows<RuntimeException> {
            execute(tempDir, nestedIfs(DMLExecutor.MAX_IF_DEPTH + 1))
        }

        assertEquals("if blocks can be nested at most 100 levels deep", ex.message)
    }

    @Test
    fun `bardzo gleboko zagniezdzony if konczy sie bledem a nie przepelnieniem stosu`(@TempDir tempDir: Path) {
        val program = nestedIfs(10_000)

        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }
    }

    @Test
    fun `bardzo gleboko zagniezdzony if w funkcji konczy sie bledem a nie przepelnieniem stosu`(@TempDir tempDir: Path) {
        val program = "function f() {\n${nestedIfs(10_000)}return 1;\n}\nnumber n = f();"

        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }
    }

    @Test
    fun `bledy warunku i operatorow z wartoscia z env nie zawieraja sekretu`(@TempDir tempDir: Path) {
        tempDir.resolve(".env").toFile().writeText("API_KEY=top-secret-value\n")
        val expressions = listOf(
            "if (env(\"API_KEY\")) { string x = \"y\"; }",
            "boolean a = env(\"API_KEY\") && true;",
            "boolean b = false || env(\"API_KEY\");",
            "boolean c = !env(\"API_KEY\");"
        )

        for (expression in expressions) {
            val ex = assertThrows<RuntimeException> { execute(tempDir, "loadEnv(\".env\");\n$expression") }

            assertTrue(ex.message?.endsWith("must be a boolean, got String") == true, "got: ${ex.message}")
            assertFalse(ex.message!!.contains("top-secret-value"))
        }
    }

    @Test
    fun `import w wykonanym if nadal podlega piaskownicy`(@TempDir tempDir: Path) {
        val project = tempDir.resolve("project").toFile().also { it.mkdir() }.toPath()
        tempDir.resolve("outside.dml").toFile().writeText("string leaked = \"x\";")

        assertThrows<SecurityException> {
            execute(project, "if (true) { import \"../outside.dml\"; }")
        }
    }

    @Test
    fun `niewykonana galaz nie uruchamia import ani loadEnv`(@TempDir tempDir: Path) {
        val project = tempDir.resolve("project").toFile().also { it.mkdir() }.toPath()
        tempDir.resolve("outside.dml").toFile().writeText("string leaked = \"x\";")
        tempDir.resolve("outside.env").toFile().writeText("KEY=value\n")

        val executor = execute(
            project,
            """
            if (false) {
                import "../outside.dml";
                loadEnv("../outside.env");
            }
            string after = env("KEY", "not loaded");
            """.trimIndent()
        )

        assertEquals("not loaded", executor.getSymbolTable()["after"])
        assertFalse(executor.getAllRaw().containsKey("leaked"))
    }

    @Test
    fun `krotki obwod nie wywoluje kosztownej funkcji po prawej stronie`(@TempDir tempDir: Path) {
        val levels = 20
        val program = buildString {
            for (level in 0 until levels) {
                appendLine("function f$level(x) { return f${level + 1}(x) + f${level + 1}(x); }")
            }
            appendLine("function f$levels(x) { return x; }")
            appendLine("boolean skippedAnd = false && f0(1) == 1;")
            appendLine("boolean skippedOr = true || f0(1) == 1;")
        }

        val executor = assertTimeoutPreemptively(Duration.ofSeconds(5)) { execute(tempDir, program) }

        assertEquals(false, executor.getSymbolTable()["skippedAnd"])
        assertEquals(true, executor.getSymbolTable()["skippedOr"])
    }

    @Test
    fun `rekurencja z warunkiem stopu nadal podlega limitowi glebokosci`(@TempDir tempDir: Path) {
        val program = """
            function down(n) { if (n == 0) { return 0; } return down(n - 1); }
            number result = down(10000);
        """.trimIndent()

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        val message = ex.message.orEmpty()
        assertTrue(message.contains("call depth") || message.contains("Stack overflow"), "got: $message")
    }

    @Test
    fun `zmienna prywatna zadeklarowana w if nie jest eksportowana`(@TempDir tempDir: Path) {
        val executor = execute(tempDir, "if (true) { private string token = \"secret\"; string shown = \"ok\"; }")

        assertEquals(mapOf<String, Any?>("shown" to "ok"), executor.getSymbolTable())
        assertEquals("secret", executor.getAllRaw()["token"])
    }

    @Test
    fun `zmienna z if wewnatrz funkcji nie wycieka do zakresu globalnego`(@TempDir tempDir: Path) {
        val executor = execute(
            tempDir,
            "function f() { if (true) { string inner = \"local\"; } return inner; }\nstring result = f();"
        )

        assertEquals("local", executor.getSymbolTable()["result"])
        assertFalse(executor.getAllRaw().containsKey("inner"))
    }

    @Test
    fun `if w niewybranym bloku mode nie jest wykonywany`(@TempDir tempDir: Path) {
        val program = "mode prod { if (true) { string db = \"prod\"; } }"

        assertFalse(execute(tempDir, program).getAllRaw().containsKey("db"))
        assertFalse(execute(tempDir, program, "dev").getAllRaw().containsKey("db"))
        assertEquals("prod", execute(tempDir, program, "prod").getSymbolTable()["db"])
    }

    @Test
    fun `if jest poprawny skladniowo na najwyzszym poziomie w mode i w funkcji`() {
        assertEquals(0, syntaxErrors("if (true) { string a = \"b\"; } else if (false) { } else { }"))
        assertEquals(0, syntaxErrors("mode dev { if (!false && true || false) { string a = \"b\"; } }"))
        assertEquals(0, syntaxErrors("function f(n) { if (n > 1) { return 1; } return 2; }"))
        assertEquals(0, syntaxErrors("boolean ifEnabled = true;\nboolean trueValue = ifEnabled;"))
    }

    @Test
    fun `if else true i false sa slowami zastrzezonymi`() {
        assertTrue(syntaxErrors("string if = \"x\";") > 0)
        assertTrue(syntaxErrors("function else() { return 1; }") > 0)
        assertTrue(syntaxErrors("string true = \"x\";") > 0)
        assertTrue(syntaxErrors("boolean false = true;") > 0)
    }

    @Test
    fun `literaly true i false nie sa zastepowane wartoscia domyslna`(@TempDir tempDir: Path) {
        val executor = execute(tempDir, "default = \"fallback\";\nboolean on = true;\nboolean off = false;")

        assertEquals(true, executor.getSymbolTable()["on"])
        assertEquals(false, executor.getSymbolTable()["off"])
    }
}
