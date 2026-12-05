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

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == AKTUALISIEREN) {
            // Sofort selbst laden statt ueber WorkManager: Android schiebt Hintergrundarbeit oft um Minuten auf.
            val ctx = context.applicationContext
            val offen = goAsync()
            zeigeLaedt(ctx)
            Thread {
                try {
                    zeichnen(ctx, Daten.holen(ctx, schnell = true))
                } catch (e: Exception) {
                    Planer.sofort(ctx)
                } finally {
                    offen.finish()
                }
            }.start()
        }
    }

    companion object {
        const val AKTUALISIEREN = "de.v11.widget.AKTUALISIEREN"
        private const val GRUEN = "#26A69A"
        private const val ROT = "#F23645"
        private const val ORANGE = "#FF9800"
        private const val GRAU = "#9E9E9E"

        private fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, V11Widget::class.java))

        private fun klickAktualisieren(ctx: Context): PendingIntent {
            val i = Intent(ctx, V11Widget::class.java).setAction(AKTUALISIEREN)
            return PendingIntent.getBroadcast(ctx, 1, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun klickV11(ctx: Context): PendingIntent {
            val basis = Daten.prefs(ctx).getString("basis", "") ?: ""
            val i = if (basis.startsWith("https://")) {
                Intent(Intent.ACTION_VIEW, Uri.parse(basis))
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

        private fun zeigeLaedt(ctx: Context) {
            val v = jeGroesse(ctx) { layout ->
                RemoteViews(ctx.packageName, layout).also { it.setTextViewText(R.id.zeit, "lädt …") }
            }
            try {
                AppWidgetManager.getInstance(ctx).partiallyUpdateAppWidget(ids(ctx), v)
            } catch (e: Exception) {
                // nur Anzeige "laedt", darf nie das Aktualisieren verhindern
            }
        }

        fun zeichnen(ctx: Context, a: Anzeige) {
            val v = jeGroesse(ctx) { layout -> baue(ctx, a, layout) }
            AppWidgetManager.getInstance(ctx).updateAppWidget(ComponentName(ctx, V11Widget::class.java), v)
        }

        private fun baue(ctx: Context, a: Anzeige, layout: Int): RemoteViews {
            val v = RemoteViews(ctx.packageName, layout)
            v.setTextViewText(R.id.symbol, a.symbol)
            v.setTextViewText(R.id.zeit, Format.uhrzeit(a.kursZeit))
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
                a.v11 == null -> { zeile = "V11 ● nicht erreichbar"; farbe = ROT }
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
            v.setTextViewText(R.id.v11_offen, a.v11?.offenText ?: "")
            v.setTextColor(R.id.v11punkt, Color.parseColor(if (a.v11Eingerichtet) farbe else "#616161"))

            v.setOnClickPendingIntent(R.id.wurzel, klickAktualisieren(ctx))
            v.setOnClickPendingIntent(R.id.kursbereich, klickAktualisieren(ctx))
            v.setOnClickPendingIntent(R.id.v11bereich, klickV11(ctx))
            v.setOnClickPendingIntent(R.id.v11punkt, klickV11(ctx))
            return v
        }
    }
}
