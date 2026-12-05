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
    val heuteUsdt: Double?,
    val heuteR: Double?,
)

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
            if (code != 200) throw IOException("HTTP $code")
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

    fun holeV11(basis: String, token: String, schnell: Boolean = false): V11Stand {
        if (!basis.startsWith("https://")) throw IOException("Adresse muss mit https:// beginnen")
        val j = JSONObject(holeText(basis.trimEnd('/') + "/widget-api/stand", token, schnell))
        if (j.optString("schema") != "v11.widget.v1") throw IOException("unbekanntes Format")
        val bot = j.getJSONObject("bot")
        val offen = j.optJSONArray("offen")
        val teile = mutableListOf<String>()
        if (offen != null) {
            for (i in 0 until offen.length()) {
                val o = offen.getJSONObject(i)
                val r = if (o.isNull("r")) "" else " " + Format.r(o.getDouble("r"))
                teile.add(o.optString("coin") + " " + o.optString("seite") + r)
            }
        }
        val heute = j.optJSONObject("heute")
        return V11Stand(
            modus = bot.optString("modus", "?"),
            grund = if (bot.isNull("pause_grund")) null else bot.optString("pause_grund"),
            offen = offen?.length() ?: 0,
            offenText = teile.joinToString(", "),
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
            try {
                v11 = holeV11(basis, token, schnell)
            } catch (e: Exception) {
                fehler = e.message ?: "nicht erreichbar"
            }
        }
        return Anzeige(symbol, kurs, zeit, v11, fehler, eingerichtet, p.getBoolean("betraege", true), kursFehler)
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

    /** Letzter Stand ohne Netz, z. B. fuer die Anzeige "laedt" direkt nach dem Tippen. */
    fun ausSpeicher(ctx: Context): Anzeige {
        val p = prefs(ctx)
        val basis = p.getString("basis", "") ?: ""
        val token = p.getString("token", "") ?: ""
        return Anzeige(
            p.getString("symbol", SYMBOL_STANDARD) ?: SYMBOL_STANDARD, gespeicherterKurs(ctx), p.getLong("kurs_zeit", 0L),
            null, null, basis.isNotBlank() && token.isNotBlank(), p.getBoolean("betraege", true),
        )
    }
}
