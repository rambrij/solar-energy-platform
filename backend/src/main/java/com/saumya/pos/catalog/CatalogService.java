package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.*;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.tenant.TenantLifecycleService;
import com.saumya.pos.security.AuthorizationContext;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service @Transactional(readOnly=true)
public class CatalogService {
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;
    @org.springframework.beans.factory.annotation.Autowired private AuthorizationContext authorization;
    private final TenantLifecycleService tenants;private final ProductRepository products;private final InventoryService stock;
    private final CategoryRepository categories;private final PromotionService promotions;
    @org.springframework.beans.factory.annotation.Autowired
    public CatalogService(TenantLifecycleService tenants,ProductRepository products,InventoryService stock,CategoryRepository categories,PromotionService promotions){
        this.tenants=tenants;this.products=products;this.stock=stock;this.categories=categories;this.promotions=promotions;
    }
    public CatalogService(TenantLifecycleService tenants,ProductRepository products,InventoryService stock){this(tenants,products,stock,null,null);}
    public record VendorInfo(long id,String slug,String name,boolean active){}
    List<String> publishedBrands(long tenant){return products.brands(tenant,true);}
    public record CategoryInfo(long id,String name,String slug,long products){}
    public record ProductInfo(long id,String sku,String barcode,String name,BigDecimal price,BigDecimal taxRate,boolean published,boolean inStock,BigDecimal listPrice,BigDecimal discountPercent,Long categoryId,String categoryName,String brand,String description){
        public ProductInfo(long id,String sku,String barcode,String name,BigDecimal price,BigDecimal taxRate,boolean published,boolean inStock){this(id,sku,barcode,name,price,taxRate,published,inStock,price,BigDecimal.ZERO,null,"Other",null,null);}
    }
    private VendorInfo info(TenantLifecycleService.TenantSummary t){return new VendorInfo(t.id(),t.slug(),t.name(),"ACTIVE".equals(t.lifecycleStatus()));}
    private ProductInfo info(long tenant,Product p){return info(tenant,p,false);}
    private ProductInfo info(long tenant,Product p,boolean locked){var quote=promotions.price(tenant,p.id(),p.price(),locked);var category=categories.forProduct(tenant,p.id());return new ProductInfo(p.id(),p.sku(),p.barcode(),p.name(),quote.price(),p.taxRate(),p.published(),stock.publicInStock(tenant,p.id()),p.price(),quote.percent(),category.map(CategoryRow::id).orElse(null),category.map(CategoryRow::name).orElse("Other"),p.brand(),p.description());}
    public List<CategoryInfo> categories(String slug){return publishedCategories(requireSelectedOnlineVendor(slug).id());}
    public List<CategoryInfo> publishedCategories(long tenant){return categories.published(tenant).stream().map(c->new CategoryInfo(c.id(),c.name(),c.slug(),c.products())).toList();}
    private ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"Catalogue resource unavailable");}
    public VendorInfo selectedOnlineVendor(){
        return tenants.selectedOnlineVendor().map(this::info)
            .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Public shopping seller unavailable"));
    }
    public VendorInfo activeVendor(String slug){return info(tenants.activeVendor(slug));}
    /** Public catalogue reads are restricted to the one active seller selected by the Platform Super Admin. */
    protected VendorInfo requireSelectedOnlineVendor(String slug){
        var selected=selectedOnlineVendor();
        var requested=info(tenants.activeVendor(slug));
        if(requested.id()!=selected.id()||!requested.slug().equals(selected.slug())||!allowsOnline(slug))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Catalogue resource unavailable");
        return requested;
    }
    public VendorInfo vendor(long tenant){return info(tenants.get(tenant));}
    public boolean allowsOnline(String slug){return tenants.allowsOnline(slug);}
    public long onlineBranch(long tenant){return tenants.onlineBranch(tenant);}
    public boolean onlineAvailableAtLeast(long tenant,long product,int quantity){var vendor=tenants.get(tenant);if(!"ACTIVE".equals(vendor.lifecycleStatus())||!allowsOnline(vendor.slug())||vendor.onlineBranchId()==null)return false;return stock.publicAvailableAtLeast(tenant,vendor.onlineBranchId(),product,quantity);}
    public boolean onlineInStock(long tenant,long product){return onlineAvailableAtLeast(tenant,product,1);}
    public List<ProductInfo> products(String slug){
        var vendor=selectedOnlineVendor();
        if(!vendor.slug().equals(slug)||!allowsOnline(slug))throw missing();
        long tenant=vendor.id();
        return products.findByTenantIdAndPublishedTrueOrderById(tenant).stream().map(p->info(tenant,p)).toList();
    }
    public ProductInfo product(long tenant,long id){return info(tenant,products.findByTenantIdAndId(tenant,id).orElseThrow(this::missing));}
    public ProductInfo published(long tenant,long id){var p=product(tenant,id);if(!p.published())throw missing();return p;}
    /** A vendor salesperson may snapshot an active tenant product into a quotation without requiring POS sale permission. */
    @Transactional public ProductInfo lockForQuotation(long tenant,long id){
        var actor=authorization.current();
        actor.requireVendorMembership();actor.requireTenant(tenant);actor.requirePermission("LEAD_UPDATE");
        var product=products.lockPublished(tenant,id).orElseThrow(this::missing);
        entityManager.refresh(product,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if(!product.published())throw missing();
        return info(tenant,product,true);
    }
    /** Published tenant products available to the authenticated lead/quotation workspace. */
    public List<ProductInfo> quotationCatalogue(){
        var actor=authorization.current();
        actor.requireVendorMembership();actor.requirePermission("LEAD_VIEW");
        return products.findByTenantIdAndPublishedTrueOrderById(actor.tenantId()).stream()
            .map(product->info(actor.tenantId(),product)).toList();
    }

    @Transactional public ProductInfo lockForSale(long tenant,long id){
        var actor=authorization.current();
        if(actor.isCustomer()){if(actor.isPlatformUser())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Customer identity required");}
        else{actor.requireVendorMembership();actor.requireTenant(tenant);actor.requireBranch(actor.branchId());actor.requirePermission("POS_SALE_CREATE");}
        var p=products.lockPublished(tenant,id).orElseThrow(this::missing);entityManager.refresh(p,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);if(!p.published())throw missing();return info(tenant,p,true);
    }
    /** Product snapshot lock for a separately authorized terminal-tender supervisor. */
    @Transactional public ProductInfo lockForSaleForPaymentReview(long tenant,long id){
        var actor=authorization.current();
        actor.requireVendorMembership();actor.requireTenant(tenant);actor.requireBranch(actor.branchId());
        actor.requirePermission("POS_TENDER_MANUAL_VERIFY");
        var product=products.lockPublished(tenant,id).orElseThrow(this::missing);
        entityManager.refresh(product,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if(!product.published())throw missing();
        return info(tenant,product,true);
    }
    public void requirePosStockLocation(long tenant,long branch){
        var actor=authorization.current();actor.requireVendorMembership();actor.requireTenant(tenant);actor.requireBranch(branch);
        stock.requirePosStockLocation(tenant,branch);
    }
    public void requirePosStockScope(long tenant,long branch){
        var actor=authorization.current();actor.requireVendorMembership();actor.requireTenant(tenant);actor.requireBranch(branch);actor.requirePermission("POS_VIEW");
        stock.requirePosStockScope(tenant,branch);
    }
    public List<Map<String,Object>> posProducts(long tenant,long branch){
        var actor=authorization.current();actor.requireVendorMembership();actor.requireTenant(tenant);actor.requireBranch(branch);actor.requirePermission("POS_VIEW");
        stock.requirePosStockScope(tenant,branch);
        return products.findByTenantIdAndPublishedTrueOrderById(tenant).stream().map(p->{Map<String,Object> row=new LinkedHashMap<>();row.put("id",p.id());row.put("sku",p.sku());row.put("barcode",p.barcode());row.put("name",p.name());row.put("brand",p.brand());var quoted=info(tenant,p);row.put("price",quoted.price());row.put("list_price",quoted.listPrice());row.put("discount_percent",quoted.discountPercent());row.put("category_id",quoted.categoryId());row.put("category_name",quoted.categoryName());row.put("tax_rate",p.taxRate());row.put("quantity",stock.atBranchForPos(tenant,branch,p.id()));return row;}).toList();}
}
