package org.telegram.ui.Components.voice;

/** Redesigned voice preview + "send as text". Always on; the old Settings › Design switch was removed. */
public final class NewVoice {
    public static final String KEY = "design_new_voice";

    private NewVoice() {}

    public static boolean isEnabled() {
        // Off: the recording preview keeps the plain field — a record circle, the timeline
        // and the bin. The split "islands", the AGSL rim light and its particles are the
        // most expensive thing this screen did, and the text panel behind them never
        // showed anything but a demo transcript (the →A tab is off).
        return false;
    }
}
