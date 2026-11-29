import cli.Cli
import interpreter.DMLInterpreter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.DynamicContainer
import org.junit.jupiter.api.DynamicNode
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DMLRegressionTest {

    companion object {
        private const val EXPECTED_SUFFIX = ".out"
        private const val ARGS_SUFFIX = ".args"
        private const val DIRECTORY_PLACEHOLDER = "{dir}"
        private const val JAR_COMMAND = "java -jar build/libs/DML-all.jar"
    }

    private val examplesRoot: File = File("examples").canonicalFile
    private val recordExamples = System.getProperty("dml.recordExamples") == "true"

    private class ExampleCase(val group: File, val expected: File) {
        val base: String = expected.path.removeSuffix(EXPECTED_SUFFIX)
        val name: String = File(base).relativeTo(group).path
        val directory: File = expected.parentFile
    }

    private fun groups(): List<File> =
        examplesRoot.listFiles { file -> file.isDirectory }.orEmpty().sortedBy { it.name }

    private fun casesIn(group: File): List<ExampleCase> =
        group.walkTopDown()
            .filter { it.isFile && it.name.endsWith(EXPECTED_SUFFIX) }
            .map { ExampleCase(group, it) }
            .sortedBy { it.name }
            .toList()

    private fun argumentsFor(case: ExampleCase): List<String> {
        val argsFile = File(case.base + ARGS_SUFFIX)
        if (argsFile.isFile) {
            return argsFile.readText()
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
                .map { it.replace(DIRECTORY_PLACEHOLDER, case.directory.path) }
        }
        val program = File("${case.base}.dml")
        check(program.isFile) { "${case.name}: add ${program.name} or ${argsFile.name} next to ${case.expected.name}" }
        return listOf("-r", "dml", program.path)
    }

    private fun runCli(arguments: List<String>): String {
        val originalOut = System.out
        val captured = ByteArrayOutputStream()
        System.setOut(PrintStream(captured, true))
        try {
            Cli().run(arguments.toTypedArray())
        } catch (error: Throwable) {
            println("Uncaught ${error::class.simpleName}: ${error.message}")
        } finally {
            System.setOut(originalOut)
        }
        return captured.toString()
    }

    private fun normalize(text: String, directory: File): String =
        text.replace("\r\n", "\n")
            .replace(directory.path, DIRECTORY_PLACEHOLDER)
            .lines()
            .joinToString("\n") { it.trimEnd() }
            .trim('\n')

    private fun commandFor(arguments: List<String>): String {
        val projectPrefix = examplesRoot.parentFile.path + File.separator
        return (listOf(JAR_COMMAND) + arguments.map { it.removePrefix(projectPrefix) }).joinToString(" ")
    }

    private fun verify(case: ExampleCase) {
        val arguments = argumentsFor(case)
        val actual = normalize(runCli(arguments), case.directory)
        if (recordExamples) {
            case.expected.writeText(actual + "\n")
            return
        }
        val expected = normalize(case.expected.readText(), case.directory)
        assertEquals(expected, actual, "examples/${case.group.name}/${case.name}: ${commandFor(arguments)}")
    }

    @TestFactory
    @DisplayName("Przyklady z katalogu examples")
    fun examples(): List<DynamicNode> = groups().mapNotNull { group ->
        val cases = casesIn(group)
        if (cases.isEmpty()) {
            null
        } else {
            DynamicContainer.dynamicContainer(
                group.name,
                cases.map { case -> DynamicTest.dynamicTest(case.name) { verify(case) } }
            )
        }
    }

    @Test
    fun `kazda grupa wersji w examples ma przypadki z oczekiwanym wynikiem`() {
        val versionGroups = groups().filter { it.name.first().isDigit() }

        assertTrue(versionGroups.isNotEmpty(), "no example groups in $examplesRoot")
        versionGroups.forEach { assertTrue(casesIn(it).isNotEmpty(), "${it.name} has no $EXPECTED_SUFFIX files") }
    }

    @Test
    fun `kazdy plik args ma plik z oczekiwanym wynikiem`() {
        val orphans = examplesRoot.walkTopDown()
            .filter { it.isFile && it.name.endsWith(ARGS_SUFFIX) }
            .filter { !File(it.path.removeSuffix(ARGS_SUFFIX) + EXPECTED_SUFFIX).isFile }
            .map { it.relativeTo(examplesRoot).path }
            .toList()

        assertEquals(emptyList(), orphans)
    }

    @Nested
    @DisplayName("0.4.0: komentarze")
    inner class Comments {

        private val interpreter = DMLInterpreter()

        @Test
        fun `komentarze liniowe i blokowe sa pomijane`() {
            val program = File(examplesRoot, "api/data.dml").readText()
            val commentedProgram = "// line\n" +
                program.replace("number age = 3;", "number age = 3; /* inline */") +
                "/* multi\nline */\n"

            assertEquals(interpreter.evaluate(program), interpreter.evaluate(commentedProgram))
        }

        @Test
        fun `validate odrzuca niezamkniety komentarz blokowy`() {
            val program = File(examplesRoot, "api/data.dml").readText()

            assertThrows<IllegalArgumentException> { interpreter.validate("$program/* open") }
        }
    }

    @Nested
    @DisplayName("0.4.0 - 0.5.0: API konwersji na danych z examples/api")
    inner class ConversionApi {

        private val interpreter = DMLInterpreter()

        private fun load(name: String): String = File(examplesRoot, "api/$name").readText()

        private val data: Map<String, Any?> by lazy { interpreter.evaluate(load("data.dml")) }

        @Test
        fun `toJson i convertJsonToMap tworza pelny obieg`() {
            val json = interpreter.toJson(data)

            assertEquals(data, interpreter.convertJsonToMap(Json.parseToJsonElement(json).jsonObject))
        }

        @Test
        fun `toYaml i convertYamlToMap tworza pelny obieg`() {
            assertEquals(data, interpreter.convertYamlToMap(interpreter.toYaml(data)))
        }

        @Test
        fun `toXml i convertXmlToMap tworza pelny obieg`() {
            assertEquals(data, interpreter.convertXmlToMap(interpreter.toXml(data)))
        }

        @Test
        fun `toXml zapisuje adres url jako atrybut href`() {
            val xml = interpreter.toXml(interpreter.evaluate(load("site.dml")))

            assertTrue(xml.contains("""<site href="https://dml-language.org" />"""))
        }

        @Test
        fun `toProperties splaszcza mapy i listy`() {
            val properties = interpreter.toProperties(data).lines()

            assertTrue("name=Ala" in properties)
            assertTrue("age=3" in properties)
            assertTrue("tags=1,2" in properties)
            assertTrue("user.city=Krakow" in properties)
        }

        @Test
        fun `toPlist zapisuje klucze i wartosci`() {
            val plist = interpreter.toPlist(data)

            assertTrue(plist.contains("<plist version=\"1.0\">"))
            assertTrue(plist.contains("<key>name</key>"))
            assertTrue(plist.contains("<string>Ala</string>"))
            assertTrue(plist.contains("<integer>3</integer>"))
            assertTrue(plist.contains("<key>city</key>"))
        }

        @Test
        fun `format zamienia program na kod DML`() {
            val formatted = interpreter.format(load("data.dml"))

            assertTrue(formatted.contains("string name = \"Ala\";"))
            assertTrue(formatted.contains("number age = 3;"))
            assertTrue(formatted.contains("list tags = [1, 2];"))
            assertTrue(formatted.contains("\"city\": \"Krakow\""))
        }

        @Test
        fun `buildDmlString tworzy kod ktory daje te same wartosci`() {
            assertEquals(data, interpreter.evaluate(interpreter.buildDmlString(data)))
        }

        @Test
        fun `validate przyjmuje poprawny kod`() {
            assertDoesNotThrow { interpreter.validate(load("data.dml")) }
        }

        @Test
        fun `convertPropertiesToMap buduje zagniezdzone mapy i rozpoznaje typy`() {
            val map = interpreter.convertPropertiesToMap(load("input.properties"))

            assertEquals("Ala", map["name"])
            assertEquals(3, map["age"])
            assertEquals(1.5, map["ratio"])
            assertEquals(true, map["active"])
            assertEquals(listOf("a", "b"), map["tags"])
            assertEquals(mapOf("city" to "Krakow"), map["user"])
        }
    }
}
