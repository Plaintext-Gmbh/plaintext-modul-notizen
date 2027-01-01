/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package ch.plaintext.notizen;

import ch.plaintext.security.ModulRolle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Karte 3458: gleicher Vertrag wie vorher in plaintext-modul-korrespondenz, damit das Telefon nichts merkt. */
class NotizenTelefonControllerTest {

    private static final String KENNUNG = "6f1c1d5e-0b0a-4a52-9f39-5d2d6e7c8a90";
    private static final NotizSpeicher SPEICHER = mock(NotizSpeicher.class);
    private static final ModulRolle ROLLE = mock(ModulRolle.class);

    @Configuration
    @EnableMethodSecurity
    @Import(NotizenTelefonController.class)
    static class Konfig {
        @Bean
        NotizSpeicher speicher() {
            return SPEICHER;
        }

        @Bean
        ModulRolle modulRolle() {
            return ROLLE;
        }
    }

    private final ApplicationContextRunner an = new ApplicationContextRunner().withUserConfiguration(Konfig.class)
            .withPropertyValues(NotizenTelefonController.SCHALTER + "=true");

    @BeforeEach
    void setUp() throws IOException {
        reset(SPEICHER, ROLLE);
        when(ROLLE.darfBearbeiten("notizen")).thenReturn(true);
        when(SPEICHER.nimmAn(any(), any(), any())).thenReturn(true);
        angemeldet("SCOPE_READ", "SCOPE_WRITE");
    }

    @AfterEach
    void abmelden() {
        SecurityContextHolder.clearContext();
    }

    private static void angemeldet(String... rechte) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("anna", null, rechte));
    }

    private static MockHttpServletRequest anfrage(String body) {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", "/api/gespraechsnotizen");
        r.setContent(body.getBytes(StandardCharsets.UTF_8));
        return r;
    }

    private static String json(String text) {
        return "{\"kennung\":\"" + KENNUNG + "\",\"text\":\"" + text + "\",\"aufgenommen\":\"2026-12-23T15:00:00Z\"}";
    }

    private ResponseEntity<Map<String, Object>> sende(String body) {
        var antwort = new AtomicReference<ResponseEntity<Map<String, Object>>>();
        an.run(c -> antwort.set(c.getBean(NotizenTelefonController.class).empfangen(anfrage(body))));
        return antwort.get();
    }

    @Test
    void neueNotiz201Bekannte200() throws IOException {
        ResponseEntity<Map<String, Object>> r = sende(json(" Hallo "));
        assertThat(r.getStatusCode().value()).isEqualTo(201);
        assertThat(r.getBody()).containsEntry("id", KENNUNG).containsEntry("link", "notizen.html?id=" + KENNUNG);
        verify(SPEICHER).nimmAn(UUID.fromString(KENNUNG), "Gesprochene Notiz vom 23.12.2026, 16:00", "Hallo");
        when(SPEICHER.nimmAn(any(), any(), any())).thenReturn(false);
        r = sende(json("Hallo"));
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody()).containsEntry("link", "notizen.html?id=" + KENNUNG);
    }

    @Test
    void ungueltigesWirdAbgewiesenStattGekuerzt() throws IOException {
        for (String body : new String[]{"", "kein json", "[]", "{}", json("   "), json("x".repeat(4001)), json("x".repeat(70_000)),
                json("a").replace(KENNUNG, "../../x"), json("a").replace("2026-12-23T15:00:00Z", "gestern"),
                json("a").replace("2026-12-23T15:00:00Z", "+1000000000-12-31T23:59:59Z")}) {
            ResponseEntity<Map<String, Object>> r = sende(body);
            assertThat(r.getStatusCode().value()).as(body.substring(0, Math.min(40, body.length()))).isEqualTo(400);
            assertThat(r.getBody()).containsOnlyKeys("message");
        }
        verify(SPEICHER, never()).nimmAn(any(), any(), any());
        assertThat(sende(json("x".repeat(4000))).getStatusCode().value()).isEqualTo(201);
    }

    /** Das Telefon behält die Notiz und versucht es später nochmals. */
    @Test
    void gestoerteAblageIst503() throws IOException {
        when(SPEICHER.nimmAn(any(), any(), any())).thenThrow(new NotizSpeicher.KeineAblageException());
        assertThat(sende(json("a")).getStatusCode().value()).isEqualTo(503);
    }

    @Test
    void nurMitSchreibrechtUndModulrolle() throws IOException {
        an.run(c -> {
            NotizenTelefonController controller = c.getBean(NotizenTelefonController.class);
            angemeldet("SCOPE_READ");
            assertThatThrownBy(() -> controller.empfangen(anfrage(json("a")))).isInstanceOf(AccessDeniedException.class);
            angemeldet("ROLE_USER");   // Sitzung im Browser
            assertThatThrownBy(() -> controller.empfangen(anfrage(json("a")))).isInstanceOf(AccessDeniedException.class);
            angemeldet("SCOPE_WRITE");
            when(ROLLE.darfBearbeiten("notizen")).thenReturn(false);
            assertThatThrownBy(() -> controller.empfangen(anfrage(json("a")))).isInstanceOf(AccessDeniedException.class);
        });
        verify(SPEICHER, never()).nimmAn(any(), any(), any());
    }

    @Test
    void ohneSchalterGibtEsDieAdresseNicht() {
        new ApplicationContextRunner().withUserConfiguration(Konfig.class)
                .run(c -> assertThat(c).doesNotHaveBean(NotizenTelefonController.class));
    }
}
