# 04 · Änderungen

Neueste oben. Frühere Änderungen stehen in der git-Historie.

| Datum | Version | Karte / PR | Was und warum |
|---|---|---|---|
| 01.01.2027 | nächste | Karte 3458 | Mehrere Notizen, Auswahl mit Suche, Titel, Löschen mit Rückfrage. Speichern prüft den Stand und meldet einen Konflikt. Annahme vom Telefon, ab Werk aus. Seite als Thymeleaf statt JSF, damit entfällt `PlaintextPrimeUnitTest`. Braucht root ab 3.248.0. |
| 31.12.2026 | nächste | Karte 3439 | Einstellungen: ROOT wählt den Ordner im Dialog der gemeinsamen Dateiansicht aus, statt ihn zu tippen. Braucht plaintext-modul-files ab 1.9.0 in der Auswahl der Instanz, ohne Bezug im POM. Fehlt es, sagt die Seite das, Eintippen geht weiter. |
| 25.12.2026 | nächste | Karte 3238 | Übersetzungen an die übrigen Module angeglichen. |
| 24.12.2026 | nächste | Karte 3154 | Texte der Seiten laufen über `i18n.t`, Seeds für Englisch, Französisch und Italienisch in `i18n/*.csv`. Texte aus Java-Code bleiben deutsch (Karte 3189). |
| 24.12.2026 | nächste | Karte 3166 | Test `PlaintextPrimeUnitTest` prüft die JSF-Seiten beim Bauen gegen die gemeinsamen Regeln (plaintext-primeunit 0.1.2). Der Bestand ist in `primeunit-frozen.txt` eingefroren. Keine Änderung zur Laufzeit. |
| 22.12.2026 | nächste | Karte 3045 | Farben aus den Tokens der Hülle, im Dunkelmodus lesbar. Dazu die Modul-Doku nach arc42. |
