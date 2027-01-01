/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package ch.plaintext.notizen;

import ch.plaintext.PlaintextSecurity;
import ch.plaintext.ablagen.AblageEintrag;
import ch.plaintext.ablagen.DateiAblage;
import ch.plaintext.ablagen.DateiAblagenRegister;
import ch.plaintext.settings.ISettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Karte 2096: Notizen speichern über die Speicher-Ablagen von root. */
class NotizSpeicherTest {

    /** Eine Ablage im Speicher, wie sie das Register liefert. */
    static class Speicher implements DateiAblage {
        final Map<String, byte[]> dateien = new LinkedHashMap<>();
        final Map<String, Instant> zeiten = new HashMap<>();
        final String name;
        int gelesen;

        Speicher(String name) {
            this.name = name;
        }

        @Override public String name() { return name; }
        @Override public void schreibe(String pfad, byte[] daten, String inhaltTyp) {
            dateien.put(pfad, daten);
            zeiten.put(pfad, Instant.ofEpochSecond(1_800_000_000L + zeiten.size() + gelesen));
        }
        @Override public byte[] lies(String pfad) throws IOException {
            byte[] d = dateien.get(pfad);
            if (d == null) throw new IOException("Datei nicht gefunden.");
            gelesen++;
            return d;
        }
        @Override public boolean existiert(String pfad) {
            return dateien.containsKey(pfad) || dateien.keySet().stream().anyMatch(p -> p.startsWith(pfad + "/"));
        }
        /** Wie Nextcloud: ein fehlender Ordner ist ein Fehler. */
        @Override public List<AblageEintrag> liste(String ordner) throws IOException {
            if (!existiert(ordner)) throw new IOException("Ordner nicht gefunden.");
            Map<String, AblageEintrag> l = new LinkedHashMap<>();
            dateien.forEach((p, d) -> {
                if (p.startsWith(ordner + "/")) {
                    String rest = p.substring(ordner.length() + 1);
                    int i = rest.indexOf('/');
                    String kind = ordner + "/" + (i < 0 ? rest : rest.substring(0, i));
                    l.put(kind, i < 0 ? new AblageEintrag(kind, false, d.length, zeiten.get(p)) : new AblageEintrag(kind, true, 0, null));
                }
            });
            return List.copyOf(l.values());
        }
        @Override public void loesche(String pfad) { dateien.remove(pfad); }
        @Override public void legeOrdnerAn(String pfad) { }
        @Override public void verschiebe(String von, String nach) { }
        @Override public void loescheOrdner(String pfad, boolean rekursiv) { }
    }

    final Map<String, Speicher> ablagen = new LinkedHashMap<>();
    final Map<String, String> einstellungen = new HashMap<>();
    ISettingsService settings;
    PlaintextSecurity security;
    boolean mitRegister = true;

    @SuppressWarnings("unchecked")
    NotizSpeicher speicher() {
        DateiAblagenRegister register = new DateiAblagenRegister() {
            @Override public List<String> namen() { return List.copyOf(ablagen.keySet()); }
            @Override public Optional<DateiAblage> ablage(String name) { return Optional.ofNullable(ablagen.get(name)); }
        };
        ObjectProvider<DateiAblagenRegister> rp = mock(ObjectProvider.class);
        when(rp.getIfAvailable()).thenAnswer(i -> mitRegister ? register : null);
        ObjectProvider<ISettingsService> sp = mock(ObjectProvider.class);
        when(sp.getIfAvailable()).thenReturn(settings);
        return new NotizSpeicher(rp, sp, security);
    }

    @BeforeEach
    void setUp() {
        settings = mock(ISettingsService.class);
        when(settings.getString(anyString(), anyString())).thenAnswer(i -> einstellungen.get(i.getArgument(1) + "/" + i.getArgument(0)));
        security = mock(PlaintextSecurity.class);
        when(security.getMandat()).thenReturn("default");
        when(security.getUser()).thenReturn("anna@example.ch");
    }

