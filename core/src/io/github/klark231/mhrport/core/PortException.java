package io.github.klark231.mhrport.core;

/** A failure the app can explain: a message key (see i18n/en.py, "err_*") and its arguments. */
public final class PortException extends RuntimeException {
    public final String key;
    public final Object[] args;

    public PortException(String key, Object... args) {
        super(key + (args.length > 0 ? " " + java.util.Arrays.toString(args) : ""));
        this.key = key;
        this.args = args;
    }
}
