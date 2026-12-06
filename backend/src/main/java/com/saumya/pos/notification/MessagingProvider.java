package com.saumya.pos.notification;

/** Provider boundary for SMS and WhatsApp. A simulated result is never a delivery receipt. */
public interface MessagingProvider {
    enum Channel { SMS, WHATSAPP }
    enum Outcome { SIMULATED }

    record Message(Channel channel, String recipient, String body, String idempotencyKey) {
        public Message {
            if (channel == null || recipient == null || !recipient.matches("\\+[1-9][0-9]{1,14}")
                    || body == null || body.isBlank() || idempotencyKey == null || idempotencyKey.isBlank()) {
                throw new IllegalArgumentException("A channel, E.164 recipient, message and idempotency key are required");
            }
        }

        @Override public String toString() {
            return "Message[channel=" + channel + "]";
        }
    }

    record Result(Outcome outcome, String reference) {}

    Result send(Message message);
}
