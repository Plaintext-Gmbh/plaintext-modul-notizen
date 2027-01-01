# 05 · Security

## Rollen und Rechte

- Seite für USER, ADMIN und ROOT. Einstellungen nur für ADMIN und ROOT, am Server geprüft.
- Jede Person sieht nur ihre eigenen Notizen. Mandant und Benutzer kommen aus der Anmeldung, nie aus der Anfrage. Eine fremde und eine unbekannte Kennung geben dieselbe Antwort 404.
- Telefon: nur mit API-Token mit Schreibrecht (`SCOPE_WRITE`) und Modulrolle `notizen`. Eine Sitzung im Browser gilt dort nicht. Der Endpunkt legt nur an, er liest nichts aus.
- Ordner einer Ablage auflisten (`GET /notizen/api/ablage/{ablage}/dateien`, Karte 3439) darf nur ROOT, denn eine Ablage gehört der ganzen Instanz. ADMIN tippt den Ordner ein. Die Antwort enthält nie Dateien. Ordner, deren Namen die Bereinigung ändern würde (Leerzeichen, Sonderzeichen, Punkt am Anfang), fehlen darin.

## Daten und Vertrauensgrenzen

- Frei geschriebener Text, kann Personendaten enthalten. Obergrenzen an Zeichen schützen die Ablage.
- Der Dateipfad entsteht aus bereinigten Segmenten und einer streng geprüften Kennung (`erste` oder UUID). Der Titel steht nur in der Datei.
- Titel und Text stehen in keinem Log, keiner Adresse und keiner Fehlermeldung. Der Suchtext geht im Körper der Anfrage.
- Wer Zugriff auf die Speicher-Ablage selbst hat, liest dort alle Notizen.

## Geheimnisse und Risiken

- Kein Geheimnis im Repo. Zugangsdaten der Ablage verwaltet die Hülle.
- Ist die Ablage nicht erreichbar, lässt sich nicht speichern. Die Seite meldet das und versucht es weiter.
- Die Prüfung gegen gleichzeitiges Speichern gilt innerhalb einer laufenden Instanz. Zwei Instanzen auf derselben Ablage haben zwischen Lesen und Schreiben einen kurzen Spalt.
- Bestand: Die Datei der ersten Notiz ersetzt Sonderzeichen im Benutzernamen durch `_`. Zwei Namen, die sich nur darin unterscheiden (`a+b` und `a_b`), teilten sich schon bisher diese eine Datei. Die Ordner der weiteren Notizen sind eindeutig.
- Löscht jemand eine gesprochene Notiz und das Telefon schickt sie danach nochmals, entsteht sie neu.
