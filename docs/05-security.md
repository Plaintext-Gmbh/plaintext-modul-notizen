# 05 · Security

## Rollen und Rechte

- Seite für USER, ADMIN und ROOT. Einstellungen nur für ADMIN und ROOT.
- Ordner einer Ablage auflisten (`GET /notizen/api/ablage/{ablage}/dateien`, Karte 3439) darf nur ROOT, denn eine Ablage gehört der ganzen Instanz. ADMIN tippt den Ordner wie bisher ein. Die Antwort enthält nie Dateien. Ordner, deren Namen die Bereinigung ändern würde (Leerzeichen, Sonderzeichen, Punkt am Anfang), fehlen darin.
- Mandant und Benutzer kommen aus der Anmeldung, nie aus der Anfrage. Der Dateipfad wird aus bereinigten Segmenten gebaut.

## Daten und Vertrauensgrenzen

- Frei geschriebener Text, kann Personendaten enthalten. Eine Obergrenze an Zeichen schützt die Ablage.
- Wer Zugriff auf die Speicher-Ablage selbst hat, liest dort alle Notizen.

## Geheimnisse und Risiken

- Kein Geheimnis im Repo. Zugangsdaten der Ablage verwaltet die Hülle.
- Risiko: Ist die Ablage nicht erreichbar, lässt sich nicht speichern. Die Seite meldet das.
