#!/usr/bin/env python3
"""Karte 3458: die Seite im Browser gegen die laufende Hülle (./traeger), frische Datenbank und leere Ablage vorausgesetzt.

python3 traeger-konfig/seite.py [http://localhost:18080] [Ordner für Bilder]   Konten siehe seed.sql. Ende 1 bei einem Fehler.
"""
import os, re, sys, uuid
from playwright.sync_api import Error, sync_playwright

B, BILDER = (sys.argv[1:] + ["http://localhost:18080", ""][len(sys.argv) - 1:])[:2]
SEITE = "/notizen.html"
fehler = 0


def pruefe(was, gut, mehr=""):
    global fehler
    fehler += not gut
    print(("ok    " if gut else "FEHLER"), was, "" if gut else str(mehr)[:300], flush=True)


def anmelden(browser, konto, breite=1440):
    k = browser.new_context(viewport={"width": breite, "height": 844 if breite < 500 else 900}, locale="de-CH", has_touch=breite < 500, is_mobile=breite < 500)
    s = k.new_page()
    s.goto(B + "/login.html")
    token = s.evaluate("(document.querySelector('[name=_csrf]')||{}).value||document.querySelector('[data-pt-csrf]').dataset.ptCsrf")
    r = k.request.post(B + "/login", form={"_csrf": token, "username": konto, "password": "traeger"})
    assert "login" not in r.url, f"{konto} nicht angemeldet: {r.url}"
    lausche(s)
    s.goto(B + SEITE)
    s.wait_for_timeout(500)
    if s.locator("#pt-farbwahl-ueberspringen").is_visible():
        s.click("#pt-farbwahl-ueberspringen")
    return s


def lausche(s):
    s.set_default_timeout(8000)
    s.js = []
    s.on("pageerror", lambda e: s.js.append(str(e)))
    # 409 ist der gewollte Konflikt, der Browser meldet ihn trotzdem.
    s.on("console", lambda m: s.js.append(m.text) if m.type == "error" and "409" not in m.text else None)


def bild(s, name, dunkel=False):
    s.wait_for_timeout(400)
    b = s.viewport_size["width"]
    quer = s.evaluate("document.documentElement.scrollWidth") - b
    pruefe(f"{name} {b}{' dunkel' if dunkel else ''}: nichts steht quer über", quer <= 0, quer)
    if BILDER:
        os.makedirs(BILDER, exist_ok=True)
        s.screenshot(path=f"{BILDER}/{name}-{b}{'-dunkel' if dunkel else ''}.png")


def dunkel(s):
    while s.evaluate("isInitializing"):
        s.wait_for_timeout(100)
    s.wait_for_timeout(1500)  # config.js nimmt kurz nach dem Laden noch keine Wahl an
    with s.expect_response("**/api/preferences/save"):
        s.evaluate("""()=>{const r=document.querySelector('#config-form input[name=darkMode][value=dark]');r.checked=true;
            r.dispatchEvent(new Event('change',{bubbles:true}));saveAllPendingChanges()}""")
    s.goto(B + SEITE)
    pruefe("Dunkel gewählt", s.evaluate("document.documentElement.dataset.theme") == "dark")


def token(s):
    return s.evaluate("(document.querySelector('#inhalt [name=_csrf]')||{}).value")


def warte(s, js, arg=None, sekunden=8):
    """Statt wait_for_function: das braucht eval, und die CSP der Hülle verbietet es."""
    for _ in range(sekunden * 20):
        try:
            if s.evaluate(js, arg):
                return
        except Error:
            pass  # die Seite wechselt gerade
        s.wait_for_timeout(50)
    raise AssertionError(f"nach {sekunden} s nicht eingetreten: {js}")


def gesichert(s, sekunden=8):
    warte(s, "document.querySelector('.notizen-status').textContent.startsWith('Gespeichert')", sekunden=sekunden)


def neu(s, titel, text):
    alt = s.get_attribute("#notizen", "data-id")
    s.click("#notizen-neu")
    warte(s, "alt => document.getElementById('notizen').dataset.id !== alt", arg=alt)
    s.fill("#notizen-titel", titel)
    s.fill(".notizen-text", text)
    gesichert(s)
    return s.get_attribute("#notizen", "data-id")


