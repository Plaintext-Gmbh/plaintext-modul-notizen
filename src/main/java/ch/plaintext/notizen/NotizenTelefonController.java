/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package ch.plaintext.notizen;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;

/**
 * Gesprochene Notizen vom Telefon (Karte 3458), gleicher Vertrag wie vorher in plaintext-modul-korrespondenz. Nur dieser eine
 * Aufruf, keiner zum Lesen. Eine Sitzung im Browser hat kein SCOPE_WRITE und kommt hier nicht durch.
 *
 * <p>Ab Werk aus. Nie zusammen mit {@code plaintext.korrespondenz.gespraechsnotiz.enabled} einschalten: zwei Module auf demselben
 * Pfad, und die Anwendung startet nicht.</p>
 */
@RestController
@ConditionalOnProperty(NotizenTelefonController.SCHALTER)
public class NotizenTelefonController {

    static final String SCHALTER = "plaintext.notizen.telefon.enabled";
    static final int MAX_BYTES = 64 * 1024;
    static final int MAX_TEXT = 4000;
    private static final Logger log = LoggerFactory.getLogger(NotizenTelefonController.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter WANN = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm").withZone(NotizenSeite.ZONE);

    private final NotizSpeicher speicher;

    public NotizenTelefonController(NotizSpeicher speicher) {
        this.speicher = speicher;
    }

    @PostMapping("/api/gespraechsnotizen")
    @PreAuthorize("hasAuthority('SCOPE_WRITE') and @modulRolle.darfBearbeiten('notizen')")
    public ResponseEntity<Map<String, Object>> empfangen(HttpServletRequest request) throws IOException {
        byte[] daten = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (daten.length > MAX_BYTES) {
            return fehler(HttpStatus.BAD_REQUEST, "Anfrage zu gross");
        }
        UUID kennung;
        String text;
        String titel;
        try {
            JsonNode n = JSON.readTree(daten);
            kennung = UUID.fromString(n.path("kennung").asString(""));
            text = n.path("text").asString("").strip();
            titel = "Gesprochene Notiz vom " + WANN.format(Instant.parse(n.path("aufgenommen").asString("")));
        } catch (JacksonException | IllegalArgumentException | DateTimeException e) {
            return fehler(HttpStatus.BAD_REQUEST, "Erwartet: kennung (UUID), text, aufgenommen (ISO-8601 mit Zeitzone Z)");
        }
        if (text.isEmpty() || text.length() > MAX_TEXT) {
            return fehler(HttpStatus.BAD_REQUEST, "text fehlt oder ist länger als " + MAX_TEXT + " Zeichen");
        }
        boolean neu;
        try {
            neu = speicher.nimmAn(kennung, titel, text);
        } catch (IOException e) {
            // 503: die App auf dem Telefon behält die Notiz und schickt sie später nochmals
            return fehler(HttpStatus.SERVICE_UNAVAILABLE, NotizenSeite.meldung(e));
        }
        if (neu) {
            log.info("Gesprochene Notiz {} empfangen, {} Zeichen", kennung, text.length());
        }
        return ResponseEntity.status(neu ? HttpStatus.CREATED : HttpStatus.OK)
                .body(Map.of("id", kennung.toString(), "link", "notizen.html?id=" + kennung));
    }

    private static ResponseEntity<Map<String, Object>> fehler(HttpStatus status, String meldung) {
        return ResponseEntity.status(status).body(Map.of("message", meldung));
    }
}
