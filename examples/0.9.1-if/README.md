# How to test: if / else and logical operators (0.9.1)

Run every command from the repository root.

## 1. Build the jar

```bash
./gradlew shadowJar
```

## 2. Run the main example

```bash
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/if.dml
```

Result:

```
env = prod
replicas = 3
db = prod.db.server
debug = false
```

`env == "prod" && replicas > 1` is true, so only the first block runs and declares `db`; the `else if` and `else` blocks are skipped. `!(env == "prod")` negates the comparison, so `debug` is `false`.

## 3. See the other behaviours

| Command | Result |
| --- | --- |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/else-if.dml` | `label = medium`: the first true condition wins and the later `1 / 0 == 1` is never computed |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/scope.dml` | `host = api.tree`, `endpoint = https://api.tree`: a variable declared in a block is visible after it, the `private` `token` is hidden and the skipped block declares nothing |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/in-function.dml` | `label = top`, `a = big`, `b = medium`, `c = small`: `return` inside `if` ends the function and the local `label` does not change the top-level one |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/recursion.dml` | `result = done`, `product = 120`: a function can now stop its own recursion with `if` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/logical-operators.dml` | `andBeforeOr = true`, `grouped = false`, `doubleNot = true`: `&&` binds tighter than `\|\|`, parentheses change the order, `!` can repeat |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/short-circuit.dml` | `safeAnd = false`, `safeOr = true`: the right side of `&&` and `\|\|` is not computed when the left side decides, so `explode()` never divides by zero |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/boolean-literals.dml` | `on = true`, `off = false`, `flags = [true, false]`, `stillOn = true`: `true` and `false` are values again, also after `default` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/conditional-import.dml` | `fromLib = loaded`: the import in the true block runs, the import of a missing file in the false block is never executed |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/modes.dml --mode prod` | `db = cluster.prod.db`: `if` works inside a `mode` block |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/modes.dml` | `replicas = 3` only: without `--mode` the block and its `if` do not run |
| `java -jar build/libs/DML-all.jar -w json examples/0.9.1-if/if.dml` | `"db": "prod.db.server"` and `"debug": false`: only the executed block is exported |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/non-boolean-condition.dml` | `Error: Condition of if must be a boolean, got String` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/undefined-condition.dml` | `Error: Condition of if must be a boolean, got null`: an undefined variable without `default` is not false |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/and-non-boolean.dml` | `Error: Operand of && must be a boolean, got Int` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/not-non-boolean.dml` | `Error: Operand of ! must be a boolean, got Int` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/return-outside.dml` | `Error: return is allowed only inside a function`: `if` at the top level is not a function |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/import-in-if-in-function.dml` | `Error: Function 'f' cannot contain an import statement`: the ban also covers blocks inside a function |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-if/too-deep.dml` | `Error: if blocks can be nested at most 100 levels deep` |

Run every case of this folder and compare each result with the `.out` file of the same name:

```bash
for f in examples/0.9.1-if/*.dml; do [ -f "${f%.dml}.out" ] || continue; echo "== $f"; java -jar build/libs/DML-all.jar -r dml "$f"; done
```

Cases with a `.args` file take the arguments from that file, with `{dir}` replaced by `examples/0.9.1-if`. `if-lib.dml` has no `.out`: it is the file imported by `conditional-import.dml`.

## 4. Check everything automatically

```bash
./gradlew test
```

Result: `BUILD SUCCESSFUL`. Every case in this folder is compared with its `.out` file, and `src/test/kotlin/DMLIfSecurityTest.kt` checks the ban on `function`, `import` and `default` inside `if` blocks of a function, the nesting limit and very deep nesting, error messages without secret values, the sandbox for imports inside `if`, skipped blocks, short-circuit evaluation against the call limit, recursion limits, private and local variables, and the reserved words `if`, `else`, `true` and `false`.
