# How to test: for loops (0.9.1)

Run every command from the repository root.

## 1. Build the jar

```bash
./gradlew shadowJar
```

## 2. Run the main example

```bash
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/for.dml
```

Result:

```
names = [Ala, Ola, Ela]
greeting = Hello, Ela
```

The block runs once for every name. `greeting` is declared in the scope around the loop, so it stays visible after it with the value of the last run. The loop variable `name` exists only inside the loop and is not printed.

## 3. See the other behaviours

| Command | Result |
| --- | --- |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/map.dml` | `web -> 80`, `api -> 8080`, then `total = 8160`: a map gives entries with `entry.key` and `entry.value`, in the order of the map |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/accumulate.dml` | `count = 3`, `joined = Ala, Ola, Ela`: declaring a variable again from its own value collects results |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/list-of-maps.dml` | `admins = Ala`: a list of maps works with field access and `if` inside the loop |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/loop-variable.dml` | `name = before`, `last = y`, `seen = visible`, `lastItem = 2`, `after = before`: the loop variable gives back the earlier value of `name`, the `private` `token` stays hidden and `item` is not printed |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/nested.dml` | `deployments = 2`, `lastProd = prod-us`: a `for` inside a `for`, with an `if` in the inner block |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/in-function.dml` | `label = top`, `found = tree`, `missing = none`, `size = 4`: `return` inside a loop ends the function and the variables of the block stay local to the function |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/snapshot.dml` | `items = [1, 2, 3, 4, 5, 6]`, `runs = 3`: the collection is computed once, so declaring `items` again in the block does not add runs |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/empty.dml` | `nothing = []`, `none = {}`, `status = done`: an empty list or map runs the block zero times, so the `import` of a missing file is never executed |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/print.dml` | `ping a.tree`, `ping b.tree`, then `hosts = [a.tree, b.tree]`: `print` runs on every run |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/import-in-loop.dml` | `rounds = [1, 2, 3]`, `fromLib = loaded`: the file imported in the loop is read once |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/modes.dml --mode prod` | `regions = [eu, us]`, `lastRegion = us`: a loop works inside a `mode` block |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/modes.dml` | `regions = [eu, us]` only: without `--mode` the block and its loop do not run |
| `java -jar build/libs/DML-all.jar -w json examples/0.9.1-for/for.dml` | `"names": ["Ala", "Ola", "Ela"]` and `"greeting": "Hello, Ela"`: the loop variable is not exported |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/not-a-collection.dml` | `Error: for can loop only over a list or a map, got String` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/undefined-collection.dml` | `Error: for can loop only over a list or a map, got null`: an undefined variable without `default` is not an empty list |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/type-mismatch.dml` | `Error: Type mismatch: variable 'age' declared as 'number' but assigned value of type String`: the loop variable has no type, the declaration checks it |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/return-outside.dml` | `Error: return is allowed only inside a function`: a loop at the top level is not a function |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/import-in-for-in-function.dml` | `Error: Function 'f' cannot contain an import statement`: the ban also covers loops inside a function |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/function-in-loop.dml` | `Error: Function 'f' is already declared`: a function declared in a block that runs twice is declared twice |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/too-deep.dml` | `Error: for loops can be nested at most 100 levels deep` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-for/iteration-limit.dml` | `Error: Maximum number of 1000000 loop iterations per run exceeded`: four nested loops over 32 numbers stop at the limit instead of running on |

Run every case of this folder and compare each result with the `.out` file of the same name:

```bash
for f in examples/0.9.1-for/*.dml; do [ -f "${f%.dml}.out" ] || continue; echo "== $f"; java -jar build/libs/DML-all.jar -r dml "$f"; done
```

Cases with a `.args` file take the arguments from that file, with `{dir}` replaced by `examples/0.9.1-for`. `loop-lib.dml` has no `.out`: it is the file imported by `import-in-loop.dml` and `import-in-for-in-function.dml`.

## 4. Check everything automatically

```bash
./gradlew test
```

Result: `BUILD SUCCESSFUL`. Every case in this folder is compared with its `.out` file, and `src/test/kotlin/DMLForSecurityTest.kt` checks the limit of loop runs (also for exponential nesting and for several loops in one run), the nesting limit and very deep nesting, the ban on `function`, `import` and `default` inside loops of a function, the sandbox for `import` and `loadEnv` inside loops, empty loops, error messages without secret values, the call and recursion limits inside loops, the restored loop variable (also after an error and for `private` variables), the collection computed once, the order of map entries, loops in `mode` blocks and the reserved words `for` and `in`.
