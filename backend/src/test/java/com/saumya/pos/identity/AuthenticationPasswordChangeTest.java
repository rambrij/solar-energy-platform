package com.saumya.pos.identity;
import com.saumya.pos.identity.internal.*;
import com.saumya.pos.security.ActorSessionDetails;
import com.saumya.pos.security.VendorMembershipAccess;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
class AuthenticationPasswordChangeTest {
 @AfterEach void clearContext(){SecurityContextHolder.clearContext();}
 @Test void passwordChangeRequiresCurrentPasswordRevokesOldFamiliesAndIssuesReplacementSession(){
  String username="buyer@example.test";var clock=Clock.systemUTC();var encoder=new BCryptPasswordEncoder(4);
  var user=new GlobalUser(7,username,encoder.encode("CurrentPassword2026!"));
  var users=mock(GlobalUserRepository.class);when(users.lockedByUsername(username)).thenReturn(Optional.of(user));
  var customers=mock(CustomerRepository.class);when(customers.resolve(username)).thenReturn(Optional.of(7L));
  var memberships=mock(VendorMembershipAccess.class);when(memberships.resolve(username)).thenReturn(Optional.empty());when(memberships.hasMembership(username)).thenReturn(false);
  var grants=mock(PlatformGrantRepository.class);when(grants.permissions(username)).thenReturn(List.of());
  var sessions=mock(RefreshSessionRepository.class);
  when(sessions.activeForFamily(eq("family"),any())).thenReturn(Optional.of(new RefreshSession("old-hash",username,"family",Instant.now().plusSeconds(60),false,"CUSTOMER",null,null)));
  when(sessions.revokeByUsername(username)).thenReturn(2);when(sessions.saveAndFlush(any(RefreshSession.class))).thenAnswer(call->call.getArgument(0));
  var environment=new MockEnvironment();environment.setActiveProfiles("test");
  var service=new AuthenticationService(users,customers,null,sessions,memberships,encoder,new JwtService("",environment,clock),clock,grants,environment);
  var events=mock(IdentitySecurityEventRepository.class);when(events.saveAndFlush(any(IdentitySecurityEvent.class))).thenAnswer(call->call.getArgument(0));
  ReflectionTestUtils.setField(service,"securityEvents",events);
  var auth=UsernamePasswordAuthenticationToken.authenticated(username,null,List.of());auth.setDetails(new ActorSessionDetails("CUSTOMER",null,null,"family"));SecurityContextHolder.getContext().setAuthentication(auth);
  var replacement=service.changePassword(username,"CurrentPassword2026!","NewPassword2026!Secure");
  assertThat(replacement.refreshToken()).hasSize(43);assertThat(replacement.account().actorType()).isEqualTo(AuthenticationService.ActorType.CUSTOMER);
  assertThat(encoder.matches("NewPassword2026!Secure",user.password())).isTrue();verify(sessions).revokeByUsername(username);
  var captor=org.mockito.ArgumentCaptor.forClass(IdentitySecurityEvent.class);verify(events,atLeast(2)).saveAndFlush(captor.capture());
  assertThat(captor.getAllValues()).extracting(IdentitySecurityEvent::action).contains("SESSION_ISSUED","PASSWORD_CHANGED");
 }
 @Test void rejectsPasswordChangeWithoutCurrentCredentialBeforeSessionRevocation(){
  String username="buyer@example.test";var encoder=new BCryptPasswordEncoder(4);var user=new GlobalUser(7,username,encoder.encode("CurrentPassword2026!"));
  var users=mock(GlobalUserRepository.class);when(users.lockedByUsername(username)).thenReturn(Optional.of(user));
  var sessions=mock(RefreshSessionRepository.class);var environment=new MockEnvironment();environment.setActiveProfiles("test");
  var service=new AuthenticationService(users,mock(CustomerRepository.class),null,sessions,mock(VendorMembershipAccess.class),encoder,
    new JwtService("",environment,Clock.systemUTC()),Clock.systemUTC(),mock(PlatformGrantRepository.class),environment);
  var auth=UsernamePasswordAuthenticationToken.authenticated(username,null,List.of());auth.setDetails(new ActorSessionDetails("CUSTOMER",null,null,"family"));SecurityContextHolder.getContext().setAuthentication(auth);
  assertThatThrownBy(()->service.changePassword(username,"wrong-current-password","NewPassword2026!Secure")).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
  verifyNoInteractions(sessions);
 }
}
