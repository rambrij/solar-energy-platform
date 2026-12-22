package com.saumya.pos.identity.internal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
public interface IdentitySecurityEventRepository extends JpaRepository<IdentitySecurityEvent,Long>{
 Page<IdentitySecurityEvent> findBySubjectUsernameOrderByOccurredAtDescIdDesc(String subjectUsername,Pageable pageable);
 Page<IdentitySecurityEvent> findAllByOrderByOccurredAtDescIdDesc(Pageable pageable);
}
