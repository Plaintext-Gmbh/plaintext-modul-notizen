/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package ch.plaintext.notizen;

import ch.plaintext.PlaintextSecurity;
import ch.plaintext.boot.web.Meldung;
import ch.plaintext.notizen.NotizSpeicher.Eintrag;
import ch.plaintext.notizen.NotizSpeicher.Notiz;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.servlet.ViewResolver;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Karte 3458: die Seite mit ihrer echten Vorlage. Anmeldung und CSRF prüft die Hülle, siehe {@code traeger-konfig/seite.py}. */
class NotizenSeiteTest {

    static final String ID = "6f1c1d5e-0b0a-4a52-9f39-5d2d6e7c8a90";

    /** Steht für {@code i18n} der Hülle, ohne Übersetzung. */
    public static class Texte {
        public String text(String t) {
            return t;
        }

        public String meldung(String t) {
            return t;
        }
    }

    public static class Huelle {
        public String pfad() {
            return NotizenSeite.ADRESSE;
        }
    }

    private final NotizSpeicher speicher = mock(NotizSpeicher.class);
    private final PlaintextSecurity security = mock(PlaintextSecurity.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new NotizenSeite(speicher, security)).setViewResolvers(ansichten()).build();

    @BeforeEach
    void aufbau() throws IOException {
        when(security.getMandat()).thenReturn("default");
        when(speicher.neueste()).thenReturn(new Notiz("erste", null, "", ""));
        when(speicher.ziel("default")).thenReturn(new NotizSpeicher.Ziel("demo", "notizen"));
        when(speicher.ablagen()).thenReturn(List.of("demo"));
    }

    private static MockHttpServletRequestBuilder sende(String aktion, String... werte) {
        MockHttpServletRequestBuilder p = post(NotizenSeite.ADRESSE).param("aktion", aktion);
        for (int i = 0; i < werte.length; i += 2) {
            p.param(werte[i], werte[i + 1]);
        }
        return p;
    }

    private ResultActions json(String aktion, String daten) throws Exception {
        return mvc.perform(post(NotizenSeite.ADRESSE + "?aktion=" + aktion).contentType(MediaType.APPLICATION_JSON).content(daten));
    }

