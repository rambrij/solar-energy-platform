package com.saumya.pos.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration(proxyBeanMethods = false)
class MessagingConfiguration {
    @Bean
    @ConditionalOnProperty(name = "messaging.mock-enabled", havingValue = "true")
    MessagingProvider mockMessagingProvider(Environment environment) {
        if (!environment.acceptsProfiles(Profiles.of("(local | test) & !prod & !production"))) {
            throw new IllegalStateException("Mock messaging requires local or test profile and is forbidden in production");
        }
        return new MockMessagingProvider();
    }
}
