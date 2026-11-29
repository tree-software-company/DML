# How to test: string interpolation (0.9.1)

Run every command from the repository root.

## 1. Build the jar

```bash
./gradlew shadowJar
```

## 2. Run the main example

```bash
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/interpolation.dml
```

Result:

```
user = {name=Szymon, city=Krakow}
port = 8080
host = localhost
greeting = Witaj, Szymon
address = http://localhost:8080/api
nextPort = 8081
summary = Szymon from Krakow, port 8080
```

Every `${...}` inside a double-quoted string is replaced by the value of the expression: a field (`user.name`), a variable (`port`) or a calculation (`port + 1`). One string can hold any number of them.

## 3. See the other behaviours

| Command | Result |
| --- | --- |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/expressions.dml` | `call = Hello, Ala!`, `check = public: true`, `ratio = 3.0`, `listed = tags: [web, api]`, `field = cpu: 2`, `nextMonth = 2024-02-01`, `week = every P7D`, `braces = 1`: any expression works, including function calls with single-quoted arguments, dates and map literals |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/same-as-plus.dml` | `checked = all equal`: every `assert "a${x}b" == "a" + x + "b";` passes for strings, numbers, lists, maps, booleans and an undefined name |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/escape.dml` | `escaped = ${name}`, `single = ${name}`, `price = cost $5`, `brace = a } b {`, `mixed = ${name} is Ala`: `\${` and single quotes keep the text, `$` without `{` and lone braces change nothing |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/default.dml` | `greeting = Hello, ?`: an undefined name gets the value of `default` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/undefined.dml` | `greeting = Hello, null`: without `default` an undefined name is `null`, as with `+` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/in-function.dml` | `web = tree-web:80`, `api = tree-api:8080`: parameters and top-level variables work inside a function |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/in-loop.dml` | `urls = [https://web.example.com][https://api.example.com]`, `last = api=8080`: the loop variable and map entries work inside `for` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/with-env.dml` | `dbUrl = postgresql://admin@db.local:5432/app`, `fromFile = ${DB_HOST}`: `env()` works inside `${}`, and a value read from `app.env` is never interpolated again |
| `java -jar build/libs/DML-all.jar -w json examples/0.9.1-interpolation/quotes.dml` | `"message": "Ala: say \"hi\""`: interpolated values are escaped in JSON |
| `java -jar build/libs/DML-all.jar -w yaml examples/0.9.1-interpolation/quotes.dml` | `message: "Ala: say \"hi\""`: and in YAML |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/import-path.dml` | `Error: Import error: File not found: ${name}.dml`: import paths are not interpolated |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/type-mismatch.dml` | `Error: Type mismatch: variable 'port' declared as 'number' but assigned value of type String`: an interpolated string is always a `string` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/unclosed.dml` | `Error: Unclosed ${ in string at line 1, column 27` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/empty.dml` | `Error: Empty ${} in string at line 1, column 27` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-interpolation/invalid-expression.dml` | `Error: Invalid expression in ${} at line 1, column 27`: error messages give the position of `${`, never the text of the string |

Run every case of this folder and compare each result with the `.out` file of the same name:

```bash
for f in examples/0.9.1-interpolation/*.dml; do [ -f "${f%.dml}.out" ] || continue; echo "== $f"; java -jar build/libs/DML-all.jar -r dml "$f"; done
```

Cases with a `.args` file take the arguments from that file, with `{dir}` replaced by `examples/0.9.1-interpolation`. `app.env` has no `.out`: it is the file loaded by `with-env.dml`.

## 4. Check everything automatically

```bash
./gradlew test
```

Result: `BUILD SUCCESSFUL`. Every case in this folder is compared with its `.out` file, and `src/test/kotlin/DMLInterpolationSecurityTest.kt` checks that values from `.env`, `prompt` replies and variables are never interpolated again, that `buildDmlString` and `format` write `${` as `\${`, that import paths, map keys and time zones stay literal, that error messages hide the string, that `prompt` inside `${}` still needs `--allow-ai`, and that the call limit and deep nesting stop with a clear error.
