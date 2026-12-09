package de.v11.widget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Ein Wertpapier aus der Bestandsdatei (Schema v11.widget.bestand.v1). kursStand = Kurs des letzten Stands in EUR. */
data class Position(val isin: String, val symbol: String, val name: String, val art: String, val stueck: Double, val kursStand: Double)

data class Bestand(val standUtc: String, val kurseStand: String?, val nettoStand: Double, val konten: Double, val positionen: List<Position>)

/** Ergebnis je Position: Kurs in EUR (live oder aus dem Stand), heutige Veraenderung in EUR, Quelle fuer die Pruefliste. */
data class PosErgebnis(val p: Position, val quelle: String, val kursEur: Double, val live: Boolean, val heuteEur: Double, val hinweis: String)

data class VermoegenAnzeige(
    val eingerichtet: Boolean,
    val summe: Double?,
    val heuteEur: Double?,
    val heuteProzent: Double?,
    val zeit: Long,
    val live: Int,
    val gesamt: Int,
    val fehler: String?,
    val kurseStand: String?,
    val liste: List<PosErgebnis> = emptyList(),
    val ausfall: Int = 0,   // Werte, die sonst einen Live-Kurs haben, ihn diesmal aber nicht bekamen (Netz, Zeit, Zuordnung)
    val kontoText: String? = null,   // Zeile fuer die Pruefliste: Bitunix-Konto des Bots (Paket 48)
    val msciText: String? = null,    // Zeile fuer die Pruefliste: MSCI World (ab Fassung 26)
)

/** MSCI World als Vergleich: Kurs in EUR, Vortagesschluss (22:00), Handelstag (Sekunden, Mittag des Tages). */
data class Msci(val preis: Double, val vortag: Double?, val zeitS: Long) {
    val prozent: Double? get() = if (vortag != null && vortag > 0) (preis / vortag - 1.0) * 100.0 else null
}

/** Bitunix-Konto des Bots aus dem Widget-Lesezugang (Paket 48). alt = Messung fehlt oder ist aelter als 30 Minuten. */
data class Konto(val usdt: Double, val tagesbeginn: Double?, val zeit: Long, val alt: Boolean)

/**
 * Vermoegen live: Bestand (Stueckzahlen, Bargeld) aus der Bestandsdatei, Kurse selbst geholt.
 * Aktien, ETFs usw. ueber Yahoo Finance (oeffentlich, ohne Schluessel, inoffiziell), Bitcoin ueber Binance BTC/EUR.
 * Summe = Bargeld + Summe(Stueck x Kurs); ohne Live-Kurs zaehlt der Kurs des Stands. So ergibt sich ohne Live-Kurse
 * genau das Nettovermoegen der Vermoegensseite.
 * Heute = nur Werte, die heute gehandelt wurden (Kurs minus Vortagesschluss; Bitcoin seit 00:00 UTC).
 */
object Vermoegen {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    private const val DATEI = "bestand.json"
    private const val PFAD = "/widget-api/bestand"

    // Boersen in EUR, bevorzugt deutsche Plaetze (Xetra zuerst).
    private val EUR_BOERSEN = listOf("GER", "FRA", "STU", "MUN", "BER", "DUS", "HAM", "HAN", "PAR", "AMS", "MIL", "BRU", "MCE", "LIS", "VIE", "EBS")

    fun prefs(ctx: Context) = Daten.prefs(ctx)

    // ---------- Netz ----------

    private fun holeText(url: String, token: String? = null, ua: String = UA, timeout: Int = 8_000): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = timeout
            c.readTimeout = timeout
            c.requestMethod = "GET"
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", ua)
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

    // ---------- Bestand ----------

