# V11 Widget

Android-Widget für den Startbildschirm: BTC-Kurs (Binance-Perp, 24h-Änderung) und, wenn eingerichtet, der Stand des V11-Bots (läuft/Pause, offene Trades, Ergebnis heute).

- Nur Anzeige. Die App setzt keine Orders und ändert nichts am Bot.
- Kurs: öffentliche Binance-Schnittstelle, ohne Schlüssel.
- V11-Stand: eigener Lesezugang `GET <Dashboard>/widget-api/stand` mit einem Widget-Schlüssel (nicht das Dashboard-Passwort). Adresse und Schlüssel gibt Christian in der App ein; sie stehen nicht im Code.
- Aktualisierung alle 15 Minuten (Android-Grenze für Hintergrundarbeit); Tippen auf den Kurs lädt sofort neu, Tippen auf die V11-Zeile öffnet das Dashboard.
- Größe (ab Android 12 wählt der Startbildschirm selbst): klein unter 150 dp Höhe, normal ab 150 dp, hoch ab 240 dp Höhe (große Schrift, jede offene Position mit R in einer Zeile), breit ab 250 dp Breite und 110 dp Höhe (zweispaltig).

## Bauen

GitHub Actions baut bei jedem Push auf `main` die APK und hängt sie an ein Release (`V11-Widget-<Nummer>.apk` mit Prüfsumme).

Signiert wird mit dem festen Schlüssel aus `signing/` (bewusst im privaten Repo, Entscheidung 05.12.2026). Neue Fassungen lassen sich deshalb direkt über die alte installieren.

## Format des Lesezugangs (v11.widget.v1)

```json
{
  "schema": "v11.widget.v1",
  "stand_utc": "2026-12-05T06:00:00Z",
  "bot": {"modus": "LIVE", "pause_grund": null},
  "offen": [{"coin": "BTC", "seite": "long", "r": 0.4}],
  "heute": {"usdt": 12.4, "r": 0.8, "trades": 2}
}
```
