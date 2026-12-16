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
data class PosErgebnis(val p: Position, val quelle: String, val kursEur: Double, val live: Boolean, val heuteEur: Double, val hinweis: String,
                       val tgGrund: String? = null)   // ab Fassung 29: warum nicht Tradegate (fuer die Pruefliste)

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
 * Ab Fassung 29: Heute immer in Euro (Yahoo-Werte in Fremdwaehrung mit dem Wechselkurs des Vortags), das Bitunix-Konto
 * zaehlt zur Summe, aber nicht zu Heute.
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
            p.edit().remove("v_fehler_text").apply()   // ab Fassung 29: alter Fehler steht nicht mehr da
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

    /** Wechselkurs Fremdwaehrung -> EUR (1 Einheit = x EUR), jetzt und zum Vortagesschluss. */
    data class Fx(val jetzt: Double, val vortag: Double)

    /**
     * Wechselkurs jetzt und zum Vortagesschluss. GBp (Pence) wird als GBP/100 behandelt.
     * Ab Fassung 29 auch der Vortag: Heute = Kurs x Wechselkurs jetzt minus Vortagesschluss x Wechselkurs des Vortags.
     * Vorher fehlte die Bewegung des Wechselkurses (Fehler 16.12.: MSCI World in London in Dollar bei fallendem Euro).
     */
    private fun fxNachEur(waehrung: String, cache: ConcurrentHashMap<String, Fx>): Fx {
        if (waehrung == "EUR") return Fx(1.0, 1.0)
        if (waehrung == "GBp" || waehrung == "GBX") return fxNachEur("GBP", cache).let { Fx(it.jetzt / 100.0, it.vortag / 100.0) }
        cache[waehrung]?.let { return it }
        val k = yahooKurs(waehrung.uppercase() + "EUR=X")
        val r = Fx(k.preis, k.vortag?.takeIf { it > 0 && it / k.preis > 0.8 && it / k.preis < 1.25 } ?: k.preis)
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

    /** Tradegate-Abrufe nacheinander (ab Fassung 29), damit nicht sechs Abfragen gleichzeitig ankommen. */
    private val tgSperre = Any()

    /** Grund, wenn Tradegate in diesem Lauf schon gestoert war (Netz, HTTP, keine JSON-Antwort): dann gleich Yahoo. */
    @Volatile private var tgStoerung: String? = null

    /** Kurs je Position. Ein Symbol gilt nur, wenn sein Kurs in EUR nahe am Kurs des Stands liegt (0,6- bis 1,6-fach). */
    private fun bewerte(ctx: Context, p: Position, fx: ConcurrentHashMap<String, Fx>): PosErgebnis {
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
        // Ab Fassung 29 neue Schluessel: alte Merker (Yahoo-Symbol, "nicht bei Tradegate") gelten nicht mehr.
        val schluessel = "yh2_$isin"
        val gemerkt = pr.getString(schluessel, null)
        val jetzt = System.currentTimeMillis()
        // Kurs = Mittelkurs von Tradegate (Geld/Brief, kleine Abfrage bei jedem Lauf), Vortag = Schluss bei Lang & Schwarz
        // (einmal am Tag geholt), wie getquin. Ohne L&S der Tradegate-Schluss.
        val isinG = isin.uppercase()
        val tgSchluessel = "tg2_$isinG"
        var tgGrund: String? = null
        if (ISIN_MUSTER.matches(isinG)) {
            if (jetzt - pr.getLong(tgSchluessel, 0L) <= 24 * 3600_000L) {
                tgGrund = "nicht gelistet"
            } else {
                val a = tgStoerung?.let { TgAntwort(null, false, it) } ?: synchronized(tgSperre) {
                    tgStoerung?.let { TgAntwort(null, false, it) } ?: tradegateAbfrage(isinG).also { Thread.sleep(80) }
                }
                val t = a.tg
                if (t != null) {
                    val kurs = t.mitte ?: t.last
                    val verh = if (p.kursStand > 0) kurs / p.kursStand else 1.0
                    if (verh >= 0.6 && verh <= 1.6) {
                        var quelle = "Tradegate"
                        val heute = if (tradegateHeute(jetzt, t)) {
                            val ls = lsVortag(ctx, isinG, jetzt)
                            val vortag = if (ls != null && ls / kurs > 0.8 && ls / kurs < 1.25) ls else t.close
                            if (vortag == ls) quelle = "Tradegate, Vortag L&S"
                            p.stueck * (kurs - vortag)
                        } else 0.0
                        return PosErgebnis(p, quelle, kurs, true, heute, "")
                    }
                    pr.edit().putLong(tgSchluessel, jetzt).apply()
                    tgGrund = "Kurs passt nicht"
                } else if (a.nichtGelistet) {
                    pr.edit().putLong(tgSchluessel, jetzt).apply()   // sicher kein Kurs dort: 24 h gemerkt
                    tgGrund = "nicht gelistet"
                } else {
                    tgStoerung = a.grund   // Netz, HTTP oder keine JSON-Antwort: diesmal Yahoo, beim naechsten Lauf wieder Tradegate
                    tgGrund = a.grund
                }
            }
        }
        if (gemerkt != null && gemerkt.startsWith("-|")) {
            val seit = gemerkt.removePrefix("-|").toLongOrNull() ?: 0L
            if (jetzt - seit < 24 * 3600_000L) return fest.copy(hinweis = KEIN_LIVE, tgGrund = tgGrund)
        }
        val liste = if (gemerkt != null && !gemerkt.startsWith("-|")) listOf(gemerkt) else try {
            kandidaten(isin, p.symbol)
        } catch (e: Exception) {
            return fest.copy(hinweis = "Yahoo nicht erreichbar", tgGrund = tgGrund)
        }
        for (s in liste) {
            try {
                val k = yahooKurs(s)
                val f = fxNachEur(k.waehrung, fx)
                val eur = k.preis * f.jetzt
                val verh = if (p.kursStand > 0) eur / p.kursStand else 1.0
                if (verh < 0.6 || verh > 1.6) continue
                if (gemerkt != s) pr.edit().putString(schluessel, s).apply()
                var quelle = "Yahoo $s"
                // Heute in Euro: gegen den L&S-Vortag (wie getquin), sonst Vortagesschluss x Wechselkurs des Vortags.
                val heute = if (heuteGehandelt(k.zeitS)) {
                    val ls = if (ISIN_MUSTER.matches(isinG)) lsVortag(ctx, isinG, jetzt) else null
                    when {
                        ls != null && ls / eur > 0.8 && ls / eur < 1.25 -> {
                            quelle += ", Vortag L&S"
                            p.stueck * (eur - ls)
                        }
                        k.vortag != null -> p.stueck * (eur - k.vortag * f.vortag)
                        else -> 0.0
                    }
                } else 0.0
                return PosErgebnis(p, quelle, eur, true, heute, "", tgGrund)
            } catch (e: Exception) {
                // naechstes Symbol
            }
        }
        if (gemerkt != null) {
            // Gemerktes Symbol passt nicht mehr: beim naechsten Mal neu suchen.
            pr.edit().remove(schluessel).apply()
            return fest.copy(hinweis = "Kurs passt nicht, suche neu", tgGrund = tgGrund)
        }
        pr.edit().putString(schluessel, "-|$jetzt").apply()
        return fest.copy(hinweis = KEIN_LIVE, tgGrund = tgGrund)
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
     * Handelstag, zu dem die Werte gehoeren (Mittag des Tages in ms), und ob gerade gehandelt wird.
     * Fenster Mo–Fr startMin bis endeMin (Minuten, Berliner Zeit; Standard L&S 07:30–23:05). Mo–Fr ab startMin ist es
     * der heutige Tag, sonst der letzte Werktag davor (Feiertage nicht beruecksichtigt).
     */
    private fun handelstag(jetzt: Long, startMin: Int = 7 * 60 + 30, endeMin: Int = 23 * 60 + 5): Pair<Long, Boolean> {
        val c = Calendar.getInstance(BERLIN).apply { timeInMillis = jetzt }
        val wt = c.get(Calendar.DAY_OF_WEEK)
        val werktag = wt != Calendar.SATURDAY && wt != Calendar.SUNDAY
        val min = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val imHandel = werktag && min >= startMin && min < endeMin
        if (!(werktag && min >= startMin)) {
            do {
                c.add(Calendar.DAY_OF_MONTH, -1)
            } while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY)
        }
        c.set(Calendar.HOUR_OF_DAY, 12); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis to imHandel
    }

    private val ISIN_MUSTER = Regex("^[A-Z]{2}[A-Z0-9]{9}[0-9]$")

    /** Tradegate: letzter Abschluss, Schluss des Vortags, Zahl der Abschluesse, Mittelkurs aus Geld/Brief (null ohne Quotes). */
    private data class TG(val last: Double, val close: Double, val abschluesse: Double?, val mitte: Double?)

    /**
     * Antwort von Tradegate. tg = Kurs; nichtGelistet = sicher kein Kurs dort (404 oder Antwort ohne last/close);
     * grund = warum nicht (fuer die Pruefliste), bei Stoerung z. B. "HTTP 403", "keine JSON-Antwort", "SocketTimeoutException".
     */
    private data class TgAntwort(val tg: TG?, val nichtGelistet: Boolean, val grund: String?)

    /**
     * Kurs von Tradegate (oeffentlich, ohne Schluessel). Ab Fassung 29: beide Adressen werden versucht, auch wenn die erste
     * keine JSON-Antwort liefert (bis Fassung 28 galt das als "nicht gelistet" und wurde 24 h gemerkt).
     */
    private fun tradegateAbfrage(isin: String): TgAntwort {
        var grund = "nicht erreichbar"
        for (basis in listOf("https://www.tradegatebsx.com", "https://www.tradegate.de")) {
            val text = try {
                holeText("$basis/refresh.php?isin=$isin", timeout = 5_000)
            } catch (e: Exception) {
                if (e is HttpFehler && e.code == 404) return TgAntwort(null, true, "nicht gelistet")
                grund = if (e is HttpFehler) "HTTP " + e.code else e.javaClass.simpleName
                continue
            }
            val o = try {
                JSONObject(text)
            } catch (e: Exception) {
                grund = "keine JSON-Antwort"
                continue
            }
            val last = zahl(o, "last")
            val close = zahl(o, "close")
            if (last == null || last <= 0 || close == null || close <= 0) return TgAntwort(null, true, "kein Kurs")
            val geld = zahl(o, "bid")
            val brief = zahl(o, "ask")
            // Abends ist die Spanne breit (z. B. 140,09/140,59), der letzte Abschluss springt dann zwischen Geld und Brief.
            val mitte = if (geld != null && brief != null && geld > 0 && brief >= geld && (brief - geld) / ((brief + geld) / 2) < 0.03)
                (geld + brief) / 2 else null
            return TgAntwort(TG(last, close, zahl(o, "executions"), mitte), false, null)
        }
        return TgAntwort(null, false, grund)
    }

    /** Wie bis Fassung 28 (fuer die MSCI-Zeile): null = dort kein Kurs; Stoerung wirft. */
    private fun tradegate(isin: String): TG? {
        val a = tradegateAbfrage(isin)
        if (a.tg != null || a.nichtGelistet) return a.tg
        throw IOException("Tradegate: " + a.grund)
    }

    /** Zaehlt der Tradegate-Kurs fuer heute? Mo–Fr ab 08:00 Berlin, mit Abschluessen oder Geld/Brief. */
    private fun tradegateHeute(jetzt: Long, t: TG): Boolean {
        val c = Calendar.getInstance(BERLIN).apply { timeInMillis = jetzt }
        val wt = c.get(Calendar.DAY_OF_WEEK)
        if (wt == Calendar.SATURDAY || wt == Calendar.SUNDAY) return false
        if (c.get(Calendar.HOUR_OF_DAY) < 8) return false
        return (t.abschluesse ?: 1.0) > 0.0 || t.mitte != null
    }

    // ---------- Lang & Schwarz (getquin rechnet mit diesen Kursen: Mittelkurs, Vortag = Schluss um 23:00) ----------

    private const val LS = "https://www.ls-tc.de/_rpc/json"

    private data class LsKurs(val mitte: Double?, val vortag: Double?)

    /** Instrument-ID bei L&S zur ISIN (gemerkt; nicht gefunden: 24 h gemerkt). null = nicht bei L&S. Netzfehler werfen. */
    private fun lsId(ctx: Context, isin: String): Long? {
        val p = prefs(ctx)
        val k = "ls_$isin"
        val jetzt = System.currentTimeMillis()
        val g = p.getString(k, null)
        if (g != null) {
            if (!g.startsWith("-|")) {
                g.toLongOrNull()?.let { return it }
            } else if (jetzt - (g.removePrefix("-|").toLongOrNull() ?: 0L) < 24 * 3600_000L) {
                return null
            }
        }
        val text = holeText("$LS/.lstc/instrument/search/main?q=$isin&localeId=2")
        val arr = try { JSONArray(text) } catch (e: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.optString("isin").equals(isin, ignoreCase = true)) continue
            val id = o.optLong("instrumentId", 0L).takeIf { it > 0 } ?: o.optLong("id", 0L)
            if (id > 0) {
                p.edit().putString(k, id.toString()).apply()
                return id
            }
        }
        p.edit().putString(k, "-|$jetzt").apply()
        return null
    }

    /** Tageschart der Mittelkurse bei L&S: letzter Mittelkurs und Schluss des Vortags (Linie "Vortag"). */
    private fun lsKurs(id: Long): LsKurs {
        val j = JSONObject(holeText("$LS/instrument/chart/dataForInstrument?instrumentId=$id&marketId=1&quotetype=mid&series=intraday&localeId=2"))
        var vortag: Double? = null
        val linien = j.optJSONObject("info")?.optJSONArray("plotlines")
        if (linien != null) {
            for (i in 0 until linien.length()) {
                val o = linien.optJSONObject(i) ?: continue
                if (o.optString("id") == "previousDay" || o.optString("label").startsWith("Vortag")) {
                    vortag = zahl(o, "value")
                    break
                }
            }
        }
        var mitte: Double? = null
        val daten = j.optJSONObject("series")?.optJSONObject("intraday")?.optJSONArray("data")
        if (daten != null && daten.length() > 0) {
            val letzter = daten.optJSONArray(daten.length() - 1)
            if (letzter != null && letzter.length() >= 2 && !letzter.isNull(1)) {
                mitte = letzter.optDouble(1).takeIf { !it.isNaN() && it > 0 }
            }
        }
        return LsKurs(mitte, vortag?.takeIf { it > 0 })
    }

    /** Schluss des Vortags bei L&S fuer den laufenden Handelstag, einmal je Tag geholt und gemerkt. null = nicht zu bekommen. */
    private fun lsVortag(ctx: Context, isin: String, jetzt: Long): Double? {
        val p = prefs(ctx)
        val tag = handelstag(jetzt).first
        val k = "lsv_$isin"
        val g = p.getString(k, null)?.split("|")
        if (g != null && g.size == 2 && g[0] == tag.toString()) return g[1].toDoubleOrNull()
        return try {
            val id = lsId(ctx, isin) ?: return null
            val v = lsKurs(id).vortag ?: return null
            p.edit().putString(k, "$tag|$v").apply()
            v
        } catch (e: Exception) {
            null
        }
    }

    private fun msciMerken(ctx: Context, preis: Double, vortag: Double, tag: Long, quelle: String, jetzt: Long) {
        prefs(ctx).edit().putString("m_preis", preis.toString()).putString("m_vortag", vortag.toString()).putLong("m_tag", tag)
            .putString("m_quelle", quelle).putLong("m_hol", jetzt).apply()
    }

    /**
     * MSCI World wie getquin: Mittelkurs von Lang & Schwarz gegen deren Schluss des Vortags (L&S handelt 07:30–23:00).
     * Ersatz: Mittelkurs von Tradegate gegen den L&S-Vortag bzw. den Tradegate-Schluss.
     * Waehrend der Handelszeit bei jedem Lauf; ausserhalb nur, wenn fuer den letzten Handelstag noch nichts gemerkt ist,
     * damit abends und am Wochenende die Werte des letzten Handelstags stehen bleiben.
     * Schlaegt alles fehl, bleibt der letzte gemerkte Kurs stehen (Grund in der Pruefliste).
     */
    fun msciHolen(ctx: Context) {
        val p = prefs(ctx)
        val jetzt = System.currentTimeMillis()
        val (tag, imHandel) = handelstag(jetzt)
        if (!imHandel && p.getString("m_quelle", "") == "LS" && p.getLong("m_tag", 0L) == tag) return
        var fehler = "L&S nicht erreichbar"
        try {
            val id = lsId(ctx, MSCI_ISIN)
            if (id == null) {
                fehler = "L&S kennt die ISIN nicht"
            } else {
                val k = lsKurs(id)
                if (k.mitte != null && k.vortag != null && k.mitte / k.vortag > 0.8 && k.mitte / k.vortag < 1.25) {
                    msciMerken(ctx, k.mitte, k.vortag, tag, "LS", jetzt)
                    p.edit().remove("m_fehler").apply()
                    return
                }
                fehler = "L&S ohne Kurs"
            }
        } catch (e: Exception) {
            fehler = if (e is HttpFehler) "L&S: HTTP " + e.code else "L&S nicht erreichbar"
        }
        try {
            val t = tradegate(MSCI_ISIN)
            if (t != null) {
                val kurs = t.mitte ?: t.last
                val ls = lsVortag(ctx, MSCI_ISIN, jetzt)
                val vortag = if (ls != null && ls / kurs > 0.8 && ls / kurs < 1.25) ls else t.close
                if (kurs / vortag > 0.8 && kurs / vortag < 1.25) {
                    msciMerken(ctx, kurs, vortag, tag, "TG", jetzt)
                    p.edit().putString("m_fehler", "$fehler, Ersatz Tradegate").apply()
                    return
                }
            }
            fehler += ", Tradegate ohne Kurs"
        } catch (e: Exception) {
            fehler += ", Tradegate nicht erreichbar"
        }
        p.edit().putString("m_fehler", fehler).apply()
    }

    /** Letzter gemerkter Kurs (L&S oder Tradegate); null, wenn noch keiner da ist oder der Handelstag mehr als 5 Tage zurueckliegt. */
    fun msci(ctx: Context): Msci? {
        val p = prefs(ctx)
        if (p.getString("m_quelle", "") !in listOf("LS", "TG")) return null   // Xetra-Werte aus Fassung 25 nicht mehr zeigen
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
        val q = if (p.getString("m_quelle", "") == "LS") "L&S, Mittelkurs" else "Tradegate"
        return "✓ MSCI World ($q): " + Format.preis(m.preis) + " €, Vortag " + (m.vortag?.let { Format.preis(it) } ?: "?") +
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
        val fx = ConcurrentHashMap<String, Fx>()
        tgStoerung = null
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
        // Bitunix-Konto des Bots (Paket 48): Equity in EUR zur Summe. Ab Fassung 29 nicht mehr in "Heute" (Christian 16.12.):
        // Ein- und Auszahlungen am selben Tag stecken darin mit, und "Heute" soll die Kursbewegung der Depots zeigen.
        // Die Veraenderung seit Mitternacht steht nur noch in der Pruefliste.
        var kontoEur = 0.0
        var kontoAusfall = 0
        var kontoText: String? = null
        val konto = try { konto(ctx) } catch (e: Exception) { null }
        if (konto != null) {
            val kurs = eurUsdt(ctx)
            if (kurs != null && kurs > 0) {
                kontoEur = konto.usdt / kurs
                if (konto.alt) kontoAusfall = 1
                val kontoProzent = if (konto.tagesbeginn != null && konto.tagesbeginn > 0 && heuteGehandelt(konto.zeit / 1000))
                    (konto.usdt - konto.tagesbeginn) / konto.tagesbeginn * 100.0 else null
                kontoText = (if (konto.alt) "– " else "✓ ") + "Bitunix (V11): Stand " + Format.uhrzeit(konto.zeit) +
                    ", EUR/USDT " + Format.preis(kurs) +
                    (kontoProzent?.let { ", Konto seit 00:00 " + Format.prozent(it) + " (zählt zur Summe, nicht zu Heute)" }
                        ?: ", zählt zur Summe, nicht zu Heute") +
                    (if (konto.alt) " – Messung alt" else "")
            } else {
                kontoAusfall = 1
                kontoText = "– Bitunix (V11): kein EUR/USDT-Kurs, nicht in der Summe"
            }
        }
        val summe = b.konten + ergebnisse.sumOf { it.p.stueck * it.kursEur } + kontoEur
        val heute = ergebnisse.sumOf { it.heuteEur }   // ab Fassung 29 ohne Bitunix (Veraenderung des Kontos nur in der Pruefliste)
        val basis = summe - kontoEur - heute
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

    /** Pruefliste fuer die Einstellungen: je Wert Quelle, Kurs live, Kurs des Stands und Heute in %. Ohne Betraege des Bestands. */
    fun pruefliste(a: VermoegenAnzeige): String {
        if (a.liste.isEmpty()) return "Kein Bestand geladen."
        val werte = a.liste.filter { it.p.art != "Cash" }
        val zeilen = werte.map { e ->
            val abw = if (e.p.kursStand > 0) (e.kursEur / e.p.kursStand - 1.0) * 100.0 else 0.0
            val wert = e.p.stueck * e.kursEur
            val heuteP = if (e.live && e.heuteEur != 0.0 && wert - e.heuteEur > 0) e.heuteEur / (wert - e.heuteEur) * 100.0 else null
            (if (e.live) "✓ " else "– ") + e.p.name.take(22) + ": " + e.quelle +
                (if (e.live) " " + Format.preis(e.kursEur) + " € (" + Format.prozent(abw) + " zum Stand" +
                    (heuteP?.let { ", heute " + Format.prozent(it) } ?: "") + ")" else "") +
                (if (e.hinweis.isNotBlank()) " – " + e.hinweis else "")
        }
        val mitIsin = werte.filter { ISIN_MUSTER.matches(it.p.isin.replace("-", "").uppercase()) }
        val tg = mitIsin.count { it.quelle.startsWith("Tradegate") }
        val gruende = mitIsin.mapNotNull { it.tgGrund }.groupingBy { it }.eachCount()
        val tgZeile = "Tradegate: $tg von ${mitIsin.size} Werten" +
            (if (gruende.isEmpty()) "" else "; sonst " + gruende.entries.joinToString(", ") { "${it.key} (${it.value})" }) + "\n"
        return "Live ${a.live} von ${a.gesamt} Wertpapieren, Stand der Depots: ${a.kurseStand ?: "?"}\n" +
            "Bargeld, Tagesgeld und Verrechnungskonto sind in der Summe enthalten (ohne Kurs, daher nicht mitgezählt).\n" +
            "Heute (in Euro): Tradegate-Mittelkurs gegen den Vortagesschluss bei L&S (wie getquin, sonst Tradegate-Schluss); " +
            "Ersatz Yahoo gegen den L&S-Vortag bzw. den Vortagesschluss mit dem Wechselkurs des Vortags; Bitcoin seit 01:00. " +
            "Das Bitunix-Konto zählt zur Summe, aber nicht zu Heute.\n" +
            tgZeile +
            (a.kontoText?.let { it + "\n" } ?: "") +
            (a.msciText?.let { it + "\n" } ?: "") +
            zeilen.joinToString("\n")
    }
}
