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

            val zeile: String
            val farbe: String
            when {
                !a.v11Eingerichtet -> { zeile = "V11: tippen zum Einrichten"; farbe = GRAU }
                a.v11 == null -> {
                    zeile = "V11 ● " + (a.v11Fehler ?: "nicht erreichbar")
                    farbe = if (a.v11Fehler?.startsWith("gesperrt") == true) ORANGE else ROT
                }
                else -> {
                    val s = requireNotNull(a.v11)
                    val teile = mutableListOf<String>()
                    teile.add(
                        when (s.modus) {
                            "LIVE" -> "V11 ● läuft"
                            "PAUSE" -> "V11 ● Pause" + (if (s.grund.isNullOrBlank()) "" else " (" + s.grund.take(24) + ")")
                            else -> "V11 ● " + s.modus.lowercase()
                        }
                    )
                    teile.add(if (s.offen == 0) "nichts offen" else "${s.offen} offen")
                    val heute = mutableListOf<String>()
                    if (a.betraegeZeigen && s.heuteUsdt != null) heute.add(Format.usdt(s.heuteUsdt))
                    if (s.heuteR != null) heute.add(Format.r(s.heuteR))
                    if (heute.isNotEmpty()) teile.add("heute " + heute.joinToString(" / "))
                    zeile = teile.joinToString(" · ")
                    farbe = when (s.modus) {
                        "LIVE" -> GRUEN
                        "PAUSE" -> ORANGE
                        else -> ROT
                    }
                }
            }
            v.setTextViewText(R.id.v11, zeile)
            v.setTextColor(R.id.v11, Color.parseColor(farbe))
            val offenText = a.v11?.offenText ?: ""
            v.setTextViewText(R.id.v11_offen, offenText)
            v.setViewVisibility(R.id.v11_offen, if (offenText.isBlank()) View.GONE else View.VISIBLE)

            // Vermoegen (nur grosse Fassung, nur wenn schon einmal gerechnet): letzter Stand aus dem Speicher.
            val vm = try { Vermoegen.ausSpeicher(ctx) } catch (e: Exception) { null }
            val zeigen = layout == R.layout.widget && vm?.summe != null
            v.setViewVisibility(R.id.vbereich, if (zeigen) View.VISIBLE else View.GONE)
            if (zeigen && vm != null && vm.summe != null) {
                v.setTextViewText(R.id.kvsumme, Format.euro(vm.summe))
                val h = vm.heuteEur ?: 0.0
                val pfeil = if (h > 0) "↗ " else if (h < 0) "↘ " else ""
                v.setTextViewText(R.id.kvheute, "Heute " + pfeil + Format.prozent(vm.heuteProzent ?: 0.0) + "  " + Format.euro(h, vorzeichen = true))
                v.setTextColor(R.id.kvheute, Color.parseColor(if (h > 0) GRUEN else if (h < 0) ROT else GRAU))
                val fuss = mutableListOf<String>()
                if (vm.zeit > 0 && Format.uhrzeit(vm.zeit) != Format.uhrzeit(a.kursZeit)) fuss.add(Format.uhrzeit(vm.zeit))
                if (vm.gesamt > 0 && vm.live < vm.gesamt) fuss.add("live ${vm.live}/${vm.gesamt}")
                v.setTextViewText(R.id.kvfuss, fuss.joinToString(" · "))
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
