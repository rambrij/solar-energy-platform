package com.saumya.pos.notification;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static com.saumya.pos.notification.MessagingProvider.Channel.SMS;
import static com.saumya.pos.notification.MessagingProvider.Channel.WHATSAPP;
import static com.saumya.pos.notification.MessagingProvider.Outcome.SIMULATED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessagingConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(MessagingConfiguration.class);

    @Test
    void localRequiresAnExplicitFlag() {
        context.withInitializer(app -> app.getEnvironment().setActiveProfiles("local"))
            .run(app -> assertThat(app).doesNotHaveBean(MessagingProvider.class));
    }

    @Test
    void simulatesBothChannelsWithStableReferencesAndRedactsMessageDetails() {
        context.withInitializer(app -> app.getEnvironment().setActiveProfiles("test"))
            .withPropertyValues("messaging.mock-enabled=true")
            .run(app -> {
                assertThat(app).hasSingleBean(MessagingProvider.class);
                var provider = app.getBean(MessagingProvider.class);
                var sms = new MessagingProvider.Message(SMS, "+12025550101", "Private reminder", "event-1");
                var whatsapp = new MessagingProvider.Message(WHATSAPP, "+12025550101", "Private reminder", "event-1");

                var first = provider.send(sms);
                assertThat(first.outcome()).isEqualTo(SIMULATED);
                assertThat(first.reference()).startsWith("mock-message-");
                assertThat(provider.send(sms)).isEqualTo(first);
                assertThat(provider.send(whatsapp).reference()).isNotEqualTo(first.reference());
                assertThat(sms.toString()).doesNotContain(sms.recipient(), sms.body(), sms.idempotencyKey());
            });
    }

    @Test
    void refusesMockMessagingWithoutAnAllowedProfileOrAlongsideProduction() {
        for (String[] profiles : new String[][] { {}, {"staging"}, {"prod"}, {"local", "production"} }) {
            context.withInitializer(app -> app.getEnvironment().setActiveProfiles(profiles))
                .withPropertyValues("messaging.mock-enabled=true")
                .run(app -> assertThat(app).hasFailed()
                    .getFailure().hasRootCauseMessage("Mock messaging requires local or test profile and is forbidden in production"));
        }
    }

    @Test
    void rejectsAnInvalidRecipientAndBlankMessage() {
        assertThatThrownBy(() -> new MessagingProvider.Message(SMS, "555-0101", "Reminder", "event-1"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MessagingProvider.Message(WHATSAPP, "+12025550101", " ", "event-1"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
