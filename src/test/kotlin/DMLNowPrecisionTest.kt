import interpreter.DMLExecutor
import interpreter.SymbolTable
import org.antlr.v4.runtime.CharStreams
import org.antlr.v4.runtime.CommonTokenStream
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import parser.DMLLexer
import parser.DMLParser
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.assertEquals

class DMLNowPrecisionTest {

    private val leapDayAfternoon = Clock.fixed(Instant.parse("2024-02-29T13:45:30.123Z"), ZoneOffset.UTC)

    private fun run(code: String): Map<String, Any?> {
        val executor = DMLExecutor(SymbolTable(), leapDayAfternoon)
        executor.execute(DMLParser(CommonTokenStream(DMLLexer(CharStreams.fromString(code)))).file())
        return executor.getAllRaw()
    }

    @Test
    fun `now bez argumentu zwraca pelny czas zegara`() {
        assertEquals(LocalDateTime.parse("2024-02-29T13:45:30.123"), run("datetime moment = now();")["moment"])
    }

    @Test
    fun `now year i month zwracaja pierwszy dzien roku i miesiaca`() {
        val values = run("date year = now(\"year\"); date month = now(\"month\");")

        assertEquals(LocalDate.parse("2024-01-01"), values["year"])
        assertEquals(LocalDate.parse("2024-02-01"), values["month"])
    }

    @Test
    fun `now day zwraca dzisiejsza date bez godziny`() {
        assertEquals(LocalDate.parse("2024-02-29"), run("date today = now(\"day\");")["today"])
    }

    @Test
    fun `now hour minute second obcinaja czas`() {
        val values = run("datetime h = now(\"hour\"); datetime m = now(\"minute\"); datetime s = now(\"second\");")

        assertEquals(LocalDateTime.parse("2024-02-29T13:00"), values["h"])
        assertEquals(LocalDateTime.parse("2024-02-29T13:45"), values["m"])
        assertEquals(LocalDateTime.parse("2024-02-29T13:45:30"), values["s"])
    }

    @Test
    fun `przyklad z dokumentacji daje date za tydzien`() {
        val values = run("date today = now(\"day\"); date nextWeek = today + 7d;")

        assertEquals(LocalDate.parse("2024-03-07"), values["nextWeek"])
    }

    @Test
    fun `ostatni dzien miesiaca liczony od now month`() {
        assertEquals(LocalDate.parse("2024-02-29"), run("date last = now(\"month\") + 1mo - 1d;")["last"])
    }

    @Test
    fun `stare przesuniecia now dzialaja wedlug zegara`() {
        val values = run("datetime tomorrow = now(\"+1d\"); datetime earlier = now(\"-2h\"); datetime later = now(\"+30m\");")

        assertEquals(LocalDateTime.parse("2024-03-01T13:45:30.123"), values["tomorrow"])
        assertEquals(LocalDateTime.parse("2024-02-29T11:45:30.123"), values["earlier"])
        assertEquals(LocalDateTime.parse("2024-02-29T14:15:30.123"), values["later"])
    }

    @Test
    fun `nieznana dokladnosc now jest bledem`() {
        val ex = assertThrows<RuntimeException> { run("date week = now(\"week\");") }

        assertEquals(
            "Invalid argument in now(). Use an offset such as now(\"+1d\") or a precision: year, month, day, hour, minute, second",
            ex.message
        )
    }
}
