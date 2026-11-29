import interpreter.DMLExecutor
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DMLFunctionSecurityTest {

    private fun writeMain(dir: Path, program: String, fileName: String = "main.dml"): java.io.File {
        val mainFile = dir.resolve(fileName).toFile()
        mainFile.writeText(program)
        return mainFile
    }

    private fun execute(dir: Path, program: String): DMLExecutor {
        val executor = DMLExecutor()
        executor.executeFile(writeMain(dir, program))
        return executor
    }

    @Test
    fun `wykladnicza liczba wywolan jest przerwana limitem wywolan`(@TempDir tempDir: Path) {
        val levels = 20
        val program = buildString {
            for (level in 0 until levels) {
                appendLine("function f$level(x) { return f${level + 1}(x) + f${level + 1}(x); }")
            }
            appendLine("function f$levels(x) { return x; }")
            appendLine("number total = f0(1);")
        }

        val ex = assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            assertThrows<RuntimeException> { execute(tempDir, program) }
        }

        assertTrue(ex.message?.contains("calls") == true)
    }

    @Test
    fun `return poza funkcja daje czytelny blad`(@TempDir tempDir: Path) {
        val ex = assertThrows<RuntimeException> { execute(tempDir, "return 5;") }

        assertEquals("return is allowed only inside a function", ex.message)
    }

    @Test
    fun `return w bloku mode poza funkcja daje czytelny blad`(@TempDir tempDir: Path) {
        val executor = DMLExecutor()
        executor.selectMode("dev")

        val ex = assertThrows<RuntimeException> {
            executor.executeFile(writeMain(tempDir, "mode dev { return 5; }"))
        }

        assertEquals("return is allowed only inside a function", ex.message)
    }

    @Test
    fun `ponowna deklaracja funkcji o tej samej nazwie jest odrzucana`(@TempDir tempDir: Path) {
        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "function a() { return 1; }\nfunction a() { return 2; }")
        }

        assertEquals("Function 'a' is already declared", ex.message)
    }

    @Test
    fun `powtorzony parametr jest odrzucany`(@TempDir tempDir: Path) {
        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "function f(a, a) { return a; }")
        }

        assertEquals("Function 'f' declares parameter 'a' more than once", ex.message)
    }

    @Test
    fun `zagniezdzona deklaracja funkcji jest odrzucana`(@TempDir tempDir: Path) {
        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "function outer() { function inner() { return 1; } return inner(); }")
        }

        assertTrue(ex.message?.contains("cannot declare another function") == true)
    }

    @Test
    fun `import wewnatrz funkcji jest odrzucany`(@TempDir tempDir: Path) {
        tempDir.resolve("lib.dml").toFile().writeText("string leaked = \"x\";")

        val ex = assertThrows<RuntimeException> {
            execute(tempDir, "function load() { import \"lib.dml\"; return 1; }\nnumber n = load();")
        }

        assertTrue(ex.message?.contains("cannot contain an import") == true)
    }

    @Test
    fun `prywatna zmienna przykryta parametrem pozostaje prywatna i niezmieniona`(@TempDir tempDir: Path) {
        val executor = execute(
            tempDir,
            """
            private string token = "secret";
            function echo(token) { return token; }
            string shown = echo("public");
            """.trimIndent()
        )

        assertEquals("public", executor.getSymbolTable()["shown"])
        assertFalse(executor.getSymbolTable().containsKey("token"))
        assertEquals("secret", executor.getAllRaw()["token"])
    }

    @Test
    fun `po bledzie w funkcji zakres lokalny jest zamkniety`(@TempDir tempDir: Path) {
        val executor = DMLExecutor()
        val failing = writeMain(
            tempDir,
            """
            function divide(secretParam) { return secretParam / 0; }
            number n = divide(10);
            """.trimIndent()
        )

        assertThrows<IllegalStateException> { executor.executeFile(failing) }
        executor.executeFile(writeMain(tempDir, "string after = \"ok\";", "second.dml"))

        assertEquals("ok", executor.getSymbolTable()["after"])
        assertFalse(executor.getAllRaw().containsKey("secretParam"))
    }

    @Test
    fun `blad liczby argumentow nie ujawnia wartosci z env`(@TempDir tempDir: Path) {
        tempDir.resolve(".env").toFile().writeText("API_KEY=top-secret-value\n")

        val ex = assertThrows<RuntimeException> {
            execute(
                tempDir,
                """
                loadEnv(".env");
                function wrap(value) { return value; }
                string wrapped = wrap(env("API_KEY"), 1);
                """.trimIndent()
            )
        }

        assertNotNull(ex.message)
        assertFalse(ex.message!!.contains("top-secret-value"))
    }
}
