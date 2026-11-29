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

class DMLForSecurityTest {

    private val iterationLimitMessage =
        "Maximum number of ${DMLExecutor.MAX_TOTAL_LOOP_ITERATIONS} loop iterations per run exceeded"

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

    private fun nestedFors(levels: Int, collection: String = "[1]", body: String = "string deep = \"x\";"): String =
        buildString {
            repeat(levels) { appendLine("for item$it in $collection {") }
            appendLine(body)
            repeat(levels) { appendLine("}") }
        }

    private fun numberList(size: Int): String = (1..size).joinToString(", ", "[", "]")

    @Test
    fun `zagniezdzone petle koncza sie bledem limitu obrotow a nie zawieszeniem`(@TempDir tempDir: Path) {
        val program = "list items = ${numberList(32)};\nnumber count = 0;\n" +
            nestedFors(4, "items", "number count = count + 1;")

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        assertEquals(iterationLimitMessage, ex.message)
    }

    @Test
    fun `wykladnicza liczba obrotow konczy sie szybkim bledem limitu`(@TempDir tempDir: Path) {
        val program = nestedFors(30, "[1, 2]", "string x = \"y\";")

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        assertEquals(iterationLimitMessage, ex.message)
    }

    @Test
    fun `limit obrotow obejmuje wszystkie petle w jednym przebiegu`(@TempDir tempDir: Path) {
        val outer = "list items = ${numberList(1000)};\n"
        val loop = "for a in items { for b in items { string x = \"y\"; } }\n"

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            assertThrows<RuntimeException> { execute(tempDir, outer + loop) }
        }

