package interpreter

import org.antlr.v4.runtime.CharStreams
import org.antlr.v4.runtime.CommonTokenStream
import parser.DMLLexer
import parser.DMLParser
import parser.DMLBaseVisitor
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.*
import kotlinx.serialization.decodeFromString
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.lang.StringBuilder
import java.io.File
import interpreter.DMLExecutor
import interpreter.SymbolTable

class DMLInterpreter : DMLBaseVisitor<Any?>() {
    private val symbolTable = SymbolTable()
    private val executor = DMLExecutor(symbolTable)

    companion object {
        const val MAX_NESTING_DEPTH = 100
    }
    
    fun executeFile(filePath: String) {
        val file = File(filePath)
        if (!file.exists()) {
            throw RuntimeException("File not found: $filePath")
        }
        
        executor.executeFile(file)
    }
    
    fun executeString(code: String) {
        val lexer = DMLLexer(CharStreams.fromString(code))
        val tokens = CommonTokenStream(lexer)
        val parser = DMLParser(tokens)
        val tree = parser.file()
        try {
            executor.visit(tree)
        } catch (e: StackOverflowError) {
            throw RuntimeException("Stack overflow — expression nesting too deep or infinite recursion", e)
        }
    }
    
    fun execute(code: String): Map<String, Any?> {
        return evaluate(code)
    }

    fun evaluate(code: String): Map<String, Any?> {
        val lexer = DMLLexer(CharStreams.fromString(code))
        val tokens = CommonTokenStream(lexer)
        val parser = DMLParser(tokens)
        val tree = parser.file()
    
        val executor = DMLExecutor()
        executor.execute(tree)
        return executor.getAllRaw()
    }
    
