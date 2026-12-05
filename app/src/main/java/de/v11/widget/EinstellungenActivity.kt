package de.v11.widget

import android.app.Activity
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
        ergebnis.text = "Letzter Kurs: " + Format.uhrzeit(p.getLong("kurs_zeit", 0L)) +
            (if (fz > 0) "\nLetzter Fehler " + Format.uhrzeit(fz) + ": " + (p.getString("fehler_text", "") ?: "") else "")

        findViewById<Button>(R.id.speichern).setOnClickListener {
            val b = basis.text.toString().trim()
            val s = symbol.text.toString().trim().uppercase().ifBlank { Daten.SYMBOL_STANDARD }
            if (b.isNotEmpty() && !b.startsWith("https://")) {
                ergebnis.text = getString(R.string.nur_https)
                return@setOnClickListener
            }
            val e = p.edit().putString("basis", b).putString("symbol", s).putBoolean("betraege", betraege.isChecked)
            val t = token.text.toString().trim()
            if (t.isNotEmpty()) e.putString("token", t)
            if (b.isEmpty()) e.remove("token")
            e.apply()
            token.setText("")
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
                            "\nV11 nicht erreichbar: " + (ex.message ?: "Fehler")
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
}