        assertEquals(iterationLimitMessage, ex.message)
    }

    @Test
    fun `petla zagniezdzona 100 poziomow dziala a 101 poziomow daje czytelny blad`(@TempDir tempDir: Path) {
        val allowed = execute(tempDir, nestedFors(DMLExecutor.MAX_FOR_DEPTH))
        assertEquals("x", allowed.getSymbolTable()["deep"])

        val ex = assertThrows<RuntimeException> {
            execute(tempDir, nestedFors(DMLExecutor.MAX_FOR_DEPTH + 1))
        }

        assertEquals("for loops can be nested at most 100 levels deep", ex.message)
    }

    @Test
    fun `bardzo gleboko zagniezdzona petla konczy sie bledem a nie przepelnieniem stosu`(@TempDir tempDir: Path) {
        val program = nestedFors(10_000)

        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }
    }

    @Test
    fun `bardzo gleboko zagniezdzona petla w funkcji konczy sie bledem a nie przepelnieniem stosu`(@TempDir tempDir: Path) {
        val program = "function f() {\n${nestedFors(10_000)}return 1;\n}\nnumber n = f();"

        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }
    }

    @Test
    fun `import w petli wewnatrz funkcji jest odrzucony i plik nie jest wczytany`(@TempDir tempDir: Path) {
        tempDir.resolve("lib.dml").toFile().writeText("string leaked = \"x\";")
        val executor = DMLExecutor()

        val ex = assertThrows<RuntimeException> {
            executor.executeFile(
                writeMain(tempDir, "function load() { for x in [1] { import \"lib.dml\"; } return 1; }\nnumber n = load();")
            )
        }

        assertEquals("Function 'load' cannot contain an import statement", ex.message)
        assertFalse(executor.getAllRaw().containsKey("leaked"))
    }

    @Test
    fun `default w petli zagniezdzonej w if wewnatrz funkcji jest odrzucony`(@TempDir tempDir: Path) {
        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "function f() { if (true) { for x in [1] { default = \"x\"; } } return 1; }")
        }

        assertEquals("Function 'f' cannot contain a default declaration", ex.message)
    }

    @Test
    fun `deklaracja funkcji w if wewnatrz petli w funkcji jest odrzucona`(@TempDir tempDir: Path) {
        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "function f() { for x in [1] { if (true) { function g() { return 1; } } } return 2; }")
        }

        assertTrue(ex.message?.contains("cannot declare another function") == true, "got: ${ex.message}")
    }

    @Test
    fun `import w petli nadal podlega piaskownicy`(@TempDir tempDir: Path) {
        val project = tempDir.resolve("project").toFile().also { it.mkdir() }.toPath()
        tempDir.resolve("outside.dml").toFile().writeText("string leaked = \"x\";")

        assertThrows<SecurityException> {
            execute(project, "for x in [1, 2] { import \"../outside.dml\"; }")
        }
    }

    @Test
    fun `loadEnv w petli nadal podlega piaskownicy`(@TempDir tempDir: Path) {
        val project = tempDir.resolve("project").toFile().also { it.mkdir() }.toPath()
        tempDir.resolve("outside.env").toFile().writeText("KEY=value\n")

        assertThrows<SecurityException> {
            execute(project, "for x in [1] { loadEnv(\"../outside.env\"); }")
        }
    }

    @Test
    fun `petla po pustej kolekcji nie uruchamia import ani loadEnv`(@TempDir tempDir: Path) {
        val project = tempDir.resolve("project").toFile().also { it.mkdir() }.toPath()
        tempDir.resolve("outside.dml").toFile().writeText("string leaked = \"x\";")
        tempDir.resolve("outside.env").toFile().writeText("KEY=value\n")

        val executor = execute(
            project,
            """
            for x in [] {
                import "../outside.dml";
                loadEnv("../outside.env");
            }
            for entry in {} {
                import "../outside.dml";
            }
            string after = env("KEY", "not loaded");
            """.trimIndent()
        )

        assertEquals("not loaded", executor.getSymbolTable()["after"])
        assertFalse(executor.getAllRaw().containsKey("leaked"))
    }

    @Test
    fun `blad petli po wartosci z env nie zawiera sekretu`(@TempDir tempDir: Path) {
        tempDir.resolve(".env").toFile().writeText("API_KEY=top-secret-value\n")

        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "loadEnv(\".env\");\nfor letter in env(\"API_KEY\") { string x = letter; }")
        }

        assertEquals("for can loop only over a list or a map, got String", ex.message)
        assertFalse(ex.message!!.contains("top-secret-value"))
    }

    @Test
    fun `limit wywolan funkcji dziala w petli`(@TempDir tempDir: Path) {
        val program = "function one() { return 1; }\nlist items = ${numberList(20)};\n" +
            nestedFors(4, "items", "number n = one();")

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        assertEquals("Maximum number of ${DMLExecutor.MAX_TOTAL_CALLS} function calls per run exceeded", ex.message)
    }

    @Test
    fun `rekurencja wewnatrz petli nadal podlega limitowi glebokosci`(@TempDir tempDir: Path) {
        val program = """
            function down(n) { for x in [1] { if (n == 0) { return 0; } } return down(n - 1); }
            number result = down(10000);
        """.trimIndent()

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        val message = ex.message.orEmpty()
        assertTrue(message.contains("call depth") || message.contains("Stack overflow"), "got: $message")
    }

    @Test
    fun `zmienna petli przywraca prywatna zmienna i jej nie ujawnia`(@TempDir tempDir: Path) {
        val executor = execute(
            tempDir,
            "private string token = \"secret\";\nfor token in [\"a\"] { string seen = token; }"
        )

        assertEquals(mapOf<String, Any?>("seen" to "a"), executor.getSymbolTable())
        assertEquals("secret", executor.getAllRaw()["token"])
    }

    @Test
    fun `prywatna deklaracja o nazwie zmiennej petli znika razem z nia`(@TempDir tempDir: Path) {
        val executor = execute(
            tempDir,
            "for name in [\"a\"] { private string name = \"hidden\"; }\nstring name = \"visible\";"
        )

        assertEquals("visible", executor.getSymbolTable()["name"])
    }

    @Test
    fun `zmienna petli jest przywrocona takze po bledzie w ciele petli`(@TempDir tempDir: Path) {
        val executor = DMLExecutor()

        assertThrows<IllegalArgumentException> {
            executor.executeFile(
                writeMain(tempDir, "string name = \"before\";\nfor name in [\"x\"] { number bad = name; }")
            )
        }

        assertEquals("before", executor.getAllRaw()["name"])
    }

    @Test
    fun `zmienna petli w funkcji nie zmienia zmiennej globalnej o tej samej nazwie`(@TempDir tempDir: Path) {
        val executor = execute(
            tempDir,
            """
            string item = "global";
            function f() { for item in [1, 2] { if (item == 2) { return item; } } return 0; }
            function g() { for item in [1] { } return item; }
            number first = f();
            string second = g();
            """.trimIndent()
        )

        assertEquals("global", executor.getSymbolTable()["item"])
        assertEquals(2, executor.getSymbolTable()["first"])
        assertEquals("global", executor.getSymbolTable()["second"])
    }

    @Test
    fun `ponowna deklaracja iterowanej listy nie wydluza petli`(@TempDir tempDir: Path) {
        val executor = assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            execute(
                tempDir,
                "list items = [1];\nnumber runs = 0;\nfor item in items { list items = [1, 1, 1]; number runs = runs + 1; }"
            )
        }

        assertEquals(1, executor.getSymbolTable()["runs"])
    }

    @Test
    fun `mapa podaje wpisy key i value w kolejnosci deklaracji`(@TempDir tempDir: Path) {
        val executor = execute(
            tempDir,
            "map m = { \"b\": 2, \"a\": 1 };\nstring order = \"\";\nfor entry in m { string order = order + entry.key + entry.value; }"
        )

        assertEquals("b2a1", executor.getSymbolTable()["order"])
    }

    @Test
    fun `petla w niewybranym bloku mode nie jest wykonywana`(@TempDir tempDir: Path) {
        val program = "mode prod { for x in [\"prod\"] { string db = x; } }"

        assertFalse(execute(tempDir, program).getAllRaw().containsKey("db"))
        assertFalse(execute(tempDir, program, "dev").getAllRaw().containsKey("db"))
        assertEquals("prod", execute(tempDir, program, "prod").getSymbolTable()["db"])
    }

    @Test
    fun `petla jest poprawna skladniowo na najwyzszym poziomie w mode w funkcji i w if`() {
        assertEquals(0, syntaxErrors("for name in [\"a\", \"b\"] { string x = name; }"))
        assertEquals(0, syntaxErrors("for entry in { \"a\": 1 } { print(entry.key); }"))
        assertEquals(0, syntaxErrors("mode dev { for x in items { } }"))
        assertEquals(0, syntaxErrors("function f(xs) { for x in xs { return x; } return 0; }"))
        assertEquals(0, syntaxErrors("if (true) { for x in f() { if (x > 1) { } } }"))
        assertEquals(0, syntaxErrors("string format = \"a\";\nstring index = format;\nstring info = index;\nstring forEach = info;"))
    }

    @Test
    fun `for i in sa slowami zastrzezonymi`() {
        assertTrue(syntaxErrors("string for = \"x\";") > 0)
        assertTrue(syntaxErrors("string in = \"x\";") > 0)
        assertTrue(syntaxErrors("function in() { return 1; }") > 0)
        assertTrue(syntaxErrors("for in in [1] { }") > 0)
    }
}
