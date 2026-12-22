package com.saumya.pos.identity;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/platform/identity-security-events")
public class IdentitySecurityAuditController {
 private final AuthenticationService service;
 public IdentitySecurityAuditController(AuthenticationService service){this.service=service;}
 @GetMapping @PreAuthorize("hasAuthority('PLATFORM_AUDIT_VIEW')")
 public AuthenticationService.IdentitySecurityEventPage search(@RequestParam(required=false) String username,
     @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size){
  return service.searchIdentitySecurityEvents(username,page,size);
 }
}
