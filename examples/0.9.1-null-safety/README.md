# How to test: null safety, `?.` and `??` (0.9.1)

Run every command from the repository root.

## 1. Build the jar

```bash
./gradlew shadowJar
```

## 2. Run the main example

```bash
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/null-safety.dml
```

Result:

```
config = {db={host=db.local, user=admin}, debug=true}
host = db.local
password = null
region = null
port = 5432
zone = eu-central-1
debug = true
address = db.local:5432
```

`config?.db?.host` reads a nested field. `config?.db?.password` is a missing field and `settings?.cloud?.region` starts from a variable that was never declared, and both give `null` instead of an error. `??` gives the value on its right only when the left side is `null`: `port` and `zone` get `5432` and `eu-central-1`, while `debug` keeps the `true` from the map. Both operators also work inside `${...}`.

## 3. See the other behaviours

| Command | Result |
| --- | --- |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/coalesce.dml` | `shown = anonymous`, `first = third`, `second = second`, `off = false`, `zero = 0`, `empty =`: the first value that is not `null` wins, and `false`, `0` and an empty string are values |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/with-default.dml` | `plain = unknown`, `local = local`, `inParentheses = local`, `host = null`, `fallback = localhost`, `last = unknown`: `??` and `?.` win over `default`, which still applies everywhere else, also to the last operand of `??` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/precedence.dml` | `big = false`, `on = true`, `sum = 3`, `inside = 3`, `greeting = Hello, guest`, `joined = Hello, null`: `??` binds weaker than `+` and stronger than comparisons and `&&`/`\|\|`, so `"Hello, " + guest ?? "guest"` needs parentheses |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/lazy.dml` | `x = 5`: the right side of `??` is not computed, so `boom()` never divides by zero |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/function-result.dml` | `value = fallback`, `port = 8080`, `timeout = 30`, `missingName = null`, `known = Ala`, `unknown = guest`: `??` and `?.` work on function results and parameters |
| `java -jar build/libs/DML-all.jar -w json examples/0.9.1-null-safety/null-safety.dml` | `"password": null` and `"region": null`: `null` is written as JSON `null` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/dot-after-null.dml` | `Error: Cannot access field host because null is not a map`: a plain `.` after a `null` is still an error, so write `?.` at every step |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/not-a-map.dml` | `Error: Cannot access field host with ?. because the value is Int, not a map`: `?.` protects only against `null` and missing fields, and the error names the type, never the value |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/type-mismatch.dml` | `Error: Type mismatch: variable 'port' declared as 'number' but assigned value of type String`: the result of `??` is type-checked |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-null-safety/not-null.dml` | `Error: Operand of ! must be a boolean, got null`: `!flag ?? true` is `(!flag) ?? true`, so write `!(flag ?? false)` |

Run every case of this folder and compare each result with the `.out` file of the same name:

```bash
for f in examples/0.9.1-null-safety/*.dml; do [ -f "${f%.dml}.out" ] || continue; echo "== $f"; java -jar build/libs/DML-all.jar -r dml "$f"; done
```

`to-json.args` runs `-w json` on `null-safety.dml`, with `{dir}` replaced by `examples/0.9.1-null-safety`.

## 4. Check everything automatically

```bash
./gradlew test
```

Result: `BUILD SUCCESSFUL`. Every case in this folder is compared with its `.out` file, and `src/test/kotlin/DMLNullSafetySecurityTest.kt` checks that the right side of `??` never calls `prompt()` when the left side has a value, that `??` does not bypass the call depth limit, that the `?.` error does not contain a secret from `.env`, that values reached with `?.` and `??` are escaped in JSON, YAML and XML, that chains of 5000 `??` operands and 5000 `?.` steps finish within the time limit, and that a `.env` value containing `${missing ?? ...}` is not interpolated.
