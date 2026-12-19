package com.saumya.pos.shared;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Masks sensitive values in free text shown in POS diagnostics and audit records. */
public final class PosDiagnosticText {
    private static final String REDACTED = "[redacted]";
    private static final Pattern EMAIL = Pattern.compile(
        "(?iu)[\\p{L}\\p{N}._%+\\-]+@[\\p{L}\\p{N}.\\-]+\\.[\\p{L}]{2,}");
    private static final Pattern PHONE = Pattern.compile("(?<![\\p{L}\\p{N}])\\+?\\p{Nd}(?:[ .()\\-]*\\p{Nd}){9,14}(?![\\p{L}\\p{N}])");
    private static final Pattern TAX_ID = Pattern.compile(
        "(?i)\\b(?:[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][A-Z0-9][A-Z][A-Z0-9]|[A-Z]{5}[0-9]{4}[A-Z])\\b");
    private static final Pattern LABELED_ID = Pattern.compile(
        "(?i)(\\b(?:tax[ _-]*(?:id|identifier)|gstin|contact|mobile|phone|email)\\s*[:=]\\s*)[^\\s,;]+");

    private PosDiagnosticText() {}

    public static String mask(String text) {
        if (text == null) return null;
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        if (PaymentCredentialGuard.containsCredential(normalized)) return REDACTED;
        String masked = EMAIL.matcher(normalized).replaceAll(REDACTED);
        masked = PHONE.matcher(masked).replaceAll(REDACTED);
        masked = TAX_ID.matcher(masked).replaceAll(REDACTED);
        masked = LABELED_ID.matcher(masked).replaceAll("$1" + REDACTED);
        return normalized.equals(masked) ? text : masked;
    }
}
