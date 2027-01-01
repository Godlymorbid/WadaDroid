// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public class NamesTest {
    private static String in(String s) { return new String(Names.inLanguage(s.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8); }

    @Test public void bothHalvesOfALineChange() {
        assertEquals("Welcome to WADADROID\tДобро пожаловать в WADADROID\n", in("Welcome to WADAMESH\tДобро пожаловать в WADAMESH\n"));
        assertEquals("Fetching the app list from the Store\tApp-Liste wird von Lua Store geladen\n",
                in("Fetching the app list from firmware.wadamesh.com\tApp-Liste wird von firmware.wadamesh.com geladen\n"));
    }

    @Test public void theRestStays() {
        String s = "# code: de\nSave\tSpeichern\nThank you. Your report is on wadamesh.com/beta\tDanke: wadamesh.com/beta\nThe mesh\tDas MESH\n";
        assertEquals(s, in(s));
    }

    /** What the page looks up is what the language files are changed to. */
    @Test public void thePageAsksForTheSameTexts() throws IOException {
        String page = new String(Files.readAllBytes(Paths.get("src/main/assets/web/nt/wadamesh.wasm")), StandardCharsets.ISO_8859_1);
        for (String key : new String[] {"Welcome to WADAMESH\t", "Fetching the app list from firmware.wadamesh.com\t", "WADA#15B6A6 MESH#\t"})
            assertTrue(key, page.contains(in(key).replace('\t', '\0')));
    }
}
