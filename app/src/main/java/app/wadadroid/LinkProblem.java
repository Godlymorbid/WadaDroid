// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.os.Build;

import org.json.JSONException;
import org.json.JSONObject;

/** Why there is no Bluetooth link, in words for the user, and the button that helps ("" = none). */
enum LinkProblem {
    BT_OFF("Bluetooth is off.", "Turn on"),
    NEED_PERMISSION(Build.VERSION.SDK_INT >= 31
            ? "WadaDroid needs the Nearby devices permission to reach your node."
            : "WadaDroid needs the Location permission to search for Bluetooth devices.", "Allow"),
    /** Not a fault: Android is asking for the PIN right now. */
    PIN_WAIT("Android asks for the node's PIN. It is on the node's screen, or 123456 if it has none. "
            + "If no window opens, pull down the notifications. You have about 30 seconds.", ""),
    PAIRING("Pairing did not finish. The PIN is on the node's screen, or 123456 if it has none.", "Try again"),
    KEY_LOST("The node no longer knows this phone. Forget the node in Bluetooth settings, then it can pair again.",
            "Bluetooth settings"),
    LOCATION_OFF("Android 11 and older can only search for Bluetooth devices while Location is on.", "Location settings");

    final String text, button;

    LinkProblem(String text, String button) {
        this.text = text;
        this.button = button;
    }

    /** What the page gets, as a failed call or as an event. */
    String json() {
        try { return new JSONObject().put("code", name()).put("text", text).put("button", button).toString(); }
        catch (JSONException e) { throw new IllegalStateException(e); }
    }
}
