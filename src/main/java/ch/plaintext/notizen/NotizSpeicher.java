/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package ch.plaintext.notizen;

import ch.plaintext.PlaintextSecurity;
import ch.plaintext.ablagen.AblageEintrag;
import ch.plaintext.ablagen.DateiAblage;
import ch.plaintext.ablagen.DateiAblagenRegister;
import ch.plaintext.settings.ISettingsService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Liest und schreibt die Textnotizen des angemeldeten Benutzers (Karten 2096 und 3458).
 *
 * <p>Gespeichert wird über die Speicher-Ablagen von plaintext-root ({@link DateiAblagenRegister}):
 * welche Ablage und welcher Ordner, steht in den Einstellungen {@value #SCHLUESSEL_ABLAGE} und
 * {@value #SCHLUESSEL_ORDNER} je Mandant. Ohne Einstellung gilt die einzige eingerichtete Ablage.
 * Die erste Notiz ist die Markdown-Datei {@code <ordner>/<mandant>/<benutzer>.md}, jede weitere
 * {@code <ordner>/<mandant>/<benutzer>.notizen/<uuid>.md}. Der Titel steht als Kopf in der Datei, nie im Namen.</p>
 */
@Service
public class NotizSpeicher {

    static final String SCHLUESSEL_ABLAGE = "notizen.ablage";
    static final String SCHLUESSEL_ORDNER = "notizen.ordner";
    static final String STANDARD_ORDNER = "notizen";
    /** Obergrenze einer Notiz in Zeichen; schützt die Ablage vor versehentlich eingefügten Riesentexten. */
    static final int MAX_ZEICHEN = 500_000;
    static final int MAX_TITEL = 200;
    /** Kennung der ersten Notiz, alle anderen heissen wie ihre UUID. */
    static final String ERSTE = "erste";
    private static final String KOPF = "---\ntitel: ";
    private static final String KOPF_ENDE = "\n---\n";
    private static final int GEMERKT_HOECHSTENS = 500;
    private static final int GEMERKT_ZEICHEN = 32_000;

    private final ObjectProvider<DateiAblagenRegister> register;
    private final ObjectProvider<ISettingsService> settings;
    private final PlaintextSecurity security;
    // shortcut: gilt je Instanz; laufen zwei nebeneinander auf derselben Ablage, bleibt zwischen Lesen und Schreiben ein Spalt.
    // Schliessen, sobald DateiAblage bedingtes Schreiben (If-Match) kann.
    private final Object[] sperren = Stream.generate(Object::new).limit(64).toArray();
    /** Gelesene Notizen für die Suche, gültig solange Zeit und Grösse der Datei stimmen. */
    private final Map<String, Gemerkt> gemerkt = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Gemerkt> aelteste) {
            return size() > GEMERKT_HOECHSTENS;
        }
    };

    public NotizSpeicher(ObjectProvider<DateiAblagenRegister> register, ObjectProvider<ISettingsService> settings,
                         PlaintextSecurity security) {
        this.register = register;
        this.settings = settings;
        this.security = security;
    }

    /** Wohin die Notizen eines Mandanten gehen. {@code ablage} ist {@code null}, wenn keine bestimmbar ist. */
    public record Ziel(String ablage, String ordner) {
    }

    /** Eine geladene Notiz. {@code titel} ist {@code null} ohne Titel, {@code stand} leer, solange es die Datei nicht gibt. */
    public record Notiz(String id, String titel, String text, String stand) {
        /** Ohne Titel und Text, damit beides in keinem Log landet. */
        @Override
        public String toString() {
            return "Notiz " + id;
        }
    }

    public record Eintrag(String id, String titel, Instant geaendert) {
        @Override
        public String toString() {
            return "Notiz " + id;
        }
    }

    /** Ergebnis der Suche, neueste zuerst; {@code mehr}: es gibt weitere Treffer. */
    public record Treffer(List<Eintrag> notizen, boolean mehr) {
    }

    private record Gemerkt(Instant geaendert, long groesse, Inhalt inhalt) {
    }

    private record Inhalt(String titel, String text) {
    }

    private record Datei(String id, AblageEintrag eintrag) {
    }

    /** @return die eingerichteten Speicher-Ablagen, leer ohne Register */
    public List<String> ablagen() {
        DateiAblagenRegister r = register.getIfAvailable();
        return r == null ? List.of() : r.namen();
    }

    public Ziel ziel(String mandat) {
        ISettingsService s = settings.getIfAvailable();
        String ablage = s == null ? null : leerAlsNull(s.getString(SCHLUESSEL_ABLAGE, mandat));
        String ordner = s == null ? null : leerAlsNull(s.getString(SCHLUESSEL_ORDNER, mandat));
        if (ablage == null) {
            List<String> alle = ablagen();
            ablage = alle.size() == 1 ? alle.get(0) : null;
        }
        return new Ziel(ablage, ordner == null ? STANDARD_ORDNER : ordner);
    }

    public void setzeZiel(String mandat, String ablage, String ordner) {
        ISettingsService s = settings.getIfAvailable();
        if (s == null) {
            throw new IllegalStateException("Einstellungen sind in dieser Anwendung nicht verfügbar.");
        }
        s.setSetting(SCHLUESSEL_ABLAGE, mandat, ablage == null ? "" : ablage.strip(), "STRING", "Notizen: Speicher-Ablage");
        s.setSetting(SCHLUESSEL_ORDNER, mandat, ordner == null || ordner.isBlank() ? STANDARD_ORDNER : ordner.strip(),
                "STRING", "Notizen: Ordner in der Ablage");
    }

    /** Die zuletzt geänderte Notiz; ohne jede Notiz die leere erste. */
    public Notiz neueste() throws IOException {
        List<Datei> alle = dateien(ablage(security.getMandat()));
        String id = alle.isEmpty() ? ERSTE : alle.get(0).id();
        return lade(id).orElse(new Notiz(ERSTE, null, "", ""));
    }

    /** Eine eigene Notiz; leer bei einer unbekannten oder fremden Kennung. */
    public Optional<Notiz> lade(String id) throws IOException {
        if (!gueltig(id)) {
            return Optional.empty();
        }
        byte[] daten = liesWennDa(ablage(security.getMandat()), eigenerPfad(id));
        if (daten == null) {
            return Optional.empty();
        }
        Inhalt i = zerlege(new String(daten, StandardCharsets.UTF_8));
        return Optional.of(new Notiz(id, i.titel(), i.text(), stand(daten)));
    }

    /**
     * Speichert, wenn die Datei noch den Stand hat, den der Aufrufer gesehen hat.
     *
     * @param stand aus {@link Notiz#stand()} bzw. der letzten Rückgabe
     * @return der neue Stand
     */
    public String speichere(String id, String titel, String text, String stand) throws IOException {
        if (!gueltig(id)) {
            throw new NotizWegException();
        }
        byte[] neu = packe(titel, text);
        DateiAblage a = ablage(security.getMandat());
        String pfad = eigenerPfad(id);
        synchronized (sperre(pfad)) {
            byte[] alt = liesWennDa(a, pfad);
            if (alt == null && !(ERSTE.equals(id) && stand.isEmpty())) {
                throw new NotizWegException();
            }
            // Gleicher Inhalt: die Antwort auf das letzte Speichern ging unterwegs verloren.
            if (alt == null || !Arrays.equals(alt, neu)) {
                if (alt != null && !stand(alt).equals(stand)) {
                    throw new VeraltetException();
                }
                schreibe(a, pfad, neu);
            }
        }
        return stand(neu);
    }

    /** @return die Kennung der neuen Notiz */
    public String neu(String titel, String text) throws IOException {
        String id = UUID.randomUUID().toString();
        schreibe(ablage(security.getMandat()), eigenerPfad(id), packe(titel, text));
        return id;
    }

    /** Legt eine Notiz unter einer mitgebrachten Kennung an. @return {@code false}, wenn es sie schon gibt */
    public boolean nimmAn(UUID kennung, String titel, String text) throws IOException {
        byte[] daten = packe(titel, text);
        DateiAblage a = ablage(security.getMandat());
        String pfad = eigenerPfad(kennung.toString());
        synchronized (sperre(pfad)) {
            if (a.existiert(pfad)) {
                return false;
            }
            schreibe(a, pfad, daten);
            return true;
        }
    }

    public void loesche(String id, String stand) throws IOException {
        if (!gueltig(id)) {
            throw new NotizWegException();
        }
        DateiAblage a = ablage(security.getMandat());
        String pfad = eigenerPfad(id);
        synchronized (sperre(pfad)) {
            byte[] alt = liesWennDa(a, pfad);
            if (alt == null) {
                throw new NotizWegException();
            }
            if (!stand(alt).equals(stand)) {
                throw new VeraltetException();
            }
            a.loesche(pfad);
            vergiss(a, pfad);
        }
    }

    /** Sucht alle Wörter in Titel und Text der eigenen Notizen, ohne Gross- und Kleinschreibung und Akzente. Leer = die neuesten. */
    public Treffer suche(String anfrage, int hoechstens) throws IOException {
        List<String> woerter = Stream.of(normiere(anfrage).split("\\s+")).filter(w -> !w.isEmpty()).toList();
        DateiAblage a = ablage(security.getMandat());
        List<Eintrag> treffer = new ArrayList<>();
        // shortcut: liest beim ersten Mal jede Datei einzeln, danach nur geänderte. Ab einigen Hundert Notizen auf einer langsamen
        // Ablage ein Verzeichnis der Titel führen.
        for (Datei d : dateien(a)) {
            Inhalt i = inhalt(a, d.eintrag());
            if (i == null) {
                continue;   // inzwischen gelöscht
            }
            String alles = woerter.isEmpty() ? "" : normiere((i.titel() == null ? "" : i.titel()) + "\n" + i.text());
            if (woerter.stream().allMatch(alles::contains)) {
                if (treffer.size() == hoechstens) {
                    return new Treffer(treffer, true);
                }
                treffer.add(new Eintrag(d.id(), i.titel(), d.eintrag().geaendert()));
            }
        }
        return new Treffer(treffer, false);
    }

    /** Text der ersten Notiz eines Benutzers. */
    public Optional<String> ladeFuer(String mandat, String benutzer) throws IOException {
        byte[] daten = liesWennDa(ablage(mandat), pfad(ziel(mandat), mandat, benutzer));
        return daten == null ? Optional.empty() : Optional.of(zerlege(new String(daten, StandardCharsets.UTF_8)).text());
    }

    /** Für Anwendungen, die die erste Notiz vorbelegen (z.B. die Beispielnotiz der Demo). */
    public void speichereFuer(String mandat, String benutzer, String text) throws IOException {
        schreibe(ablage(mandat), pfad(ziel(mandat), mandat, benutzer), packe(null, text));
    }

    private static byte[] packe(String titel, String text) throws IOException {
        String t = text == null ? "" : text;
        String k = titel == null ? "" : titel.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}\\s]+", " ").strip();
        if (t.length() > MAX_ZEICHEN) {
            throw new ZuLangException("Die Notiz ist zu lang (höchstens " + MAX_ZEICHEN + " Zeichen).");
        }
        if (k.length() > MAX_TITEL) {
            throw new ZuLangException("Der Titel ist zu lang (höchstens " + MAX_TITEL + " Zeichen).");
        }
        // Ohne Titel bleibt die Datei reiner Text. Sieht der Text selbst wie ein Kopf aus, kommt ein leerer davor.
        return (k.isEmpty() && !t.startsWith(KOPF) ? t : KOPF + k + KOPF_ENDE + t).getBytes(StandardCharsets.UTF_8);
    }

    private static Inhalt zerlege(String datei) {
        int ende = datei.startsWith(KOPF) ? datei.indexOf('\n', KOPF.length()) : -1;
        if (ende < 0 || !datei.startsWith(KOPF_ENDE, ende)) {
            return new Inhalt(null, datei);
        }
        return new Inhalt(leerAlsNull(datei.substring(KOPF.length(), ende)), datei.substring(ende + KOPF_ENDE.length()));
    }

    private static String stand(byte[] daten) {
        return sha256(daten).substring(0, 32);
    }

    private static String sha256(byte[] daten) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(daten));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String normiere(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    private static boolean gueltig(String id) {
        try {
            return ERSTE.equals(id) || id != null && UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private Object sperre(String pfad) {
        return sperren[Math.floorMod(pfad.hashCode(), sperren.length)];
    }

    private String eigenerPfad(String id) {
        String mandat = security.getMandat();
        String benutzer = security.getUser();
        return ERSTE.equals(id) ? pfad(ziel(mandat), mandat, benutzer) : ordner(ziel(mandat), mandat, benutzer) + "/" + id + ".md";
    }

    /** Eigene Dateien, neueste zuerst. */
    private List<Datei> dateien(DateiAblage a) throws IOException {
        String erste = eigenerPfad(ERSTE);
        String ordner = ordner(ziel(security.getMandat()), security.getMandat(), security.getUser());
        List<Datei> l = new ArrayList<>();
        for (AblageEintrag e : liste(a, erste.substring(0, erste.lastIndexOf('/')))) {
            if (!e.ordner() && e.pfad().equals(erste)) {
                l.add(new Datei(ERSTE, e));
            } else if (e.ordner() && e.pfad().equals(ordner)) {
                for (AblageEintrag n : liste(a, ordner)) {
                    String name = n.pfad().substring(n.pfad().lastIndexOf('/') + 1);
                    String id = name.endsWith(".md") ? name.substring(0, name.length() - 3) : "";
                    if (!n.ordner() && !ERSTE.equals(id) && gueltig(id)) {
                        l.add(new Datei(id, n));
                    }
                }
            }
        }
        l.sort(Comparator.comparing((Datei d) -> d.eintrag().geaendert(), Comparator.nullsFirst(Comparator.naturalOrder())).reversed()
                .thenComparing(Datei::id));
        return l;
    }

    /** Ein fehlender Ordner ist leer; Nextcloud meldet ihn als Fehler. */
    private static List<AblageEintrag> liste(DateiAblage a, String ordner) throws IOException {
        try {
            return a.liste(ordner);
        } catch (IOException e) {
            if (!a.existiert(ordner)) {
                return List.of();
            }
            throw e;
        }
    }

    private static byte[] liesWennDa(DateiAblage a, String pfad) throws IOException {
        return a.existiert(pfad) ? a.lies(pfad) : null;
    }

    private void schreibe(DateiAblage a, String pfad, byte[] daten) throws IOException {
        a.schreibe(pfad, daten, "text/markdown");
        vergiss(a, pfad);
    }

    private void vergiss(DateiAblage a, String pfad) {
        synchronized (gemerkt) {
            gemerkt.remove(a.name() + "\n" + pfad);
        }
    }

    private Inhalt inhalt(DateiAblage a, AblageEintrag e) throws IOException {
        String schluessel = a.name() + "\n" + e.pfad();
        synchronized (gemerkt) {
            Gemerkt g = gemerkt.get(schluessel);
            if (g != null && g.geaendert().equals(e.geaendert()) && g.groesse() == e.groesse()) {
                return g.inhalt();
            }
        }
        byte[] daten = liesWennDa(a, e.pfad());
        if (daten == null) {
            return null;
        }
        Inhalt i = zerlege(new String(daten, StandardCharsets.UTF_8));
        if (e.geaendert() != null && i.text().length() <= GEMERKT_ZEICHEN) {
            synchronized (gemerkt) {
                gemerkt.put(schluessel, new Gemerkt(e.geaendert(), e.groesse(), i));
            }
        }
        return i;
    }

    /** «Prüfen» auf der Einstellungsseite: Probe schreiben, lesen, löschen. */
    public String pruefe(String ablageName, String ordner) throws IOException {
        DateiAblage a = oeffne(ablageName);
        String probe = segmente(ordner == null || ordner.isBlank() ? STANDARD_ORDNER : ordner) + "/.notizen-probe";
        a.schreibe(probe, "ok".getBytes(StandardCharsets.UTF_8), "text/plain");
        try {
            if (!"ok".equals(new String(a.lies(probe), StandardCharsets.UTF_8))) {
                throw new IOException("Probe nicht lesbar.");
            }
        } finally {
            a.loesche(probe);
        }
        return a.name();
    }

    /**
     * Direkte Unterordner für die Auswahl in den Einstellungen (Karte 3439), leer = oberste Ebene. Nur Ordner, deren Namen
     * {@link #segment} unverändert lässt: aus einem anderen würde beim Speichern der Notiz still ein neuer Ordner.
     */
    public List<String> unterordner(String ablageName, String ordner) throws IOException {
        if (!ordner.isEmpty() && !segmente(ordner).equals(ordner)) {
            throw new IllegalArgumentException("Ungültiger Ordner");
        }
        String vor = ordner.isEmpty() ? "" : ordner + "/";
        return oeffne(ablageName).liste(ordner).stream().filter(AblageEintrag::ordner).map(AblageEintrag::pfad)
                .filter(p -> p.startsWith(vor) && segment(p.substring(vor.length())).equals(p.substring(vor.length())))
                .sorted().toList();
    }

    private DateiAblage ablage(String mandat) throws IOException {
        Ziel z = ziel(mandat);
        if (z.ablage() == null) {
            throw new KeineAblageException();
        }
        return oeffne(z.ablage());
    }

    private DateiAblage oeffne(String name) throws IOException {
        DateiAblagenRegister r = register.getIfAvailable();
        if (r == null) {
            throw new KeineAblageException();
        }
        return r.ablage(name).orElseThrow(() -> new IOException("Die Ablage «" + name + "» ist nicht erreichbar."));
    }

    static String pfad(Ziel z, String mandat, String benutzer) {
        return segmente(z.ordner()) + "/" + segment(mandat == null ? "ohne-mandant" : mandat) + "/"
                + segment(benutzer == null ? "anonym" : benutzer) + ".md";
    }

    /**
     * Ordner der weiteren Notizen. Ändert {@link #segment} einen Namen, macht ein Anhang ihn eindeutig: sonst teilten sich
     * {@code a+b} und {@code a_b} einen Ordner. Das Zeichen {@code ~} kommt in keinem unveränderten Namen vor.
     */
    static String ordner(Ziel z, String mandat, String benutzer) {
        String datei = pfad(z, mandat, benutzer);
        boolean eindeutig = mandat != null && benutzer != null && segment(mandat).equals(mandat) && segment(benutzer).equals(benutzer);
        return datei.substring(0, datei.length() - ".md".length())
                + (eindeutig ? "" : "~" + sha256((mandat + "\n" + benutzer).getBytes(StandardCharsets.UTF_8)).substring(0, 16)) + ".notizen";
    }

    /** Ordner aus den Einstellungen: Segmente einzeln bereinigt, nie {@code ..}. */
    static String segmente(String ordner) {
        StringBuilder b = new StringBuilder();
        for (String teil : ordner.split("/")) {
            if (!teil.isBlank()) {
                b.append(b.isEmpty() ? "" : "/").append(segment(teil));
            }
        }
        return b.isEmpty() ? STANDARD_ORDNER : b.toString();
    }

    /** Ein Dateiname-Segment: nur Buchstaben, Ziffern und {@code . _ @ -}, nie mit Punkt am Anfang. */
    static String segment(String s) {
        String t = s.strip().replaceAll("[^\\p{L}\\p{N}._@-]", "_");
        while (t.startsWith(".")) {
            t = "_" + t.substring(1);
        }
        return t.isEmpty() ? "_" : t;
    }

    private static String leerAlsNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /** Keine Ablage bestimmbar: weder Einstellung noch genau eine eingerichtete Ablage. */
    public static final class KeineAblageException extends IOException {
        private static final long serialVersionUID = 1L;

        public KeineAblageException() {
            super("Keine Speicher-Ablage für Notizen eingerichtet.");
        }
    }

    /** Die Notiz wurde seit dem Laden an anderer Stelle geändert. */
    public static final class VeraltetException extends IOException {
        private static final long serialVersionUID = 1L;

        public VeraltetException() {
            super("Die Notiz wurde inzwischen an anderer Stelle geändert.");
        }
    }

    /** Die Notiz gibt es nicht (mehr), oder sie gehört jemand anderem. */
    public static final class NotizWegException extends IOException {
        private static final long serialVersionUID = 1L;

        public NotizWegException() {
            super("Diese Notiz gibt es nicht mehr.");
        }
    }

    public static final class ZuLangException extends IOException {
        private static final long serialVersionUID = 1L;

        ZuLangException(String meldung) {
            super(meldung);
        }
    }
}
