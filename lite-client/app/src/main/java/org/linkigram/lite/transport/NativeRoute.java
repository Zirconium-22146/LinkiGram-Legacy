package org.linkigram.lite.transport;

/** One route for the whole TDLib process. Close all clients before changing it. */
public final class NativeRoute {
    private NativeRoute() { }

    static native boolean changePort(int expected, int next);
    private static native boolean routesLinked();

    // A probe must have a loaded guard and no installed route. Invalid transitions
    // are rejected by the guard; this check cannot open a port.
    public static boolean isBlocked() {
        return routesLinked() && changePort(0, 0);
    }
}
