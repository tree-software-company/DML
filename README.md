# 🧩 DML — Descriptive Markup Language

DML is a simple, JSON-like descriptive language that supports variables, arithmetic operations, nested structures, lists, and maps. It was created using Kotlin, ANTLR, and the Java Virtual Machine.

Think of it as a strongly-typed, comment-friendly version of JSON — built for configuration, definition, and readability.

---

## 📦 Features

- ✅ Basic types: `string`, `number`, `boolean`, `list`, `map`, `url`, `file`, `char`
- ✅ Possibility to create class
- ✅ Possibility to create function (e.g. `function greet(name) { return "Hello, " + name; }`)
- ✅ Conditions: `if (...) { ... } else if (...) { ... } else { ... }` with `&&`, `||` and `!`
- ✅ Loops: `for name in names { ... }` over lists and maps
- ✅ Default value for undefined variables (e.g. `default = "don't define";`)
- ✅ Arithmetic operations (e.g. `number age = 20 + 5`)
- ✅ Function: `now()` with pssibility to add and subtraction dates `d` - day; `h` - hour;`m` - minutes (e.g. `date tomorrow = now("+1d");`), and precisions such as `now("day")`
- ✅ Date arithmetic: add and subtract dates (e.g. `date nextWeek = now("day") + 7d;`, `number days = end - start;`)
- ✅ Configuration files: `loadEnv(".env")` and `env("KEY")` read values from a `.env` file
- ✅ Environments: `mode dev { ... }` and `mode prod { ... }` blocks selected with `--mode`
- ✅ Nested structures (e.g. `event.user.name`)
- ✅ List & Map literals
- ✅ Type checking with error reporting
- ✅ Simple CLI (`dml read file.dml`)
- ✅ Written in Kotlin + ANTLR

---

## 🚀 Installation

### 🔧 Option 1: Install via Homebrew (Recommended)

> Coming soon: Homebrew Tap to install globally

```bash
brew tap tree-software-company/dml
brew install dml
```

Then you can use it globally like:

```bash
dml -r dml test.dml
```

> ℹ️ The Homebrew formula downloads the `.jar` from GitHub Releases, verifies its SHA-256 checksum and runs it with the Homebrew-managed `openjdk@17`.

---

### 💻 Option 2: Manual Installation (Local Development)

#### 1. Clone the repo and build the `.jar`

```bash
git clone https://github.com/tree-software-company/dml.git
cd dml
gradle build
```

After build, you'll find your CLI JAR at:

```bash
build/libs/DML-all.jar
```

#### 2. Run the CLI

```bash
java -jar build/libs/DML-all.jar -r dml test.dml
```

#### 3. (Optional) Make it global

Create a wrapper script:

```bash
sudo nano /usr/local/bin/dml
```

Paste:

```bash
#!/bin/bash
exec /path/to/jdk-17/bin/java -jar /path/to/DML-all.jar "$@"
```

Then make it executable:

```bash
chmod +x /usr/local/bin/dml
```

Now you can run:

```bash
dml read file.dml
```

#### 4. Verify a downloaded `.jar`

