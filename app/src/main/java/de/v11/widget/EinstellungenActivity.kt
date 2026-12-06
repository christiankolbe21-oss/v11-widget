package de.v11.widget

import android.app.Activity
import android.content.Intent
import android.os.Bundle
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
        if (!p.getString("token", "").isNullOrBlank()) token.hint = getString(R.string.token_gespeichert)
        val fz = p.getLong("fehler_zeit", 0L)
        val vz = p.getLong("v11_fehler_zeit", 0L)
        ergebnis.text = "Letzter Kurs: " + Format.uhrzeit(p.getLong("kurs_zeit", 0L)) +
            (if (fz > 0) "\nLetzter Fehler " + Format.uhrzeit(fz) + ": " + (p.getString("fehler_text", "") ?: "") else "") +
            (if (vz > 0 && !p.getString("basis", "").isNullOrBlank()) "\nLetzter V11-Fehler " + Format.uhrzeit(vz) + ": " + (p.getString("v11_fehler_text", "") ?: "") else "")

        val vbasis = findViewById<EditText>(R.id.vbasis)
        val vtoken = findViewById<EditText>(R.id.vtoken)
        val vergebnis = findViewById<TextView>(R.id.vergebnis)
        vbasis.setText(p.getString("v_basis", ""))
        if (!p.getString("v_token", "").isNullOrBlank()) vtoken.hint = getString(R.string.token_gespeichert)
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
            vtoken.setText("")
            if (!p.getString("v_token", "").isNullOrBlank()) vtoken.hint = getString(R.string.token_gespeichert)
            vergebnisLaden(vergebnis)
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
            token.setText("")
            if (!p.getString("token", "").isNullOrBlank()) token.hint = getString(R.string.token_gespeichert)
            ergebnis.text = getString(R.string.teste)
            Thread {
                val text = try {
                    val k = Daten.holeKurs(s)
                    var z = "Kurs $s: " + Format.preis(k.preis) + " (heute " + Format.prozent(k.tag) + ", 24h " + Format.prozent(k.prozent24) + ")"
                    val tk = p.getString("token", "") ?: ""
                    if (b.isNotEmpty() && tk.isNotEmpty()) {
                        z += try {
                            val v = Daten.holeV11(b, tk)
                            "\nV11: " + v.modus + ", " + v.offen + " offen"
                        } catch (ex: Exception) {
                            "\nV11: " + Daten.v11Fehler(this, ex)
                        }
                    } else {
                        z += "\nV11 nicht eingerichtet (nur Kurs)."
                    }
                    z
                } catch (ex: Exception) {
                    "Kurs nicht erreichbar: " + (ex.message ?: "Fehler")
                }
                runOnUiThread { ergebnis.text = text }
                Planer.regelmaessig(this)
                Planer.sofort(this)
            }.start()
        }
    }

    private fun vergebnisLaden(vergebnis: TextView) {
        vergebnis.text = getString(R.string.teste)
        Thread {
            val text = try {
                val a = Vermoegen.holen(this, erzwingen = true)
                VermoegenWidget.zeichnen(this, a)
                Planer.sofort(this)   // zeichnet auch das Kurs-Widget mit dem Vermoegen neu
                if (a.summe == null) {
                    "Kein Bestand: " + (a.fehler ?: "weder Server noch Datei eingerichtet")
                } else {
                    "Summe " + Format.euro(a.summe) + ", heute " + Format.euro(a.heuteEur ?: 0.0, vorzeichen = true) +
                        (a.fehler?.let { "\nServer: $it (es zählt der zuletzt geladene Bestand)" } ?: "") + "\n\n" + Vermoegen.pruefliste(a)
                }
            } catch (ex: Exception) {
                "Fehler: " + (ex.message ?: ex.javaClass.simpleName)
            }
            runOnUiThread { vergebnis.text = text }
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
