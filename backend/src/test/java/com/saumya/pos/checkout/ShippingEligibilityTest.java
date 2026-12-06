package com.saumya.pos.checkout;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;

class ShippingEligibilityTest {
    private final ShippingEligibility policy = new ShippingEligibility("vendor-a=411001,sw1a 1aa;vendor-b=411002");

    @Test
    void isolatesVendorRulesAndNormalizesPostalCodes() {
        assertThatCode(() -> policy.requireEligible("vendor-a", "18 High Street\nsw1a-1aa"))
            .doesNotThrowAnyException();
        assertThatThrownBy(() -> policy.requireEligible("vendor-b", "18 Market Road\n411001"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                failure -> org.assertj.core.api.Assertions.assertThat(failure.getStatusCode()).isEqualTo(CONFLICT));
    }

    @Test
    void requiresAnAddressAndPostalLineOnlyForConfiguredVendors() {
        assertThatCode(() -> policy.requireEligible("vendor-c", null)).doesNotThrowAnyException();
        for (String address : new String[] {null, "411001", "18 Market Road\n411001!"}) {
            assertThatThrownBy(() -> policy.requireEligible("vendor-a", address))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                    failure -> org.assertj.core.api.Assertions.assertThat(failure.getStatusCode()).isEqualTo(BAD_REQUEST));
        }
    }

    @Test
    void refusesInvalidOrDuplicateConfiguration() {
        for (String value : new String[] {"vendor-a", "vendor-a=", "vendor-a=411001;vendor-a=411002"}) {
            assertThatThrownBy(() -> new ShippingEligibility(value)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
