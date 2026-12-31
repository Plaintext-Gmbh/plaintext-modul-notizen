/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package ch.plaintext.notizen;

import ch.plaintext.PlaintextSecurity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Ordner einer Speicher-Ablage für den Auswahldialog in den Einstellungen (Karte 3439), eine Ebene je Aufruf, nie Dateien.
 * Nur ROOT: eine Ablage gehört der ganzen Instanz, ihre Ordnernamen gehen den ADMIN eines Mandanten nichts an.
 */
@RestController
public class NotizenAblageController {

    private final NotizSpeicher speicher;
    private final PlaintextSecurity security;

    public NotizenAblageController(NotizSpeicher speicher, PlaintextSecurity security) {
        this.speicher = speicher;
        this.security = security;
    }

    @GetMapping("/notizen/api/ablage/{ablage}/dateien")
    ResponseEntity<Map<String, Object>> ordner(@PathVariable String ablage, @RequestParam(defaultValue = "") String ordner) {
        if (!security.ifGranted("ROOT")) {
            return ResponseEntity.status(403).body(Map.of("fehler", "Kein Zugriff"));
        }
        try {
            return ResponseEntity.ok(Map.of("ordner", speicher.unterordner(ablage, ordner), "dateien", List.of(),
                    "darfBearbeiten", false, "ebenenweise", true));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("fehler", e.getMessage()));
        } catch (IOException e) {
            return ResponseEntity.status(409).body(Map.of("fehler", String.valueOf(e.getMessage())));
        }
    }
}
