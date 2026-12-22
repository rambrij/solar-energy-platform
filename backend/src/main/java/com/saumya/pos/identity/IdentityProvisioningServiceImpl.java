package com.saumya.pos.identity;

import com.saumya.pos.identity.internal.*;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.security.IdentityInvitationPort;
import org.springframework.beans.factory.annotation.Autowired;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service @Transactional
public class IdentityProvisioningServiceImpl implements IdentityProvisioningService {
    private final GlobalUserRepository users;private final IdentitySequenceRepository sequences;
    private final IdentityInvitationRepository invitations;private final PlatformGrantRepository platform;private final CustomerRepository customers;
    private final PasswordEncoder passwords;private final Clock clock;private final AuthorizationContext authorization;
    @Autowired(required=false) private IdentitySecurityEventRepository securityEvents;
    public IdentityProvisioningServiceImpl(GlobalUserRepository users,IdentitySequenceRepository sequences,
        IdentityInvitationRepository invitations,PlatformGrantRepository platform,CustomerRepository customers,
        PasswordEncoder passwords,Clock clock){this(users,sequences,invitations,platform,customers,passwords,clock,null);}
    @Autowired public IdentityProvisioningServiceImpl(GlobalUserRepository users,IdentitySequenceRepository sequences,
        IdentityInvitationRepository invitations,PlatformGrantRepository platform,CustomerRepository customers,
        PasswordEncoder passwords,Clock clock,AuthorizationContext authorization){
        this.users=users;this.sequences=sequences;this.invitations=invitations;this.platform=platform;
        this.customers=customers;this.passwords=passwords;this.clock=clock;this.authorization=authorization;
    }
    private AuthorizationContext.Context actor(){
        if(authorization==null)throw new ResponseStatusException(UNAUTHORIZED,"Identity provisioning authorization unavailable");
        return authorization.current();
    }
    @Override public void ensureVendorEligible(String requested){
        var context=actor();if(!context.isPlatformUser())throw new ResponseStatusException(FORBIDDEN,"Platform identity required");context.requirePermission("PLATFORM_TENANT_CREATE");
        validateVendorEligible(requested);
    }
    private void validateVendorEligible(String requested){
        String username=normalize(requested);
        // RC-01: a global Customer may also hold a Vendor membership. The two actors
        // remain isolated by the actor context selected at login and persisted per session.
        // Platform identities are different: they must never receive commercial membership.
        if(!platform.permissions(username).isEmpty())throw new ResponseStatusException(CONFLICT,"Platform identities cannot receive vendor membership; use a separate vendor identity");
    }
    @Override public Invitation issueInvitation(String requested){
        var context=actor();if(context.isPlatformUser())context.requirePermission("PLATFORM_TENANT_CREATE");else{context.requireVendorMembership();context.requirePermission("USER_CREATE");}
        String username=normalize(requested);validateVendorEligible(username);
        var existing=users.findByUsername(username);
        if(existing.isPresent()&&existing.get().enabled())return new com.saumya.pos.security.IdentityInvitationPort.Invitation(username,null,null,true);
        if(existing.isEmpty()){
            long id=sequences.locked().orElseThrow(()->new IllegalStateException("Identity sequence unavailable")).allocate();
            users.saveAndFlush(new GlobalUser(id,username,passwords.encode(UUID.randomUUID().toString()),false));
        }
        invitations.deleteByUsername(username);
        String token=randomToken();Instant now=clock.instant(),expires=now.plus(Duration.ofHours(48));
        invitations.saveAndFlush(new IdentityInvitation(hash(token),username,expires,now));
        return new com.saumya.pos.security.IdentityInvitationPort.Invitation(username,token,expires,false);
    }
    @Override public IdentityInvitationPort.InvitationStatus invitationStatus(String requested){
        String username=normalize(requested);
        var user=users.findByUsername(username).orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Employee identity unavailable"));
        if(user.enabled())return new IdentityInvitationPort.InvitationStatus("ACTIVE",null);
        var latest=invitations.findTopByUsernameOrderByCreatedAtDesc(username);
        if(latest.isEmpty())return new IdentityInvitationPort.InvitationStatus("NOT_SENT",null);
        var invitation=latest.get();
        if(invitation.consumedAt()!=null)return new IdentityInvitationPort.InvitationStatus("ACCEPTED",invitation.expiresAt());
        if(!invitation.expiresAt().isAfter(clock.instant()))return new IdentityInvitationPort.InvitationStatus("EXPIRED",invitation.expiresAt());
        return new IdentityInvitationPort.InvitationStatus("PENDING",invitation.expiresAt());
    }
    @Override public void acceptInvitation(String rawToken,String newPassword){
        if(rawToken==null||!rawToken.matches("[A-Za-z0-9_-]{43}")||newPassword==null||newPassword.length()<12||newPassword.getBytes(StandardCharsets.UTF_8).length>72)
            throw new ResponseStatusException(BAD_REQUEST,"Valid invitation token and a 12 to 72 byte password are required");
        var invitation=invitations.locked(hash(rawToken)).orElseThrow(()->new ResponseStatusException(GONE,"Invitation unavailable or expired"));
        if(!invitation.usableAt(clock.instant()))throw new ResponseStatusException(GONE,"Invitation unavailable or expired");
        var user=users.findByUsername(invitation.username()).orElseThrow(()->new ResponseStatusException(GONE,"Invitation unavailable"));
        if(user.enabled())throw new ResponseStatusException(CONFLICT,"Account has already been activated");
        user.activate(passwords.encode(newPassword));invitation.consume(clock.instant());
        if(securityEvents!=null)securityEvents.saveAndFlush(new IdentitySecurityEvent(null,user.username(),"SYSTEM","PASSWORD_INITIALIZED",0,null,"GLOBAL_IDENTITY",user.username(),"Vendor invitation accepted",clock.instant()));
    }
    private static String normalize(String value){String s=value==null?"":value.strip().toLowerCase(Locale.ROOT);if(s.length()>100||!s.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))throw new ResponseStatusException(BAD_REQUEST,"A valid Vendor Admin email is required");return s;}
    private static String randomToken(){byte[] b=new byte[32];new SecureRandom().nextBytes(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
}
