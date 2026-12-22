# 02 · Systemkontext

![Kontext](kontext.drawio.svg)

## Nachbarn und Schnittstellen

| Nachbar | Richtung | Schnittstelle | Zweck |
|---|---|---|---|
| Benutzer | ruft | JSF-Seite `notizen.html` | Notiz lesen und schreiben |
| ADMIN, ROOT | ruft | JSF-Seite mit den Einstellungen | Ablage und Ordner wählen, prüfen |
| Hülle `plaintext-root` | stellt bereit | `PlaintextSecurity`, `ISettingsService` | Benutzer, Mandant, Einstellungen `notizen.ablage` und `notizen.ordner` |
| Speicher-Ablage | wird genutzt | `DateiAblagenRegister`, `DateiAblage` | Datei `<ordner>/<mandant>/<benutzer>.md` |
