package de.v11.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews

class V11Widget : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        Planer.regelmaessig(context)
        Planer.sofort(context)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        Planer.regelmaessig(context)
        Planer.sofort(context)
    }

    override fun onDisabled(context: Context) {
        Planer.stoppen(context)
    }

    /** Die V11-Angaben auf drei kurzen Zeilen, damit in einem schmalen Widget nichts abgeschnitten wird. */
    data class V11Zeilen(val eins: String, val zwei: String, val drei: String, val farbe: String, val farbeZwei: String)

    companion object {
        private const val GRUEN = "#26A69A"
        private const val ROT = "#F23645"
        private const val ORANGE = "#FF9800"
        private const val GRAU = "#9E9E9E"

        /** Tippen startet eine unsichtbare Aktivitaet, die sofort neu laedt. Aktivitaeten laesst Android immer sofort laufen. */
        private fun klickAktualisieren(ctx: Context): PendingIntent {
            val i = Intent(ctx, AktualisierenActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            return PendingIntent.getActivity(ctx, 1, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun klickV11(ctx: Context): PendingIntent {
            val dashboard = Daten.dashboard(Daten.prefs(ctx).getString("basis", "") ?: "")
            val i = if (dashboard != null) {
                Intent(Intent.ACTION_VIEW, Uri.parse(dashboard))
            } else {
                Intent(ctx, EinstellungenActivity::class.java)
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(ctx, 2, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        /** Ab Android 12 waehlt der Startbildschirm selbst: klein bis knapp 150 dp Hoehe, sonst gross. */
        private fun jeGroesse(ctx: Context, baue: (Int) -> RemoteViews): RemoteViews =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                RemoteViews(mapOf(SizeF(100f, 50f) to baue(R.layout.widget_klein), SizeF(100f, 150f) to baue(R.layout.widget)))
            } else {
                baue(R.layout.widget)
            }

        /**
         * Offene Positionen kurz, nie abgeschnitten:
         * 1. alle einzeln ("BTC L +0,4 · ETH S -0,2"), wenn das in eine Zeile passt;
         * 2. sonst die Summe der offenen R, wenn jede Position ein R hat;
         * 3. sonst nach Seiten ("L: BTC SOL · S: ETH");
         * 4. passt auch das nicht, keine dritte Zeile (die Zahl steht schon in Zeile 1).
         */
        fun offenZeile(s: V11Stand): String {
            if (s.offenKurz.isEmpty()) return ""
            val voll = s.offenKurz.joinToString(" · ")
            if (voll.length <= MAX_ZEICHEN) return voll
            s.offenR?.let { return "offen zusammen " + Format.r(it) }
            val gruppen = s.offenSeiten.groupBy({ it.second }, { it.first })
            val seiten = listOf("L", "S").mapNotNull { k -> gruppen[k]?.let { "$k: " + it.joinToString(" ") } } +
                gruppen.filterKeys { it != "L" && it != "S" }.map { (k, v) -> "$k: " + v.joinToString(" ") }
            val kurz = seiten.joinToString(" · ")
            return if (kurz.length <= MAX_ZEICHEN) kurz else ""
        }

        /** So viele Zeichen passen bei 7 sp sicher in ein 2 Spalten breites Widget (etwa 110 dp Text). */
        private const val MAX_ZEICHEN = 30

        fun v11Zeilen(a: Anzeige): V11Zeilen {
            if (!a.v11Eingerichtet) return V11Zeilen("V11", "tippen zum Einrichten", "", GRAU, GRAU)
            val s = a.v11
            if (s == null) {
                val t = a.v11Fehler ?: "nicht erreichbar"
                val (kurz, was) = when {
                    t == "Schlüssel falsch" -> "Schlüssel falsch" to "in der App neu eintippen"
                    t == "Zugang am Server noch nicht frei" -> "kein Zugang" to "am Server noch nicht frei"
                    t.startsWith("gesperrt bis") -> "gesperrt" to t.removePrefix("gesperrt").trim()
                    t == "Bot antwortet nicht" -> "keine Antwort" to "Bot antwortet nicht"
                    t == "nicht erreichbar" -> "nicht erreichbar" to ""
                    else -> "Fehler" to t
                }
                val f = if (t.startsWith("gesperrt")) ORANGE else ROT
                return V11Zeilen("V11 ● $kurz", was, "", f, f)
            }
            val zustand = when (s.modus) {
                "LIVE" -> "läuft"
                "PAUSE" -> "Pause"
                else -> s.modus.lowercase()
            }
            val eins = "V11 ● $zustand · " + (if (s.offen == 0) "nichts offen" else "${s.offen} offen")
            val heute = mutableListOf<String>()
            if (a.betraegeZeigen && s.heuteUsdt != null) heute.add(Format.dollar(s.heuteUsdt))
            if (s.heuteR != null) heute.add(Format.r(s.heuteR))
            val zwei = if (heute.isEmpty()) "" else "heute " + heute.joinToString(" · ")
            val wert = s.heuteR ?: s.heuteUsdt ?: 0.0
            val farbeZwei = if (wert > 0) GRUEN else if (wert < 0) ROT else GRAU
            val drei = if (s.modus == "PAUSE" && !s.grund.isNullOrBlank()) "Grund: " + s.grund.take(28) else offenZeile(s)
            val farbe = when (s.modus) {
                "LIVE" -> GRUEN
                "PAUSE" -> ORANGE
                else -> ROT
            }
            return V11Zeilen(eins, zwei, drei, farbe, farbeZwei)
        }

        fun zeichnen(ctx: Context, a: Anzeige, laedt: Boolean = false) {
            val v = jeGroesse(ctx) { layout -> baue(ctx, a, layout, laedt) }
            AppWidgetManager.getInstance(ctx).updateAppWidget(ComponentName(ctx, V11Widget::class.java), v)
        }

        private fun baue(ctx: Context, a: Anzeige, layout: Int, laedt: Boolean): RemoteViews {
            val v = RemoteViews(ctx.packageName, layout)
            v.setTextViewText(R.id.symbol, a.symbol)
            when {
                laedt -> {
                    v.setTextViewText(R.id.zeit, "lädt …")
                    v.setTextColor(R.id.zeit, Color.parseColor(GRAU))
                }
                a.kursFehler != null -> {
                    v.setTextViewText(R.id.zeit, Format.uhrzeit(a.kursZeit) + " ⚠")
                    v.setTextColor(R.id.zeit, Color.parseColor(ORANGE))
                }
                else -> {
                    v.setTextViewText(R.id.zeit, Format.uhrzeit(a.kursZeit))
                    v.setTextColor(R.id.zeit, Color.parseColor(GRAU))
                }
            }
            if (a.kurs != null) {
                v.setTextViewText(R.id.preis, Format.preis(a.kurs.preis))
                v.setTextViewText(R.id.prozent, Format.prozent(a.kurs.tag))
                v.setTextColor(R.id.prozent, Color.parseColor(if (a.kurs.tag >= 0) GRUEN else ROT))
                v.setTextViewText(R.id.prozent24, "24h " + Format.prozent(a.kurs.prozent24))
            } else {
                v.setTextViewText(R.id.preis, "–")
                v.setTextViewText(R.id.prozent, "kein Kurs")
                v.setTextColor(R.id.prozent, Color.parseColor(GRAU))
                v.setTextViewText(R.id.prozent24, "")
            }

            val z = v11Zeilen(a)
            v.setTextViewText(R.id.v11, z.eins)
            v.setTextColor(R.id.v11, Color.parseColor(z.farbe))
            v.setTextViewText(R.id.v11_heute, z.zwei)
            v.setTextColor(R.id.v11_heute, Color.parseColor(z.farbeZwei))
            v.setViewVisibility(R.id.v11_heute, if (z.zwei.isBlank()) View.GONE else View.VISIBLE)
            v.setTextViewText(R.id.v11_offen, z.drei)
            v.setViewVisibility(R.id.v11_offen, if (z.drei.isBlank()) View.GONE else View.VISIBLE)
            val farbe = z.farbe

            // Vermoegen (nur grosse Fassung, nur wenn schon einmal gerechnet): letzter Stand aus dem Speicher.
            val vm = try { Vermoegen.ausSpeicher(ctx) } catch (e: Exception) { null }
            val zeigen = layout == R.layout.widget && vm?.summe != null
            v.setViewVisibility(R.id.vbereich, if (zeigen) View.VISIBLE else View.GONE)
            if (zeigen && vm != null && vm.summe != null) {
                v.setTextViewText(R.id.kvsumme, Format.euro(vm.summe))
                val h = vm.heuteEur ?: 0.0
                val pfeil = if (h > 0) "↗ " else if (h < 0) "↘ " else ""
                v.setTextViewText(R.id.kvheute, "Heute " + pfeil + Format.prozent(vm.heuteProzent ?: 0.0) + " · " + Format.euroGanz(h, vorzeichen = true))
                v.setTextColor(R.id.kvheute, Color.parseColor(if (h > 0) GRUEN else if (h < 0) ROT else GRAU))
                // Fusszeile nur bei Abweichungen: eigene Uhrzeit, wenn das Vermoegen aelter ist als der Kurs,
                // und "⚠ n ohne Kurs", wenn Werte, die sonst live sind, diesmal keinen Kurs bekamen.
                val fuss = mutableListOf<String>()
                if (vm.zeit > 0 && Format.uhrzeit(vm.zeit) != Format.uhrzeit(a.kursZeit)) fuss.add(Format.uhrzeit(vm.zeit))
                if (vm.ausfall > 0) fuss.add("⚠ ${vm.ausfall} ohne Kurs")
                v.setTextViewText(R.id.kvfuss, fuss.joinToString(" · "))
                v.setTextColor(R.id.kvfuss, Color.parseColor(if (vm.ausfall > 0) ORANGE else "#757575"))
            }
            v.setTextColor(R.id.v11punkt, Color.parseColor(if (a.v11Eingerichtet) farbe else "#616161"))

            v.setOnClickPendingIntent(R.id.wurzel, klickAktualisieren(ctx))
            v.setOnClickPendingIntent(R.id.kursbereich, klickAktualisieren(ctx))
            v.setOnClickPendingIntent(R.id.v11bereich, klickV11(ctx))
            v.setOnClickPendingIntent(R.id.v11punkt, klickV11(ctx))
            return v
        }
    }
}
