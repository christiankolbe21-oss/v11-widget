package de.v11.widget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Kurs von der oeffentlichen Binance-Schnittstelle (ohne Schluessel). tag = seit 00:00 UTC wie bei TradingView, prozent24 = letzte 24 Stunden. */
data class Kurs(val preis: Double, val tag: Double, val prozent24: Double)

/** Stand des Bots aus dem Lesezugang fuer das Widget (siehe Uebergabe an den Bau-Chat). */
data class V11Stand(
    val modus: String,          // LIVE, PAUSE oder STOERUNG
    val grund: String?,         // kurzer Pausengrund, falls vorhanden
    val offen: Int,
    val offenText: String,      // z. B. "BTC long +0,4 R"
    val offenListe: List<OffenPos> = emptyList(),  // fuer die schmalen Widget-Zeilen
    val offenR: Double? = null,                    // Summe der offenen R, nur wenn jede offene Position ein R hat
    val kontoDa: Boolean = false,                  // Block "konto" in der Antwort (Paket 48, Schalter am Server an)
    val heuteUsdt: Double?,
    val heuteR: Double?,
)

/**
 * Eine offene Position kurz: Coin, "L"/"S", R (null, wenn der Bot gerade keinen frischen Mark-Preis hat)
 * und ab Fassung 21 das Modul als Kurzname (z. B. "H6"), nur wenn der Server es schickt (offen[].modul).
 */
data class OffenPos(val coin: String, val seite: String, val r: Double?, val modul: String? = null)

/** Antwort des Servers ausser 200. warteS aus Retry-After, basic = der Server verlangt noch die Basic-Anmeldung (Lesezugang nicht frei). */
class HttpFehler(val code: Int, val warteS: Long?, val basic: Boolean) : IOException("HTTP $code")

data class Anzeige(
    val symbol: String,
    val kurs: Kurs?,
    val kursZeit: Long,
    val v11: V11Stand?,
    val v11Fehler: String?,
    val v11Eingerichtet: Boolean,
    val betraegeZeigen: Boolean,
    val kursFehler: String? = null,
)

object Daten {
    private const val PREFS = "v11_widget"
    const val SYMBOL_STANDARD = "BTCUSDT"

    fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun holeText(url: String, token: String? = null, schnell: Boolean = false): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = if (schnell) 3_000 else 10_000
            c.readTimeout = if (schnell) 3_000 else 10_000
            c.requestMethod = "GET"
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "V11Widget/1.0")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            val code = c.responseCode
            if (code != 200) {
                val warte = c.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                val basic = (c.getHeaderField("WWW-Authenticate") ?: "").trim().startsWith("Basic", ignoreCase = true)
                throw HttpFehler(code, warte, basic)
            }
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun holeKurs(symbol: String, schnell: Boolean = false): Kurs {
        val j = JSONObject(holeText("https://fapi.binance.com/fapi/v1/ticker/24hr?symbol=$symbol", schnell = schnell))
        val preis = j.getString("lastPrice").toDouble()
        val k = JSONArray(holeText("https://fapi.binance.com/fapi/v1/klines?symbol=$symbol&interval=1d&limit=1", schnell = schnell))
        val eroeffnung = k.getJSONArray(0).getString(1).toDouble()
        val tag = if (eroeffnung > 0) (preis / eroeffnung - 1.0) * 100.0 else 0.0
        return Kurs(preis, tag, j.getString("priceChangePercent").toDouble())
    }

    /** Nur https:// und der Name (ggf. mit Port), ohne Pfad: "/dashboard" oder ein Schraegstrich am Ende fallen weg. "" = leer, null = ungueltig. */
    fun adresseNormal(eingabe: String): String? {
        val t = eingabe.trim()
        if (t.isEmpty()) return ""
        val u = try { URL(t) } catch (e: Exception) { return null }
        if (!u.protocol.equals("https", ignoreCase = true) || u.host.isNullOrBlank()) return null
        return "https://" + u.host.lowercase() + (if (u.port != -1 && u.port != 443) ":" + u.port else "")
    }

    /** Wie der Server: Leerzeichen und "-" weg, Grossbuchstaben (Eingabe in Vierergruppen erlaubt). */
    fun schluesselNormal(eingabe: String): String = eingabe.replace(Regex("[\\s-]+"), "").uppercase()

    fun dashboard(basis: String): String? = adresseNormal(basis)?.takeIf { it.isNotEmpty() }?.let { "$it/dashboard" }

    /** Chart-Seite des Dashboards (gleiche Anmeldung wie das Dashboard). */
    fun chart(basis: String): String? = adresseNormal(basis)?.takeIf { it.isNotEmpty() }?.let { "$it/dashboard-chart" }

    fun holeV11(basis: String, token: String, schnell: Boolean = false): V11Stand = v11AusText(holeV11Text(basis, token, schnell))

    private fun holeV11Text(basis: String, token: String, schnell: Boolean): String {
        val b = adresseNormal(basis)
        if (b.isNullOrEmpty()) throw IOException("Adresse muss mit https:// beginnen")
        return holeText("$b/widget-api/stand", schluesselNormal(token), schnell)
    }

    /** Fassung 21: Kurzname des Moduls aus offen[].modul (optional). Nur Grossbuchstaben, Ziffern, "-" und "+", hoechstens 9 Zeichen; sonst null. */
    fun modulKurz(o: JSONObject): String? {
        if (!o.has("modul") || o.isNull("modul")) return null
        val m = o.optString("modul", "").trim()
        return if (Regex("^[A-Z0-9+-]{1,9}$").matches(m)) m else null
    }

    /** Antwort des Lesezugangs (Schema v11.widget.v1) lesen. Unbekannte Felder werden uebergangen. */
    fun v11AusText(text: String): V11Stand {
        val j = JSONObject(text)
        if (j.optString("schema") != "v11.widget.v1") throw IOException("unbekanntes Format")
        val bot = j.getJSONObject("bot")
        val offen = j.optJSONArray("offen")
        val teile = mutableListOf<String>()
        val liste = mutableListOf<OffenPos>()
        var summeR = 0.0
        var alleMitR = true
        if (offen != null) {
            for (i in 0 until offen.length()) {
                val o = offen.getJSONObject(i)
                val r = if (o.isNull("r")) "" else " " + Format.r(o.getDouble("r"))
                teile.add(o.optString("coin") + " " + o.optString("seite") + r)
                val seite = when (o.optString("seite").lowercase()) {
                    "long" -> "L"
                    "short" -> "S"
                    else -> o.optString("seite").take(1).uppercase()
                }
                liste.add(OffenPos(o.optString("coin"), seite, if (o.isNull("r")) null else o.getDouble("r"), modulKurz(o)))
                if (o.isNull("r")) alleMitR = false else summeR += o.getDouble("r")
            }
        }
        val heute = j.optJSONObject("heute")
        return V11Stand(
            modus = bot.optString("modus", "?"),
            grund = if (bot.isNull("pause_grund")) null else bot.optString("pause_grund"),
            offen = offen?.length() ?: 0,
            offenText = teile.joinToString(", "),
            offenListe = liste,
            kontoDa = j.has("konto"),
            offenR = if (liste.isNotEmpty() && alleMitR) summeR else null,
            heuteUsdt = if (heute == null || heute.isNull("usdt")) null else heute.getDouble("usdt"),
            heuteR = if (heute == null || heute.isNull("r")) null else heute.getDouble("r"),
        )
    }

    /** Holt alles. Bei einem Fehler im Kurs bleibt der letzte gute Kurs mit seiner Uhrzeit stehen. */
    fun holen(ctx: Context, schnell: Boolean = false): Anzeige {
        val p = prefs(ctx)
        val symbol = p.getString("symbol", SYMBOL_STANDARD) ?: SYMBOL_STANDARD
        var kurs: Kurs? = null
        var kursFehler: String? = null
        var zeit = p.getLong("kurs_zeit", 0L)
        try {
            kurs = holeKurs(symbol, schnell)
            zeit = System.currentTimeMillis()
            p.edit().putString("kurs_preis", kurs.preis.toString()).putString("kurs_tag", kurs.tag.toString())
                .putString("kurs_24h", kurs.prozent24.toString()).putLong("kurs_zeit", zeit).apply()
        } catch (e: Exception) {
            kursFehler = fehlerMerken(ctx, e)
            kurs = gespeicherterKurs(ctx)
        }
        val basis = p.getString("basis", "") ?: ""
        val token = p.getString("token", "") ?: ""
        val eingerichtet = basis.isNotBlank() && token.isNotBlank()
        var v11: V11Stand? = null
        var fehler: String? = null
        if (eingerichtet) {
            val sperreBis = p.getLong("v11_sperre_bis", 0L)
            when {
                // Nach 401 nicht weiter fragen (jede falsche Anfrage zaehlt am Server als Fehlversuch, 10 sperren 15 Minuten),
                // bis in den Einstellungen neu gespeichert wird.
                p.getBoolean("v11_schluessel_falsch", false) -> fehler = p.getString("v11_fehler_text", null) ?: "Schlüssel falsch"
                sperreBis > System.currentTimeMillis() -> fehler = "gesperrt bis " + Format.uhrzeit(sperreBis)
                else -> try {
                    val text = holeV11Text(basis, token, schnell)
                    v11 = v11AusText(text)
                    // Letzten guten Stand merken: fuer die Anzeige ohne Netz ("laedt", Ausblenden).
                    p.edit().putString("v11_letzt", text).putLong("v11_ok_zeit", System.currentTimeMillis()).apply()
                } catch (e: Exception) {
                    fehler = v11Fehler(ctx, e)
                }
            }
        }
        return Anzeige(symbol, kurs, zeit, v11, fehler, eingerichtet, p.getBoolean("betraege", true), kursFehler)
    }

    /** Kurzer Text fuer die V11-Zeile; merkt 401 (nicht weiter fragen) und 429 (warten bis Retry-After). */
    fun v11Fehler(ctx: Context, e: Exception): String {
        val p = prefs(ctx)
        val jetzt = System.currentTimeMillis()
        val t = when {
            e is HttpFehler && e.code == 401 && e.basic -> {
                p.edit().putBoolean("v11_schluessel_falsch", true).apply(); "Zugang am Server noch nicht frei"
            }
            e is HttpFehler && e.code == 401 -> {
                p.edit().putBoolean("v11_schluessel_falsch", true).apply(); "Schlüssel falsch"
            }
            e is HttpFehler && e.code == 429 -> {
                val bis = jetzt + 1000L * (e.warteS ?: 60L).coerceIn(30L, 3600L)
                p.edit().putLong("v11_sperre_bis", bis).apply(); "gesperrt bis " + Format.uhrzeit(bis)
            }
            // 502 kommt vom Caddy, wenn der Dienst dahinter steht (ohne Inhalt), 503 vom Dienst selbst.
            e is HttpFehler && (e.code == 502 || e.code == 503) -> "Bot antwortet nicht"
            e is HttpFehler -> "HTTP " + e.code
            e.message == "unbekanntes Format" -> "unbekanntes Format"
            else -> "nicht erreichbar"
        }
        p.edit().putString("v11_fehler_text", t).putLong("v11_fehler_zeit", jetzt).apply()
        return t
    }

    /** Nach dem Speichern der Einstellungen wieder normal fragen. */
    fun v11Freigeben(ctx: Context) {
        prefs(ctx).edit().remove("v11_schluessel_falsch").remove("v11_sperre_bis").apply()
    }

    fun fehlerMerken(ctx: Context, e: Exception): String {
        val t = (e.javaClass.simpleName + ": " + (e.message ?: "")).take(80)
        prefs(ctx).edit().putString("fehler_text", t).putLong("fehler_zeit", System.currentTimeMillis()).apply()
        return t
    }

    fun gespeicherterKurs(ctx: Context): Kurs? {
        val p = prefs(ctx)
        val alt = p.getString("kurs_preis", null) ?: return null
        return Kurs(
            alt.toDouble(),
            (p.getString("kurs_tag", "0") ?: "0").toDouble(),
            (p.getString("kurs_24h", "0") ?: "0").toDouble(),
        )
    }

    /** Letzter Stand ohne Netz, z. B. fuer die Anzeige "laedt" direkt nach dem Tippen oder nach dem Ausblenden. */
    fun ausSpeicher(ctx: Context): Anzeige {
        val p = prefs(ctx)
        val basis = p.getString("basis", "") ?: ""
        val token = p.getString("token", "") ?: ""
        val eingerichtet = basis.isNotBlank() && token.isNotBlank()
        var v11: V11Stand? = null
        var fehler: String? = null
        if (eingerichtet) {
            val okZeit = p.getLong("v11_ok_zeit", 0L)
            val fehlerZeit = p.getLong("v11_fehler_zeit", 0L)
            val letzt = p.getString("v11_letzt", null)
            when {
                p.getBoolean("v11_schluessel_falsch", false) -> fehler = p.getString("v11_fehler_text", null) ?: "Schlüssel falsch"
                letzt != null && okZeit >= fehlerZeit -> v11 = try { v11AusText(letzt) } catch (e: Exception) { null }
                fehlerZeit > 0 -> fehler = p.getString("v11_fehler_text", null)
            }
        }
        return Anzeige(
            p.getString("symbol", SYMBOL_STANDARD) ?: SYMBOL_STANDARD, gespeicherterKurs(ctx), p.getLong("kurs_zeit", 0L),
            v11, fehler, eingerichtet, p.getBoolean("betraege", true),
        )
    }

    /** Wie lange eingeblendete Betraege sichtbar bleiben, wenn "automatisch ausblenden" an ist (Christian 06.12.: 5 Minuten). */
    const val SICHTBAR_MS = 5 * 60_000L

    fun autoVerbergen(ctx: Context): Boolean = prefs(ctx).getBoolean("auto_verbergen", true)

    /**
     * Vermoegen und Betraege ausgeblendet? Tippen auf das Vermoegen schaltet um.
     * Mit "automatisch ausblenden" gilt eingeblendet nur bis "sichtbar_bis"; danach ist es wieder aus,
     * auch wenn die geplante Arbeit zum Neuzeichnen spaeter kommt.
     */
    fun verborgen(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (p.getBoolean("verborgen", false)) return true
        if (!autoVerbergen(ctx)) return false
        return System.currentTimeMillis() > p.getLong("sichtbar_bis", 0L)
    }

    /** Eingeblendet und mit automatischem Ausblenden: bis wann (sonst 0). */
    fun sichtbarBis(ctx: Context): Long =
        if (!verborgen(ctx) && autoVerbergen(ctx)) prefs(ctx).getLong("sichtbar_bis", 0L) else 0L

    fun verbergenUmschalten(ctx: Context): Boolean {
        val p = prefs(ctx)
        return if (verborgen(ctx)) {
            p.edit().putBoolean("verborgen", false).putLong("sichtbar_bis", System.currentTimeMillis() + SICHTBAR_MS).apply()
            if (autoVerbergen(ctx)) Planer.verbergenNach(ctx, SICHTBAR_MS)
            false
        } else {
            p.edit().putBoolean("verborgen", true).apply()
            Planer.verbergenAbbrechen(ctx)
            true
        }
    }
}
