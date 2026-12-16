package org.linkigram.lite.transport;

/** One route for the whole TDLib process. Close all clients before changing it. */
public final class NativeRoute {
    private NativeRoute() { }

    private static native boolean changePort(int expected, int next);

    // A probe must have a loaded guard and no installed route. Invalid transitions
    // are rejected by the guard; this check cannot open a port.
    public static boolean isBlocked() {
        return changePort(0, 0);
    }
}
