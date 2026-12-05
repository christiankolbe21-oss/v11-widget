package de.v11.widget

import android.app.Activity
import android.os.Bundle

/**
 * Unsichtbar: Tippen aufs Widget startet sie. Sie zeigt sofort "laedt …", holt den Kurs in einem eigenen Faden
 * und schliesst sich gleich wieder. So wartet das Neuladen nicht auf die Hintergrund-Warteschlange von Android.
 */
class AktualisierenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = applicationContext
        try {
            V11Widget.zeichnen(ctx, Daten.ausSpeicher(ctx), laedt = true)
        } catch (e: Exception) {
            // nur Anzeige
        }
        Thread {
            try {
                V11Widget.zeichnen(ctx, Daten.holen(ctx))
            } catch (e: Exception) {
                Planer.sofort(ctx)
            }
        }.start()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
