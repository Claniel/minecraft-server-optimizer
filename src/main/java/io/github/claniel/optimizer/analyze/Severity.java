package io.github.claniel.optimizer.analyze;

import java.util.Locale;

/** How urgent a finding is. */
public enum Severity {
    /** Causes lag, crashes or data loss now, or is very likely to. */
    CRITICAL,
    /** Measured or documented gain, little or no gameplay change. */
    RECOMMENDED,
    /** Worth a look: inside the suggested range already, or it changes gameplay. */
    OPTIONAL;

    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }
}
