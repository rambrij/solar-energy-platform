package com.saumya.pos.cart;

import com.saumya.pos.cart.internal.*;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.membership.TenantEntitlementPolicy;
import com.saumya.pos.shared.Pricing;
import java.math.BigDecimal;
import java.util.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service @Transactional
public class CartService {
 @org.springframework.beans.factory.annotation.Autowired private com.saumya.pos.security.AuthorizationContext authorization;
 @org.springframework.beans.factory.annotation.Autowired private TenantEntitlementPolicy entitlements;
 @org.springframework.beans.factory.annotation.Autowired private CartPackageItemRepository packageItems;
 @org.springframework.beans.factory.annotation.Autowired private com.saumya.pos.catalog.SolarPackageService solarPackages;
 private void requireFeature(long tenant,String feature,boolean write){
  if(entitlements==null)throw new ResponseStatusException(FORBIDDEN,"Tenant entitlement policy unavailable");
  entitlements.requireFeature(tenant,feature,write);
 }
 private void requireCustomer(long customerId){
  if(authorization==null)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED,"Customer authorization context unavailable");
  var context=authorization.current();
  if(!context.isCustomer())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"Customer identity required");
  if(customers.resolve(context.username())!=customerId)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"Cart unavailable");
 }

    private final CartRepository carts; private final CartItemRepository items;
    private final CustomerAccess customers; private final CatalogService catalogue; private final InventoryService stock; private final Pricing pricing;
    public CartService(CartRepository carts,CartItemRepository items,CustomerAccess customers,CatalogService catalogue,InventoryService stock,Pricing pricing){
        this.carts=carts;this.items=items;this.customers=customers;this.catalogue=catalogue;this.stock=stock;this.pricing=pricing;
    }
    public record Item(@Positive long productId,@Min(1) @Max(10000) int quantity) {}
    public record PackageItem(@Positive long packageId,@Min(1) @Max(10000) int quantity) {}
    public record PackagePurchaseLine(long packageId,int quantity,long packageVersion,String sku,String name,
        BigDecimal unitPrice,BigDecimal taxRate) {}
    public record Restore(@NotBlank @Size(max=36) String archivedCartId,@Size(max=36) String expectedCartId) {}
    public record CartLine(long productId,String name,int quantity,BigDecimal unitPrice,BigDecimal taxRate,BigDecimal tax,BigDecimal total,boolean available,BigDecimal listPrice,BigDecimal discount) {}
    public record PackageCartLine(long packageId,String sku,String name,String brand,String systemType,boolean batteryIncluded,
        int quantity,BigDecimal unitPrice,BigDecimal taxRate,BigDecimal tax,BigDecimal total,boolean available,
        long packageVersion,String warrantySummary,String technicalSpecifications,String description,
        com.saumya.pos.catalog.ProductImageService.ImagePreview image,List<com.saumya.pos.catalog.SolarPackageService.ItemView> components,
        boolean priceChanged) {}
    public record Cart(String id,String vendorSlug,String vendorName,List<CartLine> items,List<PackageCartLine> packages,
        BigDecimal total,boolean checkoutAvailable,String message) {
        public int itemCount(){return items.stream().mapToInt(CartLine::quantity).sum()+packages.stream().mapToInt(PackageCartLine::quantity).sum();}
    }
    private static final String PAYMENT_GATE="Preview does not reserve stock or collect payment. Reserve at checkout and check the selected vendor's payment options.";
    private ShoppingCart active(long customer){return carts.findByCustomerIdAndState(customer,"ACTIVE").orElse(null);}
    public Cart cart(long customer){requireCustomer(customer);customers.lock(customer);return view(active(customer));}
    private boolean eligible(ShoppingCart cart){return catalogue.allowsOnline(catalogue.vendor(cart.tenantId()).slug());}
    private Cart view(ShoppingCart cart){
        if(cart==null||!eligible(cart))return new Cart(null,null,null,List.of(),List.of(),BigDecimal.ZERO,false,PAYMENT_GATE);
        // Revalidate ownership at the helper boundary before using the persisted cart tenant.
        requireCustomer(cart.customerId());
        requireFeature(cart.tenantId(),"CATALOG",false);
        var vendor=catalogue.vendor(cart.tenantId());var lines=new ArrayList<CartLine>();BigDecimal total=BigDecimal.ZERO;
        for(var item:items.items(cart.tenantId(),cart.id())){
            var product=catalogue.product(cart.tenantId(),item.productId());boolean published=vendor.active()&&product.published();
            var amount=pricing.line(product.price(),product.taxRate(),item.quantity());
            lines.add(new CartLine(product.id(),published?product.name():"Product unavailable",item.quantity(),published?product.price():null,
                published?product.taxRate():null,published?amount.tax():null,published?amount.total():null,
                published&&catalogue.onlineAvailableAtLeast(cart.tenantId(),product.id(),item.quantity()),published?product.listPrice():null,published?product.listPrice().subtract(product.price()).multiply(BigDecimal.valueOf(item.quantity())):null));
            if(published)total=total.add(amount.total());
        }
        var packageLines=new ArrayList<PackageCartLine>();
        for(var stored:packageItems.items(cart.tenantId(),cart.id())){
            var current=solarPackages.publicPackage(vendor.slug(),stored.packageId(),stored.quantity());
            if(current==null){
                packageLines.add(new PackageCartLine(stored.packageId(),stored.packageSkuSnapshot(),"Solar package unavailable",
                    null,null,false,stored.quantity(),null,null,null,null,false,stored.packageVersionSnapshot(),
                    null,null,null,null,List.of(),false));
                continue;
            }
            var amount=pricing.line(current.packagePrice(),current.taxRate(),stored.quantity());
            boolean priceChanged=stored.packageVersionSnapshot()!=current.version()
                ||stored.packagePriceSnapshot().compareTo(current.packagePrice())!=0
                ||stored.taxRateSnapshot().compareTo(current.taxRate())!=0;
            packageLines.add(new PackageCartLine(current.id(),current.sku(),current.name(),current.brand(),current.systemType(),
                current.batteryIncluded(),stored.quantity(),current.packagePrice(),current.taxRate(),amount.tax(),amount.total(),
                current.inStock(),current.version(),current.warrantySummary(),current.technicalSpecifications(),current.description(),
                current.image(),current.items(),priceChanged));
            if(current.published())total=total.add(amount.total());
        }
        return new Cart(cart.id(),vendor.slug(),vendor.active()?vendor.name():"Vendor unavailable",lines,packageLines,total,false,PAYMENT_GATE);
    }
    public Cart put(long customer,Item request){requireCustomer(customer);
        customers.lock(customer);var vendor=catalogue.selectedOnlineVendor();
        requireFeature(vendor.id(),"CATALOG",false);requireFeature(vendor.id(),"ORDERS",true);catalogue.published(vendor.id(),request.productId());
        var current=active(customer);
        if(current!=null&&!eligible(current)){current.archive();carts.flush();current=null;}
        if(current!=null&&current.tenantId()!=vendor.id())throw new com.saumya.pos.shared.DomainProblem("CART_SELLER_CHANGED", "The public shopping seller changed. Reload the selected seller and try again.");
        if(current==null)current=carts.saveAndFlush(new ShoppingCart(UUID.randomUUID().toString(),vendor.id(),customer));
        var key=new CartItem.Key(vendor.id(),current.id(),request.productId());
        var item=items.findById(key).orElseGet(()->new CartItem(key,request.quantity()));item.quantity(request.quantity());items.saveAndFlush(item);
        return view(current);
    }
    public Cart putPackage(long customer,PackageItem request){requireCustomer(customer);
        if(packageItems==null||solarPackages==null)throw new ResponseStatusException(FORBIDDEN,"Solar package shopping is unavailable");
        customers.lock(customer);var vendor=catalogue.selectedOnlineVendor();
        requireFeature(vendor.id(),"CATALOG",false);requireFeature(vendor.id(),"ORDERS",true);
        var currentPackage=solarPackages.publicPackage(vendor.slug(),request.packageId(),request.quantity());
        if(currentPackage==null)throw new ResponseStatusException(NOT_FOUND,"Published solar package unavailable");
        var current=active(customer);
        if(current!=null&&!eligible(current)){current.archive();carts.flush();current=null;}
        if(current!=null&&current.tenantId()!=vendor.id())throw new com.saumya.pos.shared.DomainProblem("CART_SELLER_CHANGED","The public shopping seller changed. Reload the selected seller and try again.");
        if(current==null)current=carts.saveAndFlush(new ShoppingCart(UUID.randomUUID().toString(),vendor.id(),customer));
        var key=new CartPackageItem.Key(vendor.id(),current.id(),request.packageId());
        var item=packageItems.findById(key).orElseGet(()->new CartPackageItem(key,request.quantity(),currentPackage.version(),
            currentPackage.sku(),currentPackage.name(),currentPackage.packagePrice(),currentPackage.taxRate()));
        item.quantity(request.quantity());item.refreshSnapshot(currentPackage.version(),currentPackage.sku(),currentPackage.name(),
            currentPackage.packagePrice(),currentPackage.taxRate());
        packageItems.saveAndFlush(item);return view(current);
    }
    /**
     * Return only the persisted package selections for this authenticated customer's current cart.
     * The checkout module receives a public snapshot DTO and never reaches into cart persistence.
     */
    public List<PackagePurchaseLine> packageItemsForCheckout(long customer,String expectedCartId){
        requireCustomer(customer);
        customers.lock(customer);
        var current=active(customer);
        if(current==null||!Objects.equals(current.id(),expectedCartId))
            throw new ResponseStatusException(CONFLICT,"Cart changed or is empty; reload first");
        if(!eligible(current))
            throw new com.saumya.pos.shared.DomainProblem("CART_SELLER_CHANGED","The public shopping seller changed. Reload the selected seller and try again.");
        requireCustomer(current.customerId());
        return packageItems.items(current.tenantId(),current.id()).stream()
            .map(item->new PackagePurchaseLine(item.packageId(),item.quantity(),item.packageVersionSnapshot(),
                item.packageSkuSnapshot(),item.packageNameSnapshot(),item.packagePriceSnapshot(),item.taxRateSnapshot()))
            .toList();
    }
    public Cart removePackage(long customer,long packageId){requireCustomer(customer);
        customers.lock(customer);var current=active(customer);
        if(current!=null)requireFeature(current.tenantId(),"ORDERS",true);
        if(current!=null){packageItems.item(current.tenantId(),current.id(),packageId).ifPresent(packageItems::delete);packageItems.flush();
            if(items.items(current.tenantId(),current.id()).isEmpty()&&packageItems.items(current.tenantId(),current.id()).isEmpty()){
                current.archive();carts.flush();return view(null);
            }}
        return view(current);
    }
    public Cart remove(long customer,long product){requireCustomer(customer);
        customers.lock(customer);var current=active(customer);
        if(current!=null)requireFeature(current.tenantId(),"ORDERS",true);
        if(current!=null){items.item(current.tenantId(),current.id(),product).ifPresent(items::delete);items.flush();
            if(items.items(current.tenantId(),current.id()).isEmpty()&&packageItems.items(current.tenantId(),current.id()).isEmpty()){
                current.archive();carts.flush();return view(null);
            }}
        return view(current);
    }
    public Cart quote(long customer){requireCustomer(customer);
        customers.lock(customer);var current=active(customer);if(current!=null&&eligible(current))requireFeature(current.tenantId(),"ORDERS",false);
        Cart cart=view(current);
        if((cart.items().isEmpty()&&cart.packages().isEmpty())||cart.items().stream().anyMatch(item->!item.available())
                ||cart.packages().stream().anyMatch(item->!item.available()||item.priceChanged()))
            throw new ResponseStatusException(CONFLICT,"Cart is empty, unavailable, or contains a changed solar package. Review and update the affected package.");
        return cart;
    }
    /** Preserve carts edited or switched while the customer was completing a reserved order. */
    public void archivePurchased(long customer,long tenant,Map<Long,Integer> purchased){
        archivePurchased(customer,tenant,purchased,Map.of());
    }
    public void archivePurchased(long customer,long tenant,Map<Long,Integer> purchased,Map<Long,Integer> purchasedPackages){requireCustomer(customer);
        customers.lock(customer);var cart=active(customer);if(cart==null||cart.tenantId()!=tenant)return;
        var current=new LinkedHashMap<Long,Integer>();for(var item:items.items(tenant,cart.id()))current.put(item.productId(),item.quantity());
        var currentPackages=new LinkedHashMap<Long,Integer>();for(var item:packageItems.items(tenant,cart.id()))currentPackages.put(item.packageId(),item.quantity());
        if(current.equals(purchased)&&currentPackages.equals(purchasedPackages)){cart.archive();carts.flush();}
    }
    public List<Cart> history(long customer){requireCustomer(customer);
        customers.lock(customer);return carts.findTop20ByCustomerIdAndStateOrderByIdAsc(customer,"ARCHIVED").stream().filter(this::eligible).map(this::view).toList();
    }
    public Cart restore(long customer,Restore request){requireCustomer(customer);
        customers.lock(customer);var current=active(customer);
        if(current!=null&&!eligible(current)){current.archive();carts.flush();current=null;}
        if(!Objects.equals(current==null?null:current.id(),request.expectedCartId()))throw new ResponseStatusException(CONFLICT,"Active cart changed; reload before restoring");
        var archived=carts.findByIdAndCustomerIdAndState(request.archivedCartId(),customer,"ARCHIVED")
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Archived cart unavailable"));
        requireFeature(archived.tenantId(),"CATALOG",false);requireFeature(archived.tenantId(),"ORDERS",true);
        var vendor=catalogue.vendor(archived.tenantId());if(!vendor.active()||!catalogue.allowsOnline(vendor.slug()))throw new ResponseStatusException(CONFLICT,"Vendor unavailable");
        var stored=items.items(archived.tenantId(),archived.id());
        var storedPackages=packageItems.items(archived.tenantId(),archived.id());
        if(stored.isEmpty()&&storedPackages.isEmpty())throw new ResponseStatusException(CONFLICT,"Archived cart is empty");
        for(var item:stored)catalogue.published(archived.tenantId(),item.productId());
        for(var item:storedPackages){
            var pkg=solarPackages.publicPackage(vendor.slug(),item.packageId(),item.quantity());
            if(pkg==null)throw new ResponseStatusException(CONFLICT,"An archived solar package is no longer published");
            if(pkg.version()!=item.packageVersionSnapshot()||pkg.packagePrice().compareTo(item.packagePriceSnapshot())!=0
                    ||pkg.taxRate().compareTo(item.taxRateSnapshot())!=0)
                throw new ResponseStatusException(CONFLICT,"An archived solar package changed; review and add the current package instead");
        }
        // Release the unique active-customer slot first, within the same transaction.
        if(current!=null){current.archive();carts.flush();}
        archived.activate();carts.flush();return view(archived);
    }
}
