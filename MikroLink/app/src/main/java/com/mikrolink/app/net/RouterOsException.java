package com.mikrolink.app.net;

/** Base type for all RouterOS API errors. */
public class RouterOsException extends Exception {
    public RouterOsException(String message) { super(message); }
    public RouterOsException(String message, Throwable cause) { super(message, cause); }

    /** No connection / timeout / refused / unknown host. */
    public static class Connection extends RouterOsException {
        public final Kind kind;
        public enum Kind { TIMEOUT, REFUSED, UNKNOWN_HOST, TLS, OTHER }
        public Connection(Kind kind, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
        }
    }

    /** Wrong username or password. */
    public static class Auth extends RouterOsException {
        public Auth(String message) { super(message); }
    }

    /** Router answered with !trap for a command. */
    public static class Trap extends RouterOsException {
        public Trap(String message) { super(message); }
    }
}