    fun leseBestand(text: String): Bestand {
        val j = JSONObject(text)
        if (j.optString("schema") != "v11.widget.bestand.v1") throw IOException("unbekanntes Format")
        val arr = j.getJSONArray("positionen")
        val liste = mutableListOf<Position>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            liste.add(
                Position(
                    isin = o.optString("isin"), symbol = o.optString("symbol"), name = o.optString("name"), art = o.optString("art"),
                    stueck = o.optDouble("stueck", 0.0), kursStand = o.optDouble("kurs_eur", 0.0),
                )
            )
        }
        return Bestand(
            standUtc = j.optString("stand_utc"), kurseStand = if (j.isNull("kurse_stand")) null else j.optString("kurse_stand"),
            nettoStand = j.optDouble("netto_stand", 0.0), konten = j.optDouble("konten_eur", 0.0), positionen = liste,
        )
    }

    /** Bestand aus einer Datei uebernehmen (Einstellungen, "Bestand aus Datei laden"). Prueft das Format vorher. */
    fun speichereBestand(ctx: Context, text: String, quelle: String): Bestand {
        val b = leseBestand(text)
        File(ctx.filesDir, DATEI).writeText(text, Charsets.UTF_8)
        prefs(ctx).edit().putString("v_bestand_quelle", quelle).putLong("v_bestand_zeit", System.currentTimeMillis()).apply()
        return b
    }

    fun gespeicherterBestand(ctx: Context): Bestand? = try {
        val f = File(ctx.filesDir, DATEI)
        if (f.exists()) leseBestand(f.readText(Charsets.UTF_8)) else null
    } catch (e: Exception) {
        null
    }

    /** Vermoegen rechnen, sobald ein Bestand da ist oder der Server eingerichtet ist (fuer beide Widgets). */
    fun aktiv(ctx: Context): Boolean = serverEingerichtet(ctx) || File(ctx.filesDir, DATEI).exists()

    fun serverEingerichtet(ctx: Context): Boolean {
        val p = prefs(ctx)
        return !p.getString("v_basis", "").isNullOrBlank() && !p.getString("v_token", "").isNullOrBlank()
    }

    /** Holt den Bestand hoechstens einmal je Stunde vom Server (er aendert sich nur werktags abends). Fehler: Text, sonst null. */
    private fun bestandVomServer(ctx: Context, erzwingen: Boolean): String? {
        if (!serverEingerichtet(ctx)) return null
        val p = prefs(ctx)
        val jetzt = System.currentTimeMillis()
        if (p.getBoolean("v_schluessel_falsch", false)) return p.getString("v_fehler_text", null) ?: "Schlüssel falsch"
        val sperre = p.getLong("v_sperre_bis", 0L)
        if (sperre > jetzt) return "gesperrt bis " + Format.uhrzeit(sperre)
        if (!erzwingen && jetzt - p.getLong("v_bestand_zeit", 0L) < 60 * 60_000L && gespeicherterBestand(ctx) != null) return null
        return try {
            val basis = Daten.adresseNormal(p.getString("v_basis", "") ?: "")
            if (basis.isNullOrEmpty()) throw IOException("Adresse muss mit https:// beginnen")
            val text = holeText(basis + PFAD, Daten.schluesselNormal(p.getString("v_token", "") ?: ""))
            speichereBestand(ctx, text, "Server")
            null
        } catch (e: Exception) {
            val t = when {
                e is HttpFehler && e.code == 401 -> {
                    p.edit().putBoolean("v_schluessel_falsch", true).apply()
                    if (e.basic) "Zugang am Server noch nicht frei" else "Schlüssel falsch"
                }
                e is HttpFehler && e.code == 429 -> {
                    val bis = jetzt + 1000L * (e.warteS ?: 60L).coerceIn(30L, 3600L)
                    p.edit().putLong("v_sperre_bis", bis).apply(); "gesperrt bis " + Format.uhrzeit(bis)
                }
                e is HttpFehler && e.code == 404 -> "Bestand am Server noch nicht da"
                // 502 = Caddy, wenn der Lese-Dienst steht (ohne Inhalt); 503 = Fehler im Dienst. Beides gleich behandeln.
                e is HttpFehler && (e.code == 502 || e.code == 503) -> "Dienst antwortet nicht"
                e is HttpFehler -> "Server: HTTP " + e.code
                e.message == "unbekanntes Format" -> "Bestand: unbekanntes Format"
                else -> "Server nicht erreichbar"
            }
            p.edit().putString("v_fehler_text", t).putLong("v_fehler_zeit", jetzt).apply()
            t
        }
    }

    fun freigeben(ctx: Context) {
        prefs(ctx).edit().remove("v_schluessel_falsch").remove("v_sperre_bis").remove("v_bestand_zeit").apply()
    }

    // ---------- Kurse ----------

    /** Hinweis fuer Werte, die Yahoo nicht kennt (kein Ausfall, sondern immer so). */
    private const val KEIN_LIVE = "kein Live-Kurs"

    private data class Kurs(val preis: Double, val vortag: Double?, val waehrung: String, val zeitS: Long)

    private fun yahooKurs(symbol: String): Kurs {
        val j = JSONObject(holeText("https://query1.finance.yahoo.com/v8/finance/chart/" + URLEncoder.encode(symbol, "UTF-8") + "?range=1d&interval=1d"))
        val meta = j.getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta")
        val preis = meta.getDouble("regularMarketPrice")
        val vortag = when {
            meta.has("previousClose") && !meta.isNull("previousClose") -> meta.getDouble("previousClose")
            meta.has("chartPreviousClose") && !meta.isNull("chartPreviousClose") -> meta.getDouble("chartPreviousClose")
            else -> null
        }
        return Kurs(preis, vortag, meta.optString("currency", "EUR"), meta.optLong("regularMarketTime", 0L))
    }

    /** Wechselkurs Fremdwaehrung -> EUR (1 Einheit = x EUR). GBp (Pence) wird als GBP/100 behandelt. */
    private fun fxNachEur(waehrung: String, cache: ConcurrentHashMap<String, Double>): Double {
        if (waehrung == "EUR") return 1.0
        if (waehrung == "GBp" || waehrung == "GBX") return fxNachEur("GBP", cache) / 100.0
        cache[waehrung]?.let { return it }
        val r = yahooKurs(waehrung.uppercase() + "EUR=X").preis
        cache[waehrung] = r
        return r
    }

    /** Kandidaten-Symbole bei Yahoo fuer eine ISIN, EUR-Boersen zuerst. */
    private fun kandidaten(isin: String, hinweis: String): List<String> {
        val q = URLEncoder.encode(isin, "UTF-8")
        val j = JSONObject(holeText("https://query2.finance.yahoo.com/v1/finance/search?q=$q&quotesCount=10&newsCount=0&listsCount=0"))
        val quotes = j.optJSONArray("quotes") ?: JSONArray()
        val liste = mutableListOf<Pair<String, Int>>()
        for (i in 0 until quotes.length()) {
            val o = quotes.getJSONObject(i)
            val s = o.optString("symbol")
            if (s.isBlank()) continue
            val rang = EUR_BOERSEN.indexOf(o.optString("exchange")).let { if (it < 0) 100 else it }
            liste.add(s to rang)
        }
        val sortiert = liste.sortedBy { it.second }.map { it.first }.toMutableList()
        if (sortiert.isEmpty() && hinweis.isNotBlank()) {
            sortiert.addAll(listOf("$hinweis.DE", "$hinweis.F", hinweis))
        }
        return sortiert.distinct().take(6)
    }

    fun heuteGehandelt(zeitS: Long): Boolean {
        if (zeitS <= 0) return false
        val a = Calendar.getInstance(); val b = Calendar.getInstance().apply { timeInMillis = zeitS * 1000 }
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }

    /** Kurs je Position. Ein Symbol gilt nur, wenn sein Kurs in EUR nahe am Kurs des Stands liegt (0,6- bis 1,6-fach). */
    private fun bewerte(ctx: Context, p: Position, fx: ConcurrentHashMap<String, Double>): PosErgebnis {
        val fest = PosErgebnis(p, "Stand", p.kursStand, false, 0.0, "")
        if (p.art == "Cash" || p.stueck == 0.0) return fest.copy(hinweis = "Bargeld")
        if (p.art == "Krypto" && p.isin == "BTC") {
            return try {
                val preis = JSONObject(holeText("https://api.binance.com/api/v3/ticker/price?symbol=BTCEUR")).getString("price").toDouble()
                val k = JSONArray(holeText("https://api.binance.com/api/v3/klines?symbol=BTCEUR&interval=1d&limit=1"))
                val offen = k.getJSONArray(0).getString(1).toDouble()
                PosErgebnis(p, "Binance BTCEUR", preis, true, p.stueck * (preis - offen), "")
            } catch (e: Exception) {
                fest.copy(hinweis = "Binance nicht erreichbar")
            }
        }
        val pr = prefs(ctx)
        val isin = p.isin.replace("-", "")
        val schluessel = "yh_$isin"
        val gemerkt = pr.getString(schluessel, null)
        val jetzt = System.currentTimeMillis()
        // Ab Fassung 27 zuerst Tradegate (handelt 08:00-22:00): Heute = letzter Kurs gegen den Schluss des Vortags um 22:00,
        // wie bei getquin. Werte, die Tradegate nicht hat, merkt sich die App 24 h und nimmt Yahoo.
        val tgSchluessel = "tg_" + isin.uppercase()
        if (ISIN_MUSTER.matches(isin.uppercase()) && jetzt - pr.getLong(tgSchluessel, 0L) > 24 * 3600_000L) {
            try {
                val t = tradegate(isin.uppercase())
                val verh = if (t != null && p.kursStand > 0) t.last / p.kursStand else 1.0
                if (t != null && verh >= 0.6 && verh <= 1.6) {
                    val heute = if (tradegateHeute(jetzt, t.abschluesse)) p.stueck * (t.last - t.close) else 0.0
                    return PosErgebnis(p, "Tradegate", t.last, true, heute, "")
                }
                pr.edit().putLong(tgSchluessel, jetzt).apply()   // nicht bei Tradegate oder Kurs passt nicht
            } catch (e: Exception) {
                // Netz oder HTTP: diesmal Yahoo, beim naechsten Lauf wieder Tradegate
            }
        }
        if (gemerkt != null && gemerkt.startsWith("-|")) {
            val seit = gemerkt.removePrefix("-|").toLongOrNull() ?: 0L
            if (jetzt - seit < 24 * 3600_000L) return fest.copy(hinweis = KEIN_LIVE)
        }
        val liste = if (gemerkt != null && !gemerkt.startsWith("-|")) listOf(gemerkt) else try {
            kandidaten(isin, p.symbol)
        } catch (e: Exception) {
            return fest.copy(hinweis = "Yahoo nicht erreichbar")
        }
        for (s in liste) {
            try {
                val k = yahooKurs(s)
                val f = fxNachEur(k.waehrung, fx)
                val eur = k.preis * f
                val verh = if (p.kursStand > 0) eur / p.kursStand else 1.0
                if (verh < 0.6 || verh > 1.6) continue
                if (gemerkt != s) pr.edit().putString(schluessel, s).apply()
                val heute = if (k.vortag != null && heuteGehandelt(k.zeitS)) p.stueck * (k.preis - k.vortag) * f else 0.0
                return PosErgebnis(p, s, eur, true, heute, "")
            } catch (e: Exception) {
                // naechstes Symbol
            }
        }
        if (gemerkt != null) {
            // Gemerktes Symbol passt nicht mehr: beim naechsten Mal neu suchen.
            pr.edit().remove(schluessel).apply()
            return fest.copy(hinweis = "Kurs passt nicht, suche neu")
        }
        pr.edit().putString(schluessel, "-|$jetzt").apply()
        return fest.copy(hinweis = KEIN_LIVE)
    }

    // ---------- MSCI World als Vergleich (ab Fassung 26 von Tradegate) ----------

    /** Wie die Vermoegensseite: Xtrackers MSCI World 1C (IE00BJ0KDQ92). */
    private const val MSCI_ISIN = "IE00BJ0KDQ92"
    private val BERLIN: TimeZone = TimeZone.getTimeZone("Europe/Berlin")

    /** Zahl aus der Tradegate-Antwort (Zahl oder Text, auch mit Komma). */
    private fun zahl(o: JSONObject, k: String): Double? {
        if (!o.has(k) || o.isNull(k)) return null
        return when (val v = o.get(k)) {
            is Number -> v.toDouble()
            is String -> v.trim().replace("\u00a0", "").replace(" ", "")
                .let { t -> if (t.contains(',')) t.replace(".", "").replace(',', '.') else t }.toDoubleOrNull()
            else -> null
        }
    }

    /**
     * Handelstag, zu dem die Werte gehoeren (Mittag des Tages in ms), und ob Tradegate gerade handelt (Mo–Fr 08:00–22:00).
     * Mo–Fr ab 08:00 ist es der heutige Tag, sonst der letzte Werktag davor (Feiertage nicht beruecksichtigt).
     */
    private fun handelstag(jetzt: Long): Pair<Long, Boolean> {
        val c = Calendar.getInstance(BERLIN).apply { timeInMillis = jetzt }
        val wt = c.get(Calendar.DAY_OF_WEEK)
        val werktag = wt != Calendar.SATURDAY && wt != Calendar.SUNDAY
        val min = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val imHandel = werktag && min >= 8 * 60 && min < 22 * 60 + 15
        if (!(werktag && min >= 8 * 60)) {
            do {
                c.add(Calendar.DAY_OF_MONTH, -1)
            } while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY)
        }
        c.set(Calendar.HOUR_OF_DAY, 12); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis to imHandel
    }

    private val ISIN_MUSTER = Regex("^[A-Z]{2}[A-Z0-9]{9}[0-9]$")

    private data class TG(val last: Double, val close: Double, val abschluesse: Double?)

    /** Kurs von Tradegate (oeffentlich, ohne Schluessel). null = dort kein Kurs (nicht gelistet). Netz- und HTTP-Fehler werfen. */
    private fun tradegate(isin: String): TG? {
        var fehler: Exception? = null
        for (basis in listOf("https://www.tradegatebsx.com", "https://www.tradegate.de")) {
            try {
                val text = holeText("$basis/refresh.php?isin=$isin")
                val o = try { JSONObject(text) } catch (e: Exception) { return null }
                val last = zahl(o, "last")
                val close = zahl(o, "close")
                if (last == null || last <= 0 || close == null || close <= 0) return null
                return TG(last, close, zahl(o, "executions"))
            } catch (e: Exception) {
                if (e is HttpFehler && e.code == 404) return null
                fehler = e
            }
        }
        throw fehler ?: IOException("Tradegate nicht erreichbar")
    }

    /** Gehoeren die Tradegate-Werte zu heute? Mo–Fr ab 08:00 Berlin und heute schon gehandelt (Abschluesse > 0). */
    private fun tradegateHeute(jetzt: Long, abschluesse: Double?): Boolean {
        val c = Calendar.getInstance(BERLIN).apply { timeInMillis = jetzt }
        val wt = c.get(Calendar.DAY_OF_WEEK)
        if (wt == Calendar.SATURDAY || wt == Calendar.SUNDAY) return false
        if (c.get(Calendar.HOUR_OF_DAY) < 8) return false
        return abschluesse == null || abschluesse > 0.0
    }

    /**
     * MSCI World von Tradegate (handelt 08:00–22:00, wie getquin): letzter Kurs gegen den Schluss des Vortags um 22:00.
     * Waehrend der Handelszeit bei jedem Lauf; ausserhalb nur, wenn fuer den letzten Handelstag noch nichts gemerkt ist,
     * damit abends und am Wochenende die Werte des letzten Handelstags stehen bleiben.
     * Schlaegt es fehl, bleibt der letzte gemerkte Kurs stehen (Grund in der Pruefliste).
     */
    fun msciHolen(ctx: Context) {
        val p = prefs(ctx)
        val jetzt = System.currentTimeMillis()
        val (tag, imHandel) = handelstag(jetzt)
        if (!imHandel && p.getString("m_quelle", "") == "TG" && p.getLong("m_tag", 0L) == tag) return
        val fehler = try {
            val t = tradegate(MSCI_ISIN)
            when {
                t == null -> "Tradegate ohne Kurs"
                t.last / t.close < 0.8 || t.last / t.close > 1.25 -> "Tradegate: Kurs unplausibel"
                // Kurz nach 08:00 ohne Abschluss: die Werte sind noch vom Vortag, die alten stehen lassen.
                imHandel && t.abschluesse != null && t.abschluesse <= 0.0 -> null
                else -> {
                    p.edit().putString("m_preis", t.last.toString()).putString("m_vortag", t.close.toString()).putLong("m_tag", tag)
                        .putString("m_quelle", "TG").putLong("m_hol", jetzt).apply()
                    null
                }
            }
        } catch (e: Exception) {
            if (e is HttpFehler) "Tradegate: HTTP " + e.code else "Tradegate nicht erreichbar"
        }
        if (fehler == null) p.edit().remove("m_fehler").apply() else p.edit().putString("m_fehler", fehler).apply()
    }

    /** Letzter gemerkter Kurs (nur Tradegate); null, wenn noch keiner da ist oder der Handelstag mehr als 5 Tage zurueckliegt. */
    fun msci(ctx: Context): Msci? {
        val p = prefs(ctx)
        if (p.getString("m_quelle", "") != "TG") return null   // Xetra-Werte aus Fassung 25 nicht mehr zeigen
        val preis = p.getString("m_preis", null)?.toDoubleOrNull() ?: return null
        val tag = p.getLong("m_tag", 0L)
        if (System.currentTimeMillis() - tag > 5 * 24 * 3600_000L) return null
        return Msci(preis, p.getString("m_vortag", null)?.toDoubleOrNull(), tag / 1000)
    }

    /** Zeile fuer die Pruefliste. */
    fun msciPruefText(ctx: Context): String {
        val p = prefs(ctx)
        val f = p.getString("m_fehler", null)
        val m = msci(ctx) ?: return "– MSCI World: noch kein Kurs" + (f?.let { " ($it)" } ?: "")
        return "✓ MSCI World (Tradegate): " + Format.preis(m.preis) + " €, Vortag 22:00 " + (m.vortag?.let { Format.preis(it) } ?: "?") +
            " €" + (m.prozent?.let { ", " + Format.prozent(it) } ?: "") + ", geholt " + Format.uhrzeit(p.getLong("m_hol", 0L)) +
            (f?.let { " – letzter Versuch: $it" } ?: "")
    }

    // ---------- Bitunix-Konto (Paket 48) ----------

    private fun zeitAus(iso: String?): Long = try { if (iso.isNullOrBlank()) 0L else Instant.parse(iso).toEpochMilli() } catch (e: Exception) { 0L }

    /**
     * Kontostand aus dem zuletzt gespeicherten Stand des Lesezugangs (Daten.holen speichert ihn vorher).
     * - Block "konto" fehlt ganz: Schalter am Server aus (oder Paket 48 noch nicht da) -> kein Konto, gemerkter Wert weg.
     * - "konto": null: keine Messung -> letzter gemerkter Wert (hoechstens 24 h alt), als alt markiert.
     */
    fun konto(ctx: Context): Konto? {
        val p = prefs(ctx)
        val text = p.getString("v11_letzt", null) ?: return null
        val j = try { JSONObject(text) } catch (e: Exception) { return null }
        val jetzt = System.currentTimeMillis()
        if (!j.has("konto")) {
            p.edit().remove("k_usdt").remove("k_tb").remove("k_zeit").apply()
            return null
        }
        val k = j.optJSONObject("konto")
        if (k != null && k.has("equity_usdt") && !k.isNull("equity_usdt")) {
            val usdt = k.getDouble("equity_usdt")
            val tb = if (k.has("tagesbeginn_usdt") && !k.isNull("tagesbeginn_usdt")) k.getDouble("tagesbeginn_usdt") else null
            val zeit = zeitAus(k.optString("stand_utc", null)).takeIf { it > 0 } ?: p.getLong("v11_ok_zeit", jetzt)
            p.edit().putString("k_usdt", usdt.toString()).putString("k_tb", tb?.toString()).putLong("k_zeit", zeit).apply()
            if (jetzt - zeit > 24 * 3600_000L) return null   // Lesezugang seit einem Tag ohne neuen Stand
            return Konto(usdt, tb, zeit, jetzt - zeit > 30 * 60_000L)
        }
        val alt = p.getString("k_usdt", null)?.toDoubleOrNull() ?: return null
        val zeit = p.getLong("k_zeit", 0L)
        if (jetzt - zeit > 24 * 3600_000L) return null
        return Konto(alt, p.getString("k_tb", null)?.toDoubleOrNull(), zeit, true)
    }

    /** USDT je EUR (Binance EURUSDT). Faellt Binance aus, der letzte gemerkte Kurs. */
    private fun eurUsdt(ctx: Context): Double? {
        val p = prefs(ctx)
        return try {
            val k = JSONObject(holeText("https://api.binance.com/api/v3/ticker/price?symbol=EURUSDT")).getString("price").toDouble()
            if (k > 0) p.edit().putString("v_eurusdt", k.toString()).apply()
            k
        } catch (e: Exception) {
            p.getString("v_eurusdt", null)?.toDoubleOrNull()
        }
    }

    // ---------- Gesamt ----------

    fun holen(ctx: Context, erzwingen: Boolean = false): VermoegenAnzeige {
        val p = prefs(ctx)
        val serverFehler = bestandVomServer(ctx, erzwingen)
        try { msciHolen(ctx) } catch (e: Exception) { /* nur Vergleich */ }
        val b = gespeicherterBestand(ctx)
            ?: return VermoegenAnzeige(serverEingerichtet(ctx), null, null, null, 0L, 0, 0, serverFehler, null)
        val fx = ConcurrentHashMap<String, Double>()
        val pool = Executors.newFixedThreadPool(6)
        val ergebnisse = try {
            val aufgaben = b.positionen.map { pos -> Callable { bewerte(ctx, pos, fx) } }
            pool.invokeAll(aufgaben, 25, TimeUnit.SECONDS).mapIndexed { i, f ->
                try {
                    f.get()
                } catch (e: Exception) {
                    PosErgebnis(b.positionen[i], "Stand", b.positionen[i].kursStand, false, 0.0, "Zeit abgelaufen")
                }
            }
        } finally {
            pool.shutdownNow()
        }
        // Bitunix-Konto des Bots (Paket 48): Equity in EUR zur Summe; "Heute" nur mit Wert vom Tagesbeginn.
        // Ein- und Auszahlungen am selben Tag stecken darin mit (Hinweis des Bau-Chats).
        var kontoEur = 0.0
        var kontoHeute = 0.0
        var kontoAusfall = 0
        var kontoText: String? = null
        val konto = try { konto(ctx) } catch (e: Exception) { null }
        if (konto != null) {
            val kurs = eurUsdt(ctx)
            if (kurs != null && kurs > 0) {
                kontoEur = konto.usdt / kurs
                // Nur wenn die Messung von heute ist (sonst waere es die Aenderung eines anderen Tages).
                if (konto.tagesbeginn != null && heuteGehandelt(konto.zeit / 1000)) kontoHeute = (konto.usdt - konto.tagesbeginn) / kurs
                if (konto.alt) kontoAusfall = 1
                kontoText = (if (konto.alt) "– " else "✓ ") + "Bitunix (V11): Stand " + Format.uhrzeit(konto.zeit) +
                    ", EUR/USDT " + Format.preis(kurs) + (if (konto.tagesbeginn == null) ", ohne Tagesbeginn (Heute zählt 0)" else "") +
                    (if (konto.alt) " – Messung alt" else "")
            } else {
                kontoAusfall = 1
                kontoText = "– Bitunix (V11): kein EUR/USDT-Kurs, nicht in der Summe"
            }
        }
        val summe = b.konten + ergebnisse.sumOf { it.p.stueck * it.kursEur } + kontoEur
        val heute = ergebnisse.sumOf { it.heuteEur } + kontoHeute
        val basis = summe - heute
        val prozent = if (basis > 0) heute / basis * 100.0 else 0.0
        val live = ergebnisse.count { it.live }
        val wert = ergebnisse.count { it.p.art != "Cash" }
        // Werte, die Yahoo gar nicht kennt ("kein Live-Kurs"), zaehlen nicht als Ausfall; sie stehen immer mit dem Kurs des Stands drin.
        val ausfall = ergebnisse.count { !it.live && it.p.art != "Cash" && it.hinweis != KEIN_LIVE } + kontoAusfall
        val zeit = System.currentTimeMillis()
        p.edit().putString("v_summe", summe.toString()).putString("v_heute", heute.toString()).putString("v_prozent", prozent.toString())
            .putLong("v_zeit", zeit).putInt("v_live", live).putInt("v_gesamt", wert).putInt("v_ausfall", ausfall)
            .putString("v_kurse_stand", b.kurseStand).apply()
        val msciText = try { msciPruefText(ctx) } catch (e: Exception) { null }
        return VermoegenAnzeige(true, summe, heute, prozent, zeit, live, wert, serverFehler, b.kurseStand, ergebnisse, ausfall, kontoText, msciText)
    }

    /** Letzter Stand ohne Netz (Anzeige "laedt" oder bei Fehlern). */
    fun ausSpeicher(ctx: Context): VermoegenAnzeige {
        val p = prefs(ctx)
        val s = p.getString("v_summe", null)?.toDoubleOrNull()
        return VermoegenAnzeige(
            serverEingerichtet(ctx) || gespeicherterBestand(ctx) != null, s,
            p.getString("v_heute", null)?.toDoubleOrNull(), p.getString("v_prozent", null)?.toDoubleOrNull(),
            p.getLong("v_zeit", 0L), p.getInt("v_live", 0), p.getInt("v_gesamt", 0), null, p.getString("v_kurse_stand", null),
            ausfall = p.getInt("v_ausfall", 0),
        )
    }

    /** Pruefliste fuer die Einstellungen: je Wert Quelle, Kurs live und Kurs des Stands. Ohne Betraege des Bestands. */
    fun pruefliste(a: VermoegenAnzeige): String {
        if (a.liste.isEmpty()) return "Kein Bestand geladen."
        val zeilen = a.liste.filter { it.p.art != "Cash" }.map { e ->
            val abw = if (e.p.kursStand > 0) (e.kursEur / e.p.kursStand - 1.0) * 100.0 else 0.0
            (if (e.live) "✓ " else "– ") + e.p.name.take(22) + ": " + e.quelle +
                (if (e.live) " " + Format.preis(e.kursEur) + " € (" + Format.prozent(abw) + " zum Stand)" else "") +
                (if (e.hinweis.isNotBlank()) " – " + e.hinweis else "")
        }
        return "Live ${a.live} von ${a.gesamt} Wertpapieren, Stand der Depots: ${a.kurseStand ?: "?"}\n" +
            "Bargeld, Tagesgeld und Verrechnungskonto sind in der Summe enthalten (ohne Kurs, daher nicht mitgezählt).\n" +
            "Heute: Tradegate-Werte seit dem Vortagesschluss um 22:00 (wie getquin), Yahoo-Werte seit dem Schluss ihrer Börse, Bitcoin seit 01:00, Bitunix seit 00:00.\n" +
            (a.kontoText?.let { it + "\n" } ?: "") +
            (a.msciText?.let { it + "\n" } ?: "") +
            zeilen.joinToString("\n")
    }
}
