package de.v11.widget

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager

/**
 * Unsichtbar: Tippen auf das Vermoegen startet sie. Sie schaltet "ausgeblendet" um, zeichnet beide Widgets
 * aus dem Speicher neu (ohne Netz, also sofort) und schliesst sich. Ausgeblendet werden die Vermoegenssumme,
 * der Euro-Betrag bei "Heute" und der USDT-Betrag des Bots; Prozent und R bleiben sichtbar.
 */
class VerbergenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        val ctx = applicationContext
        try {
            Daten.verbergenUmschalten(ctx)
            V11Widget.zeichnen(ctx, Daten.ausSpeicher(ctx))
            if (VermoegenWidget.vorhanden(ctx)) VermoegenWidget.zeichnen(ctx, Vermoegen.ausSpeicher(ctx))
        } catch (e: Exception) {
            // nur Anzeige
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
