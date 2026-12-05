package com.saumya.pos.marketplace.internal;

import java.time.Instant;
import java.util.Optional;
import java.util.List;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MarketplaceEnquiryRepository extends JpaRepository<MarketplaceEnquiry,Long> {
    long countByTenantIdAndRequesterHashAndCreatedAtAfter(long tenantId,String requesterHash,Instant after);
    Page<MarketplaceEnquiry> findAllByTenantIdOrderByCreatedAtDescIdDesc(long tenantId,Pageable pageable);
    Page<MarketplaceEnquiry> findAllByTenantIdAndAssignedToOrderByCreatedAtDescIdDesc(
        long tenantId,String assignedTo,Pageable pageable);

    List<MarketplaceEnquiry> findTop100ByCustomerIdOrderByCreatedAtDescIdDesc(long customerId);
    Optional<MarketplaceEnquiry> findByCustomerIdAndId(long customerId,long id);

    interface CustomerSurvey {
        Long getId();
        Long getEnquiryId();
        Instant getScheduledAt();
        String getStatus();
        Instant getConfirmedAt();
        String getCustomerSummary();
        long getVersion();
    }

    @Query("""
        select s.id as id, e.id as enquiryId, s.scheduledAt as scheduledAt, s.status as status,
          s.customerConfirmedAt as confirmedAt, s.customerSummary as customerSummary, s.version as version
        from SiteSurvey s, MarketplaceEnquiry e
        where s.tenantId=e.tenantId and s.enquiryId=e.id
          and e.customerId=:customerId and e.id in :enquiryIds
        order by s.scheduledAt desc, s.id desc
        """)
    List<CustomerSurvey> findCustomerSurveys(@Param("customerId") long customerId,
        @Param("enquiryIds") List<Long> enquiryIds, Pageable pageable);

    interface CustomerStatusEvent {
        Long getEnquiryId();
        String getStatus();
        Instant getOccurredAt();
    }

    @Query("""
        select h.enquiryId as enquiryId, h.status as status, h.occurredAt as occurredAt
        from EnquiryStatusEvent h, MarketplaceEnquiry e
        where h.tenantId=e.tenantId and h.enquiryId=e.id
          and e.customerId=:customerId and e.id in :enquiryIds
        order by h.occurredAt, h.id
        """)
    List<CustomerStatusEvent> findCustomerStatusHistory(@Param("customerId") long customerId,
        @Param("enquiryIds") List<Long> enquiryIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from MarketplaceEnquiry e where e.tenantId=:tenantId and e.id=:id")
    Optional<MarketplaceEnquiry> findByTenantIdAndIdForUpdate(
        @Param("tenantId") long tenantId,@Param("id") long id);
}
