package de.v11.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews

/** Zweites Widget der App: Gesamtvermoegen live (Bestand der Vermoegensseite, Kurse von Yahoo und Binance). */
class VermoegenWidget : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        Planer.regelmaessig(context)
        Planer.sofort(context)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        zeichnen(context, Vermoegen.ausSpeicher(context))
        Planer.regelmaessig(context)
        Planer.sofort(context)
    }

    companion object {
        private const val GRUEN = "#26A69A"
        private const val ROT = "#F23645"
        private const val ORANGE = "#FF9800"
        private const val GRAU = "#9E9E9E"

        fun vorhanden(ctx: Context): Boolean =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, VermoegenWidget::class.java)).isNotEmpty()

        private fun klickAktualisieren(ctx: Context): PendingIntent {
            val i = Intent(ctx, AktualisierenActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            return PendingIntent.getActivity(ctx, 11, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun klickEinstellungen(ctx: Context): PendingIntent {
            val i = Intent(ctx, EinstellungenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(ctx, 12, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        fun zeichnen(ctx: Context, a: VermoegenAnzeige, laedt: Boolean = false) {
            val v = RemoteViews(ctx.packageName, R.layout.widget_vermoegen)
            when {
                laedt -> {
                    v.setTextViewText(R.id.vzeit, "lädt …"); v.setTextColor(R.id.vzeit, Color.parseColor(GRAU))
                }
                a.fehler != null -> {
                    v.setTextViewText(R.id.vzeit, Format.uhrzeit(a.zeit) + " ⚠"); v.setTextColor(R.id.vzeit, Color.parseColor(ORANGE))
                }
                else -> {
                    v.setTextViewText(R.id.vzeit, Format.uhrzeit(a.zeit)); v.setTextColor(R.id.vzeit, Color.parseColor(GRAU))
                }
            }
            val verborgen = Daten.verborgen(ctx)
            if (a.summe == null) {
                v.setTextViewText(R.id.vsumme, "–")
                v.setTextViewText(R.id.vheute, if (a.eingerichtet) (a.fehler ?: "noch kein Bestand") else "tippen zum Einrichten")
                v.setTextColor(R.id.vheute, Color.parseColor(GRAU))
                v.setTextViewText(R.id.vfuss, "")
                v.setOnClickPendingIntent(R.id.vwurzel, if (a.eingerichtet) klickAktualisieren(ctx) else klickEinstellungen(ctx))
            } else {
                v.setTextViewText(R.id.vsumme, if (verborgen) V11Widget.VERBORGEN else Format.euro(a.summe))
                val h = a.heuteEur ?: 0.0
                val pfeil = if (h > 0) "↗ " else if (h < 0) "↘ " else ""
                v.setTextViewText(
                    R.id.vheute,
                    pfeil + Format.prozent(a.heuteProzent ?: 0.0) + (if (verborgen) "" else "   " + Format.euro(h, vorzeichen = true)),
                )
                v.setTextColor(R.id.vheute, Color.parseColor(if (h > 0) GRUEN else if (h < 0) ROT else GRAU))
                val fuss = mutableListOf<String>()
                if (a.ausfall > 0) fuss.add("⚠ ${a.ausfall} ohne Kurs")
                a.kurseStand?.let { if (it.length >= 10) fuss.add("Bestand " + it.substring(8, 10) + "." + it.substring(5, 7) + ".") }
                a.fehler?.let { fuss.add(it) }
                if (verborgen) fuss.add("ausgeblendet")
                val bis = Daten.sichtbarBis(ctx)
                if (!verborgen && bis > 0) fuss.add("sichtbar bis " + Format.uhrzeit(bis))
                v.setTextViewText(R.id.vfuss, fuss.joinToString(" · "))
                v.setOnClickPendingIntent(R.id.vwurzel, klickAktualisieren(ctx))
                v.setOnClickPendingIntent(R.id.vsumme, V11Widget.klickVerbergen(ctx))
            }
            v.setOnClickPendingIntent(R.id.vtitel, klickEinstellungen(ctx))
            AppWidgetManager.getInstance(ctx).updateAppWidget(ComponentName(ctx, VermoegenWidget::class.java), v)
        }
    }
}