    @Test
    void ohneEinstellungGiltDieEinzigeAblage_undJederBenutzerHatSeineDatei() throws IOException {
        ablagen.put("demo-notizen", new Speicher("demo-notizen"));
        NotizSpeicher s = speicher();
        assertThat(s.neueste()).isEqualTo(new NotizSpeicher.Notiz("erste", null, "", ""));
        s.speichere("erste", "", "# Einkauf\n- Brot", "");
        assertThat(ablagen.get("demo-notizen").dateien).containsOnlyKeys("notizen/default/anna@example.ch.md");
        assertThat(ablagen.get("demo-notizen").dateien.values()).containsExactly(bytes("# Einkauf\n- Brot"));
        assertThat(s.neueste().text()).isEqualTo("# Einkauf\n- Brot");
        assertThat(s.ladeFuer("default", "anna@example.ch")).contains("# Einkauf\n- Brot");
        assertThat(s.ladeFuer("default", "bob")).isEmpty();
    }

    @Test
    void einstellungWaehltAblageUndOrdner() throws IOException {
        ablagen.put("a", new Speicher("a"));
        ablagen.put("b", new Speicher("b"));
        einstellungen.put("default/" + NotizSpeicher.SCHLUESSEL_ABLAGE, "b");
        einstellungen.put("default/" + NotizSpeicher.SCHLUESSEL_ORDNER, "team/notizen");
        NotizSpeicher s = speicher();
        assertThat(s.ziel("default")).isEqualTo(new NotizSpeicher.Ziel("b", "team/notizen"));
        s.speichere("erste", null, "x", "");
        assertThat(ablagen.get("b").dateien).containsKey("team/notizen/default/anna@example.ch.md");
        assertThat(ablagen.get("a").dateien).isEmpty();
    }

    @Test
    void mehrereAblagenOhneEinstellung_oderOhneRegister_heisstKeineAblage() {
        ablagen.put("a", new Speicher("a"));
        ablagen.put("b", new Speicher("b"));
        assertThatThrownBy(() -> speicher().neueste()).isInstanceOf(NotizSpeicher.KeineAblageException.class);
        mitRegister = false;
        NotizSpeicher ohne = speicher();
        assertThat(ohne.ablagen()).isEmpty();
        assertThatThrownBy(() -> ohne.neu(null, "x")).isInstanceOf(NotizSpeicher.KeineAblageException.class);
    }

    @Test
    void zuLangUndPfadsegmenteBereinigt() {
        ablagen.put("a", new Speicher("a"));
        NotizSpeicher s = speicher();
        assertThatThrownBy(() -> s.neu(null, "x".repeat(NotizSpeicher.MAX_ZEICHEN + 1))).isInstanceOf(NotizSpeicher.ZuLangException.class);
        assertThatThrownBy(() -> s.neu("x".repeat(NotizSpeicher.MAX_TITEL + 1), "")).isInstanceOf(NotizSpeicher.ZuLangException.class);
        assertThat(ablagen.get("a").dateien).isEmpty();
        assertThat(NotizSpeicher.pfad(new NotizSpeicher.Ziel("a", "../ab/./c"), "m/x", "..hans wurst"))
                .isEqualTo("_./ab/_/c/m_x/_.hans_wurst.md");
        assertThat(NotizSpeicher.segmente("  /  ")).isEqualTo(NotizSpeicher.STANDARD_ORDNER);
    }

    @Test
    void pruefenSchreibtLiestUndLoeschtEineProbe() throws IOException {
        Speicher a = new Speicher("a");
        ablagen.put("a", a);
        assertThat(speicher().pruefe("a", "")).isEqualTo("a");
        assertThat(a.dateien).isEmpty();
        assertThatThrownBy(() -> speicher().pruefe("fehlt", "x")).hasMessageContaining("nicht erreichbar");
    }

    @Test
    void zielSetzenSchreibtBeideEinstellungen() {
        NotizSpeicher s = speicher();
        s.setzeZiel("default", " a ", " ");
        verify(settings).setSetting(eq(NotizSpeicher.SCHLUESSEL_ABLAGE), eq("default"), eq("a"), eq("STRING"), anyString());
        verify(settings).setSetting(eq(NotizSpeicher.SCHLUESSEL_ORDNER), eq("default"), eq(NotizSpeicher.STANDARD_ORDNER), eq("STRING"), anyString());
    }

    // ── Karte 3458: mehrere Notizen ──────────────────────────────────────────

    static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    Speicher eineAblage() {
        Speicher a = new Speicher("a");
        ablagen.put("a", a);
        return a;
    }

    void als(String benutzer) {
        when(security.getUser()).thenReturn(benutzer);
    }

