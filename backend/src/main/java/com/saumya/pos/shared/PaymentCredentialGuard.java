package com.saumya.pos.shared;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Detects credential-like values before terminal metadata is written or audited. */
public final class PaymentCredentialGuard {
    private static final Pattern CARD_NUMBER = Pattern.compile("\\p{Nd}(?:[\\p{Z}\\p{P}\\p{Cf}]*\\p{Nd}){12}");
    private static final Pattern CREDENTIAL_LABEL = Pattern.compile(
        "(?i)(?:^|[^a-z])(?:cvv2?|cvc2?|pin|pan|track[12]?|card[ ._-]*number|security[ ._-]*code|"
        + "api[ ._-]*key|access[ ._-]*token|client[ ._-]*secret|password)(?![a-z])"
        + "|(?:^|[^a-z])(?:sk|rk)[_-](?:live|test)[_-]"
        + "|%b[0-9]|;[0-9]+=");

    private PaymentCredentialGuard() {}

    public static boolean containsCredential(String value) {
        if (value == null) return false;
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC);
        return CARD_NUMBER.matcher(normalized).find() || CREDENTIAL_LABEL.matcher(normalized).find();
    }
}
