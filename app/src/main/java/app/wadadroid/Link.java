// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import org.json.JSONException;

/** A way to a radio without wires, as {@link Radio} uses it. Main thread only. */
interface Link {
    /** The user picks a radio from a list. */
    void pick(Bridge.Reply r);
    /** The radios picked before, as JSON. */
    String known() throws JSONException;
    /** The button next to a {@link LinkProblem}. */
    void fix(String code, Bridge.Reply r);
    /** Answers ok when the radio takes data. asked: by the user, just now. */
    void connect(String id, boolean asked, Bridge.Reply r);
    /** Connects whenever the radio is there, without a window and without a time limit. */
    void await(String id);
    void write(byte[] frame, Bridge.Reply r);
    /** Closed by us: nobody is told. */
    void close();
    void visible(boolean now);
}
