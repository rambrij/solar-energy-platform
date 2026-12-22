package com.saumya.pos.identity;
import com.saumya.pos.identity.internal.IdentitySecurityEvent;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class IdentitySecurityEventTest {
 @Test void recordsGlobalPasswordAndSessionActionsWithoutCredentialMaterial(){
  var event=new IdentitySecurityEvent("admin@example.test","buyer@example.test","PLATFORM","PASSWORD_CHANGED",3,null,"GLOBAL_IDENTITY","buyer@example.test",null,Instant.parse("2026-12-23T00:00:00Z"));
  assertThat(event.actorUsername()).isEqualTo("admin@example.test");assertThat(event.subjectUsername()).isEqualTo("buyer@example.test");
  assertThat(event.action()).isEqualTo("PASSWORD_CHANGED");assertThat(event.revokedRefreshTokenCount()).isEqualTo(3);assertThat(event.outcome()).isEqualTo("SUCCESS");
 }
 @Test void systemInitiatedLifecycleEventsMayOmitAnInteractiveActor(){
  var event=new IdentitySecurityEvent(null,"buyer@example.test","SYSTEM","EMAIL_VERIFIED",0,null,"GLOBAL_IDENTITY","buyer@example.test",null,Instant.now());
  assertThat(event.actorUsername()).isNull();
 }
 @Test void rejectsUnknownActorsActionsAndNegativeRevocationCounts(){
  Instant now=Instant.now();
  assertThatThrownBy(()->new IdentitySecurityEvent(null,"buyer@example.test","CUSTOMER","LOGIN_SUCCEEDED",0,null,null,null,null,now)).isInstanceOf(IllegalArgumentException.class);
  assertThatThrownBy(()->new IdentitySecurityEvent("buyer@example.test","buyer@example.test","CUSTOMER","bad action",0,null,null,null,null,now)).isInstanceOf(IllegalArgumentException.class);
  assertThatThrownBy(()->new IdentitySecurityEvent("buyer@example.test","buyer@example.test","CUSTOMER","LOGOUT",-1,null,null,null,null,now)).isInstanceOf(IllegalArgumentException.class);
 }
}
