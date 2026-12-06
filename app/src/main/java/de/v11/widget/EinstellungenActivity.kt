package de.v11.widget

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView

/**
 * Einstellungen: Adresse des Dashboards und Widget-Schluessel (nur Lesezugang, nicht das Dashboard-Passwort).
 * Beides gibt Christian selbst ein. Gespeichert wird nur in den privaten App-Einstellungen auf dem Handy.
 */
class EinstellungenActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_einstellungen)
        val p = Daten.prefs(this)
        val basis = findViewById<EditText>(R.id.basis)
        val token = findViewById<EditText>(R.id.token)
        val symbol = findViewById<EditText>(R.id.symbol)
        val betraege = findViewById<CheckBox>(R.id.betraege)
        val ergebnis = findViewById<TextView>(R.id.ergebnis)

        basis.setText(p.getString("basis", ""))
        symbol.setText(p.getString("symbol", Daten.SYMBOL_STANDARD))
        betraege.isChecked = p.getBoolean("betraege", true)
        val tokenInfo = findViewById<TextView>(R.id.token_info)
        val zeigeToken = { schluesselInfo(token, tokenInfo, p.getString("token", "") ?: "", p.getBoolean("v11_schluessel_falsch", false)) }
        beobachte(token, zeigeToken)
        zeigeToken()
        val fz = p.getLong("fehler_zeit", 0L)
        val vz = p.getLong("v11_fehler_zeit", 0L)
        ergebnis.text = "Letzter Kurs: " + Format.uhrzeit(p.getLong("kurs_zeit", 0L)) +
            (if (fz > 0) "\nLetzter Fehler " + Format.uhrzeit(fz) + ": " + (p.getString("fehler_text", "") ?: "") else "") +
            (if (vz > 0 && !p.getString("basis", "").isNullOrBlank()) "\nLetzter V11-Fehler " + Format.uhrzeit(vz) + ": " + (p.getString("v11_fehler_text", "") ?: "") else "")

        val vbasis = findViewById<EditText>(R.id.vbasis)
        val vtoken = findViewById<EditText>(R.id.vtoken)
        val vergebnis = findViewById<TextView>(R.id.vergebnis)
        vbasis.setText(p.getString("v_basis", ""))
        val vtokenInfo = findViewById<TextView>(R.id.vtoken_info)
        val zeigeVtoken = { schluesselInfo(vtoken, vtokenInfo, p.getString("v_token", "") ?: "", p.getBoolean("v_schluessel_falsch", false)) }
        beobachte(vtoken, zeigeVtoken)
        zeigeVtoken()
        val auto = findViewById<CheckBox>(R.id.auto_verbergen)
        auto.isChecked = Daten.autoVerbergen(this)
        auto.setOnCheckedChangeListener { _, an ->
            // Sofort speichern; beim Einschalten zaehlen die 5 Minuten ab jetzt, beim Ausschalten bleibt es, wie es gerade ist.
            val jetztVerborgen = Daten.verborgen(this)
            val e = p.edit().putBoolean("auto_verbergen", an)
            if (an) e.putLong("sichtbar_bis", System.currentTimeMillis() + Daten.SICHTBAR_MS) else e.putBoolean("verborgen", jetztVerborgen)
            e.apply()
            if (an && !p.getBoolean("verborgen", false)) Planer.verbergenNach(this, Daten.SICHTBAR_MS) else Planer.verbergenAbbrechen(this)
            V11Widget.zeichnen(this, Daten.ausSpeicher(this))
            if (VermoegenWidget.vorhanden(this)) VermoegenWidget.zeichnen(this, Vermoegen.ausSpeicher(this))
        }
        val bq = p.getString("v_bestand_quelle", null)
        if (bq != null) vergebnis.text = "Bestand von: " + bq + ", geladen " + Format.uhrzeit(p.getLong("v_bestand_zeit", 0L)) +
            (p.getString("v_fehler_text", null)?.let { "\nLetzter Fehler: $it" } ?: "")

        findViewById<Button>(R.id.vpruefen).setOnClickListener {
            val b = Daten.adresseNormal(vbasis.text.toString())
            if (b == null) {
                vergebnis.text = getString(R.string.nur_https)
                return@setOnClickListener
            }
            vbasis.setText(b)
            val e = p.edit().putString("v_basis", b)
            val t = Daten.schluesselNormal(vtoken.text.toString())
            if (t.isNotEmpty()) e.putString("v_token", t)
            if (b.isEmpty()) e.remove("v_token")
            e.apply()
            Vermoegen.freigeben(this)
            val benutzt = welcherSchluessel(t, p.getString("v_token", "") ?: "")
            vtoken.setText("")
            vtoken.error = null
            zeigeVtoken()
            vergebnisLaden(vergebnis, benutzt) {
                if (p.getBoolean("v_schluessel_falsch", false)) schluesselFalsch(vtoken)
                zeigeVtoken()
            }
        }

        findViewById<Button>(R.id.vdatei).setOnClickListener {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(i, DATEI_WAHL)
            } catch (ex: Exception) {
                vergebnis.text = "Dateiauswahl nicht verfügbar: " + (ex.message ?: "")
            }
        }

        findViewById<Button>(R.id.speichern).setOnClickListener {
            val b = Daten.adresseNormal(basis.text.toString())
            val s = symbol.text.toString().trim().uppercase().ifBlank { Daten.SYMBOL_STANDARD }
            if (b == null) {
                ergebnis.text = getString(R.string.nur_https)
                return@setOnClickListener
            }
            basis.setText(b)
            val e = p.edit().putString("basis", b).putString("symbol", s).putBoolean("betraege", betraege.isChecked)
            val t = Daten.schluesselNormal(token.text.toString())
            if (t.isNotEmpty()) e.putString("token", t)
            if (b.isEmpty()) e.remove("token")
            e.apply()
            Daten.v11Freigeben(this)
            val benutzt = welcherSchluessel(t, p.getString("token", "") ?: "")
            token.setText("")
            token.error = null
            zeigeToken()
            ergebnis.text = getString(R.string.teste)
            Thread {
                val text = try {
                    val k = Daten.holeKurs(s)
                    var z = "Kurs $s: " + Format.preis(k.preis) + " (heute " + Format.prozent(k.tag) + ", 24h " + Format.prozent(k.prozent24) + ")"
                    val tk = p.getString("token", "") ?: ""
                    if (b.isNotEmpty() && tk.isNotEmpty()) {
                        z += try {
                            val v = Daten.holeV11(b, tk)
                            "\nV11: " + v.modus + ", " + v.offen + " offen" + (if (v.kontoDa) ", Bitunix-Kontostand kommt mit" else "")
                        } catch (ex: Exception) {
                            "\nV11: " + Daten.v11Fehler(this, ex) + " (benutzt: $benutzt)"
                        }
                    } else {
                        z += "\nV11 nicht eingerichtet (nur Kurs)."
                    }
                    z
                } catch (ex: Exception) {
                    "Kurs nicht erreichbar: " + (ex.message ?: "Fehler")
                }
                runOnUiThread {
                    ergebnis.text = text
                    if (p.getBoolean("v11_schluessel_falsch", false)) schluesselFalsch(token)
                    zeigeToken()
                }
                Planer.regelmaessig(this)
                Planer.sofort(this)
            }.start()
        }
    }

    /** Welcher Schluessel beim Test benutzt wird: der eben eingetippte oder der gespeicherte. Nur die letzten 4 Zeichen. */
    private fun welcherSchluessel(neu: String, gespeichert: String): String = when {
        neu.isNotEmpty() -> "neuer Schlüssel " + ende(neu)
        gespeichert.isNotEmpty() -> "gespeicherter Schlüssel " + ende(gespeichert)
        else -> "kein Schlüssel"
    }

    private fun ende(t: String): String = "…" + t.takeLast(4)

    /** Zeigt unter dem Feld, welcher Schluessel benutzt wird. Nie den ganzen Schluessel, hoechstens die letzten 4 Zeichen. */
    private fun schluesselInfo(feld: EditText, info: TextView, gespeichert: String, falsch: Boolean) {
        val neu = Daten.schluesselNormal(feld.text.toString())
        var rot = false
        info.text = when {
            neu.isNotEmpty() && neu.length != 32 -> { rot = true; getString(R.string.schluessel_neu_laenge, neu.length, ende(neu)) }
            neu.isNotEmpty() -> getString(R.string.schluessel_neu, neu.length, ende(neu))
            gespeichert.isNotEmpty() && falsch -> { rot = true; getString(R.string.schluessel_war_falsch, ende(gespeichert)) }
            gespeichert.isNotEmpty() -> getString(R.string.schluessel_gespeichert, ende(gespeichert))
            else -> getString(R.string.schluessel_keiner)
        }
        info.setTextColor(Color.parseColor(if (rot) "#F23645" else "#9E9E9E"))
        feld.hint = when {
            gespeichert.isNotEmpty() && falsch -> getString(R.string.token_neu_eintippen)
            gespeichert.isNotEmpty() -> getString(R.string.token_gespeichert, ende(gespeichert))
            else -> ""
        }
    }

    /** Nach "Schluessel falsch": Feld leeren, rot markieren und zum Eintippen bereit machen. */
    private fun schluesselFalsch(feld: EditText) {
        feld.setText("")
        feld.error = getString(R.string.schluessel_falsch_feld)
        feld.requestFocus()
    }

    private fun beobachte(feld: EditText, neuZeigen: () -> Unit) {
        feld.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = neuZeigen()
        })
    }

    private fun vergebnisLaden(vergebnis: TextView, benutzt: String? = null, danach: (() -> Unit)? = null) {
        vergebnis.text = getString(R.string.teste)
        Thread {
            val text = try {
                val a = Vermoegen.holen(this, erzwingen = true)
                VermoegenWidget.zeichnen(this, a)
                Planer.sofort(this)   // zeichnet auch das Kurs-Widget mit dem Vermoegen neu
                val mit = if (benutzt != null && a.fehler != null) " (benutzt: $benutzt)" else ""
                if (a.summe == null) {
                    "Kein Bestand: " + (a.fehler ?: "weder Server noch Datei eingerichtet") + mit
                } else {
                    "Summe " + Format.euro(a.summe) + ", heute " + Format.euro(a.heuteEur ?: 0.0, vorzeichen = true) +
                        (a.fehler?.let { "\nServer: $it$mit (es zählt der zuletzt geladene Bestand)" } ?: "") + "\n\n" + Vermoegen.pruefliste(a)
                }
            } catch (ex: Exception) {
                "Fehler: " + (ex.message ?: ex.javaClass.simpleName)
            }
            runOnUiThread {
                vergebnis.text = text
                danach?.invoke()
            }
        }.start()
    }

    @Deprecated("startActivityForResult reicht hier")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != DATEI_WAHL || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val vergebnis = findViewById<TextView>(R.id.vergebnis)
        try {
            val text = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: throw IllegalStateException("leer")
            if (text.length > 200_000) throw IllegalStateException("Datei zu groß")
            val b = Vermoegen.speichereBestand(this, text, "Datei")
            vergebnis.text = "Bestand geladen: ${b.positionen.size} Werte, Stand ${b.kurseStand ?: "?"}"
            vergebnisLaden(vergebnis)
        } catch (ex: Exception) {
            vergebnis.text = "Datei passt nicht: " + (ex.message ?: ex.javaClass.simpleName)
        }
    }

    companion object {
        private const val DATEI_WAHL = 7
    }
}
