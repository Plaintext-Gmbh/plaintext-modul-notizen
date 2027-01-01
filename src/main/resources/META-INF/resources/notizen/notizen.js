/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
/*
 * Karten 2096 und 3458: Verhalten der Seite «Notizen». Alles über Listener am document: kein Inline-Skript (CSP), und es überlebt
 * den Tausch von #inhalt durch htmx.
 *  - Autosave von Titel und Text, sobald 800 ms nicht mehr getippt wird, immer nur ein Aufruf aufs Mal. Der Server speichert nur,
 *    wenn die Notiz noch den Stand hat, den diese Seite kennt. Sonst entscheidet der Mensch: andere Fassung laden oder den eigenen
 *    Text als neue Notiz sichern.
 *  - Auswahl mit Suche über Titel und Text; gesucht wird am Server, der Suchtext steht nie in der Adresse.
 *  - Mini-Editor (Karte 2413, Regeln Daniel): Fett = Sternzeile darunter, Kursiv, Punkt «- »,
 *    Unterpunkt « - », Datum JJ-MM-TT, Markierungen [x] und [.] am Zeilenanfang. Derselbe Knopf auf
 *    einer Zeile mit dieser Form nimmt sie wieder weg (ausser Datum); Punkt und Unterpunkt wechseln ineinander.
 *    Die Textregeln sind reine Funktionen (REGELN), getestet in src/test/js/notizen.test.js.
 *  - «Ordner auswählen» in den Einstellungen (nur ROOT, Karte 3439): Dialog der gemeinsamen Dateiansicht aus
 *    plaintext-modul-files, erst beim Klick geladen. Fehlt sie oder ist sie zu alt, steht das auf der Seite; eintippen geht immer.
 */
