package de.v11.widget

import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Format {
    private val de = Locale.GERMANY

    fun preis(x: Double): String {
        val nf = NumberFormat.getNumberInstance(de)
        val stellen = when {
            x >= 100 -> 2
            x >= 1 -> 3
            else -> 5
        }
        nf.minimumFractionDigits = stellen
        nf.maximumFractionDigits = stellen
        return nf.format(x)
    }

    fun prozent(x: Double): String {
        val nf = NumberFormat.getNumberInstance(de)
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2
        return (if (x > 0) "+" else "") + nf.format(x) + " %"
    }

    fun usdt(x: Double): String {
        val nf = NumberFormat.getNumberInstance(de)
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2
        return (if (x > 0) "+" else "") + nf.format(x) + " USDT"
    }

    /** Kurz fuer die schmale Widget-Zeile: USDT als $. */
    fun dollar(x: Double): String {
        val nf = NumberFormat.getNumberInstance(de)
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2
        return (if (x > 0) "+" else "") + nf.format(x) + " $"
    }

    /** Ganze Euro (fuer "Heute" im schmalen Kurs-Widget). */
    fun euroGanz(x: Double, vorzeichen: Boolean = false): String {
        val nf = NumberFormat.getNumberInstance(de)
        nf.maximumFractionDigits = 0
        val g = Math.round(x).toDouble()
        return (if (vorzeichen && g > 0) "+" else "") + nf.format(g) + " €"
    }

    fun r(x: Double): String {
        val nf = NumberFormat.getNumberInstance(de)
        nf.minimumFractionDigits = 1
        nf.maximumFractionDigits = 1
        return (if (x > 0) "+" else "") + nf.format(x) + " R"
    }

    fun euro(x: Double, vorzeichen: Boolean = false): String {
        val nf = NumberFormat.getNumberInstance(de)
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2
        return (if (vorzeichen && x > 0) "+" else "") + nf.format(x) + " €"
    }

    fun uhrzeit(ms: Long): String = if (ms <= 0) "--:--" else SimpleDateFormat("HH:mm", de).format(Date(ms))
}
