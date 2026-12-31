/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package ch.plaintext.notizen;

import ch.plaintext.PlaintextSecurity;
import ch.plaintext.ablagen.AblageEintrag;
import ch.plaintext.ablagen.DateiAblage;
import ch.plaintext.ablagen.DateiAblagenRegister;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Karte 3439: Ordner einer Ablage für die Auswahl in den Einstellungen, nur für ROOT, nie ausserhalb der Ablage. */
class NotizenAblageControllerTest {

    final DateiAblage ablage = mock(DateiAblage.class);
    final PlaintextSecurity security = mock(PlaintextSecurity.class);
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        DateiAblagenRegister register = mock(DateiAblagenRegister.class);
        when(register.ablage("a")).thenReturn(Optional.of(ablage));
        StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of("register", register));
        NotizSpeicher speicher = new NotizSpeicher(beans.getBeanProvider(DateiAblagenRegister.class),
                beans.getBeanProvider(ch.plaintext.settings.ISettingsService.class), security);
        mvc = MockMvcBuilders.standaloneSetup(new NotizenAblageController(speicher, security)).build();
    }

    void root() {
        when(security.ifGranted("ROOT")).thenReturn(true);
    }

    static List<AblageEintrag> liste(String... pfade) {
        return Arrays.stream(pfade).map(p -> new AblageEintrag(p.replace("/!", "/").replaceFirst("^!", ""), !p.contains("!"), 1, Instant.EPOCH)).toList();
    }

    @Test
    void ebeneFuerEbene_nurOrdnerDieUnveraendertGespeichertWerden() throws Exception {
        root();
        when(ablage.liste("")).thenReturn(liste("team", "büro", "Meine Notizen", ".git", "!lies.md"));
        when(ablage.liste("team")).thenReturn(liste("team/notizen", "team/a b", "team/!x.md"));
        mvc.perform(get("/notizen/api/ablage/a/dateien")).andExpect(status().isOk())
                .andExpect(jsonPath("$.ordner").value(org.hamcrest.Matchers.contains("büro", "team")))
                .andExpect(jsonPath("$.dateien", hasSize(0))).andExpect(jsonPath("$.darfBearbeiten").value(false))
                .andExpect(jsonPath("$.ebenenweise").value(true));
        mvc.perform(get("/notizen/api/ablage/a/dateien").param("ordner", "team")).andExpect(status().isOk())
                .andExpect(jsonPath("$.ordner").value(org.hamcrest.Matchers.contains("team/notizen")));
    }

    /** Eine Ablage gehört der ganzen Instanz: ADMIN eines Mandanten sieht ihre Ordner nicht. */
    @Test
    void nurRoot() throws Exception {
        when(security.ifGranted("ADMIN")).thenReturn(true);
        mvc.perform(get("/notizen/api/ablage/a/dateien")).andExpect(status().isForbidden()).andExpect(jsonPath("$.ordner").doesNotExist());
        verify(ablage, never()).liste(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", "../fremd", "team/../..", "/etc", "team/", "team//x", ".git", "a\\b", " "})
    void keinPfadAusserhalb(String ordner) throws Exception {
        root();
        mvc.perform(get("/notizen/api/ablage/a/dateien").param("ordner", ordner)).andExpect(status().isBadRequest());
        verify(ablage, never()).liste(anyString());
    }

    @Test
    void unbekannteOderNichtErreichbareAblageSagtEs() throws Exception {
        root();
        mvc.perform(get("/notizen/api/ablage/fremd/dateien")).andExpect(status().isConflict()).andExpect(jsonPath("$.fehler", containsString("nicht erreichbar")));
        when(ablage.liste("")).thenThrow(new IOException("Zeitüberschreitung"));
        mvc.perform(get("/notizen/api/ablage/a/dateien")).andExpect(status().isConflict()).andExpect(jsonPath("$.fehler").value("Zeitüberschreitung"));
    }
}