(function () {
    'use strict';

    var PAUSE_MS = 800;
    var NOCHMALS_MS = 10000;
    var SUCHPAUSE_MS = 250;
    var KEEPALIVE_MAX = 60000;      // mehr nimmt der Browser beim Verlassen der Seite nicht an

    var MARKE = /^\[[x.]\] /;

    /** Ganze Zeilen der Auswahl; eine Auswahl, die direkt nach einem Zeilenumbruch endet, nimmt die Folgezeile nicht mit. */
    function zeilen(w, a, e) {
        var start = w.lastIndexOf('\n', a - 1) + 1;
        var bis = e > a && w.charAt(e - 1) === '\n' ? e - 1 : e;
        var ende = w.indexOf('\n', bis);
        return {start: start, ende: ende < 0 ? w.length : ende};
    }

    /** Wendet fn auf jede gewählte Zeile an (fn liefert eine oder mehrere Zeilen) und wählt den neuen Block. */
    function jeZeile(fn) {
        return function (w, a, e) {
            var z = zeilen(w, a, e);
            var alt = w.substring(z.start, z.ende).split('\n');
            // Folgezeile auch über die Auswahl hinaus, damit fett eine vorhandene Sternzeile erkennt.
            var danach = z.ende < w.length ? w.substring(z.ende + 1).split('\n')[0] : undefined;
            var neu = [];
            alt.forEach(function (zeile, i) {
                neu = neu.concat(fn(zeile, i + 1 < alt.length ? alt[i + 1] : danach));
            });
            var block = neu.join('\n');
            return {text: w.substring(0, z.start) + block + w.substring(z.ende), a: z.start, e: z.start + block.length};
        };
    }

    function umlegen(vor, nach) {
        return function (w, a, e) {
            var mitte = w.substring(a, e);
            return {text: w.substring(0, a) + vor + mitte + nach + w.substring(e),
                a: a + vor.length, e: a + vor.length + mitte.length};
        };
    }

    /**
     * Umschalten (Wunsch Daniel 21.11.2026): Haben schon alle gewählten Zeilen die Form (hat), nimmt
     * derselbe Knopf sie weg (weg); sonst setzt er sie (an).
     */
    function umschalten(hat, weg, an) {
        return function (w, a, e) {
            var z = zeilen(w, a, e);
            var alle = w.substring(z.start, z.ende).split('\n').every(hat);
            return jeZeile(alle ? weg : an)(w, a, e);
        };
    }

    function beginnt(vor) {
        return function (z) {
            return z.indexOf(vor) === 0;
        };
    }

    function markiere(marke) {
        return umschalten(beginnt(marke), function (z) {
            return z.substring(marke.length);
        }, function (z) {
            return marke + z.replace(MARKE, '');
        });
    }

    var STERNE = /^\*+$/;

    /**
     * Fett: darunter Sterne so breit wie die Zeile, danach eine Leerzeile. Sind alle gewählten Textzeilen
     * schon unterstrichen, nimmt der Knopf Sternzeile und folgende Leerzeile wieder weg.
     */
    function fett(w, a, e) {
        var z = zeilen(w, a, e);
        var vorher = w.substring(0, z.start).split('\n').length - 1;
        var alle = w.split('\n');
        var bis = vorher + w.substring(z.start, z.ende).split('\n').length - 1;
        function text(i) {
            return alle[i].trim() !== '' && !STERNE.test(alle[i]);
        }
        function unterstrichen(i) {
            return i + 1 < alle.length && STERNE.test(alle[i + 1]);
        }
        var weg = true;
        for (var j = vorher; j <= bis; j++) {
            if (text(j) && !unterstrichen(j)) {
                weg = false;
            }
        }
        var neu = [];
        var i = vorher;
        for (; i <= bis; i++) {
            neu.push(alle[i]);
            if (!text(i)) {
                continue;
            }
            if (weg) {
                i++;                                        // Sternzeile
                if (i + 1 < alle.length && alle[i + 1] === '') {
                    i++;                                    // Leerzeile danach
                }
            } else if (!unterstrichen(i)) {
                // ponytail: Breite in UTF-16-Einheiten; Emoji zählen doppelt. Erst ändern, wenn das stört.
                neu.push(new Array(alle[i].length + 1).join('*'), '');
            }
        }
        var block = neu.join('\n');
        var nachher = alle.slice(i).join('\n');
        var vorn = w.substring(0, z.start);
        return {text: vorn + block + (i < alle.length ? '\n' + nachher : ''), a: z.start, e: z.start + block.length};
    }

    /** Kursiv: Sterne um die Auswahl; stehen schon Sterne darum (oder an ihren Enden), kommen sie weg. */
    function kursiv(w, a, e) {
        if (a > 0 && w.charAt(a - 1) === '*' && w.charAt(e) === '*') {
            return {text: w.substring(0, a - 1) + w.substring(a, e) + w.substring(e + 1), a: a - 1, e: e - 1};
        }
        if (e - a >= 2 && w.charAt(a) === '*' && w.charAt(e - 1) === '*') {
            return {text: w.substring(0, a) + w.substring(a + 1, e - 1) + w.substring(e), a: a, e: e - 2};
        }
        return umlegen('*', '*')(w, a, e);
    }

    function heute(d) {
        function zwei(n) {
            return (n < 10 ? '0' : '') + n;
        }
        return zwei(d.getFullYear() % 100) + '-' + zwei(d.getMonth() + 1) + '-' + zwei(d.getDate());
    }

    var REGELN = {
        fett: fett,
        kursiv: kursiv,
        // Punkt «- » und Unterpunkt « - » wechseln ineinander; derselbe Knopf nochmals nimmt die Form weg.
        punkt: umschalten(beginnt('- '), function (z) {
            return z.substring(2);
        }, function (z) {
            if (z.indexOf(' - ') === 0) {
                return z.substring(1);
            }
            return z.indexOf('- ') === 0 ? z : '- ' + z;
        }),
        unterpunkt: umschalten(beginnt(' - '), function (z) {
            return z.substring(3);
        }, function (z) {
            return z.indexOf('- ') === 0 ? ' ' + z : ' - ' + z;
        }),
        erledigt: markiere('[x] '),
        offen: markiere('[.] '),
        datum: function (w, a, e, jetzt) {
            var d = heute(jetzt || new Date());
            return {text: w.substring(0, a) + d + w.substring(e), a: a + d.length, e: a + d.length};
        }
    };

    if (typeof module !== 'undefined' && module.exports) {
        module.exports = REGELN;
    }
    // htmx führt das Skript bei jedem Tausch von #inhalt nochmals aus.
    if (typeof document === 'undefined' || window.ptNotizen) {
        return;
    }
    window.ptNotizen = true;

    // ── Zustand der angezeigten Notiz ────────────────────────────────────────

    var z = null;

    /** Zustand zur Notiz auf der Seite, null ohne Notiz. Nach einem Tausch von #inhalt beginnt er neu. */
    function notiz() {
        var el = document.getElementById('notizen');
        if (!el) {
            z = null;
        } else if (!z || z.el !== el) {
            z = {el: el, id: el.dataset.id, stand: el.dataset.stand, offen: false, halt: false, laeuft: null, timer: null,
                titel: el.querySelector('.notizen-titel'), text: el.querySelector('.notizen-text')};
            zeigeWahl();
        }
        return z;
    }

    function status(text, fehler) {
        var s = z.el.querySelector('.notizen-status');
        s.textContent = text;
        s.classList.toggle('notizen-fehler', !!fehler);
    }

    function beschriftung(id, titel) {
        return titel || (id === 'erste' ? z.el.dataset.textErste : z.el.dataset.textOhne);
    }

    /**
     * Ruft eine Aktion der Seite und liefert {status, daten}. Ist die Sitzung inzwischen eine andere (neu angemeldet, «angemeldet
     * bleiben»), passt das CSRF-Token nicht mehr: einmal ein neues holen und wiederholen.
     */
    async function rufe(n, aktion, daten, beimVerlassen) {
        var koerper = JSON.stringify(daten);
        async function sende() {
            var r = await fetch(n.el.dataset.adresse + '?aktion=' + aktion, {method: 'POST', body: koerper, redirect: 'manual', credentials: 'same-origin',
                keepalive: !!beimVerlassen, headers: {'Content-Type': 'application/json', 'X-CSRF-TOKEN': n.el.querySelector('[name=_csrf]').value}});
            var json = (r.headers.get('Content-Type') || '').indexOf('json') >= 0;
            return {status: json ? r.status : 0, daten: json ? await r.json() : {}};
        }
        var antwort = await sende();
        if (!antwort.status && !beimVerlassen) {
            var seite = new DOMParser().parseFromString(await (await fetch(n.el.dataset.adresse)).text(), 'text/html');
            var neu = seite.querySelector('#notizen [name=_csrf]');
            if (neu) {
                document.querySelectorAll('[name=_csrf]').forEach(function (f) { f.value = neu.value; });
                antwort = await sende();
            }
        }
        return antwort;
    }

    // ── Speichern ────────────────────────────────────────────────────────────

    function setzeStand(n, stand) {
        n.stand = stand;
        var loeschen = n.el.querySelector('.notizen-loeschen');
        loeschen.elements.stand.value = stand;
        loeschen.hidden = !stand;
    }

    function konflikt(n, text, mitLaden) {
        n.halt = true;
        var k = n.el.querySelector('.notizen-konflikt');
        k.querySelector('p').textContent = text;
        k.querySelector('[data-notizen-laden]').hidden = !mitLaden;
        k.hidden = false;
        status('');
    }

    /** Speichert, was offen ist. Das Ergebnis sagt, ob danach alles gespeichert ist. */
    function sichere(n, beimVerlassen) {
        clearTimeout(n.timer);
        n.timer = null;
        if (n.laeuft) {
            return n.laeuft.then(function () { return sichere(n); });
        }
        if (!n.offen || n.halt) {
            return Promise.resolve(!n.offen);
        }
        n.offen = false;
        n.laeuft = speichere(n, beimVerlassen).then(function (gut) {
            n.laeuft = null;
            return gut && !n.offen;
        });
        return n.laeuft;
    }

    async function speichere(n, beimVerlassen) {
        var r;
        try {
            r = await rufe(n, 'sichern', {id: n.id, titel: n.titel.value, text: n.text.value, stand: n.stand}, beimVerlassen);
        } catch (e) {
            r = {status: 0, daten: {}};
        }
        if (r.status === 200) {
            setzeStand(n, r.daten.stand);
            if (!n.offen && n === z) { status(n.el.dataset.textGespeichert + ' ' + r.daten.um); }
            return true;
        }
        n.offen = true;
        if (n !== z) { return false; }
        if (r.daten.grund === 'veraltet') {
            konflikt(n, n.el.dataset.textVeraltet, true);
        } else if (r.daten.grund === 'weg') {
            konflikt(n, n.el.dataset.textWeg, false);
        } else if (r.daten.grund === 'zulang') {
            status(n.el.dataset.textZulang, true);
        } else {
            status((r.daten.meldung ? r.daten.meldung + ' ' : '') + n.el.dataset.textNetz, true);
            n.timer = setTimeout(function () { sichere(n); }, NOCHMALS_MS);
        }
        return false;
    }

    function plane() {
        var n = notiz();
        n.offen = true;
        if (n.halt) {
            return;
        }
        status(n.el.dataset.textSpeichert);
        clearTimeout(n.timer);
        n.timer = setTimeout(function () { sichere(n); }, PAUSE_MS);
    }

    /** Holt die Fassung des Servers; mit «nurWennNeu» bleibt der Cursor stehen, solange sich nichts geändert hat. */
    async function lade(n, nurWennNeu) {
        var r;
        try {
            r = await rufe(n, 'lesen', {id: n.id});
        } catch (e) {
            return;         // ohne Netz bleibt die Seite, wie sie ist
        }
        if (n !== z || (nurWennNeu && (n.offen || n.laeuft))) {
            return;
        }
        if (r.status === 404 && n.stand) {
            n.offen = true;
            konflikt(n, n.el.dataset.textWeg, false);
        }
        if (r.status !== 200 || (nurWennNeu && r.daten.stand === n.stand)) {
            return;
        }
        n.titel.value = r.daten.titel;
        n.text.value = r.daten.text;
        n.offen = false;
        n.halt = false;
        n.el.querySelector('.notizen-konflikt').hidden = true;
        setzeStand(n, r.daten.stand);
        zeigeWahl();
        status('');
    }

    async function zweigeAb(n) {
        var r;
        try {
            r = await rufe(n, 'abzweigen', {titel: n.titel.value, text: n.text.value});
        } catch (e) {
            r = {status: 0, daten: {}};
        }
        if (r.status === 200) {
            n.offen = false;
            oeffne(n, r.daten.id);
        } else {
            status((r.daten.meldung ? r.daten.meldung + ' ' : '') + n.el.dataset[r.daten.grund === 'zulang' ? 'textZulang' : 'textNetz'], true);
        }
    }

    function oeffne(n, id) {
        window.location.assign(n.el.dataset.adresse + '?id=' + encodeURIComponent(id) + (n.el.classList.contains('notizen-im-fenster') ? '&fenster=1' : ''));
    }

    function formatiere(t, regel) {
        var r = regel(t.value, t.selectionStart, t.selectionEnd);
        t.value = r.text;
        t.setSelectionRange(r.a, r.e);
        t.focus();
        plane();
    }

    // ── Auswahl mit Suche ────────────────────────────────────────────────────

    var suche = {nr: 0, timer: null, aktiv: -1};

    function suchfeld() {
        return document.getElementById('notizen-suche');
    }

    function trefferliste() {
        return document.getElementById('notizen-treffer');
    }

    function zeigeWahl() {
        suchfeld().value = beschriftung(z.id, z.titel.value.trim());
    }

    function schliesse() {
        suche.nr++;
        clearTimeout(suche.timer);
        trefferliste().hidden = true;
        suchfeld().setAttribute('aria-expanded', 'false');
        suchfeld().removeAttribute('aria-activedescendant');
        zeigeWahl();
    }

    function markiereTreffer(nr) {
        var alle = trefferliste().querySelectorAll('[role=option]');
        suche.aktiv = Math.max(0, Math.min(nr, alle.length - 1));
        alle.forEach(function (li, i) { li.setAttribute('aria-selected', String(i === suche.aktiv)); });
        if (alle[suche.aktiv]) {
            suchfeld().setAttribute('aria-activedescendant', alle[suche.aktiv].id);
            alle[suche.aktiv].scrollIntoView({block: 'nearest'});
        }
    }

    function zeile(text, klasse) {
        var li = document.createElement('li');
        li.className = klasse || '';
        li.append(Object.assign(document.createElement('span'), {textContent: text}));
        return li;
    }

    async function zeigeTreffer(anfrage) {
        var n = notiz();
        var nr = ++suche.nr;
        await sichere(n);       // sonst fehlte das eben Getippte
        var r;
        try {
            r = await rufe(n, 'suchen', {suche: anfrage});
        } catch (e) {
            r = {status: 0, daten: {}};
        }
        if (nr !== suche.nr || n !== z) {
            return;             // schon weitergetippt oder geschlossen
        }
        var zeilen = (r.daten.notizen || []).map(function (t, i) {
            var li = zeile(beschriftung(t.id, t.titel));
            li.id = 'notizen-treffer-' + i;
            li.dataset.id = t.id;
            li.setAttribute('role', 'option');
            li.append(Object.assign(document.createElement('small'), {textContent: t.datum}));
            return li;
        });
        if (r.status !== 200) {
            zeilen = [zeile(r.daten.meldung || document.body.dataset.ptOffline, 'notizen-hinweis')];
        } else if (!zeilen.length) {
            zeilen = [zeile(n.el.dataset.textLeer, 'notizen-hinweis')];
        } else if (r.daten.mehr) {
            zeilen.push(zeile(n.el.dataset.textMehr, 'notizen-hinweis'));
        }
        trefferliste().replaceChildren.apply(trefferliste(), zeilen);
        trefferliste().hidden = false;
        suchfeld().setAttribute('aria-expanded', 'true');
        markiereTreffer(anfrage ? 0 : Math.max(0, zeilen.findIndex(function (li) { return li.dataset.id === n.id; })));
    }

    async function waehle(li) {
        var n = z;
        schliesse();
        if (li && li.dataset.id && li.dataset.id !== n.id && await sichere(n)) {
            oeffne(n, li.dataset.id);
        }
    }

    // ── Ordnerauswahl in den Einstellungen ───────────────────────────────────

    /** Lädt die gemeinsame Dateiansicht einmal; fertig läuft auch, wenn eine Datei fehlt. */
    function ladeAblage(wurzel, fertig) {
        if (window.Ablage) {
            fertig();
            return;
        }
        var stil = document.createElement('link');
        stil.rel = 'stylesheet';
        stil.href = wurzel + 'files/ablage.css';
        document.head.appendChild(stil);
        function skript(name, danach) {
            var s = document.createElement('script');
            s.src = wurzel + 'files/' + name;
            s.onload = s.onerror = function () {
                s.remove();
                danach();
            };
            document.head.appendChild(s);
        }
        skript('ablage-texte.js', function () {
            skript('ablage.js', fertig);
        });
    }

    function waehleOrdner(k) {
        var formular = k.closest('form');
        var ablage = formular.elements.ablage.value;
        var feld = formular.elements.ordner;
        var meldung = formular.querySelector('.notizen-wahl-meldung');
        meldung.textContent = ablage ? '' : k.getAttribute('data-text-ablage');
        if (!ablage) {
            return;
        }
        var wurzel = k.getAttribute('data-ordnerwahl');     // endet mit «/»
        k.disabled = true;
        ladeAblage(wurzel, function () {
            k.disabled = false;
            if (!window.Ablage || !(window.Ablage.stand >= 2)) {
                meldung.textContent = k.getAttribute('data-text-fehlt');
                return;
            }
            k.focus();
            window.Ablage.auswaehlen({
                api: wurzel + 'notizen/api/ablage/' + encodeURIComponent(ablage),
                wurzelName: ablage,
                was: 'ordner',
                speicher: 'notizen-ordner',
                start: {ordner: feld.value.trim()},
                onWahl: function (pfad) {
                    feld.value = pfad || 'notizen';     // die ganze Ablage gibt es nicht, leer heisst Standardordner
                }
            });
        });
    }

    // ── Ereignisse ───────────────────────────────────────────────────────────

    document.addEventListener('input', function (ev) {
        if (!notiz()) {
            return;
        }
        if (ev.target === z.text || ev.target === z.titel) {
            plane();
            if (ev.target === z.titel) { zeigeWahl(); }
        } else if (ev.target === suchfeld()) {
            clearTimeout(suche.timer);
            suche.timer = setTimeout(function () { zeigeTreffer(suchfeld().value); }, SUCHPAUSE_MS);
        }
    });

    document.addEventListener('click', function (ev) {
        var k = ev.target.closest && ev.target.closest('[data-ordnerwahl],[data-format],[data-notizen-fenster],[data-notizen-laden],[data-notizen-abzweigen],#notizen-suche');
        if (!k) {
            return;
        }
        if (k.hasAttribute('data-ordnerwahl')) {
            waehleOrdner(k);
            return;
        }
        var n = notiz();
        if (k.id === 'notizen-suche') {
            if (trefferliste().hidden) {
                k.select();
                zeigeTreffer('');
            }
        } else if (k.hasAttribute('data-notizen-fenster')) {
            sichere(n);
            window.open(n.el.dataset.adresse + '?fenster=1&id=' + encodeURIComponent(n.id), 'plaintext-notizen', 'width=760,height=820');
        } else if (k.hasAttribute('data-notizen-laden')) {
            lade(n, false);
        } else if (k.hasAttribute('data-notizen-abzweigen')) {
            zweigeAb(n);
        } else {
            formatiere(n.text, REGELN[k.getAttribute('data-format')]);
        }
    });

    // mousedown statt click: der Klick käme erst nach dem Verlassen des Suchfelds.
    document.addEventListener('mousedown', function (ev) {
        var li = ev.target.closest && ev.target.closest('#notizen-treffer li');
        if (li) {
            ev.preventDefault();
            if (li.dataset.id) { waehle(li); }
        }
    });

    document.addEventListener('focusout', function (ev) {
        if (ev.target.id === 'notizen-suche' && notiz()) { schliesse(); }
    });

    document.addEventListener('keydown', function (ev) {
        if (!ev.target.closest || !ev.target.closest('#notizen') || !notiz()) {
            return;
        }
        if (ev.target === suchfeld()) {
            var offen = !trefferliste().hidden;
            if (ev.key === 'ArrowDown' || ev.key === 'ArrowUp') {
                ev.preventDefault();
                if (offen) { markiereTreffer(suche.aktiv + (ev.key === 'ArrowDown' ? 1 : -1)); } else { zeigeTreffer(''); }
            } else if (ev.key === 'Enter' && offen) {
                ev.preventDefault();
                waehle(trefferliste().querySelectorAll('[role=option]')[suche.aktiv]);
            } else if (ev.key === 'Escape') {
                schliesse();
            }
            return;
        }
        var kurz = ev.target === z.text && (ev.ctrlKey || ev.metaKey) && {b: 'fett', i: 'kursiv'}[ev.key.toLowerCase()];
        if (kurz) {
            ev.preventDefault();
            formatiere(z.text, REGELN[kurz]);
        }
    });

    // «Neue Notiz», «Löschen» und die Einstellungen tauschen die Seite: zuerst speichern, danach dasselbe nochmals auslösen.
    document.addEventListener('htmx:confirm', function (ev) {
        var n = notiz();
        var el = ev.detail.elt;
        if (!n || !el.closest('#inhalt') || n.halt || !(n.offen || n.laeuft)) {
            return;
        }
        ev.preventDefault();
        ev.stopPropagation();
        sichere(n).then(function (gut) {
            if (!gut) { return; }
            if (el.tagName === 'FORM') { el.requestSubmit(); } else { el.click(); }
        });
    }, true);

    // Zurück im Fenster: hat ein anderes inzwischen gespeichert, neu laden.
    window.addEventListener('focus', function () {
        var n = notiz();
        if (n && !n.offen && !n.laeuft && n.stand) { lade(n, true); }
    });

    // Auf dem Telefon kommt nach «hidden» oft nichts mehr: sofort sichern.
    document.addEventListener('visibilitychange', function () {
        var n = notiz();
        if (document.visibilityState === 'hidden' && n && n.offen && !n.laeuft) {
            sichere(n, new Blob([n.text.value]).size < KEEPALIVE_MAX);
        }
    });

    // Was beim Schliessen nicht mehr sicher ankommt, fragt der Browser nach: langer Text, Konflikt, laufender Aufruf.
    window.addEventListener('beforeunload', function (ev) {
        var n = notiz();
        if (n && (n.laeuft || (n.offen && (n.halt || new Blob([n.text.value]).size >= KEEPALIVE_MAX)))) { ev.preventDefault(); }
    });

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', notiz);
    } else {
        notiz();
    }
    document.addEventListener('htmx:afterSettle', notiz);
})();
