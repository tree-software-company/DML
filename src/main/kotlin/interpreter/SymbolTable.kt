package interpreter

class SymbolTable {
    private val variables = mutableMapOf<String, Any?>()
    private val privateVariables = mutableSetOf<String>()
    private val localScopes = ArrayDeque<MutableMap<String, Any?>>()

    fun pushScope() {
        localScopes.addLast(mutableMapOf())
    }

    fun popScope() {
        localScopes.removeLast()
    }

    fun setVariable(name: String, value: Any?, isPrivate: Boolean = false) {
        val localScope = localScopes.lastOrNull()
        if (localScope != null) {
            localScope[name] = value
            return
        }
        variables[name] = value
        if (isPrivate) {
            privateVariables.add(name)
        }
    }

    fun getVariable(name: String): Any? {
        val localScope = localScopes.lastOrNull()
        if (localScope != null && localScope.containsKey(name)) {
            return localScope[name]
        }
        return variables[name]
    }

    fun hasVariable(name: String): Boolean {
        return localScopes.lastOrNull()?.containsKey(name) == true || variables.containsKey(name)
    }

    fun removeVariable(name: String) {
        variables.remove(name)
        privateVariables.remove(name)
    }

    fun clear() {
        variables.clear()
        privateVariables.clear()
    }

    fun getAll(): Map<String, Any?> {
        return variables.filterKeys { !privateVariables.contains(it) }
    }

    fun getAllRaw(): Map<String, Any?> {
        return variables.toMap()
    }

    fun printVariables() {
        val publicVars = variables.filterKeys { !privateVariables.contains(it) }
        println("Variables: $publicVars")
    }
}

enum class DMLType {
    INT,
    FLOAT,
    STRING,
    BOOL,
    DATE,
    TIME,
    DATETIME,
    TIMEZONE,
    ARRAY
}
