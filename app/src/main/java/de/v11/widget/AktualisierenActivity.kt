package de.v11.widget

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager

/**
 * Unsichtbar: Tippen aufs Widget startet sie. Sie zeigt sofort "laedt …", holt den Kurs und schliesst sich erst danach
 * (hoechstens nach 12 s). So laeuft der Abruf im Vordergrund und wird von Android nicht eingefroren oder vom Netz getrennt.
 * Beruehrungen gehen durch sie hindurch an den Startbildschirm.
 */
class AktualisierenActivity : Activity() {
    private var fertig = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        val ctx = applicationContext
        try {
            V11Widget.zeichnen(ctx, Daten.ausSpeicher(ctx), laedt = true)
        } catch (e: Exception) {
            // nur Anzeige
        }
        val vermoegen = try { Vermoegen.aktiv(ctx) } catch (e: Exception) { false }
        if (vermoegen) try {
            VermoegenWidget.zeichnen(ctx, Vermoegen.ausSpeicher(ctx), laedt = true)
        } catch (e: Exception) {
            // nur Anzeige
        }
        val haupt = Handler(Looper.getMainLooper())
        haupt.postDelayed({ schliessen() }, if (vermoegen) 25_000 else 12_000)
        Thread {
            var anzeige: Anzeige? = null
            try {
                anzeige = Daten.holen(ctx)
                V11Widget.zeichnen(ctx, anzeige)
            } catch (e: Exception) {
                Daten.fehlerMerken(ctx, e)
            }
            if (vermoegen) try {
                VermoegenWidget.zeichnen(ctx, Vermoegen.holen(ctx))
                anzeige?.let { V11Widget.zeichnen(ctx, it) }   // grosse Fassung zeigt das Vermoegen mit
            } catch (e: Exception) {
                Daten.fehlerMerken(ctx, e)
            }
            haupt.post { schliessen() }
        }.start()
    }

    private fun schliessen() {
        if (fertig) return
        fertig = true
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
