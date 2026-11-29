import interpreter.DMLExecutor
import interpreter.Dates
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class DMLDateSecurityTest {

    private fun writeMain(dir: Path, program: String): File {
        val mainFile = dir.resolve("main.dml").toFile()
        mainFile.writeText(program)
        return mainFile
    }

    private fun failureOf(dir: Path, program: String): RuntimeException =
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertThrows<RuntimeException> { DMLExecutor().executeFile(writeMain(dir, program)) }
        }

    @Test
    fun `przesuniecie z dwudziestoma cyframi konczy sie czytelnym bledem`(@TempDir tempDir: Path) {
        val ex = failureOf(tempDir, "var far = 99999999999999999999d;")

        assertEquals(
            "Date offset is too large: the amount can be at most ${Dates.MAX_DATE_OFFSET_AMOUNT}",
            ex.message
        )
    }

    @Test
    fun `przepelnienie tygodni w przesunieciu konczy sie czytelnym bledem`(@TempDir tempDir: Path) {
        val ex = failureOf(tempDir, "var far = 999999999w;")

        assertEquals("Date offset is too large", ex.message)
    }

    @Test
    fun `wynik dodawania poza zakresem dat daje czytelny blad`(@TempDir tempDir: Path) {
        val ex = failureOf(tempDir, "date start = \"2024-01-01\"; date far = start + 999999999y;")

        assertEquals("Date is out of range", ex.message)
    }

    @Test
    fun `roznica dni poza zakresem liczby daje czytelny blad`(@TempDir tempDir: Path) {
        val ex = failureOf(
            tempDir,
            "date last = \"+999999999-12-31\"; date first = \"-999999999-01-01\"; number days = last - first;"
        )

        assertEquals("Date is out of range", ex.message)
    }

    @Test
    fun `ogromne przesuniecie w now konczy sie czytelnym bledem`(@TempDir tempDir: Path) {
        val ex = failureOf(tempDir, "datetime far = now(\"+99999999999d\");")

        assertEquals(
            "Date offset is too large: the amount can be at most ${Dates.MAX_DATE_OFFSET_AMOUNT}",
            ex.message
        )
    }

    @Test
    fun `blad odejmowania daty nie zawiera wartosci z pliku env`(@TempDir tempDir: Path) {
        tempDir.resolve(".env").toFile().writeText("SECRET=super-secret-value\n")

        val ex = failureOf(tempDir, "loadEnv(\".env\");\nvar leaked = env(\"SECRET\") - 7d;")

        assertEquals("Cannot subtract duration from string", ex.message)
        assertFalse(ex.message?.contains("super-secret-value") == true, "got: ${ex.message}")
    }

    @Test
    fun `blad laczenia roznych typow dat nie zawiera ich wartosci`(@TempDir tempDir: Path) {
        val ex = failureOf(
            tempDir,
            "datetime moment = \"2031-07-14T05:06\"; date day = \"2031-07-14\"; var bad = moment - day;"
        )

        assertEquals("Cannot subtract date from datetime: both sides must be the same type", ex.message)
        assertFalse(ex.message?.contains("2031") == true, "got: ${ex.message}")
    }

    @Test
    fun `bardzo dlugi tekst nie jest parsowany jako data`(@TempDir tempDir: Path) {
        val longText = "1".repeat(100_000)

        assertNull(Dates.parseIsoOrNull("2024-01-01" + " ".repeat(Dates.MAX_DATE_TEXT_LENGTH)))
        val ex = failureOf(tempDir, "string text = \"$longText\"; var bad = text - 7d;")
        assertEquals("Cannot subtract duration from string", ex.message)
    }

    @Test
    fun `tekst nie bedacy data jest dalej laczony z przesunieciem`(@TempDir tempDir: Path) {
        val executor = DMLExecutor()
        executor.executeFile(writeMain(tempDir, "string label = \"Every \" + 7d;"))

        assertEquals("Every P7D", executor.getAllRaw()["label"])
    }
}
