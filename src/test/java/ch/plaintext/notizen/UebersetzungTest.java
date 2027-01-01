/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */
package ch.plaintext.notizen;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Jeder Text der Vorlagen und jede Meldung hat seine Übersetzung in en, fr und it. */
class UebersetzungTest {

    @Test
    void alleTexteSindUebersetzt() throws IOException {
        Set<String> da = new TreeSet<>();
        for (String n : new String[]{"plaintext-notizen.csv", "plaintext-modul-notizen.csv"}) {
            da.addAll(Files.readAllLines(Path.of("src/main/resources/i18n", n)));
        }
        Set<String> schluessel = da.stream().filter(z -> z.split(";").length == 3).map(z -> z.substring(0, z.lastIndexOf(';'))).collect(Collectors.toSet());
        Set<String> texte = finde("src/main/resources/templates", "i18n\\.text\\('([^']+)'\\)");
        texte.addAll(finde("src/main/java", "Meldung\\.(?:info|fehler)\\(\"([^\"]+)\""));
        assertThat(texte).hasSizeGreaterThan(30);
        for (String t : texte) {
            assertThat(schluessel).contains(t + ";en", t + ";fr", t + ";it");
        }
    }

    private static Set<String> finde(String ordner, String muster) throws IOException {
        Set<String> l = new TreeSet<>();
        try (Stream<Path> dateien = Files.walk(Path.of(ordner))) {
            for (Path p : dateien.filter(Files::isRegularFile).toList()) {
                Matcher m = Pattern.compile(muster).matcher(Files.readString(p));
                while (m.find()) {
                    l.add(m.group(1));
                }
            }
        }
        return l;
    }
}
