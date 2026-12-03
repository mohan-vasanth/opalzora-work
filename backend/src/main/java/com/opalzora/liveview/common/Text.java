package com.opalzora.liveview.common;

/** Shared text hygiene for values admins type (captions, report lines, remarks). */
public final class Text {

    private Text() {}

    /** Removes control and invisible formatting characters and surrounding spaces. Null stays null. */
    public static String clean(String s) {
        return s == null ? null : s.replaceAll("[\\p{Cntrl}\\p{Cf}&&[^\\n]]", "").strip();
    }

    /** Like {@link #clean} but also removes line breaks (single-line fields). */
    public static String cleanLine(String s) {
        return s == null ? null : s.replaceAll("[\\p{Cntrl}\\p{Cf}]", "").strip();
    }
}
