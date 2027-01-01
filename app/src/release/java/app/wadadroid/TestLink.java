// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

/** Only debug builds can use a radio made of software: see src/debug. */
final class TestLink {
    private TestLink() { }
    static Link of(Radio r) { return null; }
}
