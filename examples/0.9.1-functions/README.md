# How to test: functions (0.9.1)

Run every command from the repository root.

## 1. Build the jar

```bash
./gradlew shadowJar
```

## 2. Run the main example

```bash
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-functions/functions.dml
```

Result:

```
name = Ala
message = Hello, Szymon
app = tree
```

`greet("Szymon")` returns the greeting, `appName()` runs without arguments, and the top-level `name = Ala` is not changed by the parameter `name`.

## 3. See the other behaviours

| Command | Result |
| --- | --- |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-functions/local-scope.dml` | `total = 1`, `result = 99`: the local `total` does not change the top-level one, and the local `note` is not printed |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-functions/modes.dml --mode prod` | `db = prod.db.server` |
| `java -jar build/libs/DML-all.jar -w json examples/0.9.1-functions/private-shadow.dml` | `{ "shown": "public" }`: the private `token` stays hidden |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-functions/wrong-arity.dml` | `Error: Function 'greet' expects 1 arguments, got 2` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-functions/call-limit.dml` | `Error: Maximum number of 100000 function calls per run exceeded` |

Run every case of this folder and compare each result with the `.out` file of the same name:

```bash
for f in examples/0.9.1-functions/*.dml; do [ -f "${f%.dml}.out" ] || continue; echo "== $f"; java -jar build/libs/DML-all.jar -r dml "$f"; done
```

Cases with a `.args` file take the arguments from that file, with `{dir}` replaced by `examples/0.9.1-functions`.

## 4. Check everything automatically

```bash
./gradlew test
```

Result: `BUILD SUCCESSFUL`. Every case in this folder is compared with its `.out` file, together with all other tests. A failing case names its file and the command that reproduces it.
