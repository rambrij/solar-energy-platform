package com.saumya.pos;
import com.saumya.pos.shared.BillPricing;
import com.saumya.pos.shared.Pricing;
import com.saumya.pos.shared.PromotionPricing;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class BillPricingTest {
 private final BillPricing pricing=new BillPricing();
 private BillPricing.Input line(long id,String price,int quantity,String percent){return new BillPricing.Input(id,new BigDecimal(price),quantity,new BigDecimal("10"),new BigDecimal(percent));}
 @Test void lineThenBillDiscountRecalculatesTax(){var result=pricing.calculate(List.of(line(1,"100",2,"10")),new BigDecimal("10")).getFirst();assertThat(result.manualDiscount()).isEqualByComparingTo("38");assertThat(result.tax()).isEqualByComparingTo("16.20");assertThat(result.total()).isEqualByComparingTo("178.20");}
 @Test void tinyBillRemainderNeverMakesZeroValueLineNegative(){var result=pricing.calculate(List.of(line(3,"0",1,"0"),line(2,"0.01",1,"0"),line(1,"0.01",1,"0")),new BigDecimal("50"));assertThat(result).allSatisfy(l->assertThat(l.total()).isNotNegative());assertThat(result.stream().map(BillPricing.Line::manualDiscount).reduce(BigDecimal.ZERO,BigDecimal::add)).isEqualByComparingTo("0.01");assertThat(result.getFirst().product()).isEqualTo(1);}
 @Test void invalidPercentQuantityAndDuplicateProductAreRejected(){assertThatThrownBy(()->pricing.calculate(List.of(line(1,"100",1,"101")),BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);assertThatThrownBy(()->pricing.calculate(List.of(line(1,"100",0,"0")),BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);assertThatThrownBy(()->pricing.calculate(List.of(line(1,"100",1,"0"),line(1,"100",1,"0")),BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);}
 @Test void previewAndCheckoutAgreeAtPromotionAndTaxHalfCentBoundaries() {
  var price = new PromotionPricing().unitPrice(new BigDecimal("7.49"), new BigDecimal("50"));
  var rate = new BigDecimal("9.20");
  var preview = new Pricing().line(price, rate, 1);
  var checkout = pricing.calculate(List.of(new BillPricing.Input(1, price, 1, rate, BigDecimal.ZERO)),
      BigDecimal.ZERO).getFirst();
  assertThat(price).isEqualByComparingTo("3.75");
  assertThat(checkout.tax()).isEqualByComparingTo(preview.tax()).isEqualByComparingTo("0.35");
  assertThat(checkout.total()).isEqualByComparingTo(preview.total()).isEqualByComparingTo("4.10");
 }
}