    @Test
    void bestehendeDateiIstDieErsteNotizUndBleibtUnberuehrt() throws IOException {
        Speicher a = eineAblage();
        a.schreibe("notizen/default/anna@example.ch.md", bytes("alt"), "");
        NotizSpeicher s = speicher();
        assertThat(s.neueste().id()).isEqualTo("erste");
        String id = s.neu("Zweite", "neu");
        assertThat(a.dateien).containsOnlyKeys("notizen/default/anna@example.ch.md", "notizen/default/anna@example.ch.notizen/" + id + ".md");
        assertThat(a.dateien.get("notizen/default/anna@example.ch.md")).isEqualTo(bytes("alt"));
        assertThat(s.neueste().id()).isEqualTo(id);
        assertThat(s.suche("", 50).notizen()).extracting(NotizSpeicher.Eintrag::id).containsExactly(id, "erste");
    }

    @Test
    void boeserTitelStehtNurInDerDatei() throws IOException {
        Speicher a = eineAblage();
        NotizSpeicher s = speicher();
        String id = s.neu("../../etc/passwd\n---\n<script>", "Text");
        assertThat(a.dateien).containsOnlyKeys("notizen/default/anna@example.ch.notizen/" + id + ".md");
        NotizSpeicher.Notiz n = s.lade(id).orElseThrow();
        assertThat(n.titel()).isEqualTo("../../etc/passwd --- <script>");
        assertThat(n.text()).isEqualTo("Text");
        assertThat(n.toString()).doesNotContain("passwd", "Text");
    }

    /** Auch ein Text, der wie ein Kopf aussieht, und Zeilenumbrüche am Anfang kommen unverändert zurück. */
    @Test
    void textKommtUnveraendertZurueck() throws IOException {
        eineAblage();
        NotizSpeicher s = speicher();
        for (String titel : new String[]{null, "Titel"}) {
            for (String text : new String[]{"", "\n\nx\n", "---\ntitel: fremd\n---\nrest", "---\ntitel: ", "---\nx"}) {
                NotizSpeicher.Notiz n = s.lade(s.neu(titel, text)).orElseThrow();
                assertThat(n.text()).isEqualTo(text);
                assertThat(n.titel()).isEqualTo(titel);
            }
        }
    }

    @Test
    void fremdeNotizenSindAufKeinemWegErreichbar() throws IOException {
        Speicher a = eineAblage();
        NotizSpeicher s = speicher();
        String id = s.neu("Geheim", "von anna");
        String stand = s.lade(id).orElseThrow().stand();
        String pfad = "notizen/default/anna@example.ch.notizen/" + id + ".md";
        als("bob@example.ch");
        assertThat(s.lade(id)).isEmpty();
        assertThat(s.suche("", 50).notizen()).isEmpty();
        assertThat(s.suche("geheim", 50).notizen()).isEmpty();
        assertThatThrownBy(() -> s.speichere(id, "", "meins", stand)).isInstanceOf(NotizSpeicher.NotizWegException.class);
        assertThatThrownBy(() -> s.loesche(id, stand)).isInstanceOf(NotizSpeicher.NotizWegException.class);
        for (String boese : new String[]{"../anna@example.ch.notizen/" + id, "..", "", null, id.toUpperCase(), id + ".md", "1-1-1-1-1", "anna@example.ch"}) {
            assertThat(s.lade(boese)).as(boese).isEmpty();
            assertThatThrownBy(() -> s.loesche(boese, "")).isInstanceOf(NotizSpeicher.NotizWegException.class);
        }
        when(security.getMandat()).thenReturn("anderer");
        als("anna@example.ch");
        assertThat(s.lade(id)).isEmpty();
        assertThat(a.dateien).containsOnlyKeys(pfad);
    }

    /** {@code segment} macht aus «+» und «_» dasselbe, der Ordner der weiteren Notizen darf es nicht. */
    @Test
    void aehnlicheNamenTeilenKeinenOrdner() {
        NotizSpeicher.Ziel z = new NotizSpeicher.Ziel("a", "notizen");
        assertThat(List.of(NotizSpeicher.ordner(z, "default", "a+b@example.ch"), NotizSpeicher.ordner(z, "default", "a_b@example.ch"),
                NotizSpeicher.ordner(z, "default", "a b@example.ch"), NotizSpeicher.ordner(z, "de+fault", "a_b@example.ch"))).doesNotHaveDuplicates();
    }

