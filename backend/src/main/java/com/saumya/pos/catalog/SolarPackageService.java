package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.*;
import com.saumya.pos.security.AuthorizationContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class SolarPackageService {
    private static final Set<String> SYSTEM_TYPES=Set.of("ON_GRID","OFF_GRID","HYBRID");
    private static final Set<String> COMPONENT_ROLES=Set.of("PANEL","ON_GRID_INVERTER","OFF_GRID_PCU","HYBRID_INVERTER",
        "BATTERY","ACDB","DCDB","DC_CABLE","AC_CABLE","MC4_CONNECTOR","EARTHING_KIT",
        "LIGHTNING_ARRESTER","MOUNTING_STRUCTURE","INSTALLATION_ACCESSORY","ACCESSORY");
    private final SolarPackageRepository packages;
    private final SolarPackageItemRepository items;
    private final ProductRepository products;
    private final CatalogSequenceRepository sequences;
    private final CatalogChangeEventRepository events;
    private final AuthorizationContext authorization;
    private final CatalogService catalog;
    private final ProductImageService images;
    private final Clock clock;

    public SolarPackageService(SolarPackageRepository packages,SolarPackageItemRepository items,
            ProductRepository products,CatalogSequenceRepository sequences,CatalogChangeEventRepository events,
            AuthorizationContext authorization,CatalogService catalog,ProductImageService images,Clock clock) {
        this.packages=packages;this.items=items;this.products=products;this.sequences=sequences;
        this.events=events;this.authorization=authorization;this.catalog=catalog;this.images=images;this.clock=clock;
    }

    public record ItemInput(long productId,int quantity,String componentRole,BigDecimal ratedPowerWatts,
            BigDecimal maxPvArrayWatts,Integer batteryBusVoltageV,BigDecimal nominalCapacityWh,String datasheetUrl) {
        public ItemInput(long productId,int quantity,String componentRole) {
            this(productId,quantity,componentRole,null,null,null,null,null);
        }
        public ItemInput(long productId,int quantity){this(productId,quantity,"ACCESSORY",null,null,null,null,null);}
    }
    public record Input(String sku,String name,String brand,String systemType,boolean batteryIncluded,
            String warrantySummary,String technicalSpecifications,String description,BigDecimal systemCapacityKw,
            BigDecimal packagePrice,BigDecimal taxRate,boolean published,long expectedVersion,
            String reason,List<ItemInput> items,boolean legacyCompatibility) {
        public Input(String sku,String name,String brand,String systemType,boolean batteryIncluded,
                String warrantySummary,String technicalSpecifications,String description,BigDecimal systemCapacityKw,
                BigDecimal packagePrice,BigDecimal taxRate,boolean published,long expectedVersion,
                String reason,List<ItemInput> items) {
            this(sku,name,brand,systemType,batteryIncluded,warrantySummary,technicalSpecifications,description,
                systemCapacityKw,packagePrice,taxRate,published,expectedVersion,reason,items,false);
        }
        /** Backward-compatible constructor for the original vendor package API shape. */
        public Input(String sku,String name,String description,BigDecimal systemCapacityKw,BigDecimal packagePrice,
                BigDecimal taxRate,boolean published,long expectedVersion,String reason,List<ItemInput> items) {
            this(sku,name,"Unspecified","ON_GRID",false,
                "Warranty terms are model-specific; check the supplied manufacturer certificates.",
                "Legacy vendor package. Confirm the exact panel, inverter, battery and site-specific design before supply.",
                description,systemCapacityKw,packagePrice,taxRate,published,expectedVersion,reason,items,true);
        }
    }
    public record ItemView(long productId,String sku,String name,int quantity,String componentRole,
            BigDecimal unitPrice,BigDecimal taxRate,BigDecimal ratedPowerWatts,BigDecimal maxPvArrayWatts,
            Integer batteryBusVoltageV,BigDecimal nominalCapacityWh,String datasheetUrl) {
        public ItemView(long productId,String sku,String name,int quantity,String componentRole,
                BigDecimal unitPrice,BigDecimal taxRate) {
            this(productId,sku,name,quantity,componentRole,unitPrice,taxRate,null,null,null,null,null);
        }
    }
    public record View(long id,String sku,String name,String brand,String systemType,boolean batteryIncluded,
            String warrantySummary,String technicalSpecifications,String description,BigDecimal systemCapacityKw,
            BigDecimal packagePrice,BigDecimal taxRate,boolean published,boolean inStock,long version,
            ProductImageService.ImagePreview image,List<ItemView> items) {}
    public record Page(List<View> items,int page,int size,long totalElements,int totalPages) {}

    private AuthorizationContext.Context actor(String permission) {
        var context=authorization.current();context.requireVendorMembership();context.requirePermission(permission);return context;
    }
    private static String normalize(String value) {return value==null||value.isBlank()?null:value.strip();}

    private void validate(Input q) {
        if(q==null||q.sku()==null||q.sku().isBlank()||q.sku().strip().length()>80||
           q.name()==null||q.name().isBlank()||q.name().strip().length()>160||
           q.brand()==null||q.brand().isBlank()||q.brand().strip().length()>120||
           q.systemType()==null||!SYSTEM_TYPES.contains(q.systemType().strip().toUpperCase(Locale.ROOT))||
           q.batteryIncluded()==q.systemType().strip().equalsIgnoreCase("ON_GRID")||
           q.warrantySummary()==null||q.warrantySummary().isBlank()||q.warrantySummary().length()>1000||
           q.technicalSpecifications()==null||q.technicalSpecifications().isBlank()||q.technicalSpecifications().length()>4000||
           q.description()!=null&&q.description().length()>2000||
           q.systemCapacityKw()==null||q.systemCapacityKw().signum()<=0||q.systemCapacityKw().scale()>3||
           q.systemCapacityKw().precision()-q.systemCapacityKw().scale()>5||
           q.packagePrice()==null||q.packagePrice().signum()<0||q.packagePrice().scale()>2||
           q.packagePrice().precision()-q.packagePrice().scale()>17||
           q.taxRate()==null||q.taxRate().signum()<0||q.taxRate().compareTo(new BigDecimal("100"))>0||
           q.taxRate().scale()>2||q.expectedVersion()<0||q.reason()==null||q.reason().isBlank()||
           q.reason().strip().length()>250||q.items()==null||q.items().isEmpty()||q.items().size()>40)
            throw new ResponseStatusException(BAD_REQUEST,"Valid package brand, type, battery flag, warranty, specifications, price, tax, version, reason and 1-40 component products are required");
        Set<Long> ids=new HashSet<>();
        for(ItemInput item:q.items()) {
            if(item==null||item.productId()<1||item.quantity()<1||item.quantity()>10000||!ids.add(item.productId()))
                throw new ResponseStatusException(BAD_REQUEST,"Package component products must be unique with quantities from 1 to 10000");
            if(item.componentRole()==null||!COMPONENT_ROLES.contains(item.componentRole().strip().toUpperCase(Locale.ROOT)))
                throw new ResponseStatusException(BAD_REQUEST,"Choose a supported component role for each package product");
        }
    }
    private void validateCompatibility(Input q,List<SolarPackageItem> lines) {
        if(!q.published()||q.legacyCompatibility())return;
        try{SolarPackageRules.validate(q.systemCapacityKw(),q.systemType().strip().toUpperCase(Locale.ROOT),q.batteryIncluded(),lines);}
        catch(IllegalArgumentException invalid){throw new ResponseStatusException(BAD_REQUEST,invalid.getMessage());}
    }
    private boolean hasPriceView() {
        var auth=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth!=null&&auth.getAuthorities().stream().anyMatch(a->"PRICE_VIEW".equals(a.getAuthority()));
    }
    private boolean hasPriceUpdate() {
        var auth=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth!=null&&auth.getAuthorities().stream().anyMatch(a->"PRICE_UPDATE".equals(a.getAuthority()));
    }
    private List<SolarPackageItem> snapshotItems(long tenant,long packageId,Input q) {
        List<SolarPackageItem> result=new ArrayList<>();
        for(ItemInput line:q.items()) {
            var product=products.locked(tenant,line.productId()).orElseThrow(
                ()->new ResponseStatusException(NOT_FOUND,"A package component product is unavailable in this vendor catalogue"));
            if(q.published()&&!product.published())
                throw new ResponseStatusException(CONFLICT,"A published solar package can contain only published products");
            result.add(new SolarPackageItem(tenant,packageId,line.productId(),line.quantity(),
                line.componentRole().strip().toUpperCase(Locale.ROOT),product.sku(),product.name(),product.price(),product.taxRate(),
                line.ratedPowerWatts(),line.maxPvArrayWatts(),line.batteryBusVoltageV(),line.nominalCapacityWh(),
                normalize(line.datasheetUrl())));
        }
        validateCompatibility(q,result);
        return result;
    }
    private View view(SolarPackage p,List<SolarPackageItem> lines,boolean exposePrice,
            boolean inStock,ProductImageService.ImagePreview image) {
        return new View(p.id(),p.sku(),p.name(),p.brand(),p.systemType(),p.batteryIncluded(),
            p.warrantySummary(),p.technicalSpecifications(),p.description(),p.systemCapacityKw(),
            exposePrice?p.packagePrice():null,exposePrice?p.taxRate():null,p.published(),inStock,p.version(),image,
            lines.stream().map(i->new ItemView(i.id().productId(),i.productSkuSnapshot(),i.productNameSnapshot(),
                i.quantity(),i.componentRole(),exposePrice?i.unitPriceSnapshot():null,
                exposePrice?i.taxRateSnapshot():null,i.ratedPowerWatts(),i.maxPvArrayWatts(),
                i.batteryBusVoltageV(),i.nominalCapacityWh(),i.datasheetUrl())).toList());
    }
    private View vendorView(long tenant,SolarPackage p) {
        return view(p,items.findByIdTenantIdAndIdPackageIdOrderByIdProductId(tenant,p.id()),hasPriceView(),false,null);
    }
    private String snapshot(SolarPackage p,List<SolarPackageItem> lines) {return view(p,lines,true,false,null).toString();}

    @Transactional(readOnly=true)
    public Page list(int page,int size) {
        var context=actor("PRODUCT_VIEW");
        if(page<0||page>10000||size<1||size>100)throw new ResponseStatusException(BAD_REQUEST,"Bounded solar package pagination required");
        var result=packages.findByTenantIdOrderByNameAscIdAsc(context.tenantId(),PageRequest.of(page,size));
        return new Page(result.getContent().stream().map(p->vendorView(context.tenantId(),p)).toList(),
            page,size,result.getTotalElements(),result.getTotalPages());
    }

    @Transactional(readOnly=true)
    public List<View> publicList(String vendorSlug) {
        var vendor=catalog.requireSelectedOnlineVendor(vendorSlug);
        var rows=packages.findByTenantIdAndPublishedTrueOrderByNameAsc(vendor.id());
        if(rows.isEmpty())return List.of();
        Set<Long> currentlyPublishedProductIds=products.findByTenantIdAndPublishedTrueOrderById(vendor.id())
            .stream().map(Product::id).collect(java.util.stream.Collectors.toSet());
        Map<Long,List<SolarPackageItem>> linesByPackage=new LinkedHashMap<>();
        Set<Long> panelProductIds=new LinkedHashSet<>();
        for(var p:rows) {
            var lines=items.findByIdTenantIdAndIdPackageIdOrderByIdProductId(vendor.id(),p.id());
            linesByPackage.put(p.id(),lines);
            lines.stream().filter(i->"PANEL".equals(i.componentRole())).map(i->i.id().productId()).forEach(panelProductIds::add);
        }
        var covers=images.publishedCovers(vendor.id(),vendor.slug(),panelProductIds);
        Map<String,Boolean> stockCache=new HashMap<>();
        List<View> result=new ArrayList<>();
        for(var p:rows) {
            var lines=linesByPackage.get(p.id());
            if(lines.isEmpty()||lines.stream().anyMatch(i->!currentlyPublishedProductIds.contains(i.id().productId())))continue;
            boolean inStock=lines.stream().allMatch(i->stockCache.computeIfAbsent(
                i.id().productId()+":"+i.quantity(),
                ignored->catalog.onlineAvailableAtLeast(vendor.id(),i.id().productId(),i.quantity())));
            var panel=lines.stream().filter(i->"PANEL".equals(i.componentRole())).findFirst().orElse(null);
            var image=panel==null?null:covers.get(panel.id().productId());
            result.add(view(p,lines,true,inStock,image));
        }
        return List.copyOf(result);
    }

    /**
     * Resolve one package for the selected public seller and calculate availability for the
     * requested number of complete systems. Component compatibility remains governed by the
     * package validation performed when the vendor publishes/updates the package.
     */
    @Transactional(readOnly=true)
    public View publicPackage(String vendorSlug,long packageId,int requestedQuantity) {
        if(requestedQuantity<1||requestedQuantity>10000)
            throw new ResponseStatusException(BAD_REQUEST,"Solar package quantity must be from 1 to 10000");
        var vendor=catalog.requireSelectedOnlineVendor(vendorSlug);
        var entity=packages.findByTenantIdAndId(vendor.id(),packageId).orElse(null);
        return publicPackageProjection(vendor,entity,requestedQuantity,true);
    }

    /** Checkout locks the package row while checking its current components and availability. */
    @Transactional
    public View publicPackageForCheckout(String vendorSlug,long packageId,int requestedQuantity) {
        if(requestedQuantity<1||requestedQuantity>10000)
            throw new ResponseStatusException(BAD_REQUEST,"Solar package quantity must be from 1 to 10000");
        var vendor=catalog.requireSelectedOnlineVendor(vendorSlug);
        var entity=packages.locked(vendor.id(),packageId).orElse(null);
        return publicPackageProjection(vendor,entity,requestedQuantity,true);
    }

    /**
     * Recheck the locked package and its currently published component topology during payment.
     * Inventory is not checked here because the reservation already belongs to this order and
     * would correctly reduce unreserved availability.
     */
    @Transactional
    public View publicPackageForPaymentValidation(long orderTenantId,long packageId) {
        if(orderTenantId<=0||packageId<=0)
            throw new ResponseStatusException(BAD_REQUEST,"Valid original order tenant and solar package identifiers are required");
        // A paid/reserved order belongs to its original vendor even if the platform-selected
        // storefront changes later. This is intentionally not a public catalogue lookup.
        var vendor=catalog.vendor(orderTenantId);
        if(!vendor.active())return null;
        var entity=packages.locked(orderTenantId,packageId).orElse(null);
        return publicPackageProjection(vendor,entity,1,false);
    }

    private View publicPackageProjection(CatalogService.VendorInfo vendor,SolarPackage entity,int requestedQuantity,
            boolean checkAvailability) {
        if(entity==null||!entity.published())return null;
        var componentLines=items.findByIdTenantIdAndIdPackageIdOrderByIdProductId(vendor.id(),entity.id());
        if(componentLines.isEmpty())return null;
        Set<Long> publishedIds=products.findByTenantIdAndPublishedTrueOrderById(vendor.id()).stream()
            .map(Product::id).collect(java.util.stream.Collectors.toSet());
        if(componentLines.stream().anyMatch(line->!publishedIds.contains(line.id().productId())))return null;
        boolean available=true;
        if(checkAvailability)for(var line:componentLines) {
            final int required;
            try { required=Math.multiplyExact(line.quantity(),requestedQuantity); }
            catch(ArithmeticException overflow) {
                throw new ResponseStatusException(BAD_REQUEST,"Solar package quantity exceeds the supported component quantity");
            }
            if(!catalog.onlineAvailableAtLeast(vendor.id(),line.id().productId(),required))available=false;
        }
        var panel=componentLines.stream().filter(line->"PANEL".equals(line.componentRole())).findFirst().orElse(null);
        var cover=panel==null?null:images.publishedCovers(vendor.id(),vendor.slug(),Set.of(panel.id().productId()))
            .get(panel.id().productId());
        return view(entity,componentLines,true,available,cover);
    }

    @Transactional
    public View create(Input request) {
        var context=actor("PRODUCT_CREATE");validate(request);
        if(!hasPriceUpdate())throw new ResponseStatusException(FORBIDDEN,"PRICE_UPDATE permission is required to create a priced solar package");
        long id=sequences.locked("SOLAR_PACKAGE").orElseThrow(
            ()->new IllegalStateException("Solar package sequence is not initialized")).allocate();
        String sku=request.sku().strip();
        if(packages.existsByTenantIdAndSkuAndIdNot(context.tenantId(),sku,id))
            throw new com.saumya.pos.shared.DomainProblem("SOLAR_PACKAGE_SKU_CONFLICT","Solar package SKU is already used by this vendor");
        var lines=snapshotItems(context.tenantId(),id,request);
        var now=clock.instant();
        var entity=new SolarPackage(id,context.tenantId(),sku,request.name().strip(),request.brand().strip(),
            request.systemType().strip().toUpperCase(Locale.ROOT),request.batteryIncluded(),request.warrantySummary().strip(),
            request.technicalSpecifications().strip(),normalize(request.description()),request.systemCapacityKw(),
            request.packagePrice(),request.taxRate(),request.published(),now);
        packages.saveAndFlush(entity);items.saveAll(lines);items.flush();
        events.saveAndFlush(new CatalogChangeEvent(context.tenantId(),context.username(),
            "SOLAR_PACKAGE_CREATE",id,request.reason().strip(),"",snapshot(entity,lines),now));
        return vendorView(context.tenantId(),entity);
    }

    @Transactional
    public View update(long id,Input request) {
        var context=actor("PRODUCT_UPDATE");validate(request);
        var entity=packages.locked(context.tenantId(),id).orElseThrow(
            ()->new ResponseStatusException(NOT_FOUND,"Solar package unavailable"));
        if(entity.version()!=request.expectedVersion())
            throw new ResponseStatusException(CONFLICT,"Solar package changed; reload before saving");
        if(!hasPriceUpdate()&&(!entity.packagePrice().equals(request.packagePrice())||
                !entity.taxRate().equals(request.taxRate())))
            throw new ResponseStatusException(FORBIDDEN,"PRICE_UPDATE permission is required to change package pricing");
        String sku=request.sku().strip();
        if(packages.existsByTenantIdAndSkuAndIdNot(context.tenantId(),sku,id))
            throw new com.saumya.pos.shared.DomainProblem("SOLAR_PACKAGE_SKU_CONFLICT","Solar package SKU is already used by this vendor");
        var oldLines=items.findByIdTenantIdAndIdPackageIdOrderByIdProductId(context.tenantId(),id);
        String before=snapshot(entity,oldLines);
        var newLines=snapshotItems(context.tenantId(),id,request);
        entity.edit(sku,request.name().strip(),request.brand().strip(),request.systemType().strip().toUpperCase(Locale.ROOT),
            request.batteryIncluded(),request.warrantySummary().strip(),request.technicalSpecifications().strip(),
            normalize(request.description()),request.systemCapacityKw(),request.packagePrice(),request.taxRate(),
            request.published(),clock.instant());
        packages.saveAndFlush(entity);items.deleteForPackage(context.tenantId(),id);items.flush();
        items.saveAll(newLines);items.flush();
        events.saveAndFlush(new CatalogChangeEvent(context.tenantId(),context.username(),
            "SOLAR_PACKAGE_UPDATE",id,request.reason().strip(),before,snapshot(entity,newLines),clock.instant()));
        return vendorView(context.tenantId(),entity);
    }
}