A `.jar` downloaded from GitHub Releases runs with the full permissions of your user. Compare its checksum with the `sha256` pinned in the [Homebrew formula](https://github.com/tree-software-company/homebrew-dml/blob/main/dml.rb) before running it:

```bash
shasum -a 256 DML-all.jar
```

Do not run a `.jar` whose checksum differs.

## 📄 Example DML Code

```bash
string title = "Hello";
number age = 30 + 2;
boolean isActive = true;

list numbers = [1, 2, 3, 4];
map user = { "name": "Szymon", "email": "example@example.com" };

string message = "Welcome, " + user.name;
```

Output:

```bash
Variables: {
  title=Hello,
  age=32,
  isActive=true,
  numbers=[1, 2, 3, 4],
  user={name=Szymon, email=example@example.com},
  message=Welcome, Szymon
}
```

## 🧮 Functions

A function groups statements under a name and returns a value with `return`.

`app.dml`:

```bash
function greet(name) {
    return "Hello, " + name;
}

function appName() {
    return "tree";
}

string message = greet("Szymon");
string app = appName();
```

```bash
dml -r dml app.dml
```

Output:

```bash
message = Hello, Szymon
app = tree
```

- `function NAME(a, b) { ... }` declares a function with any number of parameters. Parameters have no type; the value a function returns is type-checked where it is assigned, so `number count = greet("Szymon")` is a type error.
- `return value;` ends the function and returns `value`. A function without `return` returns no value. `return` outside a function is an error.
- A function can be called in an expression (`string message = greet("Szymon");`) or as a statement (`greet("Szymon");`), and it can call other functions.
- The file runs from top to bottom, so a function has to be declared before the first call.
- Parameters and variables declared inside a function are local: they are not printed or exported, and they never change or remove a top-level variable with the same name. Top-level variables can be read inside a function.
- Functions are declared at the top level, inside a `mode` block or in an imported file. A function cannot declare another function or contain `import`, each name can be declared only once and a parameter name cannot repeat. A function named `env` or `loadEnv` replaces the built-in function.
- Limits: calls can be nested at most 500 levels deep and a single run can make at most 100,000 function calls. The JVM stack can stop very deep nesting earlier, at about 350 levels with the default stack size. Exceeding a limit or the stack stops the program with an error.

## 🔀 Conditions (if / else)

`if` runs a block only when its condition is `true`. `else if` and `else` add more branches.

`app.dml`:

```bash
string env = "prod";
number replicas = 3;

if (env == "prod" && replicas > 1) {
    string db = "prod.db.server";
} else if (env == "staging") {
    string db = "staging.db.server";
} else {
    string db = "localhost";
}

boolean debug = !(env == "prod");
```

```bash
dml -r dml app.dml
```

Output:

```bash
env = prod
replicas = 3
db = prod.db.server
debug = false
```

- `if (condition) { ... }` can be followed by any number of `else if (condition) { ... }` and one `else { ... }`. The braces are required.
- The condition must be a `boolean`: `true`, `false`, a comparison, a logical expression or a variable holding a boolean. Any other value is an error, for example `Condition of if must be a boolean, got String`. An undefined variable is `null` and also an error, unless `default` gives it a boolean value.
- The conditions are checked from top to bottom and only the first block whose condition is `true` runs. The conditions after it are not computed. When no condition is `true`, the `else` block runs, if there is one.
- A block runs in the scope around it, like a `mode` block: at the top level its variables are global, so they are printed and exported, can be `private` and stay visible after the block; inside a function they are local to the function. A block that does not run declares nothing and its `import`, `loadEnv`, `print` and `assert` statements do nothing.
- `if` works at the top level, inside a `mode` block, inside a function and inside another `if`. `return` inside an `if` ends the function, so a function can stop its own recursion: `function countdown(n) { if (n == 0) { return "done"; } return countdown(n - 1); }`. `return` in an `if` outside a function is an error.
- At the top level and in a `mode` block, an `if` block can declare functions, use `import` and set `default`, which happens only when the block runs; the sandbox rules of `import` and `loadEnv` apply unchanged. Inside a function, `if` blocks follow the function rules: no function declarations, `import` or `default`.
- Logical operators: `a && b` is `true` when both sides are `true`, `a || b` when at least one side is, `!a` negates a value. Every operand must be a `boolean`, otherwise the program stops with an error such as `Operand of && must be a boolean, got Int`.
- Order of operations, from the weakest: `||`, `&&`, comparisons (`==`, `!=`, `<`, `>`, `<=`, `>=`), `+` and `-`, `*`, `/` and `%`, `!`, field access (`user.name`). So `a || b && c` means `a || (b && c)` and `!a == b` means `(!a) == b`; use parentheses for anything else, for example `!(a == b)`.
- `&&` and `||` stop early: the right side is not computed when the left side already decides the result, so `false && check()` never calls `check()`.
- Limits: `if` blocks can be nested at most 100 levels deep.
- `if`, `else`, `true` and `false` are reserved words, so they can no longer be used as variable, function, class or instance names. Longer names such as `ifEnabled` or `trueValue` are fine.
- `true` and `false` are now always boolean values. Before, `boolean on = true;` gave `null`, and after `default` it gave the default value.

## 🔁 Loops (for)

`for` runs a block once for every element of a list or every entry of a map.

`app.dml`:

```bash
list names = ["Ala", "Ola", "Ela"];

for name in names {
    string greeting = "Hello, " + name;
}

map ports = { "web": 80, "api": 8080 };
number total = 0;

for entry in ports {
    number total = total + entry.value;
}
```

```bash
dml -r dml app.dml
```

Output:

```bash
names = [Ala, Ola, Ela]
greeting = Hello, Ela
ports = {web=80, api=8080}
total = 8160
```

- `for NAME in COLLECTION { ... }` takes no parentheses. The braces are required.
- A list gives its elements in order. A map gives one entry per key, in the order of the map. An entry is a map with the fields `key` and `value`, so the block reads `entry.key` and `entry.value`. Any other value is an error, for example `for can loop only over a list or a map, got String`. An undefined variable is `null` and also an error, unless `default` gives it a list or a map.
- The collection is computed once, before the first run, so declaring it again inside the block does not change the number of runs. An empty list or map runs the block zero times, and then the block declares nothing and its `import`, `loadEnv`, `print` and `assert` statements do nothing.
- The block runs in the scope around it, like an `if` block. At the top level its variables are global, so they are printed and exported, can be `private` and stay visible after the loop with the value of the last run. Inside a function they are local to the function. Declaring a variable again from its own value collects results: `number count = count + 1;`.
- The loop variable (`name`, `entry`) has no type and exists only inside the loop, so it is not printed or exported. A variable with the same name declared before the loop gets back its value, and stays `private` if it was. The type is checked where the value is assigned, so `number age = name;` with a string is a type error.
- `for` works at the top level, inside a `mode` block, inside a function, inside `if` and inside another `for`. `return` inside a loop ends the function: `function firstOther(words, skip) { for word in words { if (word != skip) { return word; } } return "none"; }`. `return` in a loop outside a function is an error.
- At the top level and in a `mode` block, the block can use `import`, set `default` and declare functions. An imported file is read only once, however many times the loop runs. A function declared in a block that runs twice fails with `Function 'f' is already declared`. Inside a function, the block follows the function rules: no function declarations, `import` or `default`. The sandbox rules of `import` and `loadEnv` apply unchanged.
- Limits: loops can be nested at most 100 levels deep, and a single run can make at most 1,000,000 loop runs, counting every loop and every nested loop together. Exceeding a limit stops the program with an error such as `Maximum number of 1000000 loop iterations per run exceeded`.
- `for` and `in` are reserved words, so they can no longer be used as variable, function, class or instance names. Longer names such as `format` or `index` are fine.

## 📅 Dates

Dates, datetimes and times can be shifted with `+` and `-`, and subtracting two of them gives the time between them.

`dates.dml`:

```bash
date today = now("day");
date nextWeek = today + 7d;

date start = "2024-01-01";
date nextMonth = start + 1mo;
datetime meeting = "2024-01-01T09:00";
datetime later = meeting + 90m;
time closing = "08:00" + 10h;
number days = "2024-03-01" - start;
var length = later - meeting;
```

```bash
dml -r dml dates.dml
```

Output (the first two lines show the day you run it):

```bash
today = 2026-11-29
nextWeek = 2026-12-06
start = 2024-01-01
nextMonth = 2024-02-01
meeting = 2024-01-01T09:00
later = 2024-01-01T10:30
closing = 18:00
days = 60
length = PT1H30M
```

- An offset is a whole number followed by a unit, with no space: `y` (years), `mo` (months), `w` (weeks), `d` (days), `h` (hours), `m` (minutes) and `s` (seconds), for example `7d`, `2w`, `1mo` or `90m`. On its own an offset prints in ISO 8601 form, like a `duration`: `7d` is `P7D` and `90m` is `PT1H30M`. The amount can be at most 999999999.
- `date + offset` and `date - offset` take `y`, `mo`, `w` and `d`. A date has no time of day, so adding `h`, `m` or `s` is an error: `Cannot add hours, minutes or seconds to a date: use a datetime`.
- `time + offset` takes `h`, `m` and `s`, and goes round midnight: `"23:30" + 90m` is `01:00`. Days, weeks, months and years are an error for a time.
- `datetime + offset` takes every unit. A `duration` such as `1:30:00` works as an offset too: `start + service`.
- The offset can also come first: `7d + start`. `7d - start` is an error.
- Adding months or years keeps the day when it exists and otherwise uses the last day of the month: `"2024-01-31" + 1mo` is `2024-02-29` and `"2024-02-29" + 1y` is `2025-02-28`.
- `date - date` is a `number` of days, negative when the first date is earlier: `number days = end - start;`. `datetime - datetime` and `time - time` give a duration such as `PT3H30M`, which can be compared with an offset in `h`, `m` or `s`: `if (end - start > 3h) { ... }`. Subtracting different kinds, for example a date from a datetime, is an error: `Cannot subtract date from datetime: both sides must be the same type`.
- A `date`, `datetime` or `time` declared from a string keeps the string, and the string works as a date in date arithmetic when it is in ISO 8601 form: `YYYY-MM-DD`, `YYYY-MM-DDTHH:MM[:SS]` or `HH:MM[:SS]`. Two such strings can be subtracted: `"2024-03-01" - start`.
- `+` with any other string still joins text: `"Due: " + nextWeek` gives `Due: 2024-01-08` and `"Every " + 7d` gives `Every P7D`. A number without a unit is an error: `today + 7` fails with `Cannot add number to date: write the number with a unit, for example 7d`.
- `now()` gives the current date and time. `now("+1d")`, `now("-2h")` and `now("+30m")` shift it by days, hours or minutes. A precision instead gives the start of the current period: `now("year")` and `now("month")` are the first day of the year and of the month as a `date`, `now("day")` is today as a `date`, and `now("hour")`, `now("minute")` and `now("second")` are the current `datetime` cut to the full hour, minute or second. Any other argument is an error.
- A result outside the range of dates (years −999999999 to 999999999) stops the program with `Date is out of range`. Error messages name the types, never the values.

## 🎯 Default Value

`default = value;` sets the value used in place of a variable that was never declared.

`app.dml`:

```bash
default = "don't define";

string name = "Ala";
string city = town;
string greeting = "Hello, " + guest;
list items = [first, "b"];
```

```bash
dml -r dml app.dml
```

Output:

```bash
name = Ala
city = don't define
greeting = Hello, don't define
items = [don't define, b]
```

- The value can be any expression: `default = "none";`, `default = 0;`, `default = env("FALLBACK", "?");`. It is computed once, when the `default` line runs.
- The value is type-checked where it is used, so `default = "none";` followed by `number count = missing;` is a type error.
- Only names that were never declared get the default. A variable declared without a value (`string name;`) stays `null`, a missing map field (`user.age`) is still an error and calling an unknown function is still an error.
- The file runs from top to bottom: an undefined variable used before `default` is `null`, as without `default`, and a later `default` replaces the earlier one.
- Without `default` an undefined variable is `null`, as before.
- Inside a function, parameters, local variables and top-level variables come first; only a name that does not exist anywhere gets the default.
- `default` is not a variable: it is not printed or exported by `-w json`, `-w yaml`, `-w xml` and the other formats.
- `default` can be declared at the top level, inside a `mode` block (only the selected mode applies it) or in an imported file (it applies to the rest of the run). A function cannot contain `default`.
- `default` is a reserved word, so it can no longer be used as a variable, function, class or instance name.

## 🔐 Configuration Files (.env)

A DML program can read values from a `.env` file that lies in the project directory (the directory of the executed `.dml` file or below it).

`.env`:

```bash
DB_HOST=localhost
export DB_PORT="5432"
API_KEY=top-secret # inline comment
```

`app.dml`:

```bash
loadEnv(".env");

string host = env("DB_HOST");
string port = env("DB_PORT", "1111");
string region = env("REGION", "eu-west-1");
private string apiKey = env("API_KEY");
```

- `loadEnv(path)` loads a `.env` file. Calling it again merges the files, later keys win. The path is relative to the file that calls it and must stay inside the project directory; traversal, absolute paths and symlinks leading outside are rejected.
- `env("KEY")` returns the value as a `string` and fails with an error naming the key when it is not defined.
- `env("KEY", default)` returns `default` when the key is not defined; the default can be of any type.
- Supported syntax: `KEY=value`, optional `export` prefix, `"double quoted"` values with `\n`, `\t`, `\"` and `\\` escapes, `'single quoted'` literal values, `#` comments on their own line or after a space. Variables such as `${HOME}` are not expanded.
- Only values loaded with `loadEnv` are visible. Environment variables of the process are not exposed to DML programs.
- Limits: the file may not exceed 10 MiB, 1000 keys and 10000 characters per value. Error messages name the key or line, never the value.
- Values are always strings, so `number port = env("PORT")` is a type error. The CLI prints every variable that is not `private`; declare secrets as `private`.
- `loadEnv` works only when running a file (`dml -r dml file.dml`), not for inline code.

## 🌍 Modes (dev / prod)

A DML file can keep the values of several environments side by side in `mode` blocks. Only the block of the selected mode is executed.

`app.dml`:

```bash
string app = "tree";

mode dev {
    string db = "localhost";
}

mode prod {
    string db = "prod.db.server";
}
```

```bash
dml -r dml app.dml --mode prod
```

Output:

```bash
app = tree
db = prod.db.server
```

- `mode NAME { ... }` is allowed only at the top level of a file. It cannot be nested and cannot be placed inside a function. `NAME` is any identifier (`dev`, `prod`, `staging`...).
- The mode is selected with `--mode NAME`, `--mode=NAME` or `-m NAME`, anywhere on the command line. The flag can be given only once, and the name may contain only letters, digits and underscores (up to 64 characters).
- Without the flag every `mode` block is skipped, so a production block never runs by accident. Blocks of other modes are not executed at all: their `loadEnv`, `import`, `print` and `assert` statements do nothing.
- The statements of the selected block run in place, in the global scope, so the order in the file decides which declaration wins. A block can use `private`, declare functions and call `loadEnv`; the sandbox rules of `import` and `loadEnv` apply to it unchanged.
- Imported files can contain `mode` blocks too; they follow the mode selected for the main file.
- `mode` is a reserved word, so it can no longer be used as a variable, class or instance name.
- The flag works with `dml -r dml FILE` and `dml -w FORMAT FILE`. Conversions from other formats (`-r json`, `-r yaml`, `-r xml`, `-r plist`) reject it. Inline code does not take part in modes.

## 📚 CLI Commands

| Command                     | Description                            |
| --------------------------- | -------------------------------------- |
| `dml -r dml FILE`           | Executes and interprets a .dml file    |
| `dml -r dml FILE --mode NAME` | Executes a .dml file with the `mode NAME` blocks (`-m NAME`) |
| `dml -r json FILE`          | Convert .json file for .dml file       |
| `dml -r yaml FILE`          | Convert .yaml file for .dml file       |
| `dml -r xml FILE`           | Convert .xml file for .dml file        |
| `dml -r plist FILE`         | Convert .plist file for .dml file      |
| `dml -r properties FILE`    | Convert .properties file for .dml file |
| `dml -w json FILE`          | Convert .dml file for .json file       |
| `dml -w yaml FILE`          | Convert .dml file for .yaml file       |
| `dml -w xml FILE`           | Convert .dml file for .xml file        |
| `dml -w properties FILE`    | Convert .dml file for .properties file |
| `dml -w plist FILE`         | Convert .dml file for .plist file      |
| `dml -l FILE`               | Check if .dml file will validate       |
| `dml -f FILE`               | Make .dml code more beauty             |
| `dml -e 'EXTENSION' FILE`   | Create code from terminal              |
| `dml -n FILE`               | Create a new DML file with a template  |
| `dml -h` or `dml --help`    | Shows help menu                        |
| `dml -v` or `dml --version` | Shows lang version                     |
| `dml -u` or `dml --update`  | Update DML via Homebrew                |

---

## 🛠️ Development

This project uses:

- Kotlin 1.9
- Java 17
- ANTLR 4.13
- Gradle + Shadow plugin

---

## 🧪 Tests

Run every automated test (language, interpreter, security and CLI) with one command:

```bash
./gradlew test
```

The command fails when any test fails. The report is written to `build/reports/tests/test/index.html`.

Every feature since 0.1.0 has regression cases in `examples/`, one folder per feature named after the version that introduced it (for example `examples/0.9.1-functions/`). `src/test/kotlin/DMLRegressionTest.kt` runs all of them as part of `./gradlew test`, so a change that breaks an older feature fails the build. To run only the cases:

```bash
./gradlew test --tests DMLRegressionTest
```

A case is a pair of files:

- `name.dml` and `name.out`: the program and the exact output of `dml -r dml name.dml`.
- `name.args` and `name.out`: other command-line arguments, where `{dir}` stands for the folder of the case (for example `-w json {dir}/data.dml`), and their exact output.

Files without a `.out` are support files such as imported files, `.env` files or conversion inputs. To add a case, write the `.dml` or `.args` file and an empty `.out`, record the real output and check it before committing:

```bash
./gradlew test --tests DMLRegressionTest -PrecordExamples
```

Every case can also be run by hand. Build the jar and run the main example of a feature:

```bash
./gradlew shadowJar
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-functions/functions.dml
```

Output:

```bash
name = Ala
message = Hello, Szymon
app = tree
```

---

## 📜 License

This project is licensed under the [Apache 2.0 License](LICENSE).

---

## 👤 Author

Developed by [Tree](https://github.com/tree-software-company)
