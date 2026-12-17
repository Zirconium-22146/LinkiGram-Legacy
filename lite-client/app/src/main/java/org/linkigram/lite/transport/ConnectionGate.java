package org.linkigram.lite.transport;

/**
 * Foundation fail-closed policy. No runtime-ready state exists until a real
 * transport implementation, TDLib proxy acknowledgement and parity tests land.
 * A listening port by itself must never unlock authorization.
 */
public final class ConnectionGate {
    public enum State { TRANSPORT_NOT_IMPLEMENTED }

    public State getState() {
        return State.TRANSPORT_NOT_IMPLEMENTED;
    }

    public boolean canAuthorize() {
        return false;
    }

    public void requireAuthorizationAllowed() {
        throw new IllegalStateException("Verified mandatory bypass is not implemented");
    }
}
