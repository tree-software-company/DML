package interpreter

import org.antlr.v4.runtime.BaseErrorListener
import org.antlr.v4.runtime.CharStreams
import org.antlr.v4.runtime.CommonTokenStream
import org.antlr.v4.runtime.RecognitionException
import org.antlr.v4.runtime.Recognizer
import parser.DMLLexer
import parser.DMLParser

sealed interface TemplatePart {
    class Text(val value: String) : TemplatePart
    class Embedded(val expression: DMLParser.ExpressionContext) : TemplatePart
}

object StringInterpolation {
    private const val OPEN = "\${"
    private const val ESCAPED_OPEN = "\\\${"

    fun containsInterpolation(body: String): Boolean = body.contains(OPEN)

    fun parse(body: String, line: Int, firstColumn: Int): List<TemplatePart> {
        val parts = mutableListOf<TemplatePart>()
        val text = StringBuilder()
        var index = 0
        while (index < body.length) {
            when {
                body.startsWith(ESCAPED_OPEN, index) -> {
                    text.append(OPEN)
                    index += ESCAPED_OPEN.length
                }
                body.startsWith(OPEN, index) -> {
                    val position = "line $line, column ${firstColumn + index}"
                    val start = index + OPEN.length
                    val end = closingBrace(body, start)
                        ?: throw RuntimeException("Unclosed \${ in string at $position")
                    val source = body.substring(start, end)
                    if (source.isBlank()) {
                        throw RuntimeException("Empty \${} in string at $position")
                    }
                    if (text.isNotEmpty()) {
                        parts.add(TemplatePart.Text(text.toString()))
                        text.clear()
                    }
                    parts.add(TemplatePart.Embedded(parseExpression(source, position)))
                    index = end + 1
                }
                else -> {
                    text.append(body[index])
                    index++
                }
            }
        }
        if (text.isNotEmpty()) {
            parts.add(TemplatePart.Text(text.toString()))
        }
        return parts
    }

    private fun closingBrace(body: String, start: Int): Int? {
        var depth = 0
        var index = start
        while (index < body.length) {
            when (body[index]) {
                '\'' -> index = closingQuote(body, index) ?: return null
                '{' -> depth++
                '}' -> if (depth == 0) return index else depth--
            }
            index++
        }
        return null
    }

    private fun closingQuote(body: String, start: Int): Int? {
        var index = start + 1
        while (index < body.length) {
            when (body[index]) {
                '\\' -> index++
                '\'' -> return index
            }
            index++
        }
        return null
    }

    private fun parseExpression(source: String, position: String): DMLParser.ExpressionContext {
        val failOnError = object : BaseErrorListener() {
            override fun syntaxError(
                recognizer: Recognizer<*, *>?,
                offendingSymbol: Any?,
                line: Int,
                charPositionInLine: Int,
                msg: String?,
                e: RecognitionException?
            ) {
                throw RuntimeException("Invalid expression in \${} at $position")
            }
        }
        val lexer = DMLLexer(CharStreams.fromString(source))
        lexer.removeErrorListeners()
        lexer.addErrorListener(failOnError)
        val parser = DMLParser(CommonTokenStream(lexer))
        parser.removeErrorListeners()
        parser.addErrorListener(failOnError)
        return parser.interpolationExpression().expression()
    }
}
