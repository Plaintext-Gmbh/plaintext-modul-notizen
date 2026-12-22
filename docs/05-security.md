# 05 · Security

## Rollen und Rechte

- Seite für USER, ADMIN und ROOT. Einstellungen nur für ADMIN und ROOT.
- Mandant und Benutzer kommen aus der Anmeldung, nie aus der Anfrage. Der Dateipfad wird aus bereinigten Segmenten gebaut.

## Daten und Vertrauensgrenzen

- Frei geschriebener Text, kann Personendaten enthalten. Eine Obergrenze an Zeichen schützt die Ablage.
- Wer Zugriff auf die Speicher-Ablage selbst hat, liest dort alle Notizen.

## Geheimnisse und Risiken

- Kein Geheimnis im Repo. Zugangsdaten der Ablage verwaltet die Hülle.
- Risiko: Ist die Ablage nicht erreichbar, lässt sich nicht speichern. Die Seite meldet das.
