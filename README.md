# plaintext-modul-notizen

Textnotizen mit Autosave für Plaintext-Anwendungen. Eine Seite «Notizen» mit beliebig vielen
eigenen Notizen (Markdown), Auswahl mit Suche über Titel und Text, ein Button «In eigenem
Fenster öffnen» und Einstellungen (ADMIN/ROOT) für Speicher-Ablage und Ordner. Auf Wunsch nimmt
das Modul gesprochene Notizen vom Telefon an, siehe [docs/02-kontext.md](docs/02-kontext.md).

Gespeichert wird über die **Speicher-Ablagen von plaintext-root** (`DateiAblagenRegister`):
die erste Notiz ist die Markdown-Datei `<ordner>/<mandant>/<benutzer>.md`, jede weitere
`<ordner>/<mandant>/<benutzer>.notizen/<uuid>.md`. Als Provider stehen zur Wahl, was die
Anwendung einrichtet (Nextcloud, Git, Lokale Datei).

Offen, MPL-2.0.

## Einbau in eine Plaintext-App

1. **Abhängigkeit** (ab 1.1.0 in Reposilite `https://maven.plaintext.ch/releases`, root ab 3.248.0 für die nächste Version;
   1.0.x liegen auf GitHub Packages):

   ```xml
   <dependency>
       <groupId>ch.plaintext</groupId>
       <artifactId>plaintext-modul-notizen</artifactId>
       <version>1.1.0</version>
   </dependency>
   ```

2. **Fertig.** Die Anwendung findet das Modul über den Scan von `ch.plaintext`: Menü-Eintrag «Notizen»
   und eine Dashboard-Kachel. Die Einstellungen öffnet das Zahnrad auf der Seite.

3. **Speicher-Ablage einrichten** (ROOT unter «Root → Sidecars», MCP
   `set_speicher_ablage`): das Modul braucht ein `DateiAblagenRegister` mit mindestens
   einer Ablage. Ohne Register bzw. ohne eindeutige Ablage zeigt die Seite einen Hinweis
   statt des Editors. Für Apps ohne das Sidecars-Modul genügt ein eigenes kleines
   Register, das eine Ablage (z. B. `LokaleDateiAblage` aus root) als Bean anbietet.

4. **Optional Einstellungen je Mandant** (sonst: die einzige eingerichtete Ablage,
   Ordner `notizen`): Schlüssel `notizen.ablage` und `notizen.ordner`, setzbar auf der
   Einstellungsseite (mit «Prüfen»-Knopf: Probe schreiben, lesen, löschen). ROOT kann den
   Ordner auch auswählen, wenn `plaintext-modul-files` ab 1.9.0 geladen ist.

## Entwicklung

```bash
mvn verify   # liest root-v2 aus Reposilite (maven.plaintext.ch, nur im LAN), ohne Anmeldung
node --test src/test/js/notizen.test.js
./traeger    # Hülle mit dem Modul, dann: python3 traeger-konfig/seite.py (braucht playwright)
```

Der Parent ist `plaintext-root-parent`; alle root-Teile sind `provided` — die
Zielanwendung bringt sie mit. Die Modul-Version ist unabhängig von der root-Version.

## Release

Git-Tag `X.Y.Z` pushen: `.woodpecker/release.yml` ruft `ci/release.sh` und legt das Jar in
Reposilite ab (Secret `maven_nas_token`, nur Ereignis tag). Versionen sind unveränderlich;
`ci/release.sh --trocken` prüft vorher, ob die Version frei ist.
