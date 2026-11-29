package interpreter

import java.time.Clock
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Period
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.time.temporal.Temporal
import java.time.temporal.TemporalAmount

object Dates {
    const val MAX_DATE_OFFSET_AMOUNT = 999_999_999L
    const val MAX_DATE_TEXT_LENGTH = 64

    private const val OUT_OF_RANGE = "Date is out of range"
    private const val OFFSET_TOO_LARGE = "Date offset is too large"
    private const val INVALID_NOW_ARGUMENT =
        "Invalid argument in now(). Use an offset such as now(\"+1d\") or a precision: year, month, day, hour, minute, second"

    private val OFFSET_PATTERN = Regex("([0-9]+)(mo|y|w|d|h|m|s)")
    private val NOW_OFFSET_PATTERN = Regex("([+-])([0-9]+)([dhm])")

    private val isoParsers: List<(String) -> Temporal> = listOf(
        { LocalDate.parse(it) },
        { LocalDateTime.parse(it) },
        { LocalTime.parse(it) }
    )

    private enum class Operation(val verb: String, val preposition: String) {
        ADD("add", "to"),
        SUBTRACT("subtract", "from")
    }

    fun parseOffset(text: String): TemporalAmount {
        val match = OFFSET_PATTERN.matchEntire(text) ?: throw RuntimeException("Invalid date offset")
        val (digits, unit) = match.destructured
        return offsetOf(boundedAmount(digits), unit)
    }

    fun now(clock: Clock, argument: String?): Temporal {
        val moment = LocalDateTime.now(clock)
        return when (argument) {
            null -> moment
            "year" -> moment.toLocalDate().withDayOfYear(1)
            "month" -> moment.toLocalDate().withDayOfMonth(1)
            "day" -> moment.toLocalDate()
            "hour" -> moment.truncatedTo(ChronoUnit.HOURS)
            "minute" -> moment.truncatedTo(ChronoUnit.MINUTES)
            "second" -> moment.truncatedTo(ChronoUnit.SECONDS)
            else -> shiftedNow(moment, argument)
        }
    }

    fun involves(left: Any?, right: Any?): Boolean = isDateValue(left) || isDateValue(right)

    fun handlesAddition(left: Any?, right: Any?): Boolean =
        involves(left, right) && listOf(left, right).none { it is String && parseIsoOrNull(it) == null }

    fun handlesSubtraction(left: Any?, right: Any?): Boolean =
        involves(left, right) || listOf(left, right).all { it is String && parseIsoOrNull(it) != null }

    fun add(left: Any?, right: Any?): Any {
        val leftDate = toDate(left)
        val rightDate = toDate(right)
        return when {
            leftDate != null && right is TemporalAmount -> shift(leftDate, right, Operation.ADD)
            left is TemporalAmount && rightDate != null -> shift(rightDate, left, Operation.ADD)
            else -> throw RuntimeException("Cannot add ${typeName(right)} to ${typeName(left)}${unitHint(left, right)}")
        }
    }

    fun subtract(left: Any?, right: Any?): Any {
        val leftDate = toDate(left)
        val rightDate = toDate(right)
        return when {
            leftDate != null && right is TemporalAmount -> shift(leftDate, right, Operation.SUBTRACT)
            leftDate != null && rightDate != null -> difference(leftDate, rightDate)
            else -> throw RuntimeException(
                "Cannot subtract ${typeName(right)} from ${typeName(left)}${unitHint(left, right)}"
            )
        }
    }

    fun parseIsoOrNull(text: String): Temporal? {
        if (text.length > MAX_DATE_TEXT_LENGTH) {
            return null
        }
        return isoParsers.firstNotNullOfOrNull { parse ->
            try {
                parse(text)
            } catch (e: DateTimeParseException) {
                null
            }
        }
    }

    fun typeName(value: Any?): String =
        when (toDate(value) ?: value) {
            null -> "null"
            is LocalDate -> "date"
            is LocalDateTime -> "datetime"
            is LocalTime -> "time"
            is Period, is Duration -> "duration"
            is String -> "string"
            is Number -> "number"
            is Boolean -> "boolean"
            is List<*> -> "list"
            is Map<*, *> -> "map"
            else -> "value"
        }

    private fun isDateValue(value: Any?): Boolean =
        value is LocalDate || value is LocalDateTime || value is LocalTime || value is TemporalAmount

    private fun toDate(value: Any?): Temporal? =
        when (value) {
            is LocalDate, is LocalDateTime, is LocalTime -> value as Temporal
            is String -> parseIsoOrNull(value)
            else -> null
        }

    private fun unitHint(left: Any?, right: Any?): String =
        if (left is Number || right is Number) ": write the number with a unit, for example 7d" else ""

    private fun boundedAmount(digits: String): Long =
        digits.toLongOrNull()?.takeIf { it <= MAX_DATE_OFFSET_AMOUNT }
            ?: throw RuntimeException("$OFFSET_TOO_LARGE: the amount can be at most $MAX_DATE_OFFSET_AMOUNT")

    private fun offsetOf(amount: Long, unit: String): TemporalAmount =
        try {
            when (unit) {
                "y" -> Period.ofYears(amount.toInt())
                "mo" -> Period.ofMonths(amount.toInt())
                "w" -> Period.ofWeeks(amount.toInt())
                "d" -> Period.ofDays(amount.toInt())
                "h" -> Duration.ofHours(amount)
                "m" -> Duration.ofMinutes(amount)
                else -> Duration.ofSeconds(amount)
            }
        } catch (e: ArithmeticException) {
            throw RuntimeException(OFFSET_TOO_LARGE)
        }

    private fun shiftedNow(moment: LocalDateTime, argument: String): Temporal {
        val match = NOW_OFFSET_PATTERN.matchEntire(argument) ?: throw RuntimeException(INVALID_NOW_ARGUMENT)
        val (sign, digits, unit) = match.destructured
        val operation = if (sign == "-") Operation.SUBTRACT else Operation.ADD
        return shift(moment, offsetOf(boundedAmount(digits), unit), operation)
    }

    private fun shift(base: Temporal, amount: TemporalAmount, operation: Operation): Temporal {
        if (base is LocalDate && amount is Duration) {
            throw RuntimeException(
                "Cannot ${operation.verb} hours, minutes or seconds ${operation.preposition} a date: use a datetime"
            )
        }
        if (base is LocalTime && amount is Period) {
            throw RuntimeException(
                "Cannot ${operation.verb} days, weeks, months or years ${operation.preposition} a time: use a datetime"
            )
        }
        return withinRange {
            when (operation) {
                Operation.ADD -> base.plus(amount)
                Operation.SUBTRACT -> base.minus(amount)
            }
        }
    }

    private fun difference(left: Temporal, right: Temporal): Any =
        when {
            left is LocalDate && right is LocalDate -> withinRange { Math.toIntExact(ChronoUnit.DAYS.between(right, left)) }
            left is LocalDateTime && right is LocalDateTime -> Duration.between(right, left)
            left is LocalTime && right is LocalTime -> Duration.between(right, left)
            else -> throw RuntimeException(
                "Cannot subtract ${typeName(right)} from ${typeName(left)}: both sides must be the same type"
            )
        }

    private inline fun <T> withinRange(block: () -> T): T =
        try {
            block()
        } catch (e: DateTimeException) {
            throw RuntimeException(OUT_OF_RANGE)
        } catch (e: ArithmeticException) {
            throw RuntimeException(OUT_OF_RANGE)
        }
}
