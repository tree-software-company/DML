package interpreter

import java.io.File
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.collections.mutableSetOf
import org.antlr.v4.runtime.tree.ParseTree
import org.antlr.v4.runtime.CharStreams
import org.antlr.v4.runtime.CommonTokenStream
import org.antlr.v4.runtime.ParserRuleContext
import org.antlr.v4.runtime.RuleContext
import org.antlr.v4.runtime.Token
import parser.DMLBaseVisitor
import parser.DMLParser
import parser.DMLLexer
import java.time.Clock
import java.time.ZoneId
import java.time.Duration
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.ExecutionException

class DMLExecutor(
    private val symbolTable: SymbolTable,
    private val clock: Clock = Clock.systemDefaultZone(),
    aiTransport: AiTransport? = null
) : DMLBaseVisitor<Any?>() {
    private val ai = AiClient(aiTransport)
    private val importedFiles = mutableSetOf<String>()
    private var currentDirectory: Path = Paths.get(System.getProperty("user.dir"))
    private var sandboxRoot: Path? = null
    private val classes = mutableMapOf<String, Map<String, String>>()
    private val importStack = mutableListOf<String>()
    private val functions = mutableMapOf<String, DMLParser.FunctionDeclarationContext>()
    private val regexPatterns = mutableMapOf<String, Regex>()
    private val envValues = mutableMapOf<String, String>()
    private val stringTemplates = IdentityHashMap<Token, List<TemplatePart>>()
    private var activeMode: String? = null
    private var isUndefinedVariableDefaultDeclared = false
    private var undefinedVariableDefault: Any? = null

    companion object {
        private const val REGEX_TIMEOUT_MS = 1000L
        private val MODE_NAME_PATTERN = Regex("[a-zA-Z_][a-zA-Z0-9_]*")
        const val MAX_PATTERN_LENGTH = 500
        const val MAX_INPUT_LENGTH = 10_000
        const val MAX_CALL_DEPTH = 500
        const val MAX_TOTAL_CALLS = 100_000
        const val MAX_IF_DEPTH = 100
        const val MAX_FOR_DEPTH = 100
        const val MAX_TOTAL_LOOP_ITERATIONS = 1_000_000
        const val MAX_MODE_NAME_LENGTH = 64
        const val MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024

        fun readFileChecked(file: File): String {
            val size = file.length()
            if (size > MAX_FILE_SIZE_BYTES) {
                throw SecurityException(
                    "File '${file.name}' is too large ($size bytes). Maximum allowed size is $MAX_FILE_SIZE_BYTES bytes."
                )
            }
            return file.readText()
        }
    }

    private var callDepth = 0
    private var totalCalls = 0
    private var totalLoopIterations = 0

    constructor() : this(SymbolTable())

    fun selectMode(name: String) {
        if (name.length > MAX_MODE_NAME_LENGTH || !MODE_NAME_PATTERN.matches(name)) {
            throw IllegalArgumentException(
                "Invalid mode name: use letters, digits and underscores, starting with a letter or underscore, " +
                    "up to $MAX_MODE_NAME_LENGTH characters"
            )
        }
        activeMode = name
    }

    override fun visitModeDeclaration(ctx: DMLParser.ModeDeclarationContext): Any? {
        if (ctx.IDENTIFIER().text != activeMode) {
            return null
        }
        ctx.statement().forEach { visitStatement(it) }
        return null
    }

    override fun visitImportStatement(ctx: DMLParser.ImportStatementContext): Any? {
        val filePath = ctx.STRING().text.removeSurrounding("\"").removeSurrounding("'")
        val absolutePath = resolveImportPath(filePath)
        
        if (importStack.contains(absolutePath)) {
            throw RuntimeException("Circular import detected: ${importStack.joinToString(" -> ")} -> $filePath")
        }
        
        if (importedFiles.contains(absolutePath)) {
            return null
        }
        
        val file = File(absolutePath)
        if (!file.exists()) {
            throw RuntimeException("Import error: File not found: $filePath")
        }
        
        try {
            importedFiles.add(absolutePath)
            importStack.add(absolutePath)
            
            val previousDirectory = currentDirectory
            currentDirectory = file.parentFile.toPath()
            
            val content = readFileChecked(file)
            val lexer = DMLLexer(CharStreams.fromString(content))
            val tokens = CommonTokenStream(lexer)
            val parser = DMLParser(tokens)
            val tree = parser.file()

            visit(tree)
            
            currentDirectory = previousDirectory
            importStack.removeAt(importStack.size - 1)
        } catch (e: Exception) {
            throw RuntimeException("Import error in file $filePath: ${e.message}", e)
        }
        
        return null
    }

    override fun visitTimezoneDeclaration(ctx: DMLParser.TimezoneDeclarationContext): Any? {
        val name = ctx.IDENTIFIER().text
        val tzString = ctx.STRING().text.removeSurrounding("\"").removeSurrounding("'")
        
        val timezone = try {
            ZoneId.of(tzString)
        } catch (e: Exception) {
            throw RuntimeException("Invalid timezone: $tzString")
        }
        
        symbolTable.setVariable(name, timezone)
        return null
    }

    override fun visitDurationDeclaration(ctx: DMLParser.DurationDeclarationContext): Any? {
        val name = ctx.IDENTIFIER().text
        val durationString = ctx.DURATION().text
        
        val duration = try {
            parseDuration(durationString)
        } catch (e: Exception) {
            throw RuntimeException("Invalid duration: $durationString")
        }
        
        symbolTable.setVariable(name, duration)
        return null
    }

    private fun parseDuration(durationString: String): Duration {
        val parts = durationString.split(":")
        if (parts.size != 3) {
            throw IllegalArgumentException("Duration must be in format HH:MM:SS")
        }
        
        val hours = parts[0].toLong()
        val minutes = parts[1].toLong()
        val seconds = parts[2].toLong()
        
        return Duration.ofHours(hours).plusMinutes(minutes).plusSeconds(seconds)
    }

    override fun visitFunctionDeclaration(ctx: DMLParser.FunctionDeclarationContext): Any? {
        val name = ctx.IDENTIFIER().text
        validateFunctionDeclaration(name, ctx)
        functions[name] = ctx
        return null
    }

    private fun validateFunctionDeclaration(name: String, ctx: DMLParser.FunctionDeclarationContext) {
        if (functions.containsKey(name)) {
            throw RuntimeException("Function '$name' is already declared")
        }
        val params = ctx.parameterList()?.IDENTIFIER()?.map { it.text } ?: emptyList()
        val duplicatedParam = params.groupingBy { it }.eachCount().entries.firstOrNull { it.value > 1 }?.key
        if (duplicatedParam != null) {
            throw RuntimeException("Function '$name' declares parameter '$duplicatedParam' more than once")
        }
        for (statement in withNestedStatements(ctx.statement())) {
            if (statement.functionDeclaration() != null) {
                throw RuntimeException(
                    "Function '$name' cannot declare another function: functions can only be declared at the top level"
                )
            }
            if (statement.importStatement() != null) {
                throw RuntimeException("Function '$name' cannot contain an import statement")
            }
            if (statement.defaultDeclaration() != null) {
                throw RuntimeException("Function '$name' cannot contain a default declaration")
            }
        }
    }

    private fun withNestedStatements(
        statements: List<DMLParser.StatementContext>
    ): Sequence<DMLParser.StatementContext> =
        statements.asSequence().flatMap { statement ->
            val blocks = statement.ifStatement()?.block().orEmpty() + listOfNotNull(statement.forStatement()?.block())
            val nested = blocks.asSequence().flatMap { withNestedStatements(it.statement()) }
            sequenceOf(statement) + nested
        }

    override fun visitForStatement(ctx: DMLParser.ForStatementContext): Any? {
        if (nestingDepth<DMLParser.ForStatementContext>(ctx) > MAX_FOR_DEPTH) {
            throw RuntimeException("for loops can be nested at most $MAX_FOR_DEPTH levels deep")
        }
        val name = ctx.IDENTIFIER().text
        val items = loopItems(visit(ctx.expression()))
        val saved = symbolTable.saveVariable(name)
        try {
            for (item in items) {
                if (++totalLoopIterations > MAX_TOTAL_LOOP_ITERATIONS) {
                    throw RuntimeException("Maximum number of $MAX_TOTAL_LOOP_ITERATIONS loop iterations per run exceeded")
                }
                symbolTable.setVariable(name, item)
                ctx.block().statement().forEach { visitStatement(it) }
            }
        } finally {
            symbolTable.restoreVariable(saved)
        }
        return null
    }

    private fun loopItems(collection: Any?): List<Any?> =
        when (collection) {
            is List<*> -> collection.toList()
            is Map<*, *> -> collection.entries.map { linkedMapOf("key" to it.key, "value" to it.value) }
            else -> throw RuntimeException("for can loop only over a list or a map, got ${typeNameOf(collection)}")
        }

    override fun visitIfStatement(ctx: DMLParser.IfStatementContext): Any? {
        if (nestingDepth<DMLParser.IfStatementContext>(ctx) > MAX_IF_DEPTH) {
            throw RuntimeException("if blocks can be nested at most $MAX_IF_DEPTH levels deep")
        }
        val conditions = ctx.expression()
        val blocks = ctx.block()
        val chosenBlock = conditions.indices
            .firstOrNull { requireBoolean(visit(conditions[it]), "Condition of if") }
            ?.let { blocks[it] }
            ?: blocks.getOrNull(conditions.size)
        chosenBlock?.statement()?.forEach { visitStatement(it) }
        return null
    }

    private inline fun <reified T : RuleContext> nestingDepth(ctx: RuleContext): Int =
        generateSequence(ctx) { it.parent }
            .count { it is T }

    private fun typeNameOf(value: Any?): String =
        value?.let { it::class.simpleName } ?: "null"

    private fun requireBoolean(value: Any?, subject: String): Boolean =
        value as? Boolean
            ?: throw RuntimeException("$subject must be a boolean, got ${typeNameOf(value)}")

    override fun visitOrExpression(ctx: DMLParser.OrExpressionContext): Any? {
        val operands = ctx.andExpression()
        if (operands.size == 1) {
            return visit(operands[0])
        }
        return operands.any { requireBoolean(visit(it), "Operand of ||") }
    }

    override fun visitAndExpression(ctx: DMLParser.AndExpressionContext): Any? {
        val operands = ctx.comparisonExpression()
        if (operands.size == 1) {
            return visit(operands[0])
        }
        return operands.all { requireBoolean(visit(it), "Operand of &&") }
    }

    override fun visitUnaryExpression(ctx: DMLParser.UnaryExpressionContext): Any? {
        val operand = ctx.unaryExpression() ?: return visit(ctx.propertyAccessExpression())
        return !requireBoolean(visit(operand), "Operand of !")
    }

    override fun visitFunctionCallStatement(ctx: DMLParser.FunctionCallStatementContext): Any? {
        val name = ctx.IDENTIFIER().text
        val args = ctx.argumentList()?.expression()?.map { visit(it) } ?: emptyList()
        
        val result = callFunction(name, args)
        return result
    }

    override fun visitPrintStatement(ctx: DMLParser.PrintStatementContext): Any? {
        val value = visit(ctx.expression())
        println(value)
        return null
    }

    override fun visitReturnStatement(ctx: DMLParser.ReturnStatementContext): Any? {
        if (callDepth == 0) {
            throw RuntimeException("return is allowed only inside a function")
        }
        val value = if (ctx.expression() != null) visit(ctx.expression()) else null
        throw ReturnValue(value)
    }

    override fun visitDefaultDeclaration(ctx: DMLParser.DefaultDeclarationContext): Any? {
        undefinedVariableDefault = visit(ctx.expression())
        isUndefinedVariableDefaultDeclared = true
        return null
    }

    override fun visitVarDeclaration(ctx: DMLParser.VarDeclarationContext): Any? {
        val name = ctx.IDENTIFIER().text
        val value = visit(ctx.expression())
        symbolTable.setVariable(name, value)
        return null
    }

    private fun callFunction(name: String, args: List<Any?>): Any? {
        val function = functions[name] ?: return callBuiltin(name, args)
        if (callDepth >= MAX_CALL_DEPTH) {
            throw RuntimeException(
                "Maximum call depth of $MAX_CALL_DEPTH exceeded — possible infinite recursion"
            )
        }
        if (++totalCalls > MAX_TOTAL_CALLS) {
            throw RuntimeException("Maximum number of $MAX_TOTAL_CALLS function calls per run exceeded")
        }
        val params = function.parameterList()?.IDENTIFIER()?.map { it.text } ?: emptyList()
        if (params.size != args.size) {
            throw RuntimeException("Function '$name' expects ${params.size} arguments, got ${args.size}")
        }

        callDepth++
        symbolTable.pushScope()
        try {
            params.forEachIndexed { index, paramName -> symbolTable.setVariable(paramName, args[index]) }
            for (statement in function.statement()) {
                visit(statement)
            }
            return null
        } catch (e: ReturnValue) {
            return e.value
        } finally {
            symbolTable.popScope()
            callDepth--
        }
    }

    private fun callBuiltin(name: String, args: List<Any?>): Any? {
        return when (name) {
            "loadEnv" -> loadEnv(args)
            "env" -> readEnv(args)
            "AI_API_URL" -> ai.setUrl(args)
            "AI_MODEL" -> ai.setModel(args)
            "AI_API_KEY" -> ai.setKey(args)
            "prompt" -> ai.prompt(args)
            else -> throw RuntimeException("Function '$name' not found")
        }
    }

    private fun loadEnv(args: List<Any?>): Any? {
        val path = args.singleOrNull() as? String
            ?: throw RuntimeException("loadEnv expects 1 argument: the path of a .env file")

        if (sandboxRoot == null) {
            throw SecurityException("loadEnv is available only when running a file, not for inline code")
        }

        val file = File(resolveImportPath(path))
        if (!file.isFile) {
            throw RuntimeException("loadEnv error: File not found: $path")
        }

        val loaded = EnvFileParser.parse(readFileChecked(file))
        val merged = envValues + loaded
        if (merged.size > EnvFileParser.MAX_ENV_ENTRIES) {
            throw RuntimeException("loadEnv error: more than ${EnvFileParser.MAX_ENV_ENTRIES} entries loaded")
        }

        envValues.putAll(loaded)
        return null
    }

    private fun readEnv(args: List<Any?>): Any? {
        val key = args.firstOrNull() as? String
        if (key == null || args.size > 2) {
            throw RuntimeException("env expects a key and an optional default value")
        }

        return envValues[key]
            ?: if (args.size == 2) args[1] else throw RuntimeException("Environment key '$key' is not defined")
    }

    override fun visitPrimaryExpression(ctx: DMLParser.PrimaryExpressionContext): Any? {
        if (ctx.STRING() != null) {
            return stringValue(ctx.STRING().symbol)
        }
        if (ctx.NUMBER() != null) {
            val numText = ctx.NUMBER().text
            return if (numText.contains('.')) numText.toDouble() else numText.toInt()
        }
        if (ctx.BOOLEAN() != null) {
            return ctx.BOOLEAN().text.toBoolean()
        }
        if (ctx.DURATION() != null) {
            return parseDuration(ctx.DURATION().text)
        }
        if (ctx.DATE_OFFSET() != null) {
            return Dates.parseOffset(ctx.DATE_OFFSET().text)
        }
        if (ctx.IDENTIFIER() != null) {
            val name = ctx.IDENTIFIER().text
            
            val isCall = ctx.childCount > 1
            if (isCall) {
                val args = ctx.argumentList()?.expression()?.map { visit(it) } ?: emptyList()
                return callFunction(name, args)
            }

            if (isUndefinedVariableDefaultDeclared && !symbolTable.hasVariable(name)) {
                return undefinedVariableDefault
            }
            return symbolTable.getVariable(name)
        }
        if (ctx.listExpression() != null) {
            return visit(ctx.listExpression())
        }
        if (ctx.mapExpression() != null) {
            return visit(ctx.mapExpression())
        }
        if (ctx.nowFunction() != null) {
            return visit(ctx.nowFunction())
        }
    
        return if (ctx.expression() != null) visit(ctx.expression()) else super.visitPrimaryExpression(ctx)
    }

    private fun stringValue(token: Token): String {
        val body = token.text.removeSurrounding("\"").removeSurrounding("'")
        if (!token.text.startsWith("\"") || !StringInterpolation.containsInterpolation(body)) {
            return body
        }
        val parts = stringTemplates.getOrPut(token) {
            StringInterpolation.parse(body, token.line, token.charPositionInLine + 2)
        }
        return parts.joinToString("") { part ->
            when (part) {
                is TemplatePart.Text -> part.value
                is TemplatePart.Embedded -> visit(part.expression).toString()
            }
        }
    }

    private fun validateTypeMatch(declaredType: String, value: Any?, name: String) {
        if (value == null) return
        val valid = when (declaredType) {
            "string"                    -> value is String
            "number"                    -> value is Int || value is Double || value is Long
            "boolean"                   -> value is Boolean
            "list"                      -> value is List<*>
            "map"                       -> value is Map<*, *>
            "char"                      -> value is String && value.length == 1
            "url", "file"               -> value is String
            "date", "datetime", "time"  -> true
            else                        -> true
        }
        if (!valid) {
            throw IllegalArgumentException(
                "Type mismatch: variable '$name' declared as '$declaredType' but assigned value of type ${value::class.simpleName}"
            )
        }
    }

    override fun visitDeclaration(ctx: DMLParser.DeclarationContext): Any? {
        val type = ctx.TYPE().text
        val name = ctx.IDENTIFIER().text
        val value = ctx.expression()?.let { visit(it) }
        validateTypeMatch(type, value, name)
        symbolTable.setVariable(name, value)
        return null
    }

    override fun visitAssignment(ctx: DMLParser.AssignmentContext): Any? {
        val obj = ctx.IDENTIFIER(0).text
        val prop = ctx.IDENTIFIER(1).text
        val value = visit(ctx.expression())
        return null
    }

    override fun visitVariableDeclaration(ctx: DMLParser.VariableDeclarationContext): Any? {
        val type = ctx.TYPE().text
        val name = ctx.IDENTIFIER().text
        val value = visit(ctx.expression())
        validateTypeMatch(type, value, name)
        val isPrivate = ctx.modifier() != null
        symbolTable.setVariable(name, value, isPrivate)
        return null
    }

    override fun visitEnumDeclaration(ctx: DMLParser.EnumDeclarationContext): Any? {
        return null
    }

    override fun visitClassDeclaration(ctx: DMLParser.ClassDeclarationContext): Any? {
        val className = ctx.IDENTIFIER().text
        val fields = mutableMapOf<String, String>()
        ctx.classField().forEach { field ->
            val fieldType = field.TYPE().text
            val fieldName = field.IDENTIFIER().text
            fields[fieldName] = fieldType
        }
        classes[className] = fields
        return null
    }

    override fun visitClassInstanceDeclaration(ctx: DMLParser.ClassInstanceDeclarationContext): Any? {
        return null
    }

    override fun visitAssertStatement(ctx: DMLParser.AssertStatementContext): Any? {
        val result = visit(ctx.expression())
        if (result != true) {
            throw AssertionError("Assertion failed: ${ctx.expression().text}")
        }
        return null
    }

    override fun visitAdditionExpression(ctx: DMLParser.AdditionExpressionContext): Any? {
        val expressions = ctx.multiplicationExpression()
        var result = visit(expressions[0])
        
        var opIndex = 0
        for (i in 1 until expressions.size) {
            val right = visit(expressions[i])

            val operator = when {
                ctx.getChild(2 * i - 1).text == "+" -> "+"
                ctx.getChild(2 * i - 1).text == "-" -> "-"
                else -> "+"
            }
            
            result = when (operator) {
                "+" -> when {
                    result is Number && right is Number -> {
                        if (result is Double || right is Double) {
                            result.toDouble() + right.toDouble()
                        } else {
                            result.toInt() + right.toInt()
                        }
                    }
                    Dates.handlesAddition(result, right) -> Dates.add(result, right)
                    result is String || right is String -> result.toString() + right.toString()
                    else -> error("Invalid addition: $result + $right")
                }
                "-" -> when {
                    result is Number && right is Number -> {
                        if (result is Double || right is Double) {
                            result.toDouble() - right.toDouble()
                        } else {
                            result.toInt() - right.toInt()
                        }
                    }
                    Dates.handlesSubtraction(result, right) -> Dates.subtract(result, right)
                    else -> error("Invalid subtraction: $result - $right")
                }
                else -> error("Unknown operator: $operator")
            }
            
            opIndex++
        }
        return result
    }

    override fun visitCoalesceExpression(ctx: DMLParser.CoalesceExpressionContext): Any? {
        val operands = ctx.additionExpression()
        for (operand in operands.dropLast(1)) {
            valueOrMissing(operand)?.let { return it }
        }
        return visit(operands.last())
    }

    private fun valueOrMissing(ctx: ParserRuleContext): Any? =
        if (undeclaredName(ctx) != null) null else visit(ctx)

    private fun undeclaredName(ctx: ParserRuleContext): String? {
        var node = ctx
        while (node !is DMLParser.PrimaryExpressionContext || node.expression() != null) {
            node = (node as? DMLParser.PrimaryExpressionContext)?.expression()
                ?: node.takeIf { it.childCount == 1 }?.getChild(0) as? ParserRuleContext
                ?: return null
        }
        val name = node.IDENTIFIER()?.text ?: return null
        return name.takeIf { node.childCount == 1 && !symbolTable.hasVariable(it) }
    }

    override fun visitPropertyAccessExpression(ctx: DMLParser.PropertyAccessExpressionContext): Any? {
        val fields = ctx.IDENTIFIER()
        val isSafeStep = fields.indices.map { ctx.getChild(2 * it + 1).text == "?." }
        var result = if (isSafeStep.firstOrNull() == true) {
            valueOrMissing(ctx.primaryExpression())
        } else {
            visit(ctx.primaryExpression())
        }
        for ((index, id) in fields.withIndex()) {
            result = if (isSafeStep[index]) safeField(result, id.text) else field(result, id.text)
        }
        return result
    }

    private fun field(value: Any?, name: String): Any? =
        if (value is Map<*, *>) {
            value[name] ?: error("Field $name does not exist in map $value")
        } else {
            error("Cannot access field $name because $value is not a map")
        }

    private fun safeField(value: Any?, name: String): Any? =
        when (value) {
            null -> null
            is Map<*, *> -> value[name]
            else -> error("Cannot access field $name with ?. because the value is ${typeNameOf(value)}, not a map")
        }

    override fun visitListExpression(ctx: DMLParser.ListExpressionContext): List<Any> {
        return ctx.expression()?.map { visit(it) ?: "null" } ?: emptyList()
    }

    override fun visitMapExpression(ctx: DMLParser.MapExpressionContext): Map<String, Any> {
        val map = mutableMapOf<String, Any>()
        ctx.pair()?.forEach { pair ->
            val key = pair.STRING().text.removeSurrounding("\"").removeSurrounding("'")
            val value = visit(pair.expression()) ?: "null"
            map[key] = value
        }
        return map
    }

    override fun visitNowFunction(ctx: DMLParser.NowFunctionContext): Any {
        val argument = ctx.STRING()?.text?.removeSurrounding("\"")?.removeSurrounding("'")
        return Dates.now(clock, argument)
    }

    override fun visitExpression(ctx: DMLParser.ExpressionContext): Any? {
        return visit(ctx.orExpression())
    }

    override fun visitComparisonExpression(ctx: DMLParser.ComparisonExpressionContext): Any? {
        var result = visit(ctx.coalesceExpression(0))

        val opNode = ctx.COMPARISON_OPERATOR()
        if (opNode == null) {
            return result
        }

        val right = visit(ctx.coalesceExpression(1))
        val operator = opNode.text

        return when (operator) {
            "==" -> result == right
            "!=" -> result != right
            ">"  -> (result as? Comparable<Any>)?.compareTo(right as Any) ?: 
                    error("Invalid types for comparison with >") > 0
            "<"  -> (result as? Comparable<Any>)?.compareTo(right as Any) ?: 
                    error("Invalid types for comparison with <") < 0
            ">=" -> (result as? Comparable<Any>)?.compareTo(right as Any) ?: 
                    error("Invalid types for comparison with >=") >= 0
            "<=" -> (result as? Comparable<Any>)?.compareTo(right as Any) ?: 
                    error("Invalid types for comparison with <=") <= 0
            else -> error("Unknown comparison operator: $operator")
        }
    }

    override fun visitMultiplicationExpression(ctx: DMLParser.MultiplicationExpressionContext): Any? {
        val expressions = ctx.unaryExpression()
        var result = visit(expressions[0])
        
        var opIndex = 0
        for (i in 1 until expressions.size) {
            val right = visit(expressions[i])

            val operator = when {
                ctx.getChild(2 * i - 1).text == "*" -> "*"
                ctx.getChild(2 * i - 1).text == "/" -> "/"
                ctx.getChild(2 * i - 1).text == "%" -> "%"
                else -> "*"
            }
            
            result = when (operator) {
                "*" -> when {
                    result is Number && right is Number -> {
                        if (result is Double || right is Double) {
                            result.toDouble() * right.toDouble()
                        } else {
                            result.toInt() * right.toInt()
                        }
                    }
                    else -> error("Invalid multiplication: $result * $right")
                }
                "/" -> when {
                    result is Number && right is Number -> {
                        if (right.toDouble() == 0.0) error("Division by zero")
                        if (result is Double || right is Double) {
                            result.toDouble() / right.toDouble()
                        } else {
                            result.toInt() / right.toInt()
                        }
                    }
                    else -> error("Invalid division: $result / $right")
                }
                "%" -> when {
                    result is Number && right is Number -> {
                        if (right.toInt() == 0) error("Modulo by zero")
                        result.toInt() % right.toInt()
                    }
                    else -> error("Invalid modulo: $result % $right")
                }
                else -> error("Unknown operator: $operator")
            }
        }
        return result
    }

    fun execute(tree: ParseTree) {
        try {
            visit(tree)
        } catch (e: StackOverflowError) {
            throw RuntimeException("Stack overflow — expression nesting too deep or infinite recursion", e)
        }
    }

    fun executeAndPrint(tree: ParseTree) {
        try {
            visit(tree)
        } catch (e: StackOverflowError) {
            throw RuntimeException("Stack overflow — expression nesting too deep or infinite recursion", e)
        }
        symbolTable.printVariables()
    }

    fun getSymbolTable(): Map<String, Any?> {
        return symbolTable.getAll()
    }
    
    fun getAllRaw(): Map<String, Any?> {
        return symbolTable.getAllRaw()
    }   
    
    private fun isValidUrl(url: String): Boolean {
        val regex = Regex("""^(https?://)?[\w.-]+\.[a-z]{2,}(/.*)?$""", RegexOption.IGNORE_CASE)
        return regex.matches(url)
    }    

    fun executeFile(file: File) {
        val previousDirectory = currentDirectory
        val canonicalFile = file.absoluteFile.canonicalFile
        currentDirectory = canonicalFile.parentFile.toPath()

        if (sandboxRoot == null) {
            sandboxRoot = currentDirectory
        }

        val content = readFileChecked(canonicalFile)
        val lexer = DMLLexer(CharStreams.fromString(content))
        val tokens = CommonTokenStream(lexer)
        val parser = DMLParser(tokens)

        try {
            visit(parser.file())
        } catch (e: StackOverflowError) {
            throw RuntimeException("Stack overflow — expression nesting too deep or infinite recursion in file ${file.name}", e)
        }

        currentDirectory = previousDirectory
    }
    
    private fun resolveImportPath(importPath: String): String {
        val rawFile = if (File(importPath).isAbsolute) {
            File(importPath)
        } else {
            currentDirectory.resolve(importPath).toFile()
        }

        val canonical = rawFile.canonicalFile

        sandboxRoot?.let { root ->
            val canonicalRoot = root.toFile().canonicalFile
            val resolvedPath = canonical.path
            val rootPath = canonicalRoot.path

            if (resolvedPath != rootPath &&
                !resolvedPath.startsWith(rootPath + File.separator)
            ) {
                throw SecurityException(
                    "Import path traversal zablokowany: " +
                    "'$importPath' prowadzi poza katalog projektu '$rootPath'"
                )
            }
        }

        return canonical.absolutePath
    }

    override fun visitValidation(ctx: DMLParser.ValidationContext): Any? {
        val identifiers = ctx.IDENTIFIER()
        return when {
            identifiers.size == 1 -> {
                val patternName = identifiers[0].text
                val patternString = ctx.STRING().text
                    .removeSurrounding("\"").removeSurrounding("'")
                    .replace("\\\\", "\\")
                if (patternString.length > MAX_PATTERN_LENGTH) {
                    throw SecurityException(
                        "Regex pattern '$patternName' exceeds the limit of $MAX_PATTERN_LENGTH characters"
                    )
                }
                regexPatterns[patternName] = Regex(patternString)
                null
            }
            identifiers.size == 2 -> {
                val variableName = identifiers[0].text
                val patternName = identifiers[1].text
                val value = symbolTable.getVariable(variableName) as? String
                val pattern = regexPatterns[patternName]

                if (value != null && value.length > MAX_INPUT_LENGTH) {
                    throw SecurityException(
                        "Input value for '$variableName' exceeds the limit of $MAX_INPUT_LENGTH characters"
                    )
                }

                if (pattern != null && value != null) {
                    runRegexWithTimeout(pattern, value, patternName)
                } else {
                    false
                }
            }
            else -> false
        }
    }

    private fun runRegexWithTimeout(pattern: Regex, input: String, patternName: String): Boolean {
        val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "dml-regex-thread").also { it.isDaemon = true }
        }
        val future = executor.submit<Boolean> { pattern.matches(input) }
        executor.shutdown()
        return try {
            future.get(REGEX_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            throw SecurityException(
                "Regex '$patternName' exceeded the ${REGEX_TIMEOUT_MS}ms time limit — possible ReDoS attack"
            )
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    override fun visitStatement(ctx: DMLParser.StatementContext): Any? {
        return when {
            ctx.declaration() != null -> visitDeclaration(ctx.declaration())
            ctx.assignment() != null -> visitAssignment(ctx.assignment())
            ctx.validation() != null -> visitValidation(ctx.validation())
            ctx.functionCallStatement() != null -> visitFunctionCallStatement(ctx.functionCallStatement())
            ctx.functionDeclaration() != null -> visitFunctionDeclaration(ctx.functionDeclaration())
            ctx.importStatement() != null -> visitImportStatement(ctx.importStatement())
            ctx.printStatement() != null -> visitPrintStatement(ctx.printStatement())
            ctx.returnStatement() != null -> visitReturnStatement(ctx.returnStatement())
            ctx.varDeclaration() != null -> visitVarDeclaration(ctx.varDeclaration())
            ctx.variableDeclaration() != null -> visitVariableDeclaration(ctx.variableDeclaration())
            ctx.enumDeclaration() != null -> visitEnumDeclaration(ctx.enumDeclaration())
            ctx.classDeclaration() != null -> visitClassDeclaration(ctx.classDeclaration())
            ctx.classInstanceDeclaration() != null -> visitClassInstanceDeclaration(ctx.classInstanceDeclaration())
            ctx.assertStatement() != null -> visitAssertStatement(ctx.assertStatement())
            ctx.timezoneDeclaration() != null -> visitTimezoneDeclaration(ctx.timezoneDeclaration())
            ctx.durationDeclaration() != null -> visitDurationDeclaration(ctx.durationDeclaration())
            ctx.defaultDeclaration() != null -> visitDefaultDeclaration(ctx.defaultDeclaration())
            ctx.ifStatement() != null -> visitIfStatement(ctx.ifStatement())
            ctx.forStatement() != null -> visitForStatement(ctx.forStatement())
            else -> null
        }
    }
}

class ReturnValue(val value: Any?) : RuntimeException(null, null, false, false)