    fun toJson(map: Map<String, Any?>): String {
        val jsonElement = convertToJsonElement(map)
        return Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), jsonElement)
    }

    fun toYaml(map: Map<String, Any?>): String {
        val options = DumperOptions().apply {
            defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
            isPrettyFlow = true
            indent = 2
        }
    
        val yaml = Yaml(options)
        return yaml.dump(map)
    }

    private fun convertToJsonElement(value: Any?): JsonElement {
        return when (value) {
            null -> JsonNull
            is String -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is Map<*, *> -> {
                val content = value.entries.associate {
                    (it.key as? String ?: error("Only string keys allowed in maps")) to convertToJsonElement(it.value)
                }
                JsonObject(content)
            }
            is List<*> -> JsonArray(value.map { convertToJsonElement(it) })
            else -> JsonPrimitive(value.toString())
        }
    }

    fun format(code: String): String {
        val data = evaluate(code)
        return buildDmlString(data)
    }    

    fun validate(code: String) {
        val openIndex = code.indexOf("/*")
        val closeIndex = code.indexOf("*/")
    
        if (openIndex != -1 && (closeIndex == -1 || closeIndex < openIndex)) {
            throw IllegalArgumentException("Unclosed block comment (/* ... */)")
        }
        
        evaluate(code)
    }    

    fun buildDmlString(map: Map<String, Any?>, indent: String = ""): String {
        return map.entries.joinToString("\n") { (key, value) ->
            when (value) {
                is String -> "$indent" + "string $key = ${dmlStringLiteral(value)};"
                is Int, is Double -> "$indent" + "number $key = $value;"
                is Boolean -> "$indent" + "boolean $key = $value;"
                is List<*> -> {
                    val listValues = value.joinToString(", ") { formatLiteral(it) }
                    "$indent" + "list $key = [$listValues];"
                }
                is Map<*, *> -> {
                    val nestedIndent = indent + "  "
                    val entries = value.entries.joinToString(",\n") {
                        val k = it.key as? String ?: error("Only string keys allowed in map")
                        val v = formatLiteral(it.value, nestedIndent)
                        "$nestedIndent\"$k\": $v"
                    }
                    "$indent" + "map $key = {\n$entries\n$indent};"
                }
                else -> "$indent" + "string $key = ${dmlStringLiteral(value.toString())};"
            }
        }
    }    
    
    private fun formatLiteral(value: Any?, indent: String = ""): String {
        return when (value) {
            null -> "null"
            is String -> dmlStringLiteral(value)
            is Number, is Boolean -> value.toString()
            is Map<*, *> -> {
                val nestedIndent = indent + "  "
                val formatted = value.entries.joinToString(",\n") {
                    val k = it.key as? String ?: error("Only string keys allowed in map")
                    val v = formatLiteral(it.value, nestedIndent)
                    "$nestedIndent\"$k\": $v"
                }
                "{\n$formatted\n$indent}"
            }
            is List<*> -> {
                val formatted = value.joinToString(", ") { formatLiteral(it, indent) }
                "[$formatted]"
            }
            else -> dmlStringLiteral(value.toString())
        }
    }

    private fun dmlStringLiteral(text: String): String =
        "\"" + text.replace("\"", "\\\"").replace("\${", "\\\${") + "\""
    
    fun toXml(map: Map<String, Any?>): String {
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("<dml>")
        map.forEach { (key, value) ->
            sb.append(formatXmlValue(key, value, indent = "  "))
        }
        sb.appendLine("</dml>")
        return sb.toString()
    }
    
    fun toProperties(map: Map<String, Any?>): String {
        val flatMap = flattenMap(map)
        return flatMap.entries.joinToString("\n") { (key, value) ->
            "$key=${value?.toString()?.replace("\n", "\\n")}"
        }
    }

    private fun flattenMap(map: Map<String, Any?>, prefix: String = "", depth: Int = 0): Map<String, Any?> {
        if (depth > MAX_NESTING_DEPTH) throw RuntimeException("Map nesting depth exceeds limit of $MAX_NESTING_DEPTH")
        val result = mutableMapOf<String, Any?>()

        for ((key, value) in map) {
            val fullKey = if (prefix.isEmpty()) key else "$prefix.$key"

            when (value) {
                is Map<*, *> -> {
                    val nested = flattenMap(value as Map<String, Any?>, fullKey, depth + 1)
                    result.putAll(nested)
                }
                is List<*> -> {
                    result[fullKey] = value.joinToString(",") { it.toString() }
                }
                else -> {
                    result[fullKey] = value
                }
            }
        }

        return result
    }
    
    private fun formatXmlValue(key: String, value: Any?, indent: String): String {
        return when (value) {
            null -> "$indent<$key />\n"
            is String -> {
                if (isValidUrl(value)) {
                    """$indent<$key href="$value" />\n"""
                } else {
                    "$indent<$key>${escapeXml(value)}</$key>\n"
                }
            }
             is Number, is Boolean -> "$indent<$key>${value.toString()}</$key>\n"
            is List<*> -> {
                val inner = value.joinToString("") { formatXmlValue("item", it, indent + "  ") }
                "$indent<$key>\n$inner$indent</$key>\n"
            }
            is Map<*, *> -> {
                val inner = value.entries.joinToString("") { (k, v) ->
                    formatXmlValue(k.toString(), v, indent + "  ")
                }
                "$indent<$key>\n$inner$indent</$key>\n"
            }
            else -> "$indent<$key>${value.toString()}</$key>\n"
        }
    }
    
    fun toPlist(map: Map<String, Any?>): String {
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">""")
        sb.appendLine("<plist version=\"1.0\">")
        sb.appendLine("<dict>")
        map.forEach { (key, value) ->
            sb.append(formatPlistValue(key, value, indent = "  "))
        }
        sb.appendLine("</dict>")
        sb.appendLine("</plist>")
        return sb.toString()
    }
    
    private fun formatPlistValue(key: String, value: Any?, indent: String): String {
        val escapedKey = key.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val keyTag = "$indent<key>$escapedKey</key>\n"
    
        return when (value) {
            null -> keyTag + "$indent<string>null</string>\n"
            is String -> keyTag + "$indent<string>${escapeXml(value)}</string>\n"
            is Boolean -> keyTag + "$indent<${if (value) "true" else "false"}/>\n"
            is Int, is Long, is Double, is Float -> keyTag + "$indent<integer>$value</integer>\n"
            is List<*> -> {
                val arrayItems = value.joinToString("") {
                    "$indent  <string>${escapeXml(it.toString())}</string>\n"
                }
                keyTag + "$indent<array>\n$arrayItems$indent</array>\n"
            }
            is Map<*, *> -> {
                val nested = value.entries.joinToString("") {
                    val nestedKey = it.key.toString()
                    val nestedValue = formatPlistValue(nestedKey, it.value, indent + "  ")
                    nestedValue
                }
                keyTag + "$indent<dict>\n$nested$indent</dict>\n"
            }
            else -> keyTag + "$indent<string>${escapeXml(value.toString())}</string>\n"
        }
    }
    
    private fun escapeXml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }   

    fun convertJsonToMap(obj: JsonObject, depth: Int = 0): Map<String, Any?> {
        return obj.mapValues { (_, value) -> convertJsonValue(value, depth) }
    }

    private fun convertJsonValue(value: JsonElement, depth: Int = 0): Any? {
        if (depth > MAX_NESTING_DEPTH) throw RuntimeException("JSON nesting depth exceeds limit of $MAX_NESTING_DEPTH")
        return when (value) {
            is JsonNull -> null
            is JsonPrimitive -> {
                when {
                    value.intOrNull != null -> value.int
                    value.longOrNull != null -> value.long
                    value.doubleOrNull != null -> value.double
                    value.booleanOrNull != null -> value.boolean
                    value.isString -> value.content
                    else -> value.content
                }
            }
            is JsonArray -> value.map { convertJsonValue(it, depth + 1) }
            is JsonObject -> convertJsonToMap(value, depth + 1)
            else -> null
        }
    }

    fun convertYamlToMap(yamlText: String): Map<String, Any?> {
        val yaml = Yaml(SafeConstructor(LoaderOptions()))
        val loaded = yaml.load<Any>(yamlText)
        if (loaded !is Map<*, *>) {
            throw IllegalArgumentException("Top-level YAML must be a map")
        }
    
        @Suppress("UNCHECKED_CAST")
        return loaded as Map<String, Any?>
    }    

    private fun createSecureDocumentBuilder(): javax.xml.parsers.DocumentBuilder {
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        factory.isExpandEntityReferences = false
        return factory.newDocumentBuilder()
    }

    fun convertXmlToMap(xmlText: String): Map<String, Any?> {
        val dBuilder = createSecureDocumentBuilder()
        val doc = dBuilder.parse(xmlText.byteInputStream())
        doc.documentElement.normalize()
    
        val root = doc.documentElement
        if (root.nodeName != "dml") {
            error("Root tag must be <dml>")
        }
    
        val result = mutableMapOf<String, Any?>()
        val nodes = root.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node.nodeType == org.w3c.dom.Node.ELEMENT_NODE) {
                val key = node.nodeName
                val value = parseXmlNode(node)
                result[key] = value
            }
        }
    
        return result
    }
    
    private fun parseXmlNode(node: org.w3c.dom.Node, depth: Int = 0): Any? {
        if (depth > MAX_NESTING_DEPTH) throw RuntimeException("XML nesting depth exceeds limit of $MAX_NESTING_DEPTH")
        val children = node.childNodes
        if (children.length == 1 && children.item(0).nodeType == org.w3c.dom.Node.TEXT_NODE) {
            val raw = children.item(0).textContent.trim()
            return when {
                raw.equals("true", ignoreCase = true) -> true
                raw.equals("false", ignoreCase = true) -> false
                raw.toIntOrNull() != null -> raw.toInt()
                raw.toDoubleOrNull() != null -> raw.toDouble()
                else -> raw
            }
        }

        if (node.nodeName == "array" || node.nodeName == "list" || allChildrenNamed(node, "item")) {
            val list = mutableListOf<Any?>()
            for (i in 0 until children.length) {
                val item = children.item(i)
                if (item.nodeType == org.w3c.dom.Node.ELEMENT_NODE) {
                    list.add(parseXmlNode(item, depth + 1))
                }
            }
            return list
        }

        val map = mutableMapOf<String, Any?>()
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType == org.w3c.dom.Node.ELEMENT_NODE) {
                val key = child.nodeName
                val value = parseXmlNode(child, depth + 1)
                map[key] = value
            }
        }
        return map
    }
    
    private fun allChildrenNamed(node: org.w3c.dom.Node, name: String): Boolean {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == org.w3c.dom.Node.ELEMENT_NODE && n.nodeName != name) {
                return false
            }
        }
        return true
    }
    private fun isValidUrl(url: String): Boolean {
        val regex = Regex("""^(https?://)?[\w.-]+\.[a-z]{2,}(/.*)?$""", RegexOption.IGNORE_CASE)
        return regex.matches(url)
    }
    
    fun convertPlistToMap(plistText: String): Map<String, Any?> {
        val builder = createSecureDocumentBuilder()
        val doc = builder.parse(plistText.byteInputStream())
        doc.documentElement.normalize()
    
        if (doc.documentElement.nodeName != "plist") {
            error("Root element must be <plist>")
        }
    
        val dictNode = doc.documentElement.getElementsByTagName("dict").item(0)
            ?: error("<plist> must contain <dict>")
    
        return parsePlistDict(dictNode)
    }
    
    private fun parsePlistDict(dictNode: org.w3c.dom.Node, depth: Int = 0): Map<String, Any?> {
        if (depth > MAX_NESTING_DEPTH) throw RuntimeException("Plist nesting depth exceeds limit of $MAX_NESTING_DEPTH")
        val result = mutableMapOf<String, Any?>()
        val children = dictNode.childNodes
        var i = 0

        while (i < children.length) {
            val keyNode = children.item(i++)
            if (keyNode?.nodeName != "key") continue

            val key = keyNode.textContent.trim()
            var valueNode: org.w3c.dom.Node? = null
            while (i < children.length) {
                val candidate = children.item(i++)
                if (candidate.nodeType == org.w3c.dom.Node.ELEMENT_NODE) {
                    valueNode = candidate
                    break
                }
            }
            if (valueNode == null) continue
            val value = parsePlistValue(valueNode, depth + 1)
            result[key] = value
        }

        return result
    }

    private fun parsePlistValue(node: org.w3c.dom.Node, depth: Int = 0): Any? {
        if (depth > MAX_NESTING_DEPTH) throw RuntimeException("Plist nesting depth exceeds limit of $MAX_NESTING_DEPTH")
        return when (node.nodeName) {
            "string" -> node.textContent
            "integer" -> node.textContent.toIntOrNull() ?: node.textContent
            "true" -> true
            "false" -> false
            "array" -> {
                val list = mutableListOf<Any?>()
                for (i in 0 until node.childNodes.length) {
                    val child = node.childNodes.item(i)
                    if (child.nodeType == org.w3c.dom.Node.ELEMENT_NODE) {
                        list.add(parsePlistValue(child, depth + 1))
                    }
                }
                list
            }
            "dict" -> parsePlistDict(node, depth + 1)
            else -> node.textContent
        }
    }
    
    fun convertPropertiesToMap(propertiesText: String): Map<String, Any?> {
        val props = java.util.Properties()
        props.load(propertiesText.byteInputStream())
    
        val result = mutableMapOf<String, Any?>()
    
        for ((k, v) in props) {
            val key = k.toString()
            val value = v.toString()
    
            val converted: Any = when {
                value.equals("true", true) -> true
                value.equals("false", true) -> false
                value.toIntOrNull() != null -> value.toInt()
                value.toDoubleOrNull() != null -> value.toDouble()
                value.contains(",") -> value.split(",").map { it.trim() }
                else -> value
            }
    
            val parts = key.split(".")
            var current = result
            for (i in 0 until parts.lastIndex) {
                val part = parts[i]
                val subMap = current.getOrPut(part) { mutableMapOf<String, Any?>() }
                if (subMap !is MutableMap<*, *>) {
                    error("Conflict on nested key '$part'")
                }
                current = subMap as MutableMap<String, Any?>
            }
            current[parts.last()] = converted
        }
    
        return result
    }
}
