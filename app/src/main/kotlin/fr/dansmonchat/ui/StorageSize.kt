package fr.dansmonchat.ui

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

internal enum class StorageUnit { Octets, Kilo, Mega, Giga }
internal data class StorageSize(val number: String, val unit: StorageUnit)

internal fun frenchStorageSize(bytes: Long): StorageSize {
    val (divisor, unit) = when {
        bytes >= 999_995_000L -> 1_000_000_000L to StorageUnit.Giga
        bytes >= 999_995L -> 1_000_000L to StorageUnit.Mega
        bytes >= 1_000L -> 1_000L to StorageUnit.Kilo
        else -> 1L to StorageUnit.Octets
    }
    val formatter = DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.FRANCE))
    return StorageSize(formatter.format(bytes.toDouble() / divisor), unit)
}
