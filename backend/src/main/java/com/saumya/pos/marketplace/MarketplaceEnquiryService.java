package com.saumya.pos.marketplace;

import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.catalog.SolarPackageService;
import com.saumya.pos.customer.VendorCustomerService;
import com.saumya.pos.customer.VendorAccessAuditService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.marketplace.internal.MarketplaceEnquiry;
import com.saumya.pos.marketplace.internal.MarketplaceEnquiryRepository;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Objects;
import java.util.Set;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class MarketplaceEnquiryService {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher noticeEvents;
    @org.springframework.beans.factory.annotation.Autowired
    private com.saumya.pos.marketplace.internal.EnquiryStatusEventRepository statusEvents;
    @org.springframework.beans.factory.annotation.Autowired
    private com.saumya.pos.marketplace.internal.SiteSurveyRepository siteSurveys;
    @org.springframework.beans.factory.annotation.Autowired
    private SolarPackageService solarPackages;
    private static final int MAX_REQUESTS_PER_WINDOW=5;
    private static final Duration RATE_WINDOW=Duration.ofMinutes(10);
    private final CatalogService catalogue;
    private final MarketplaceEnquiryRepository enquiries;
    private final CustomerAccess customers;
    private final VendorCustomerService relationships;
    private final AuthorizationContext authorization;
    private final VendorAccessAuditService audit;
    private final TenantLifecycleService tenants;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final RedisEnquiryRateLimiter redisRateLimiter;

    @org.springframework.beans.factory.annotation.Autowired
    public MarketplaceEnquiryService(CatalogService catalogue,MarketplaceEnquiryRepository enquiries,
            CustomerAccess customers,VendorCustomerService relationships,AuthorizationContext authorization,
            VendorAccessAuditService audit,TenantLifecycleService tenants,JdbcTemplate jdbc,Clock clock,
            RedisEnquiryRateLimiter redisRateLimiter) {
        this.catalogue=catalogue;this.enquiries=enquiries;this.customers=customers;this.relationships=relationships;
        this.authorization=authorization;this.audit=audit;this.tenants=tenants;this.jdbc=jdbc;this.clock=clock;
        this.redisRateLimiter=redisRateLimiter;
    }

    /** Compatibility constructor for isolated service tests; production uses the injected Redis limiter. */
    public MarketplaceEnquiryService(CatalogService catalogue,MarketplaceEnquiryRepository enquiries,
            CustomerAccess customers,VendorCustomerService relationships,AuthorizationContext authorization,
            VendorAccessAuditService audit,TenantLifecycleService tenants,JdbcTemplate jdbc,Clock clock) {
        this(catalogue,enquiries,customers,relationships,authorization,audit,tenants,jdbc,clock,null);
    }

    public enum RequestType {
        QUOTATION("Get a Quotation"), SITE_SURVEY("Request a Site Survey"), GENERAL_ENQUIRY("General Enquiry");
        private final String label;
        RequestType(String label){this.label=label;}
        public String label(){return label;}
    }

    public record Submission(String contactName,String contactEmail,String contactPhone,String message,
                             Long productId,boolean consent,boolean linkToAccount,Long packageId,RequestType requestType) {
        public Submission(String name,String email,String phone,String message,Long productId,boolean consent,boolean link) {
            this(name,email,phone,message,productId,consent,link,null,null);
        }
    }
    public record Receipt(Long id,Instant createdAt,String status) {}
    public record Lead(Long id,Long productId,String productName,String contactName,String contactEmail,String contactPhone,String message,Instant createdAt,String status,String assignedTo,Instant updatedAt,String updatedBy,long version) {}
    public record LeadChange(String status,String employeeUsername,long expectedVersion,String reason) {}

    @Transactional
    public Receipt submit(String slug,Submission request,String remoteAddress,String username) {
        if(request==null||!request.consent())
            throw new ResponseStatusException(BAD_REQUEST,"Explicit consent to share enquiry details with this vendor is required");
        String name=required(request.contactName(),120,"Contact name");
        String email=required(request.contactEmail(),254,"Email").toLowerCase(Locale.ROOT);
        if(!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))
            throw new ResponseStatusException(BAD_REQUEST,"A valid email address is required");
        String phone=optional(request.contactPhone(),30);
        if(request.productId()!=null&&request.packageId()!=null)
            throw new ResponseStatusException(BAD_REQUEST,"Choose one product or solar package");
        boolean contextual=request.requestType()!=null||request.packageId()!=null;
        String message=required(request.message(),contextual?1500:2000,"Enquiry message");
        var vendor=catalogue.activeVendor(slug);
        String requesterHash=hashAddress(remoteAddress);
        if(!tenants.lockActive(vendor.id())) throw new ResponseStatusException(NOT_FOUND,"Vendor unavailable");
        Instant now=clock.instant();
        if(redisRateLimiter!=null&&redisRateLimiter.enabled()) {
            if(!redisRateLimiter.tryAcquire(vendor.id(),requesterHash,now))
                throw new ResponseStatusException(TOO_MANY_REQUESTS,"Too many enquiries from this connection. Please try again later");
        } else {
            // Database fallback keeps isolated H2/MySQL tests and deployments without Redis functional.
            long recent=enquiries.countByTenantIdAndRequesterHashAndCreatedAtAfter(vendor.id(),requesterHash,now.minus(RATE_WINDOW));
            if(recent>=MAX_REQUESTS_PER_WINDOW)
                throw new ResponseStatusException(TOO_MANY_REQUESTS,"Too many enquiries from this connection. Please try again later");
        }

        Long productId=null;
        String productName=null;
        String itemContext="";
        if(request.productId()!=null) {
            var product=catalogue.published(vendor.id(),request.productId());
            productId=product.id();
            productName=product.name();
            itemContext="Product: "+oneLine(product.name(),160)+" | SKU: "+oneLine(product.sku(),80)
                +" | "+oneLine(product.categoryName(),55)+" "+oneLine(product.brand(),45);
        } else if(request.packageId()!=null) {
            var solarPackage=solarPackages.publicPackage(slug,request.packageId(),1);
            productName=solarPackage.name();
            itemContext="Package: "+oneLine(solarPackage.name(),160)+" | SKU: "+oneLine(solarPackage.sku(),80)
                +" | "+solarPackage.systemCapacityKw()+" kW "+solarPackage.systemType()
                +" | "+oneLine(solarPackage.description(),100);
        }
        if(contextual) {
            var requestType=request.requestType()==null?RequestType.QUOTATION:request.requestType();
            String context="Request: "+requestType.label()+"\nVendor: "+oneLine(vendor.name(),160)
                +(itemContext.isBlank()?"":"\n"+itemContext);
            message=oneLinePrefix(context,498)+"\n\n"+message;
        }

        Long customerId=null;
        if(request.linkToAccount()) {
            if(username==null||username.isBlank())
                throw new ResponseStatusException(UNAUTHORIZED,"Sign in with your global customer account before linking this enquiry");
            if(!email.equals(username.strip().toLowerCase(Locale.ROOT)))
                throw new ResponseStatusException(BAD_REQUEST,"Linked enquiry email must match the signed-in customer account");
            customerId=customers.resolve(username);
            customers.lock(customerId);
            associateWithVerifiedConsent(vendor.id(),customerId,now);
        }

        var saved=enquiries.saveAndFlush(new MarketplaceEnquiry(vendor.id(),customerId,productId,productName,
            name,email,phone,message,now,requesterHash,now));
        CustomerRequestNotice.customer(noticeEvents,saved,vendor.name(),"NEW","We received your request.",
            "Wait for the vendor to contact you. Keep this request reference for follow-up.",null);
        CustomerRequestNotice.vendor(noticeEvents,saved,"NEW","A new request is ready for review.",
            "Open the enquiry, confirm the customer's needs and assign it when appropriate.");
        return new Receipt(saved.id(),saved.createdAt(),saved.status());
    }

    public record CustomerSurvey(long id,Instant scheduledAt,String status,Instant confirmedAt,String summary,long version) {}
    public record RequestStatus(String status,Instant occurredAt) {}
    public record CustomerRequest(long id,String vendorName,String productName,String message,String status,
        Instant createdAt,List<CustomerSurvey> surveys,List<RequestStatus> history) {}

    @Transactional(readOnly=true)
    public List<CustomerRequest> customerRequests(String username,Long request) {
        long customerId=customers.resolve(username);
        var requests=request==null?enquiries.findTop100ByCustomerIdOrderByCreatedAtDescIdDesc(customerId)
            :enquiries.findByCustomerIdAndId(customerId,request).stream().toList();
        if(requests.isEmpty())return List.of();
        var surveys=new java.util.HashMap<Long,List<CustomerSurvey>>();
        var requestIds=requests.stream().map(MarketplaceEnquiry::id).toList();
        for(var survey:enquiries.findCustomerSurveys(customerId,requestIds,PageRequest.of(0,100))){
            surveys.computeIfAbsent(survey.getEnquiryId(),id->new java.util.ArrayList<>())
                .add(new CustomerSurvey(survey.getId(),survey.getScheduledAt(),survey.getStatus(),survey.getConfirmedAt(),survey.getCustomerSummary(),survey.getVersion()));
        }
        var history=new java.util.HashMap<Long,List<RequestStatus>>();
        for(var row:requests)history.put(row.id(),new java.util.ArrayList<>(List.of(new RequestStatus("NEW",row.createdAt()))));
        for(var event:enquiries.findCustomerStatusHistory(customerId,requestIds)){
            history.get(event.getEnquiryId()).add(new RequestStatus(event.getStatus(),event.getOccurredAt()));
        }
        var vendorNames=new java.util.HashMap<Long,String>();
        return requests.stream().map(row->new CustomerRequest(row.id(),
            vendorNames.computeIfAbsent(row.tenantId(),id->tenants.get(id).name()),
            row.productNameSnapshot(),row.message(),row.status(),row.createdAt(),
            surveys.getOrDefault(row.id(),List.of()),history.get(row.id()))).toList();
    }

    @Transactional
    public void confirmSurvey(String username,long surveyId,long expectedVersion) {
        long customerId=customers.resolve(username);
        var survey=siteSurveys.lockCustomerSurvey(customerId,surveyId)
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Site survey unavailable"));
        if(!"SCHEDULED".equals(survey.status())||!survey.scheduledAt().isAfter(clock.instant())
            ||survey.version()!=expectedVersion)
            throw new ResponseStatusException(CONFLICT,"Survey appointment changed or is no longer available. Refresh your requests.");
        if(survey.customerConfirmedAt()==null) {
            survey.confirm(clock.instant());
            enquiries.findByCustomerIdAndId(customerId,survey.enquiryId())
                .filter(lead->lead.tenantId()==survey.tenantId()).ifPresent(lead->
                CustomerRequestNotice.vendor(noticeEvents,lead,"SCHEDULED","The customer confirmed the site survey.",
                    "Review the appointment in Site Surveys and prepare for the visit."));
        }
    }

    @Transactional
    public List<Lead> leads() {return leads(null);}

    @Transactional
    public List<Lead> leads(Long request) {
        var actor=authorization.current();
        actor.requireVendorMembership();
        actor.requirePermission("LEAD_VIEW");
        if(request!=null) {
            audit.recordLeadInboxRead();
            return enquiries.findByTenantIdAndIdForUpdate(actor.tenantId(),request).stream()
                .filter(lead->actor.hasPermission("LEAD_ASSIGN")||Objects.equals(lead.assignedTo(),actor.username()))
                .map(this::leadView).toList();
        }
        var rows=actor.hasPermission("LEAD_ASSIGN")
            ?enquiries.findAllByTenantIdOrderByCreatedAtDescIdDesc(actor.tenantId(),PageRequest.of(0,100))
            :enquiries.findAllByTenantIdAndAssignedToOrderByCreatedAtDescIdDesc(
                actor.tenantId(),actor.username(),PageRequest.of(0,100));
        audit.recordLeadInboxRead();
        return rows.getContent().stream().map(this::leadView).toList();
    }

    @Transactional
    public List<String> leadAssignees() {
        var actor=authorization.current();
        actor.requireVendorMembership();
        actor.requirePermission("LEAD_ASSIGN");
        var names=jdbc.queryForList("""
            SELECT DISTINCT e.username
            FROM employees e
            JOIN employee_role_assignments a
              ON a.tenant_id=e.tenant_id AND a.username=e.username AND a.active=TRUE
            JOIN vendor_roles r
              ON r.tenant_id=a.tenant_id AND r.id=a.role_id AND r.active=TRUE
            JOIN vendor_role_permissions p
              ON p.tenant_id=r.tenant_id AND p.role_id=r.id AND p.permission='LEAD_VIEW'
            WHERE e.tenant_id=? AND e.enabled=TRUE
            ORDER BY e.username
            """,String.class,actor.tenantId());
        audit.recordLeadAssigneesRead();
        return names;
    }

    @Transactional
    public Lead updateLeadStatus(long id,String requestedStatus,long expectedVersion,String requestedReason) {
        var actor=authorization.current();
        actor.requireVendorMembership();
        actor.requirePermission("LEAD_UPDATE");
        String reason=requiredReason(requestedReason);
        String status=requestedStatus==null?"":requestedStatus.strip().toUpperCase(Locale.ROOT);
        if(!List.of("NEW","CONTACTED","QUALIFIED","LOST").contains(status))
            throw new ResponseStatusException(BAD_REQUEST,"Unsupported lead status");
        var lead=enquiries.findByTenantIdAndIdForUpdate(actor.tenantId(),id)
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Lead unavailable"));
        if(!actor.hasPermission("LEAD_ASSIGN")&&!Objects.equals(lead.assignedTo(),actor.username()))
            throw new ResponseStatusException(NOT_FOUND,"Lead unavailable");
        checkLeadVersion(lead,expectedVersion);
        if(status.equals(lead.status()))return leadView(lead);
        boolean valid=switch(lead.status()) {
            case "NEW" -> Set.of("CONTACTED","LOST").contains(status);
            case "CONTACTED" -> Set.of("QUALIFIED","LOST").contains(status);
            case "QUALIFIED" -> "LOST".equals(status);
            default -> false;
        };
        if(!valid)throw new ResponseStatusException(CONFLICT,"Lead status transition is not allowed");
        lead.changeLeadStatus(status,actor.username(),clock.instant());
        var saved=enquiries.saveAndFlush(lead);
        audit.recordLeadMutation(saved.id(),saved.assignedTo(),"LEAD_STATUS_UPDATED",reason);
        if(statusEvents!=null)statusEvents.save(new com.saumya.pos.marketplace.internal.EnquiryStatusEvent(
            actor.tenantId(),saved.id(),status,saved.updatedAt()));
        CustomerRequestNotice.customer(noticeEvents,saved,catalogue.vendor(saved.tenantId()).name(),
            status,"The vendor updated your request.",switch(status) {
                case "LOST" -> "The vendor has closed follow-up. Contact the vendor with this reference if you still need help.";
                case "CONTACTED" -> "Check for the vendor's email or phone call and reply with any requested details.";
                default -> "Wait for the vendor's next update or contact them with this reference.";
            },null);
        return leadView(saved);
    }

    @Transactional
    public Lead assignLead(long id,String requestedEmployee,long expectedVersion,String requestedReason) {
        var actor=authorization.current();
        actor.requireVendorMembership();
        actor.requirePermission("LEAD_ASSIGN");
        String reason=requiredReason(requestedReason);
        String target=requestedEmployee==null||requestedEmployee.isBlank()
            ?null:requestedEmployee.strip().toLowerCase(Locale.ROOT);
        if(target!=null&&!isActiveLeadAssignee(actor.tenantId(),target))
            throw new ResponseStatusException(NOT_FOUND,"Active lead assignee unavailable");
        var lead=enquiries.findByTenantIdAndIdForUpdate(actor.tenantId(),id)
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Lead unavailable"));
        checkLeadVersion(lead,expectedVersion);
        if("LOST".equals(lead.status()))
            throw new ResponseStatusException(CONFLICT,"A lost lead cannot be reassigned");
        if(Objects.equals(lead.assignedTo(),target))return leadView(lead);
        lead.assignTo(target,actor.username(),clock.instant());
        var saved=enquiries.saveAndFlush(lead);
        audit.recordLeadMutation(saved.id(),target,target==null?"LEAD_UNASSIGNED":"LEAD_ASSIGNED",reason);
        if(target!=null)
            CustomerRequestNotice.vendor(noticeEvents,saved,saved.status(),"This request was assigned to you.",
                "Review the enquiry and contact the customer using the details in the vendor workspace.");
        return leadView(saved);
    }

    private boolean isActiveLeadAssignee(long tenant,String username) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT COUNT(*)>0
            FROM employees e
            JOIN employee_role_assignments a
              ON a.tenant_id=e.tenant_id AND a.username=e.username AND a.active=TRUE
            JOIN vendor_roles r
              ON r.tenant_id=a.tenant_id AND r.id=a.role_id AND r.active=TRUE
            JOIN vendor_role_permissions p
              ON p.tenant_id=r.tenant_id AND p.role_id=r.id AND p.permission='LEAD_VIEW'
            WHERE e.tenant_id=? AND e.username=? AND e.enabled=TRUE
            """,Boolean.class,tenant,username));
    }

    private static String oneLine(String value,int max) {
        return value==null?"":oneLinePrefix(value.replaceAll("[\\p{Cntrl}]+"," ").strip(),max);
    }

    private static String oneLinePrefix(String value,int max) {
        if(value.length()<=max)return value;
        return value.substring(0,Character.isHighSurrogate(value.charAt(max-1))?max-1:max);
    }

    private void checkLeadVersion(MarketplaceEnquiry lead,long expectedVersion) {
        if(expectedVersion<0||lead.version()!=expectedVersion)
            throw new ResponseStatusException(CONFLICT,"Lead changed; reload before saving");
    }

    private String requiredReason(String value) {
        String reason=value==null?"":value.strip();
        if(reason.isBlank()||reason.length()>500)
            throw new ResponseStatusException(BAD_REQUEST,"A reason (1-500 characters) is required");
        return reason;
    }

    private Lead leadView(MarketplaceEnquiry row){return new Lead(row.id(),row.productId(),row.productNameSnapshot(),row.contactName(),row.contactEmail(),row.contactPhone(),row.message(),row.createdAt(),row.status(),row.assignedTo(),row.updatedAt(),row.updatedBy(),row.version());}

    private void associateWithVerifiedConsent(long tenant,long customer,Instant consent) {
        var previous=SecurityContextHolder.getContext();
        var delegated=SecurityContextHolder.createEmptyContext();
        delegated.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            VendorCustomerService.APPROVAL_PRINCIPAL,null,
            List.of(new SimpleGrantedAuthority(VendorCustomerService.APPROVAL_AUTHORITY))));
        SecurityContextHolder.setContext(delegated);
        try { relationships.associate(tenant,customer,consent,VendorCustomerService.MARKETPLACE_ENQUIRY_CONSENT); }
        finally { SecurityContextHolder.setContext(previous); }
    }

    private String hashAddress(String address) {
        String value=address==null?"":address.strip();
        if(value.isBlank())throw new ResponseStatusException(BAD_REQUEST,"Enquiry origin could not be verified");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch(NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private String required(String value,int max,String label) {
        String normalized=value==null?"":value.strip();
        if(normalized.isBlank()||normalized.length()>max)
            throw new ResponseStatusException(BAD_REQUEST,label+" must contain 1 to "+max+" characters");
        return normalized;
    }

    private String optional(String value,int max) {
        String normalized=value==null?"":value.strip();
        if(normalized.length()>max||!normalized.matches("[+0-9() .-]*"))
            throw new ResponseStatusException(BAD_REQUEST,"Contact phone is invalid");
        return normalized.isBlank()?null:normalized;
    }
}
