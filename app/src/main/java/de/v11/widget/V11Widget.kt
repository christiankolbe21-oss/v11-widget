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
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.SizeF
import android.util.TypedValue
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
    data class V11Zeilen(
        val eins: String,
        val zwei: String,
        val drei: CharSequence,
        val farbe: String,
        val farbeZwei: String,
        val vier: CharSequence = "",
    )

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

        /** Platzhalter fuer ausgeblendete Betraege. */
        const val VERBORGEN = "••••••• €"

        /** Kurzer Wochentag (Mo … So) zu einer Zeit in Sekunden. */
        private fun wochentag(zeitS: Long): String {
            val c = java.util.Calendar.getInstance().apply { timeInMillis = zeitS * 1000 }
            return listOf("So", "Mo", "Di", "Mi", "Do", "Fr", "Sa")[c.get(java.util.Calendar.DAY_OF_WEEK) - 1]
        }

        /** Tippen auf das Vermoegen blendet die Betraege aus bzw. wieder ein (ohne Netz, sofort). */
        fun klickVerbergen(ctx: Context): PendingIntent {
            val i = Intent(ctx, VerbergenActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            return PendingIntent.getActivity(ctx, 3, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        /** Tippen auf den Kurs oeffnet die Chart-Seite des Dashboards; ohne eingerichtete Adresse wird neu geladen. */
        private fun klickChart(ctx: Context): PendingIntent {
            val chart = Daten.chart(Daten.prefs(ctx).getString("basis", "") ?: "") ?: return klickAktualisieren(ctx)
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(chart)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(ctx, 4, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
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

        /**
         * Ab Android 12 waehlt der Startbildschirm beim Groesser-/Kleinerziehen selbst die passende Fassung
         * (die groesste, die in das Widget passt; Groessen in dp):
         * klein unter 150 dp Hoehe, normal ab 150 dp, hoch ab 240 dp Hoehe (auch fuer gross),
         * breit ab 250 dp Breite und 110 dp Hoehe (etwa ab 4 Spalten).
         */
        private fun jeGroesse(ctx: Context, baue: (Int) -> RemoteViews): RemoteViews =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                RemoteViews(
                    mapOf(
                        SizeF(100f, 50f) to baue(R.layout.widget_klein),
                        SizeF(100f, 150f) to baue(R.layout.widget),
                        SizeF(250f, 110f) to baue(R.layout.widget_breit),
                        SizeF(100f, 240f) to baue(R.layout.widget_hoch),
                        SizeF(250f, 240f) to baue(R.layout.widget_hoch),
                    ),
                )
            } else {
                baue(R.layout.widget)
            }

        /**
         * Grosse Fassungen: jede offene Position in einer eigenen Zeile ("BTC  Short  H6  +0,8 R"), nach R absteigend (ab Fassung 23).
         * Sind es mehr als [max], steht in der letzten Zeile "+n weitere: …" mit der Summe ihrer R.
         */
        private fun positionsZeilen(ctx: Context, v: RemoteViews, liste: List<OffenPos>, max: Int, schrift: Float) {
            v.removeAllViews(R.id.v11liste)
            if (liste.isEmpty()) {
                v.setViewVisibility(R.id.v11liste, View.GONE)
                return
            }
            v.setViewVisibility(R.id.v11liste, View.VISIBLE)
            // Fassung 23 (Christian 09.12.: "Nach r"): beste Position oben, nach R absteigend;
            // ohne R ganz unten; bei gleichem R bleibt die Server-Reihenfolge (Coin A-Z)
            val sortiert = liste.sortedByDescending { it.r ?: Double.NEGATIVE_INFINITY }
            val zeigen = if (sortiert.size <= max) sortiert else sortiert.take(max - 1)
            fun zeile(coin: String, coinFarbe: String, seite: String, r: String, rFarbe: String, modul: String? = null): RemoteViews {
                val z = RemoteViews(ctx.packageName, R.layout.zeile_pos)
                z.setTextViewText(R.id.pcoin, coin)
                z.setTextColor(R.id.pcoin, Color.parseColor(coinFarbe))
                // Fassung 21: Modul (z. B. "H6"), nur wenn der Server es schickt; Fassung 22: steht hinter der Seite
                z.setTextViewText(R.id.pmodul, modul ?: "")
                z.setViewVisibility(R.id.pmodul, if (modul.isNullOrBlank()) View.GONE else View.VISIBLE)
                z.setTextViewTextSize(R.id.pmodul, TypedValue.COMPLEX_UNIT_SP, schrift - 1f)
                z.setTextViewText(R.id.pseite, seite)
                z.setTextViewText(R.id.pr, r)
                z.setTextColor(R.id.pr, Color.parseColor(rFarbe))
                z.setTextViewTextSize(R.id.pcoin, TypedValue.COMPLEX_UNIT_SP, schrift)
                z.setTextViewTextSize(R.id.pseite, TypedValue.COMPLEX_UNIT_SP, schrift - 1.5f)
                z.setTextViewTextSize(R.id.pr, TypedValue.COMPLEX_UNIT_SP, schrift)
                return z
            }
            for (p in zeigen) {
                v.addView(
                    R.id.v11liste,
                    zeile(p.coin, "#FFFFFF", seitenName(p.seite, true), p.r?.let { Format.r(it) } ?: "–", rFarbe(p.r) ?: GRAU, p.modul),
                )
            }
            if (sortiert.size > zeigen.size) {
                val rest = sortiert.drop(zeigen.size)
                val summe = if (rest.all { it.r != null }) rest.sumOf { it.r ?: 0.0 } else null
                v.addView(
                    R.id.v11liste,
                    zeile("+${rest.size}", GRAU, "weitere: " + rest.joinToString(" ") { it.coin }, summe?.let { Format.r(it) } ?: "", rFarbe(summe) ?: GRAU),
                )
            }
        }

        /** So viele Zeichen passen bei 7 sp sicher in ein 2 Spalten breites Widget (etwa 110 dp Text). */
        private const val MAX_ZEICHEN = 30

        private fun rFarbe(r: Double?): String? = when {
            r == null -> null
            r > 0 -> GRUEN
            r < 0 -> ROT
            else -> null
        }

        private fun anhaengen(sb: SpannableStringBuilder, text: String, farbe: String?) {
            val a = sb.length
            sb.append(text)
            if (farbe != null) sb.setSpan(ForegroundColorSpan(Color.parseColor(farbe)), a, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        private fun eintrag(p: OffenPos): String = p.coin + " " + p.seite + (p.r?.let { " " + Format.r(it).removeSuffix(" R") } ?: "")

        /** "Long"/"Short" ausgeschrieben, wenn Platz ist, sonst "L"/"S". */
        private fun seitenName(seite: String, lang: Boolean): String = if (!lang) seite else when (seite) {
            "L" -> "Long"
            "S" -> "Short"
            else -> seite
        }

        /** Eine Gruppe "Short BNB BTC ETH": die Coins grün/rot nach dem Vorzeichen ihres R (grau ohne R). */
        private fun gruppe(sb: SpannableStringBuilder, seite: String, liste: List<OffenPos>, lang: Boolean = true) {
            sb.append(seitenName(seite, lang))
            for (p in liste) {
                sb.append(" ")
                anhaengen(sb, p.coin, rFarbe(p.r))
            }
        }

        /**
         * Die offenen Positionen auf einer (notfalls zwei) Zeilen, nie abgeschnitten:
         * 1. passt es, jede Position mit R ("BTC L +1,2 · ETH S -0,3"), farbig nach Vorzeichen;
         * 2. sonst nach Seiten ("Long BTC SOL · Short ETH", bei wenig Platz "L …"/"S …"), jeder Coin grün/rot nach seinem R;
         * 3. ist auch das zu lang, Long auf der einen und Short auf der zweiten Zeile.
         * Die Summe der offenen R steht in Zeile 1.
         */
        fun offenZeilen(s: V11Stand): Pair<CharSequence, CharSequence> {
            val pos = s.offenListe
            if (pos.isEmpty()) return "" to ""
            val voll = pos.joinToString(" · ") { eintrag(it) }
            if (voll.length <= MAX_ZEICHEN) {
                val sb = SpannableStringBuilder()
                pos.forEachIndexed { i, p ->
                    if (i > 0) sb.append(" · ")
                    anhaengen(sb, eintrag(p), rFarbe(p.r))
                }
                return sb to ""
            }
            val gruppen = pos.groupBy { it.seite }
            val reihenfolge = listOf("L", "S").filter { gruppen.containsKey(it) } + gruppen.keys.filter { it != "L" && it != "S" }
            fun laenge(lang: Boolean) =
                reihenfolge.sumOf { k -> seitenName(k, lang).length + gruppen.getValue(k).sumOf { it.coin.length + 1 } } + 3 * (reihenfolge.size - 1)
            val lang = laenge(true) <= MAX_ZEICHEN
            if (lang || laenge(false) <= MAX_ZEICHEN || reihenfolge.size < 2) {
                val sb = SpannableStringBuilder()
                reihenfolge.forEachIndexed { i, k ->
                    if (i > 0) sb.append(" · ")
                    gruppe(sb, k, gruppen.getValue(k), lang)
                }
                return sb to ""
            }
            val eins = SpannableStringBuilder()
            gruppe(eins, reihenfolge[0], gruppen.getValue(reihenfolge[0]))
            val zwei = SpannableStringBuilder()
            reihenfolge.drop(1).forEachIndexed { i, k ->
                if (i > 0) zwei.append(" · ")
                gruppe(zwei, k, gruppen.getValue(k))
            }
            return eins to zwei
        }

        fun v11Zeilen(a: Anzeige, verborgen: Boolean = false): V11Zeilen {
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
            val eins = "V11 ● $zustand · " + (if (s.offen == 0) "nichts offen" else "${s.offen} offen") +
                (s.offenR?.let { " · " + Format.r(it) } ?: "")
            val heute = mutableListOf<String>()
            if (a.betraegeZeigen && !verborgen && s.heuteUsdt != null) heute.add(Format.dollar(s.heuteUsdt))
            if (s.heuteR != null) heute.add(Format.r(s.heuteR))
            val zwei = if (heute.isEmpty()) "" else "heute " + heute.joinToString(" · ")
            val wert = s.heuteR ?: s.heuteUsdt ?: 0.0
            val farbeZwei = if (wert > 0) GRUEN else if (wert < 0) ROT else GRAU
            val (o1, o2) = offenZeilen(s)
            val pause = s.modus == "PAUSE" && !s.grund.isNullOrBlank()
            // Bei Pause steht der Grund in Zeile 3, die offenen Positionen darunter.
            val drei: CharSequence = if (pause) "Grund: " + s.grund.orEmpty().take(28) else o1
            val vier: CharSequence = if (pause) o1 else o2
            val farbe = when (s.modus) {
                "LIVE" -> GRUEN
                "PAUSE" -> ORANGE
                else -> ROT
            }
            return V11Zeilen(eins, zwei, drei, farbe, farbeZwei, vier)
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

            val verborgen = Daten.verborgen(ctx)
            val z = v11Zeilen(a, verborgen)
            v.setTextViewText(R.id.v11, z.eins)
            v.setTextColor(R.id.v11, Color.parseColor(z.farbe))
            v.setTextViewText(R.id.v11_heute, z.zwei)
            v.setTextColor(R.id.v11_heute, Color.parseColor(z.farbeZwei))
            v.setViewVisibility(R.id.v11_heute, if (z.zwei.isBlank()) View.GONE else View.VISIBLE)
            val gross = layout == R.layout.widget_hoch || layout == R.layout.widget_breit
            if (gross) {
                // Grosse Fassungen: Zeile 3 nur fuer den Pausengrund, die Positionen stehen einzeln darunter.
                val s = if (a.v11Eingerichtet) a.v11 else null
                val grund = if (s != null && s.modus == "PAUSE" && !s.grund.isNullOrBlank()) "Grund: " + s.grund.orEmpty().take(60) else ""
                v.setTextViewText(R.id.v11_offen, grund)
                v.setViewVisibility(R.id.v11_offen, if (grund.isEmpty()) View.GONE else View.VISIBLE)
                v.setViewVisibility(R.id.v11_offen2, View.GONE)
                val hoch = layout == R.layout.widget_hoch
                positionsZeilen(ctx, v, s?.offenListe.orEmpty(), max = if (hoch) 6 else 5, schrift = if (hoch) 11f else 10.5f)
            } else {
                v.setTextViewText(R.id.v11_offen, z.drei)
                v.setViewVisibility(R.id.v11_offen, if (z.drei.isBlank()) View.GONE else View.VISIBLE)
                v.setTextViewText(R.id.v11_offen2, z.vier)
                v.setViewVisibility(R.id.v11_offen2, if (z.vier.isBlank()) View.GONE else View.VISIBLE)
            }
            val farbe = z.farbe

            // Vermoegen (alle Fassungen ausser klein, nur wenn schon einmal gerechnet): letzter Stand aus dem Speicher.
            val vm = try { Vermoegen.ausSpeicher(ctx) } catch (e: Exception) { null }
            val zeigen = layout != R.layout.widget_klein && vm?.summe != null
            v.setViewVisibility(R.id.vbereich, if (zeigen) View.VISIBLE else View.GONE)
            if (zeigen && vm != null && vm.summe != null) {
                v.setTextViewText(R.id.kvsumme, if (verborgen) VERBORGEN else Format.euro(vm.summe))
                val h = vm.heuteEur ?: 0.0
                val pfeil = if (h > 0) "↗ " else if (h < 0) "↘ " else ""
                v.setTextViewText(
                    R.id.kvheute,
                    "Heute " + pfeil + Format.prozent(vm.heuteProzent ?: 0.0) + (if (verborgen) "" else " · " + Format.euroGanz(h, vorzeichen = true)),
                )
                v.setTextColor(R.id.kvheute, Color.parseColor(if (h > 0) GRUEN else if (h < 0) ROT else GRAU))
                // Fusszeile nur bei Abweichungen: eigene Uhrzeit, wenn das Vermoegen aelter ist als der Kurs,
                // und "⚠ n ohne Kurs", wenn Werte, die sonst live sind, diesmal keinen Kurs bekamen.
                val fuss = mutableListOf<String>()
                if (vm.zeit > 0 && Format.uhrzeit(vm.zeit) != Format.uhrzeit(a.kursZeit)) fuss.add(Format.uhrzeit(vm.zeit))
                if (vm.ausfall > 0) fuss.add("⚠ ${vm.ausfall} ohne Kurs")
                if (verborgen && fuss.isEmpty()) fuss.add("ausgeblendet")
                val bis = Daten.sichtbarBis(ctx)
                if (!verborgen && bis > 0 && fuss.isEmpty()) fuss.add("bis " + Format.uhrzeit(bis))
                v.setTextViewText(R.id.kvfuss, fuss.joinToString(" · "))
                v.setTextColor(R.id.kvfuss, Color.parseColor(if (vm.ausfall > 0) ORANGE else "#757575"))
                // MSCI World als Vergleich (Fassung 25): heute gehandelt = Tagesveraenderung farbig,
                // sonst (Wochenende, vor Handelsbeginn) grau mit dem Wochentag des letzten Handels.
                val m = try { Vermoegen.msci(ctx) } catch (e: Exception) { null }
                if (m != null) {
                    val pz = m.prozent
                    val heute = Vermoegen.heuteGehandelt(m.zeitS)
                    val text = if (heute) {
                        val pf = if (pz == null) "" else if (pz > 0) "↗ " else if (pz < 0) "↘ " else ""
                        "MSCI World " + pf + (pz?.let { Format.prozent(it) + " · " } ?: "") + Format.preis(m.preis) + " €"
                    } else {
                        "MSCI World " + Format.preis(m.preis) + " €" + (pz?.takeIf { m.zeitS > 0 }?.let { " · " + wochentag(m.zeitS) + " " + Format.prozent(it) } ?: "")
                    }
                    v.setTextViewText(R.id.kvmsci, text)
                    v.setTextColor(R.id.kvmsci, Color.parseColor(if (!heute || pz == null || pz == 0.0) GRAU else if (pz > 0) GRUEN else ROT))
                    v.setViewVisibility(R.id.kvmsci, View.VISIBLE)
                } else {
                    v.setViewVisibility(R.id.kvmsci, View.GONE)
                }
            }
            v.setTextColor(R.id.v11punkt, Color.parseColor(if (a.v11Eingerichtet) farbe else "#616161"))

            // Tippen: Symbol/Uhrzeit = neu laden, Kurs = Chart, V11 = Dashboard, Vermoegen = ein-/ausblenden, Rest = neu laden.
            v.setOnClickPendingIntent(R.id.wurzel, klickAktualisieren(ctx))
            v.setOnClickPendingIntent(R.id.kursbereich, klickChart(ctx))
            v.setOnClickPendingIntent(R.id.kopf, klickAktualisieren(ctx))
            v.setOnClickPendingIntent(R.id.v11bereich, klickV11(ctx))
            v.setOnClickPendingIntent(R.id.v11punkt, klickV11(ctx))
            v.setOnClickPendingIntent(R.id.vbereich, klickVerbergen(ctx))
            return v
        }
    }
}
