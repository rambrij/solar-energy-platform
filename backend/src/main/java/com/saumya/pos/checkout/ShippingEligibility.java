package com.saumya.pos.checkout;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;

@Component
class ShippingEligibility {
    private static final Pattern POSTAL_CODE = Pattern.compile("[A-Z0-9]{2,13}");
    private final Map<String, Set<String>> allowedCodes;

    ShippingEligibility(@Value("${checkout.shipping-postal-allowlists:}") String rules) {
        Map<String, Set<String>> parsed = new HashMap<>();
        if (!rules.isBlank()) {
            for (String rule : rules.split(";", -1)) {
                String[] parts = rule.strip().split("=", -1);
                if (parts.length != 2 || !parts[0].matches("[a-z0-9]+(?:-[a-z0-9]+)*")) {
                    throw new IllegalArgumentException("Shipping rules use vendor-slug=postal-code,postal-code");
                }
                Set<String> codes = new HashSet<>();
                Arrays.stream(parts[1].split(",", -1)).map(ShippingEligibility::normalize).forEach(code -> {
                    if (!POSTAL_CODE.matcher(code).matches()) {
                        throw new IllegalArgumentException("Shipping rules contain an invalid postal code");
                    }
                    codes.add(code);
                });
                if (parsed.putIfAbsent(parts[0], Set.copyOf(codes)) != null) {
                    throw new IllegalArgumentException("Shipping rules contain a duplicate vendor");
                }
            }
        }
        allowedCodes = Map.copyOf(parsed);
    }

    boolean appliesTo(String vendorSlug) {
        return allowedCodes.containsKey(vendorSlug);
    }

    void requireEligible(String vendorSlug, String deliveryAddress) {
        Set<String> codes = allowedCodes.get(vendorSlug);
        if (codes == null) return;
        String postalCode = deliveryAddress == null ? "" : deliveryAddress.lines().reduce((first, last) -> last)
            .map(ShippingEligibility::normalize).orElse("");
        if (deliveryAddress == null || deliveryAddress.lines().filter(line -> !line.isBlank()).limit(2).count() < 2
                || !POSTAL_CODE.matcher(postalCode).matches()) {
            throw new ResponseStatusException(BAD_REQUEST, "Enter the delivery postal code on the last address line");
        }
        if (!codes.contains(postalCode)) {
            throw new ResponseStatusException(CONFLICT, "This vendor does not ship to that postal code");
        }
    }

    private static String normalize(String value) {
        return value.strip().toUpperCase(Locale.ROOT).replaceAll("[ -]+", "");
    }
}