    @Test
    void aelterOffenesFensterUeberschreibtNichts() throws IOException {
        Speicher a = eineAblage();
        NotizSpeicher s = speicher();
        String erster = s.speichere("erste", null, "eins", "");
        assertThatThrownBy(() -> s.speichere("erste", null, "zwei", "")).isInstanceOf(NotizSpeicher.VeraltetException.class);
        String zweiter = s.speichere("erste", null, "zwei", erster);
        assertThatThrownBy(() -> s.speichere("erste", null, "drei", erster)).isInstanceOf(NotizSpeicher.VeraltetException.class);
        assertThatThrownBy(() -> s.loesche("erste", erster)).isInstanceOf(NotizSpeicher.VeraltetException.class);
        assertThat(a.dateien.values()).containsExactly(bytes("zwei"));
        assertThat(s.speichere("erste", null, "zwei", erster)).as("Antwort ging verloren").isEqualTo(zweiter);
        s.loesche("erste", zweiter);
        assertThat(a.dateien).isEmpty();
        assertThatThrownBy(() -> s.speichere("erste", null, "zurück", zweiter)).as("nie wiederbeleben").isInstanceOf(NotizSpeicher.NotizWegException.class);
    }

    @Test
    void gleichzeitigGewinntGenauEiner() throws Exception {
        eineAblage();
        NotizSpeicher s = speicher();
        String stand = s.speichere("erste", null, "start", "");
        try (var faeden = Executors.newFixedThreadPool(8)) {
            List<Callable<Boolean>> alle = java.util.stream.IntStream.range(0, 40).<Callable<Boolean>>mapToObj(i -> () -> {
                try {
                    s.speichere("erste", null, "Fassung " + i, stand);
                    return true;
                } catch (NotizSpeicher.VeraltetException e) {
                    return false;
                }
            }).toList();
            int gut = 0;
            for (var f : faeden.invokeAll(alle)) {
                gut += f.get() ? 1 : 0;
            }
            assertThat(gut).isEqualTo(1);
        }
    }

    @Test
    void sucheInTitelUndTextNeuesteZuerstUndOhneNeuZuLesen() throws IOException {
        Speicher a = eineAblage();
        NotizSpeicher s = speicher();
        String kaese = s.neu("Käse", "Gruyère und Brot");
        String velo = s.neu("Velo", "Kette ölen, Brot mitnehmen");
        assertThat(s.suche("brot", 50).notizen()).extracting(NotizSpeicher.Eintrag::id).containsExactly(velo, kaese);
        assertThat(s.suche(" KASE  gruyere ", 50).notizen()).extracting(NotizSpeicher.Eintrag::id).containsExactly(kaese);
        assertThat(s.suche("käse kette", 50).notizen()).isEmpty();
        assertThat(s.suche("", 1)).satisfies(t -> {
            assertThat(t.notizen()).hasSize(1);
            assertThat(t.mehr()).isTrue();
        });
        int vorher = a.gelesen;
        s.suche("brot", 50);
        assertThat(a.gelesen).isEqualTo(vorher);
        s.speichere(velo, "Velo", "verkauft", s.lade(velo).orElseThrow().stand());
        assertThat(s.suche("brot", 50).notizen()).extracting(NotizSpeicher.Eintrag::id).containsExactly(kaese);
    }

    @Test
    void gleicheKennungGibtKeineZweiteNotiz() throws IOException {
        Speicher a = eineAblage();
        NotizSpeicher s = speicher();
        UUID kennung = UUID.randomUUID();
        assertThat(s.nimmAn(kennung, "Titel", "eins")).isTrue();
        assertThat(s.nimmAn(kennung, "Titel", "zwei")).isFalse();
        assertThat(a.dateien).hasSize(1);
        assertThat(s.lade(kennung.toString()).orElseThrow().text()).isEqualTo("eins");
    }

    /** Ist die Ablage nicht erreichbar, darf die Seite das nicht für «keine Notizen» halten. */
    @Test
    void fehlerDerAblageIstNichtLeer() {
        ablagen.put("a", new Speicher("a") {
            @Override public boolean existiert(String pfad) { return true; }
            @Override public List<AblageEintrag> liste(String ordner) throws IOException { throw new IOException("nicht erreichbar"); }
        });
        assertThatThrownBy(() -> speicher().neueste()).hasMessage("nicht erreichbar");
    }
}