    private String seite(MockHttpServletRequestBuilder anfrage) throws Exception {
        return mvc.perform(anfrage).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void zeigtDieNotizOhneHtmlAuszufuehren() throws Exception {
        when(speicher.lade(ID)).thenReturn(Optional.of(new Notiz(ID, "\"><script>x</script>", "\n</textarea><b>", "s1")));
        String s = seite(get(NotizenSeite.ADRESSE).param("id", ID));
        assertThat(s).doesNotContain("<script>x", "</textarea><b>", "notizen-im-fenster", "id=\"notizen-einstellungen\"")
                .contains("data-stand=\"s1\"", "aria-label=\"Text\">\n\n&lt;/textarea&gt;&lt;b&gt;</textarea>");
    }

    @Test
    void fensterUndEinstellungenKnopf() throws Exception {
        when(security.ifGranted("ADMIN")).thenReturn(true);
        assertThat(seite(get(NotizenSeite.ADRESSE))).contains("id=\"notizen-einstellungen\"", "data-notizen-fenster");
        assertThat(seite(get(NotizenSeite.ADRESSE).param("fenster", "1"))).contains("notizen-im-fenster", "name=\"fenster\"")
                .doesNotContain("id=\"notizen-einstellungen\"", "data-notizen-fenster");
    }

    @Test
    void fremdeOderUnbekannteNotizIst404() throws Exception {
        when(speicher.lade(anyString())).thenReturn(Optional.empty());
        mvc.perform(get(NotizenSeite.ADRESSE).param("id", ID)).andExpect(status().isNotFound());
        json("lesen", "{\"id\":\"" + ID + "\"}").andExpect(status().isNotFound()).andExpect(jsonPath("$.grund").value("weg"));
        when(speicher.speichere(any(), any(), any(), any())).thenThrow(new NotizSpeicher.NotizWegException());
        json("sichern", "{\"id\":\"" + ID + "\",\"text\":\"x\"}").andExpect(status().isNotFound());
        doThrow(new NotizSpeicher.NotizWegException()).when(speicher).loesche(any(), any());
        mvc.perform(sende("loeschen", "id", ID)).andExpect(status().isNotFound());
    }

    @Test
    void ohneAblageUndMitGestoerterAblage() throws Exception {
        when(speicher.neueste()).thenThrow(new NotizSpeicher.KeineAblageException());
        assertThat(seite(get(NotizenSeite.ADRESSE))).contains("noch keine Speicher-Ablage eingerichtet").doesNotContain("<textarea");
        doThrow(new NoSuchFileException("/srv/ablage/anna@example.ch.md")).when(speicher).neueste();
        assertThat(seite(get(NotizenSeite.ADRESSE))).contains("Die Speicher-Ablage ist nicht erreichbar.").doesNotContain("anna@", "<textarea");
    }

    @Test
    void sichernMeldetStandUndKonflikt() throws Exception {
        when(speicher.speichere("erste", "T", "x", "")).thenReturn("neu");
        json("sichern", "{\"id\":\"erste\",\"titel\":\"T\",\"text\":\"x\"}").andExpect(status().isOk()).andExpect(jsonPath("$.stand").value("neu"));
        when(speicher.speichere("erste", "T", "x", "alt")).thenThrow(new NotizSpeicher.VeraltetException());
        json("sichern", "{\"id\":\"erste\",\"titel\":\"T\",\"text\":\"x\",\"stand\":\"alt\"}").andExpect(status().isConflict())
                .andExpect(content().json("{\"grund\":\"veraltet\"}"));
        when(speicher.neu("T", "x")).thenReturn(ID);
        json("abzweigen", "{\"titel\":\"T\",\"text\":\"x\"}").andExpect(jsonPath("$.id").value(ID));
    }

    @Test
    void suchenLiefertTitelUndDatum() throws Exception {
        when(speicher.suche(any(), anyInt())).thenReturn(new NotizSpeicher.Treffer(
                List.of(new Eintrag(ID, "Brot", Instant.parse("2026-12-31T23:30:00Z")), new Eintrag("erste", null, null)), true));
        json("suchen", "{\"suche\":\"brot\"}").andExpect(content().json(
                "{\"mehr\":true,\"notizen\":[{\"id\":\"" + ID + "\",\"titel\":\"Brot\",\"datum\":\"01.01.2027\"},{\"id\":\"erste\",\"titel\":\"\",\"datum\":\"\"}]}"));
    }

    @Test
    void neuUndLoeschen() throws Exception {
        when(speicher.neu(null, "")).thenReturn(ID);
        mvc.perform(sende("neu", "fenster", "1")).andExpect(redirectedUrl(NotizenSeite.ADRESSE + "?id=" + ID + "&fenster=1"));
        mvc.perform(sende("loeschen", "id", ID, "stand", "s1")).andExpect(redirectedUrl(NotizenSeite.ADRESSE));
        verify(speicher).loesche(ID, "s1");
        doThrow(new NotizSpeicher.VeraltetException()).when(speicher).loesche(ID, "alt");
        mvc.perform(sende("loeschen", "id", ID, "stand", "alt")).andExpect(redirectedUrl(NotizenSeite.ADRESSE + "?id=" + ID))
                .andExpect(flash().attribute("meldung", Meldung.fehler("Nicht gelöscht", "Die Notiz wurde inzwischen an anderer Stelle geändert.")));
    }

    /** Karte 2470: die Seite ist für alle, die Einstellungen nur für ADMIN und ROOT. */
    @Test
    void einstellungenNurFuerDieVerwaltung() throws Exception {
        mvc.perform(get(NotizenSeite.ADRESSE).param("ansicht", "einstellungen")).andExpect(status().isForbidden());
        mvc.perform(sende("pruefen", "ablage", "demo")).andExpect(status().isForbidden());
        mvc.perform(sende("einstellen", "ablage", "demo")).andExpect(status().isForbidden());
        verify(speicher, never()).setzeZiel(any(), any(), any());
        verify(speicher, never()).pruefe(any(), any());

        when(security.ifGranted("ADMIN")).thenReturn(true);
        assertThat(seite(get(NotizenSeite.ADRESSE).param("ansicht", "einstellungen"))).containsPattern("value=\"demo\"[^>]*selected").doesNotContain("data-ordnerwahl");
        mvc.perform(sende("einstellen", "ablage", "fremd")).andExpect(status().isOk())
                .andExpect(model().attribute("meldung", Meldung.fehler("Nicht gespeichert", "Diese Ablage gibt es nicht.")));
        verify(speicher, never()).setzeZiel(any(), any(), any());
        mvc.perform(sende("einstellen", "ablage", "demo", "ordner", "team")).andExpect(redirectedUrl(NotizenSeite.ADRESSE + "?ansicht=einstellungen"));
        verify(speicher).setzeZiel("default", "demo", "team");
        when(speicher.pruefe("demo", "x")).thenThrow(new IOException("nicht erreichbar"));
        mvc.perform(sende("pruefen", "ablage", "demo", "ordner", "x")).andExpect(model().attribute("meldung", Meldung.fehler("Fehler:", "nicht erreichbar")));

        when(security.ifGranted("ROOT")).thenReturn(true);
        assertThat(seite(get(NotizenSeite.ADRESSE).param("ansicht", "einstellungen"))).contains("data-ordnerwahl");
    }

    private static ViewResolver ansichten() {
        ClassLoaderTemplateResolver vorlagen = new ClassLoaderTemplateResolver();
        vorlagen.setPrefix("templates/");
        vorlagen.setSuffix(".html");
        vorlagen.setCharacterEncoding("UTF-8");
        SpringTemplateEngine motor = new SpringTemplateEngine();
        motor.setTemplateResolver(vorlagen);
        ThymeleafViewResolver r = new ThymeleafViewResolver();
        r.setTemplateEngine(motor);
        r.setCharacterEncoding("UTF-8");
        r.setStaticVariables(Map.of("i18n", new Texte()));
        StaticWebApplicationContext kontext = new StaticWebApplicationContext();
        kontext.setServletContext(new MockServletContext());
        kontext.registerSingleton("seitenHuelle", Huelle.class);
        kontext.refresh();
        r.setApplicationContext(kontext);
        return (name, sprache) -> r.resolveViewName(name.contains(":") ? name : name + " :: inhalt", sprache);
    }
}
