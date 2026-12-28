package de.ashberg.ipmidroid.kvm;

import java.io.IOException;

// Fehler mit übersetzbarer Meldung; arg = Detail (z. B. Statuscode) oder null
public final class KvmException extends IOException {
    public final Msg msg;
    public final String arg;

    KvmException(Msg msg) { this(msg, null); }

    KvmException(Msg msg, String arg) {
        super(arg == null ? msg.name() : msg + ": " + arg);
        this.msg = msg;
        this.arg = arg;
    }
}
