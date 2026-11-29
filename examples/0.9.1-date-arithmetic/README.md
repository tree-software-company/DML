# How to test: date arithmetic (0.9.1)

Run every command from the repository root.

## 1. Build the jar

```bash
./gradlew shadowJar
```

## 2. Run the main example

```bash
java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/date-arithmetic.dml
```

Result:

```
start = 2024-01-01
nextWeek = 2024-01-08
lastWeek = 2023-12-25
nextMonth = 2024-02-01
nextYear = 2025-01-01
sameAsNextWeek = 2024-01-08
meeting = 2024-01-01T09:00
later = 2024-01-01T10:30
earlier = 2024-01-01T07:00
tomorrow = 2024-01-02T09:00
opening = 08:00
closing = 18:00
lastCall = 17:59:30
days = 7
length = PT1H30M
```

A `date` takes `7d`, `1w`, `1mo` and `1y`, a `datetime` takes every unit and a `time` takes `h`, `m` and `s`. The offset can come first (`7d + start`). `date - date` gives a number of days and `datetime - datetime` a duration. `start` is declared from a string, and the ISO string works as a date in the arithmetic.

## 3. See the other behaviours

| Command | Result |
| --- | --- |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/now-day.dml` | `gap = 7`, `later = true`: the example `date today = now("day"); date nextWeek = today + 7d;` works on the real current date (kept `private` so the output does not depend on the day) |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/now-precision.dml` | `yearFirst`, `monthFirst`, `hourFirst`, `minuteFirst` and `dayHasNoTime` all `true`: `now("year")`, `now("month")`, `now("day")`, `now("hour")`, `now("minute")` and `now("second")` come in the right order, and `now("day")` is a date, because `day + 1d - day` is the number `1` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/month-end.dml` | `endOfFebruary = 2024-02-29`, `nextYear = 2025-02-28`, `previousMonth = 2024-02-29`: a missing day becomes the last day of the month |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/across-midnight.dml` | `early = 01:00`, `beforeMidnight = 23:45`, `newYear = 2025-01-01T00:30`: a time goes round midnight and a datetime moves to the next day and year |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/date-difference.dml` | `forward = 60`, `backward = -60`, `worked = PT3H30M`, `negative = PT-3H-30M`, `overtime = true`, `shift = PT8H45M`: differences can be negative and a duration compares with `3h` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/string-concat.dml` | `label = Due: 2024-01-15`, `every = Every P7D`, `week = P14D`, `minutes = PT1H30M`: text that is not a date is still joined with `+`, and an offset on its own prints in ISO 8601 form |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/existing-duration.dml` | `end = 2024-01-01T11:30`, `before = 2024-01-01T08:30`: a `duration` declared as `1:30:00` works as an offset |
| `java -jar build/libs/DML-all.jar -w json examples/0.9.1-date-arithmetic/date-arithmetic.dml` | `"nextWeek": "2024-01-08"`, `"days": 7`, `"length": "PT1H30M"`: dates are exported as ISO strings and the number of days as a number |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/hours-on-date.dml` | `Error: Cannot add hours, minutes or seconds to a date: use a datetime` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/days-on-time.dml` | `Error: Cannot subtract days, weeks, months or years from a time: use a datetime` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/mixed-difference.dml` | `Error: Cannot subtract date from datetime: both sides must be the same type` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/not-a-date.dml` | `Error: Cannot subtract duration from string`: the message names the types, not the value |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/offset-minus-date.dml` | `Error: Cannot subtract date from duration` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/number-without-unit.dml` | `Error: Cannot add number to date: write the number with a unit, for example 7d` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/out-of-range.dml` | `Error: Date is out of range`: `2024-01-01 + 999999999y` is past the last year a date can have |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/offset-too-large.dml` | `Error: Date offset is too large: the amount can be at most 999999999` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.9.1-date-arithmetic/invalid-precision.dml` | `Error: Invalid argument in now(). Use an offset such as now("+1d") or a precision: year, month, day, hour, minute, second` |
| `java -jar build/libs/DML-all.jar -r dml examples/0.4.2-dates/invalid-offset.dml` | the same message for `now("+1y")`: offsets inside `now()` still take only `d`, `h` and `m`, so use `now() + 1y` |

Run every case of this folder and compare each result with the `.out` file of the same name:

```bash
for f in examples/0.9.1-date-arithmetic/*.dml; do [ -f "${f%.dml}.out" ] || continue; echo "== $f"; java -jar build/libs/DML-all.jar -r dml "$f"; done
```

`to-json.args` holds the arguments of the `-w json` case, with `{dir}` replaced by `examples/0.9.1-date-arithmetic`.

## 4. Check everything automatically

```bash
./gradlew test
```

Result: `BUILD SUCCESSFUL`. Every case in this folder is compared with its `.out` file. `src/test/kotlin/DMLNowPrecisionTest.kt` runs `now()` on a fixed clock (2024-02-29T13:45:30.123) and checks the exact value of every precision and offset, for example `now("month") + 1mo - 1d` = `2024-02-29`. `src/test/kotlin/DMLDateSecurityTest.kt` checks that huge offsets, week overflow, results out of range and day differences too large for a number stop with a clear error and do not hang, that error messages contain no value from a `.env` file or from the program, and that very long strings are not parsed as dates.
