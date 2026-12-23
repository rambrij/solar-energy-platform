package com.saumya.pos;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:identity-cookies;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}",
    "spring.datasource.password=${TEST_DB_PASSWORD:}",
    "checkout.cleanup-enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthenticationSessionCookieTest {
 @Autowired MockMvc mvc;
 @Autowired ObjectMapper json;
 @Autowired JdbcTemplate db;
 @Autowired PasswordEncoder encoder;

 // Keep this context separate from suites that install a fake CSRF repository.
 @Test void httpsSessionCookiesRequireRealCsrfTokensForRefreshAndLogout() throws Exception {
  String username="secure-cookie-test@example.com";
  String password="CookieTestPassword";
  long userId=989121;
  db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",userId,username,encoder.encode(password));
  db.update("INSERT INTO customer_profiles(id,user_id) VALUES(?,?)",userId,userId);
  try {
   String auth="/api/v1/auth";
   var csrfResponse=mvc.perform(get(auth+"/csrf").secure(true)).andExpect(status().isOk()).andReturn().getResponse();
   var csrfCookie=csrfResponse.getCookie("XSRF-TOKEN");
   assertThat(csrfCookie).isNotNull();
   String csrfToken=json.readTree(csrfResponse.getContentAsString()).path("token").asText();
   var login=mvc.perform(post(auth+"/login").secure(true).cookie(csrfCookie).header("X-XSRF-TOKEN",csrfToken)
       .contentType("application/json").content(json.writeValueAsString(Map.of("username",username,"password",password))))
       .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
       .andExpect(jsonPath("$.refreshToken").doesNotExist()).andReturn().getResponse();
   var refresh=login.getCookie("solar-refresh");
   assertThat(refresh).isNotNull();
   assertThat(refresh.isHttpOnly()).isTrue();
   assertThat(refresh.getSecure()).isTrue();
   assertThat(refresh.getPath()).isEqualTo(auth);
   assertThat(login.getHeaders("Set-Cookie")).anySatisfy(cookie -> assertThat(cookie).startsWith("solar-refresh=").contains("SameSite=Strict"));
   csrfResponse=mvc.perform(get(auth+"/csrf").secure(true)).andExpect(status().isOk()).andReturn().getResponse();
   csrfCookie=csrfResponse.getCookie("XSRF-TOKEN");
   csrfToken=json.readTree(csrfResponse.getContentAsString()).path("token").asText();
   mvc.perform(post(auth+"/refresh").secure(true).cookie(refresh,csrfCookie)).andExpect(status().isForbidden());
   mvc.perform(post(auth+"/refresh").secure(true).cookie(refresh,csrfCookie).header("X-XSRF-TOKEN","wrong"))
       .andExpect(status().isForbidden());
   var rotated=mvc.perform(post(auth+"/refresh").secure(true).cookie(refresh,csrfCookie).header("X-XSRF-TOKEN",csrfToken))
       .andExpect(status().isOk()).andExpect(jsonPath("$.refreshToken").doesNotExist()).andReturn().getResponse();
   var next=rotated.getCookie("solar-refresh");
   assertThat(next).isNotNull();
   assertThat(next.getValue()).isNotEqualTo(refresh.getValue());
   assertThat(next.getSecure()).isTrue();
   String access=json.readTree(rotated.getContentAsString()).path("accessToken").asText();
   mvc.perform(post(auth+"/logout").secure(true).cookie(next,csrfCookie)).andExpect(status().isForbidden());
   mvc.perform(get(auth+"/me").secure(true).header("Authorization","Bearer "+access)).andExpect(status().isOk());
   var logout=mvc.perform(post(auth+"/logout").secure(true).cookie(next,csrfCookie).header("X-XSRF-TOKEN",csrfToken))
       .andExpect(status().isOk()).andReturn().getResponse();
   var cleared=logout.getCookie("solar-refresh");
   assertThat(cleared).isNotNull();
   assertThat(cleared.getMaxAge()).isZero();
   assertThat(cleared.getSecure()).isTrue();
   assertThat(cleared.getPath()).isEqualTo(auth);
   mvc.perform(get(auth+"/me").secure(true).header("Authorization","Bearer "+access)).andExpect(status().isUnauthorized());
   mvc.perform(post(auth+"/refresh").secure(true).cookie(next,csrfCookie).header("X-XSRF-TOKEN",csrfToken))
       .andExpect(status().isUnauthorized());
  } finally {
   db.update("DELETE FROM identity_refresh_tokens WHERE username=?",username);
   db.update("DELETE FROM customer_profiles WHERE user_id=?",userId);
   db.update("DELETE FROM users WHERE id=?",userId);
  }
 }
}
