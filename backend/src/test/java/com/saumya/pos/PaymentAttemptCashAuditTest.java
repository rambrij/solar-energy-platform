package com.saumya.pos;
import com.saumya.pos.checkout.internal.PaymentAttempt;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class PaymentAttemptCashAuditTest {
 @Test void cashTenderStoresAmountChangeCollectorAndCollectionTime(){
  var now=Instant.parse("2026-11-30T10:00:00Z");
  var tender=PaymentAttempt.cash(7,"order-1",new BigDecimal("125.00"),new BigDecimal("150.00"),"cash-key","request-hash","cashier.one",now);
  assertThat(tender.amount()).isEqualByComparingTo("125.00");
  assertThat(tender.cash()).isEqualByComparingTo("150.00");
  assertThat(tender.change()).isEqualByComparingTo("25.00");
  assertThat(tender.collectedBy()).isEqualTo("cashier.one");
  assertThat(tender.collectedAt()).isEqualTo(now);
  assertThat(tender.paymentMode()).isEqualTo("CASH");
  assertThat(tender.state()).isEqualTo("CONFIRMED");
 }
 @Test void cashTenderCannotBeRecordedBelowOrderTotal(){
  assertThatThrownBy(()->PaymentAttempt.cash(7,"order-1",new BigDecimal("125.00"),new BigDecimal("124.99"),"cash-key","request-hash","cashier.one",Instant.now())).isInstanceOf(IllegalArgumentException.class);
 }
}
