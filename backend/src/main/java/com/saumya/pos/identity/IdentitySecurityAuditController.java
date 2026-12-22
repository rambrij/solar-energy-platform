package com.saumya.pos.identity;

import com.saumya.pos.identity.internal.IdentitySecurityEvent;
import com.saumya.pos.identity.internal.IdentitySecurityEventRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1/platform/identity-security-events")
public class IdentitySecurityAuditController {
 private final IdentitySecurityEventRepository events;private final AuthorizationContext authorization;
 public IdentitySecurityAuditController(IdentitySecurityEventRepository events,AuthorizationContext authorization){this.events=events;this.authorization=authorization;}
 public record Event(long id,String actorUsername,String subjectUsername,String actorType,String action,int revokedRefreshTokenCount,
     Long tenantId,String resourceType,String resourceId,String outcome,String reason,Instant occurredAt){}
 public record EventPage(int page,int size,long totalElements,int totalPages,List<Event> items){}
 @GetMapping @PreAuthorize("hasAuthority('PLATFORM_AUDIT_VIEW')")
 public EventPage search(@RequestParam(required=false) String username,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size){
  var actor=authorization.current();
  if(!actor.isPlatformUser())throw new ResponseStatusException(FORBIDDEN,"Platform identity required");
  actor.requirePermission("PLATFORM_AUDIT_VIEW");
  String subject=username==null?null:username.strip().toLowerCase(java.util.Locale.ROOT);
  if(page<0||page>10000||size<1||size>100||(subject!=null&&!subject.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")))
   throw new ResponseStatusException(BAD_REQUEST,"Invalid identity-audit filter or pagination");
  var result=subject==null?events.findAllByOrderByOccurredAtDescIdDesc(PageRequest.of(page,size)):
   events.findBySubjectUsernameOrderByOccurredAtDescIdDesc(subject,PageRequest.of(page,size));
  return new EventPage(page,size,result.getTotalElements(),result.getTotalPages(),result.getContent().stream().map(IdentitySecurityAuditController::view).toList());
 }
 private static Event view(IdentitySecurityEvent e){return new Event(e.id(),e.actorUsername(),e.subjectUsername(),e.actorType(),e.action(),e.revokedRefreshTokenCount(),e.tenantId(),e.resourceType(),e.resourceId(),e.outcome(),e.reason(),e.occurredAt());}
}
