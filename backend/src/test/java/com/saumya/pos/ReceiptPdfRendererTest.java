package com.saumya.pos;
import com.saumya.pos.documents.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
class ReceiptPdfRendererTest {
 private ReceiptPdfData data(List<ReceiptPdfData.Line> lines){return new ReceiptPdfData("order-1",1,9,"Saved seller","Saved outlet","2026-11-13T12:00:00Z",new BigDecimal("99"),new BigDecimal("100"),BigDecimal.ONE,lines,List.of("INV-1-9"),"CASH",null,List.of(),null);}
 private ReceiptPdfData.Line line(String name){return new ReceiptPdfData.Line(name,1,new BigDecimal("90"),BigDecimal.TEN,new BigDecimal("9"),BigDecimal.TEN,new BigDecimal("99"));}
 @Test void printsSavedTerminalMethodAndReferenceWithoutCallingItCashOrMock()throws Exception{var receipt=new ReceiptPdfData("order-1",1,9,"Saved seller","Saved outlet","2026-11-14T00:00:00Z",new BigDecimal("99"),BigDecimal.ZERO,BigDecimal.ZERO,List.of(line("Solar panel")),List.of(),"CARD","terminal-result-123",List.of(),null);String saved=text(new ReceiptPdfRenderer().render(receipt,"copy-reference",Instant.EPOCH));assertThat(saved).contains("Tender: CARD","Terminal payment reference: terminal-result-123").doesNotContain("Tender: Cash","TEST PAYMENT");}
 @Test void splitCopyPrintsConfirmedCashAndTerminalEvidence()throws Exception{var receipt=new ReceiptPdfData("order-1",1,9,"Seller","Outlet","2026-11-14",new BigDecimal("99"),new BigDecimal("50"),BigDecimal.ONE,List.of(line("Panel")),List.of(),"SPLIT",null,List.of(new com.saumya.pos.checkout.PaymentCheckoutService.ReceiptTender("CASH",new BigDecimal("49"),new BigDecimal("50"),BigDecimal.ONE,"cash-1"),new com.saumya.pos.checkout.PaymentCheckoutService.ReceiptTender("CARD",new BigDecimal("50"),BigDecimal.ZERO,BigDecimal.ZERO,"terminal-2")),null);assertThat(text(new ReceiptPdfRenderer().render(receipt,"copy",Instant.EPOCH))).contains("CASH: 49.00","received 50.00, change 1.00","CARD: 50.00 - reference terminal-2").doesNotContain("TEST PAYMENT");}
 @Test void mockExchangeCopyShowsReturnCreditAndSignedAdjustmentWithoutCashPayment()throws Exception{
  var receipt=new ReceiptPdfData("replacement",1,9,"Seller","Outlet","2026-12-11",new BigDecimal("66"),
      BigDecimal.ZERO,BigDecimal.ZERO,List.of(line("Replacement panel")),List.of(),"EXCHANGE",null,List.of(),null,
      new ReceiptPdfData.Exchange("return-1",new BigDecimal("110"),new BigDecimal("-44")));
  assertThat(text(new ReceiptPdfRenderer().render(receipt,"copy",Instant.EPOCH)))
      .contains("MOCK EXCHANGE - no funds moved","Original return: return-1","Return credit: 110.00","Mock refund: 44.00")
      .doesNotContain("Total paid:","Cash received:");
 }
 @Test void buyerSnapshotIsPrintedWithTheSaleFacts()throws Exception{var buyer=new com.saumya.pos.checkout.BuyerDetailsPolicy.Input("Buyer name","Contact","TAX-123","Buyer street");var receipt=new ReceiptPdfData("order-1",1,9,"Seller","Outlet","2026-11-14",new BigDecimal("99"),new BigDecimal("100"),BigDecimal.ONE,List.of(line("Panel")),List.of(),"CASH",null,List.of(),buyer);assertThat(text(new ReceiptPdfRenderer().render(receipt,"copy",Instant.EPOCH))).contains("Buyer: Buyer name","Contact: Contact","Tax ID: TAX-123","Address: Buyer street");}
 @Test void includesTheSavedProductDescriptionInThePosCopy()throws Exception{
  var item = new ReceiptPdfData.Line("Solar panel",1,new BigDecimal("90"),BigDecimal.TEN,new BigDecimal("9"),
      BigDecimal.TEN,new BigDecimal("99"),"Black frame");
  assertThat(text(new ReceiptPdfRenderer().render(data(List.of(item)),"description",Instant.EPOCH)))
      .contains("Solar panel","Black frame","99.00");
 }
 private String text(byte[] bytes) throws Exception {try(var reader=new PdfReader(bytes)){StringBuilder text=new StringBuilder();var parser=new PdfTextExtractor(reader);for(int page=1;page<=reader.getNumberOfPages();page++)text.append(parser.getTextFromPage(page));return text.toString();}}
 @Test void embedsSavedFactsAndCopyIdentityInAReadablePdf() throws Exception {byte[] bytes=new ReceiptPdfRenderer().render(data(List.of(line("Solar panel μ"))),"document-reference",Instant.parse("2026-11-14T00:00:00Z"));assertThat(new String(bytes,0,5,java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");assertThat(text(bytes)).contains("COPY - Receipt 1/9","Saved seller","Saved outlet","Solar panel μ","99.00","100.00","INV-1-9","document-reference");}
 @Test void paginatesLongReceiptsWithEveryLineAndCopyFooter() throws Exception {var lines=new ArrayList<ReceiptPdfData.Line>();for(int i=0;i<100;i++)lines.add(line(String.format("Solar item %03d ",i)+"long mounting structure and panel description ".repeat(3)));byte[] bytes=new ReceiptPdfRenderer().render(data(lines),"many-pages",Instant.EPOCH);try(var reader=new PdfReader(bytes)){assertThat(reader.getNumberOfPages()).isGreaterThan(1);var parser=new PdfTextExtractor(reader);for(int page=1;page<=reader.getNumberOfPages();page++)assertThat(parser.getTextFromPage(page)).contains("COPY | many-pages","Page "+page);}assertThat(text(bytes)).contains("Solar item 000","Solar item 099");java.nio.file.Files.write(java.nio.file.Path.of("target/receipt-pdf-review.pdf"),bytes);}
 @Test void rejectsUnsupportedGlyphsAndUnboundedReceiptsRatherThanDroppingFacts(){var renderer=new ReceiptPdfRenderer();assertThatThrownBy(()->renderer.render(data(List.of(line("Solar 😀"))),"ref",Instant.EPOCH)).isInstanceOf(ResponseStatusException.class);assertThatThrownBy(()->renderer.render(data(List.of()),"ref",Instant.EPOCH)).isInstanceOf(ResponseStatusException.class);}
}
