package com.mikrolink.app.net;

import android.content.Context;

import com.mikrolink.app.R;

/** Maps RouterOS errors to the Arabic messages in strings.xml. */
public final class ErrorText {
    private ErrorText() { }

    public static String of(Context c, RouterOsException e) {
        if (e instanceof RouterOsException.Auth) return c.getString(R.string.err_auth);
        if (e instanceof RouterOsException.Connection) {
            switch (((RouterOsException.Connection) e).kind) {
                case TIMEOUT: return c.getString(R.string.err_timeout);
                case REFUSED: return c.getString(R.string.err_refused);
                case UNKNOWN_HOST: return c.getString(R.string.err_unknown_host);
                case TLS: return c.getString(R.string.err_tls);
                default: break;
            }
        }
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (msg.length() > 80) msg = msg.substring(0, 80);
        return c.getString(R.string.err_generic, msg);
    }
}
