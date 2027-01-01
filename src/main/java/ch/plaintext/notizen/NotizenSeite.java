/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package ch.plaintext.notizen;

import ch.plaintext.PlaintextSecurity;
import ch.plaintext.boot.web.Meldung;
import ch.plaintext.notizen.NotizSpeicher.KeineAblageException;
import ch.plaintext.notizen.NotizSpeicher.Notiz;
import ch.plaintext.notizen.NotizSpeicher.NotizWegException;
import ch.plaintext.notizen.NotizSpeicher.VeraltetException;
import ch.plaintext.notizen.NotizSpeicher.ZuLangException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Seite «Notizen» (Karten 2096 und 3458): auswählen mit Suche, schreiben mit Autosave, anlegen, umbenennen, löschen.
 *
 * <p>Die Aktionen von {@code notizen.js} antworten mit JSON, alle anderen mit einer Seite. Alles läuft über die eine Adresse,
 * damit Seitenschutz und CSRF gelten. In der Adresse steht höchstens die Kennung, im Log nur die Art eines Fehlers.</p>
 */
@Controller
@RequestMapping(NotizenSeite.ADRESSE)
public class NotizenSeite {

    static final String ADRESSE = "/notizen.html";
    static final ZoneId ZONE = ZoneId.of("Europe/Zurich");
    static final int TREFFER_HOECHSTENS = 50;
    private static final Logger log = LoggerFactory.getLogger(NotizenSeite.class);
    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZONE);
    private static final DateTimeFormatter ZEIT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final NotizSpeicher speicher;
    private final PlaintextSecurity security;

    public NotizenSeite(NotizSpeicher speicher, PlaintextSecurity security) {
        this.speicher = speicher;
        this.security = security;
    }

    /** Was {@code notizen.js} schickt; je Aktion nur ein Teil davon. */
    record Eingabe(String id, String titel, String text, String stand, String suche) {
        @Override
        public String toString() {
            return "Eingabe " + id;
        }
    }

    @GetMapping
    String zeige(@RequestParam(required = false) String id, @RequestParam(required = false) String fenster, Model model) {
        model.addAttribute("adresse", ADRESSE).addAttribute("fenster", "1".equals(fenster)).addAttribute("darf", darfEinstellen())
                .addAttribute("maxTitel", NotizSpeicher.MAX_TITEL).addAttribute("maxText", NotizSpeicher.MAX_ZEICHEN);
        try {
            Notiz n = id == null ? speicher.neueste()
                    : speicher.lade(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            model.addAttribute("notiz", n);
        } catch (KeineAblageException e) {
            model.addAttribute("ohneAblage", true);
        } catch (IOException e) {
            model.addAttribute("fehler", meldung(e));
        }
        return "notizen/notizen";
    }

    @PostMapping(params = "aktion=neu")
    String neu(@RequestParam(required = false) String fenster, RedirectAttributes ziel) {
        try {
            ziel.addAttribute("id", speicher.neu(null, ""));
        } catch (IOException e) {
            ziel.addFlashAttribute("meldung", Meldung.fehler("Nicht angelegt", meldung(e)));
        }
        return zurSeite(fenster, ziel);
    }

    @PostMapping(params = "aktion=loeschen")
    String loesche(@RequestParam String id, @RequestParam(defaultValue = "") String stand, @RequestParam(required = false) String fenster,
                   RedirectAttributes ziel) {
        try {
            speicher.loesche(id, stand);
            ziel.addFlashAttribute("meldung", Meldung.info("Notiz gelöscht"));
        } catch (NotizWegException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        } catch (IOException e) {
            ziel.addAttribute("id", id);
            ziel.addFlashAttribute("meldung", Meldung.fehler("Nicht gelöscht", meldung(e)));
        }
        return zurSeite(fenster, ziel);
    }

    private static String zurSeite(String fenster, RedirectAttributes ziel) {
        if ("1".equals(fenster)) {
            ziel.addAttribute("fenster", "1");
        }
        return "redirect:" + ADRESSE;
    }

    @PostMapping(params = "aktion=sichern")
    ResponseEntity<Map<String, Object>> sichere(@RequestBody Eingabe e) {
        return antworte(() -> Map.of("stand", speicher.speichere(e.id(), e.titel(), e.text(), e.stand() == null ? "" : e.stand()),
                "um", LocalTime.now(ZONE).format(ZEIT)));
    }

    /** Nach einem Konflikt: der eigene Text wird eine neue Notiz. */
    @PostMapping(params = "aktion=abzweigen")
    ResponseEntity<Map<String, Object>> zweigeAb(@RequestBody Eingabe e) {
        return antworte(() -> Map.of("id", speicher.neu(e.titel(), e.text())));
    }

    @PostMapping(params = "aktion=lesen")
    ResponseEntity<Map<String, Object>> lies(@RequestBody Eingabe e) {
        return antworte(() -> {
            Notiz n = speicher.lade(e.id()).orElseThrow(NotizWegException::new);
            return Map.of("titel", leer(n.titel()), "text", n.text(), "stand", n.stand());
        });
    }

    @PostMapping(params = "aktion=suchen")
    ResponseEntity<Map<String, Object>> suche(@RequestBody Eingabe e) {
        return antworte(() -> {
            NotizSpeicher.Treffer t = speicher.suche(e.suche(), TREFFER_HOECHSTENS);
            List<Map<String, String>> notizen = t.notizen().stream().map(n -> Map.of("id", n.id(), "titel", leer(n.titel()),
                    "datum", n.geaendert() == null ? "" : TAG.format(n.geaendert()))).toList();
            return Map.of("notizen", notizen, "mehr", t.mehr());
        });
    }

    @GetMapping(params = "ansicht=einstellungen")
    String einstellungen(Model model) {
        nurVerwaltung();
        NotizSpeicher.Ziel z = speicher.ziel(security.getMandat());
        return einstellungen(model, z.ablage(), z.ordner());
    }

    /** Speichert nichts: die Antwort ist die Seite mit der Eingabe und dem Ergebnis. */
    @PostMapping(params = "aktion=pruefen")
    String pruefe(@RequestParam(defaultValue = "") String ablage, @RequestParam(defaultValue = "") String ordner, Model model) {
        nurVerwaltung();
        try {
            model.addAttribute("meldung", Meldung.info("Prüfung erfolgreich, die Ablage ist les- und schreibbar:", speicher.pruefe(ablage, ordner)));
        } catch (IOException e) {
            model.addAttribute("meldung", Meldung.fehler("Fehler:", meldung(e)));
        }
        return einstellungen(model, ablage, ordner);
    }

    @PostMapping(params = "aktion=einstellen")
    String stelleEin(@RequestParam(defaultValue = "") String ablage, @RequestParam(defaultValue = "") String ordner, Model model,
                     RedirectAttributes ziel) {
        nurVerwaltung();
        if (!ablage.isEmpty() && !speicher.ablagen().contains(ablage)) {
            model.addAttribute("meldung", Meldung.fehler("Nicht gespeichert", "Diese Ablage gibt es nicht."));
            return einstellungen(model, ablage, ordner);
        }
        speicher.setzeZiel(security.getMandat(), ablage, ordner);
        ziel.addFlashAttribute("meldung", Meldung.info("Gespeichert"));
        ziel.addAttribute("ansicht", "einstellungen");
        return "redirect:" + ADRESSE;
    }

    /** Den Ordner auswählen kann nur ROOT, siehe {@link NotizenAblageController}. */
    private String einstellungen(Model model, String ablage, String ordner) {
        model.addAttribute("adresse", ADRESSE).addAttribute("ablagen", speicher.ablagen()).addAttribute("ablage", ablage)
                .addAttribute("ordner", ordner).addAttribute("waehlbar", security.ifGranted("ROOT"));
        return "notizen/einstellungen";
    }

    private boolean darfEinstellen() {
        return security.ifGranted("ADMIN") || security.ifGranted("ROOT");
    }

    private void nurVerwaltung() {
        if (!darfEinstellen()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    @FunctionalInterface
    private interface Aufruf {
        Map<String, Object> rufe() throws IOException;
    }

    private static ResponseEntity<Map<String, Object>> antworte(Aufruf a) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(a.rufe());
        } catch (VeraltetException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("grund", "veraltet"));
        } catch (NotizWegException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("grund", "weg"));
        } catch (ZuLangException e) {
            return ResponseEntity.badRequest().body(Map.of("grund", "zulang"));
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("grund", "ablage", "meldung", meldung(e)));
        }
    }

    /** Sätze der Ablagen und dieses Moduls. Eine Ausnahme des Dateisystems nennt nur den Pfad, der geht niemanden etwas an. */
    static String meldung(IOException e) {
        boolean satz = e.getClass() == IOException.class || e.getClass().getPackageName().startsWith("ch.plaintext.");
        if (!(e instanceof KeineAblageException) && !(e instanceof VeraltetException)) {
            log.warn("Notizen: Ablage meldet {}", e.getClass().getName());
        }
        return satz && e.getMessage() != null ? e.getMessage() : "Die Speicher-Ablage ist nicht erreichbar.";
    }

    private static String leer(String s) {
        return s == null ? "" : s;
    }
}