def treffer(s, suche):
    s.click("#notizen-suche")
    s.wait_for_selector("#notizen-treffer li")
    if suche:
        with s.expect_response(lambda r: "aktion=suchen" in r.url and suche in (r.request.post_data or "")):
            s.fill("#notizen-suche", suche)
        s.wait_for_timeout(100)
    return s.locator("#notizen-treffer li > span").all_inner_texts()


with sync_playwright() as p:
    b = p.chromium.launch(executable_path=os.environ.get("CHROMIUM"))
    s = anmelden(b, "benutzer@traeger.test")
    pruefe("Seite offen, erste Notiz leer", s.locator("h1").inner_text() == "Notizen" and s.input_value(".notizen-text") == "", s.url)
    pruefe("Ohne Verwaltung keine Einstellungen", s.locator("#notizen-einstellungen").count() == 0)
    pruefe("Ohne Datei kein Löschen", s.locator("#notizen-loeschen").is_hidden())
    s.fill(".notizen-text", "Die alte Notiz\n- Milch")
    gesichert(s)
    s.goto(B + SEITE)
    pruefe("Autosave, Text bleibt", s.input_value(".notizen-text") == "Die alte Notiz\n- Milch" and s.input_value("#notizen-suche") == "Meine Notizen")

    velo = neu(s, "Velo", "Kette ölen\n- Pumpe")
    pruefe("Die Adresse nennt nur die Kennung", s.url.endswith(SEITE + "?id=" + velo), s.url)
    boese = neu(s, "../../etc/<b>Käse</b>", "Gruyère")
    pruefe("Auswahl zeigt alle, neueste zuerst", treffer(s, "") == ["../../etc/<b>Käse</b>", "Velo", "Meine Notizen"], treffer(s, ""))
    bild(s, "auswahl")
    pruefe("Suche im Text", treffer(s, "pumpe") == ["Velo"])
    pruefe("Suche ohne Akzente im Titel", treffer(s, "kase") == ["../../etc/<b>Käse</b>"])
    pruefe("Suche ohne Treffer", treffer(s, "gibtesnicht") == ["Keine Treffer"])
    s.press("#notizen-suche", "Escape")
    pruefe("Escape schliesst", s.locator("#notizen-treffer").is_hidden() and s.input_value("#notizen-suche") == "../../etc/<b>Käse</b>")
    treffer(s, "velo")
    s.press("#notizen-suche", "Enter")
    s.wait_for_url("**" + SEITE + "?id=" + velo)
    pruefe("Mit der Tastatur gewählt", s.input_value("#notizen-titel") == "Velo")

    s.fill("#notizen-titel", "Velo Service")
    s.click("#notizen-neu")
    warte(s, "alt => document.getElementById('notizen').dataset.id !== alt", arg=velo)
    pruefe("Umbenannt, auch wenn sofort «Neue Notiz» folgt", "Velo Service" in treffer(s, ""))
    s.locator("#notizen-treffer li", has_text="Velo Service").click()
    s.wait_for_url("**" + SEITE + "?id=" + velo)
    pruefe("Mit der Maus gewählt", s.input_value("#notizen-titel") == "Velo Service")

    s.click("[data-format=datum]")
    pruefe("Knopf Datum", re.search(r"\d\d-\d\d-\d\d", s.input_value(".notizen-text")) is not None)
    gesichert(s)
    bild(s, "notiz")

    # Zwei Fenster
    with s.context.expect_page() as offen:
        s.click("[data-notizen-fenster]")
    f = offen.value
    lausche(f)
    f.wait_for_selector(".notizen-im-fenster")
    pruefe("Eigenes Fenster ohne Menü, gleiche Notiz", f.locator(".layout-topbar").is_hidden() and f.locator(".menu-wrapper").is_hidden() and f.input_value("#notizen-titel") == "Velo Service")
    pruefe("Im Fenster beginnt die Seite ganz oben", f.evaluate("document.getElementById('inhalt').getBoundingClientRect().top") == 0)
    bild(f, "fenster")
    f.fill(".notizen-text", "aus dem Fenster")
    gesichert(f)
    s.fill(".notizen-text", "aus dem Tab")
    s.wait_for_selector(".notizen-konflikt:not([hidden])")
    pruefe("Zweites Fenster überschreibt nichts", f.evaluate("fetch('/notizen.html?aktion=lesen',{method:'POST',headers:{'Content-Type':'application/json','X-CSRF-TOKEN':document.querySelector('#inhalt [name=_csrf]').value},body:JSON.stringify({id:document.getElementById('notizen').dataset.id})}).then(r=>r.json()).then(d=>d.text)") == "aus dem Fenster")
    pruefe("Der Konflikt verdeckt nichts", s.locator(".notizen-konflikt").evaluate("e => getComputedStyle(e).position") == "static" and s.locator("#notizen-neu").is_visible())
    bild(s, "konflikt")
    s.click("[data-notizen-abzweigen]")
    warte(s, "alt => document.getElementById('notizen') && document.getElementById('notizen').dataset.id !== alt", arg=velo)
    pruefe("Eigener Text als neue Notiz", s.input_value(".notizen-text") == "aus dem Tab")
    abgezweigt = s.get_attribute("#notizen", "data-id")
    s.goto(B + SEITE + "?id=" + velo)
    f.fill(".notizen-text", "nochmals aus dem Fenster")
    gesichert(f)
    s.fill(".notizen-text", "verworfen")
    s.wait_for_selector(".notizen-konflikt:not([hidden])")
    s.click("[data-notizen-laden]")
    warte(s, "document.querySelector('.notizen-text').value === 'nochmals aus dem Fenster'")
    s.fill(".notizen-text", "weiter geschrieben")
    gesichert(s)
    f.evaluate("window.dispatchEvent(new Event('focus'))")
    warte(f, "document.querySelector('.notizen-text').value === 'weiter geschrieben'")
    pruefe("Das andere Fenster holt den neuen Stand", True)
    f.close()

    # Netz weg: nichts geht verloren
    s.context.set_offline(True)
    s.fill(".notizen-text", "ohne Netz geschrieben")
    s.wait_for_selector(".notizen-status.notizen-fehler")
    s.context.set_offline(False)
    gesichert(s, 15)
    pruefe("Ohne Netz meldet sie es und holt es nach", True)
    s.js = [m for m in s.js if "ERR_INTERNET_DISCONNECTED" not in m]

    s.goto(B + SEITE + "?id=" + abgezweigt)
    s.click("#notizen-loeschen")
    s.wait_for_selector("#pt-rueckfrage[open]")
    bild(s, "loeschen")
    s.locator("#pt-rueckfrage button:not([value=ja])").first.click()
    pruefe("Nein löscht nichts", s.context.request.get(B + SEITE + "?id=" + abgezweigt).status == 200)
    s.click("#notizen-loeschen")
    s.locator("#pt-rueckfrage button[value=ja]").click()
    s.wait_for_selector("text=Notiz gelöscht")
    pruefe("Gelöscht", s.context.request.get(B + SEITE + "?id=" + abgezweigt).status == 404)

    # Fremde
    r = anmelden(b, "root@traeger.test")
    pruefe("Fremde Notiz über die Adresse: 404", r.context.request.get(B + SEITE + "?id=" + velo).status == 404)
    kopf = {"X-CSRF-TOKEN": token(r), "Content-Type": "application/json"}
    for aktion in ("lesen", "sichern"):
        a = r.context.request.post(B + SEITE + "?aktion=" + aktion, headers=kopf, data={"id": velo, "text": "x", "stand": ""})
        pruefe(f"Fremde Notiz {aktion}: 404", a.status == 404 and "Velo" not in a.text(), a.status)
    a = r.context.request.post(B + SEITE + "?aktion=suchen", headers=kopf, data={"suche": "Velo"})
    pruefe("Die Suche findet nur eigene", a.status == 200 and a.json()["notizen"] == [], a.text())
    a = s.context.request.post(B + SEITE + "?aktion=sichern", data={"id": "erste", "text": "x", "stand": ""}, max_redirects=0)
    pruefe("Ohne CSRF-Token abgelehnt", a.status == 403 or "login" in a.headers.get("location", ""), a.status)
    a = b.new_context().request.get(B + SEITE, max_redirects=0)
    pruefe("Ohne Anmeldung zur Anmeldung", "login" in a.headers.get("location", ""), a.status)
    a = s.context.request.get(B + SEITE + "?ansicht=einstellungen")
    pruefe("Einstellungen ohne Verwaltung: 403", a.status == 403, a.status)

    # Einstellungen
    r.click("#notizen-einstellungen")
    r.wait_for_selector("#notizen-ziel")
    r.select_option("#ablage", "traeger")
    r.click("#notizen-pruefen")
    r.wait_for_selector("text=Prüfung erfolgreich")
    r.click("[data-ordnerwahl]")
    r.wait_for_selector("dialog[open], [role=dialog]:visible")
    bild(r, "ordnerwahl")
    r.goto(B + SEITE + "?ansicht=einstellungen")
    bild(r, "einstellungen")
    r.select_option("#ablage", "traeger")
    r.click("#notizen-speichern")
    r.wait_for_selector(".pt-meldung >> text=Gespeichert")
    pruefe("Einstellungen gespeichert", r.input_value("#ablage") == "traeger")

    # Telefon: eigenes Token des Benutzers, danach liegt die Notiz bei ihm
    def erzeuge(seite, scope):
        a = seite.context.request.post(B + "/api-token.html", form={"_csrf": token(seite), "aktion": "erstellen", "name": "Telefon " + uuid.uuid4().hex[:8], "scope": scope, "tage": "7"})
        m = re.search(r"eyJ[\w-]+\.[\w-]+\.[\w-]+", a.text())
        return m and m.group(0)

    kennung = str(uuid.uuid4())
    notiz = {"kennung": kennung, "text": "Batterien kaufen", "aufgenommen": "2026-12-23T15:00:00Z"}
    telefon = b.new_context().request
    a = telefon.post(B + "/api/gespraechsnotizen", data=notiz, max_redirects=0)
    pruefe("Telefon ohne Token abgelehnt", a.status in (401, 403), a.status)
    a = s.context.request.post(B + "/api/gespraechsnotizen", data=notiz, max_redirects=0)
    pruefe("Die Sitzung im Browser gilt dort nicht", a.status in (401, 403), a.status)
    a = telefon.post(B + "/api/gespraechsnotizen", data=notiz, headers={"Authorization": f"Bearer {erzeuge(r, 'READ')}"}, max_redirects=0)
    pruefe("Telefon nur mit Lesen abgelehnt", a.status in (302, 403), a.status)
    kopf = {"Authorization": f"Bearer {erzeuge(r, 'WRITE')}"}
    a = telefon.post(B + "/api/gespraechsnotizen", data=notiz, headers=kopf, max_redirects=0)
    pruefe("Telefon: 201 mit Link", a.status == 201 and a.json()["link"] == "notizen.html?id=" + kennung, (a.status, a.text()))
    a = telefon.post(B + "/api/gespraechsnotizen", data={**notiz, "text": "anders"}, headers=kopf, max_redirects=0)
    pruefe("Telefon: dieselbe Kennung 200", a.status == 200, a.status)
    a = telefon.post(B + "/api/gespraechsnotizen", data={**notiz, "kennung": "../x"}, headers=kopf, max_redirects=0)
    pruefe("Telefon: falsche Kennung 400", a.status == 400 and "message" in a.json(), a.status)
    r.goto(B + "/notizen.html?id=" + kennung)
    pruefe("Gesprochene Notiz liegt beim Besitzer des Tokens", r.input_value("#notizen-titel") == "Gesprochene Notiz vom 23.12.2026, 16:00" and r.input_value(".notizen-text") == "Batterien kaufen")
    bild(r, "telefon")
    pruefe("und nicht bei anderen", s.context.request.get(B + SEITE + "?id=" + kennung).status == 404)

    h = anmelden(b, "benutzer@traeger.test", 390)
    bild(h, "notiz")
    treffer(h, "")
    bild(h, "auswahl")
    h.press("#notizen-suche", "Escape")
    dunkel(s)
    bild(s, "notiz", True)
    s.evaluate("changeDarkMode('light')")
    h.goto(B + SEITE)
    h.evaluate("document.documentElement.dataset.theme='dark'")
    bild(h, "notiz", True)
    pruefe("Keine Fehler in der Konsole", not (s.js or r.js or h.js or f.js), s.js + r.js + h.js + f.js)
    b.close()
sys.exit(fehler > 0)
