# 02 · Systemkontext

![Kontext](kontext.drawio.svg)

## Nachbarn und Schnittstellen

| Nachbar | Richtung | Schnittstelle | Zweck |
|---|---|---|---|
| Benutzer | ruft | Seite `notizen.html` (Thymeleaf) | Notizen lesen, schreiben, suchen, löschen |
| ADMIN, ROOT | ruft | `notizen.html?ansicht=einstellungen` | Ablage und Ordner wählen, prüfen |
| Telefon | ruft | `POST /api/gespraechsnotizen` mit API-Token | Gesprochene Notiz ablegen |
| Hülle `plaintext-root` | stellt bereit | `PlaintextSecurity`, `ISettingsService`, `modulRolle`, Bausteine der Seiten | Benutzer, Mandant, Rechte, Einstellungen `notizen.ablage` und `notizen.ordner` |
| Speicher-Ablage | wird genutzt | `DateiAblagenRegister`, `DateiAblage` | Markdown-Dateien, siehe unten |
| `plaintext-modul-files` | optional | `window.Ablage` | Ordner auswählen in den Einstellungen |

## Dateien

| Datei | Inhalt |
|---|---|
| `<ordner>/<mandant>/<benutzer>.md` | Die erste Notiz, seit jeher an diesem Ort |
| `<ordner>/<mandant>/<benutzer>.notizen/<uuid>.md` | Jede weitere Notiz |

Der Titel steht als Kopf in der Datei (`---`, `titel: …`, `---`), nie im Dateinamen. Ohne Titel ist die Datei reiner Text.

## Annahme vom Telefon

Felder im JSON: `kennung` (UUID), `text` (1 bis 4000 Zeichen), `aufgenommen` (ISO-8601 mit Zeitzone Z). Antwort 201 für eine neue und 200 für eine schon
bekannte Kennung, beide mit `id` und `link`. 400 mit `message` bei falschen Angaben, 503 bei gestörter Ablage. Der Vertrag stammt aus
`plaintext-modul-korrespondenz`, nur `id` ist jetzt die Kennung statt einer Zahl.

Einschalten: `plaintext.notizen.telefon.enabled: true`, dazu der Pfad in den vier Listen der Hülle (Muster in `traeger-konfig/application.yml`).
Gleichzeitig muss `plaintext.korrespondenz.gespraechsnotiz.enabled` aus sein, sonst melden zwei Module denselben Pfad an und die Anwendung startet nicht.
