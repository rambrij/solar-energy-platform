package com.saumya.pos;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.saumya.pos.catalog.ObjectStoragePort;
import com.saumya.pos.identity.AuthenticationService;
import com.saumya.pos.isolation.TenantIsolationFixture;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockPart;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static com.saumya.pos.isolation.TenantIsolationFixture.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:catalogue-images;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}",
    "spring.datasource.password=${TEST_DB_PASSWORD:}",
    "checkout.cleanup-enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CatalogueImageHttpTest {
 @jakarta.persistence.PersistenceContext jakarta.persistence.EntityManager em;
 @Autowired JdbcTemplate db;
 @Autowired PasswordEncoder passwords;
 @Autowired AuthenticationService auth;
 @Autowired ObjectMapper json;
 @Autowired MockMvc mvc;
 @MockitoBean ObjectStoragePort storage;

 @Test @Transactional
 void uploadedImageFollowsTenantAndPublicationBoundariesAndCachePolicy() throws Exception {
  var seed=new TenantIsolationFixture(db,passwords).seed();
  db.update("INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by) VALUES(?,?,?,?),(?,?,?,?),(?,?,?,?)",
      VENDOR_A_TENANT,seed.vendorARoleId(),"PRODUCT_VIEW",VENDOR_A,
      VENDOR_A_TENANT,seed.vendorARoleId(),"PRODUCT_UPDATE",VENDOR_A,
      VENDOR_B_TENANT,seed.vendorBRoleId(),"PRODUCT_VIEW",VENDOR_B);
  db.update("DELETE FROM platform_configuration WHERE config_key='MARKETPLACE.ONLINE_VENDOR'");
  db.update("INSERT INTO platform_configuration(config_key,category,plain_value,is_sensitive,updated_by) VALUES('MARKETPLACE.ONLINE_VENDOR','MARKETPLACE','p004-vendor-a',FALSE,?)",VENDOR_A);
  String a="Bearer "+auth.login(VENDOR_A,"p004-vendor-a-test").accessToken();
  String b="Bearer "+auth.login(VENDOR_B,"p004-vendor-b-test").accessToken();
  String images="/api/v1/vendor/products/"+VENDOR_A_PRODUCT_ID+"/images";
  byte[] pixels=Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aSVEAAAAASUVORK5CYII=");
  var file=new MockPart("file","panel.png",pixels);
  file.getHeaders().setContentType(MediaType.IMAGE_PNG);
  var uploaded=mvc.perform(multipart(images).part(file).param("reason","Approved catalogue image")
      .header("Authorization",a).with(csrf())).andExpect(status().isOk()).andReturn().getResponse();
  String id=json.readTree(uploaded.getContentAsString()).path("id").asText();
  String prefix="tenants/"+VENDOR_A_TENANT+"/products/"+VENDOR_A_PRODUCT_ID+"/images/";
  assertThat(db.queryForObject("SELECT object_key FROM product_image_metadata WHERE tenant_id=? AND product_id=? AND id=?",
      String.class,VENDOR_A_TENANT,VENDOR_A_PRODUCT_ID,id)).isEqualTo(prefix+id);
  when(storage.get(startsWith(prefix))).thenReturn(pixels);
  String publicImage="/api/v1/marketplace/vendors/p004-vendor-a/products/"+VENDOR_A_PRODUCT_ID+"/images/"+id;
  mvc.perform(get(images+"/"+id).header("Authorization",a)).andExpect(status().isOk())
      .andExpect(header().string("Cache-Control","no-store")).andExpect(content().bytes(pixels));
  mvc.perform(get(images+"/"+id).header("Authorization",b)).andExpect(status().isNotFound());
  mvc.perform(get(publicImage)).andExpect(status().isOk()).andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-cache")))
      .andExpect(content().bytes(pixels));
  mvc.perform(get(publicImage.replace("p004-vendor-a","p004-vendor-b"))).andExpect(status().isNotFound());
  db.update("UPDATE products SET published=FALSE WHERE tenant_id=? AND id=?",VENDOR_A_TENANT,VENDOR_A_PRODUCT_ID);
  em.clear();
  mvc.perform(get(publicImage)).andExpect(status().isNotFound());
  mvc.perform(get(images+"/"+id).header("Authorization",a)).andExpect(status().isOk());
 }
}
