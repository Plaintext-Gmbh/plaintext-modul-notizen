# 01 · Scope

Eine Seite «Notizen»: mehrere eigene Textnotizen (Markdown), die bei jeder Tipp-Pause speichern.

## Aufgaben

- Notizen je Benutzer und Mandant anlegen, umbenennen, schreiben und löschen, auch in einem eigenen Fenster.
- Notiz auswählen, mit Suche über Titel und Text.
- Gesprochene Notizen vom Telefon annehmen (`POST /api/gespraechsnotizen`, ab Werk aus). Jede wird eine eigene Notiz.
- Speicher-Ablage und Ordner je Mandant einstellen und prüfen (ADMIN, ROOT).

## Nicht im Umfang

- Teilen und Versionen. Dafür gibt es das Wiki.
- Auswerten der gesprochenen Notizen, etwa in Aufgaben.
- Eine eigene Datenbanktabelle: der Text liegt nur in der Speicher-Ablage.
