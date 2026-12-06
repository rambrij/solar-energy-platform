package com.saumya.pos;
import com.saumya.pos.catalog.ProductAdminService;
import com.saumya.pos.catalog.internal.*;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.data.domain.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.test.util.ReflectionTestUtils;
import com.saumya.pos.security.AuthorizationContext;
class ProductAdminServiceTest {
 @AfterEach void clearSecurityContext(){SecurityContextHolder.clearContext();}
 private void authenticate(String... permissions){var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("viewer","test",java.util.Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList()));SecurityContextHolder.setContext(context);}
 private void authorize(ProductAdminService service,String... permissions){
  var auth=mock(AuthorizationContext.class);
  when(auth.current()).thenReturn(new AuthorizationContext.Context("viewer", 7L, 9L, String.valueOf(7L) + ":" + ("viewer"), Set.of(permissions), false, false, true));
  ReflectionTestUtils.setField(service,"authorization",auth);
 }
 @Test void productViewRedactsPriceAndTaxUnlessPriceViewIsGranted(){
  var product=new Product(9,7);
  product.edit("SKU",null,"Panel",new BigDecimal("10.00"),new BigDecimal("18.00"),false);
  var products=mock(ProductRepository.class);
  when(products.findByTenantIdOrderByNameAscIdAsc(7,PageRequest.of(0,20))).thenReturn(new PageImpl<>(List.of(product)));
  var service=new ProductAdminService(products,null,mock(ProductCategoryRepository.class),null,null,Clock.systemUTC());
  authorize(service,"PRODUCT_VIEW","PRICE_VIEW");
  authenticate("PRODUCT_VIEW");
  var hidden=service.list(7,0,20).items().getFirst();
  assertThat(hidden.price()).isNull();
  assertThat(hidden.taxRate()).isNull();
  authenticate("PRODUCT_VIEW","PRICE_VIEW");
  var visible=service.list(7,0,20).items().getFirst();
  assertThat(visible.price()).isEqualByComparingTo("10.00");
  assertThat(visible.taxRate()).isEqualByComparingTo("18.00");
 }

 @Test void listingUsesBoundedPaginationAndOnlyTheRequestedTenant(){
  var product=new Product(9,7);product.edit("SKU",null,"Panel",BigDecimal.TEN,BigDecimal.ZERO,false);
  var products=mock(ProductRepository.class);
  var page=PageRequest.of(0,20);
  when(products.findByTenantIdOrderByNameAscIdAsc(7,page)).thenReturn(new PageImpl<>(List.of(product),page,1));
  when(products.brands(7,false)).thenReturn(List.of("Solar Works"));
  var assignments=(ProductCategoryRepository)java.lang.reflect.Proxy.newProxyInstance(ProductCategoryRepository.class.getClassLoader(),new Class<?>[]{ProductCategoryRepository.class},(proxy,method,args)->{assertThat(method.getName()).isEqualTo("findById");assertThat(args).containsExactly(new ProductCategory.Key(7,9));return java.util.Optional.empty();});
  var service=new ProductAdminService(products,null,assignments,null,null,Clock.systemUTC());authorize(service,"PRODUCT_VIEW");var result=service.list(7,0,20);
  assertThat(result.items().getFirst().name()).isEqualTo("Panel");
  assertThat(result.brands()).containsExactly("Solar Works");
  verify(products).findByTenantIdOrderByNameAscIdAsc(7,page);
  verify(products).brands(7,false);
  verifyNoMoreInteractions(products);
 }
 @Test void invalidPricesTaxAndPaginationCannotReachPersistence(){
  var service=new ProductAdminService(null,null,null,null,null,Clock.systemUTC());authorize(service,"PRODUCT_CREATE","PRODUCT_VIEW");
  assertThatThrownBy(()->service.create(7,"viewer",new ProductAdminService.Input("SKU",null,"Panel",new BigDecimal("-1"),BigDecimal.ZERO,false,null,0,"Approved"))).hasMessageContaining("Valid product");
  assertThatThrownBy(()->service.create(7,"viewer",new ProductAdminService.Input("SKU",null,"Panel",BigDecimal.ONE,new BigDecimal("100.01"),false,null,0,"Approved"))).hasMessageContaining("Valid product");
  assertThatThrownBy(()->service.list(7,0,101)).hasMessageContaining("pagination");
 }
}
