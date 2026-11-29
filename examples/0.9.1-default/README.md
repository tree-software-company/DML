# How to test: default value (0.9.1)

Run every command from the repository root.

## 1. Build the jar

```bash
./gradlew shadowJar
```

## 2. Run the main example

```bash
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/default.dml
```

Result:

```
name = Ala
city = don't define
greeting = Hello, don't define
items = [don't define, b]
```

`town`, `guest` and `first` were never declared, so each of them is replaced by the value of `default`, also inside a concatenation and a list. The declared `name` keeps its own value, and `default` itself is not printed.

## 3. See the other behaviours

| Command | Result |
| --- | --- |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/without-default.dml` | `city = null`: without `default` nothing changes |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/before-declaration.dml` | `before = null`, `after = unknown`: `default` applies only to the lines after it |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/declared-without-value.dml` | `name = null`, `copy = null`: a declared variable without a value is not replaced |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/function-scope.dml` | `result = Ala/tree/?`: the parameter and the top-level `app` win, only `missing` gets the default |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/modes.dml --mode prod` | `db = prod-missing`: only the selected `mode` block sets the default |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/modes.dml` | `db = null`: without `--mode` no block runs |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/with-import.dml` | `label = from import`: a `default` from an imported file applies to the main file |
| `java -jar build/libs/DML-all.jar -w json examples/0.9.1-default/default.dml` | `"city": "don't define"` and no `default` key in the JSON |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/type-mismatch.dml` | `Error: Type mismatch: variable 'count' declared as 'number' but assigned value of type String` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/map-field.dml` | `Error: Field age does not exist in map {name=Ala}`: missing map fields are still errors |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-default/default-in-function.dml` | `Error: Function 'f' cannot contain a default declaration` |

Run every case of this folder and compare each result with the `.out` file of the same name:

```bash
for f in examples/0.9.1-default/*.dml; do [ -f "${f%.dml}.out" ] || continue; echo "== $f"; java -jar build/libs/DML-all.jar -r dml "$f"; done
```

Cases with a `.args` file take the arguments from that file, with `{dir}` replaced by `examples/0.9.1-default`. `defaults-lib.dml` has no `.out`: it is the file imported by `with-import.dml`.

## 4. Check everything automatically

```bash
./gradlew test
```

Result: `BUILD SUCCESSFUL`. Every case in this folder is compared with its `.out` file, and `src/test/kotlin/DMLDefaultSecurityTest.kt` checks escaping of the default value in JSON, YAML and XML, `mode` blocks, the ban inside functions, error messages without secret values, the call limit and the reserved word.
