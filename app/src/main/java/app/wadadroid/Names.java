// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.nio.charset.StandardCharsets;

/**
 * This app's name in the languages that come from wadamesh's server. A language file has a line
 * "English text, tab, translation" for each text, and the page looks up the English one: so that
 * half has to change exactly as tools/rename.mjs changed it in the page.
 */
class Names {
    private Names() {}

    static byte[] inLanguage(byte[] file) {
        return new String(file, StandardCharsets.UTF_8)
                .replace("Fetching the app list from firmware.wadamesh.com\t", "Fetching the app list from the Store\t")
                .replace("firmware.wadamesh.com", "Lua Store")
                .replace("WADA#15B6A6 MESH#", "WADA#15B6A6 DROID#")
                .replace("WADAMESH", "WADADROID")
                .getBytes(StandardCharsets.UTF_8);
    }
}
