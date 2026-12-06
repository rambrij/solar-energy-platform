package com.saumya.pos.marketplace;
import com.saumya.pos.cart.CartService;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.identity.CustomerAccess;
import java.security.Principal;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
public class MarketplaceController {
    private final CartService service; private final CatalogService catalogue; private final CustomerAccess customers;
    public MarketplaceController(CartService service,CatalogService catalogue,CustomerAccess customers){this.service=service;this.catalogue=catalogue;this.customers=customers;}
    @GetMapping("/api/v1/marketplace/storefront") @PreAuthorize("permitAll()") Object storefront(){return catalogue.selectedOnlineVendor();}
    @GetMapping("/api/v1/marketplace/vendors/{slug}/products") @PreAuthorize("permitAll()") Object products(@PathVariable String slug){return catalogue.products(slug);}
    @GetMapping("/api/v1/marketplace/vendors/{slug}/categories") @PreAuthorize("permitAll()") Object categories(@PathVariable String slug){return catalogue.categories(slug);}
    @GetMapping("/api/v1/customer/csrf") @PreAuthorize("hasAuthority('CUSTOMER')")
    Object csrf(CsrfToken token){return Map.of("token",token.getToken());}
    @GetMapping("/api/v1/customer/cart") @PreAuthorize("hasAuthority('CUSTOMER')")
    Object cart(Principal p){return service.cart(customers.resolve(p.getName()));}
    @PostMapping("/api/v1/customer/cart/items") @PreAuthorize("hasAuthority('CUSTOMER')")
    Object put(Principal p,@Valid @RequestBody CartService.Item item){return service.put(customers.resolve(p.getName()),item);}
    @PostMapping("/api/v1/customer/cart/packages") @PreAuthorize("hasAuthority('CUSTOMER')")
    Object putPackage(Principal p,@Valid @RequestBody CartService.PackageItem item){return service.putPackage(customers.resolve(p.getName()),item);}
    @DeleteMapping("/api/v1/customer/cart/packages/{packageId}") @PreAuthorize("hasAuthority('CUSTOMER')")
    Object removePackage(Principal p,@PathVariable long packageId){return service.removePackage(customers.resolve(p.getName()),packageId);}
    @DeleteMapping("/api/v1/customer/cart/items/{productId}") @PreAuthorize("hasAuthority('CUSTOMER')")
    Object remove(Principal p,@PathVariable long productId){return service.remove(customers.resolve(p.getName()),productId);}
    @PostMapping("/api/v1/customer/cart/quote") @PreAuthorize("hasAuthority('CUSTOMER')")
    Object quote(Principal p){return service.quote(customers.resolve(p.getName()));}
    @GetMapping("/api/v1/customer/cart/history") @PreAuthorize("hasAuthority('CUSTOMER')")
    Object history(Principal p){return service.history(customers.resolve(p.getName()));}
    @PostMapping("/api/v1/customer/cart/restore") @PreAuthorize("hasAuthority('CUSTOMER')")
    Object restore(Principal p,@Valid @RequestBody CartService.Restore request){return service.restore(customers.resolve(p.getName()),request);}
}
