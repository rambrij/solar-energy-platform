package com.saumya.pos.notification;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

final class MockMessagingProvider implements MessagingProvider {
    @Override
    public Result send(Message message) {
        Objects.requireNonNull(message, "message");
        String key = message.channel().name() + ":" + message.idempotencyKey();
        String reference = "mock-message-" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        return new Result(Outcome.SIMULATED, reference);
    }
}
