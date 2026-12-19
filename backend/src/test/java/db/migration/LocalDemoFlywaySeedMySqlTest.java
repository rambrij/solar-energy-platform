package db.migration;

import com.saumya.pos.catalog.LocalDemoSolarCatalogSeed;
import com.saumya.pos.catalog.ObjectStoragePort;
import com.saumya.pos.catalog.internal.Product;
import com.saumya.pos.catalog.internal.ProductImage;
import com.saumya.pos.catalog.internal.ProductImageRepository;
import com.saumya.pos.catalog.internal.ProductRepository;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.time.Clock;
import java.util.HashMap;
import java.util.Optional;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocalDemoFlywaySeedMySqlTest {
 @Test void cleanMySqlInstallSeedsTenantOwnedStandardRolesAndNoLegacyGrantStore() throws Exception {
  String baseUrl=System.getenv("TEST_DB_URL");
  String user=System.getenv("TEST_DB_USER");
  String password=System.getenv("TEST_DB_PASSWORD");
  assumeTrue(baseUrl!=null && baseUrl.startsWith("jdbc:mysql://"),"MySQL-only local migration smoke test");
  String schema="solar_local_seed_"+UUID.randomUUID().toString().replace("-","");
  String serverUrl=baseUrl.substring(0,baseUrl.lastIndexOf('/')+1);
  String targetUrl=serverUrl+schema;
  try(var admin=DriverManager.getConnection(baseUrl,user,password); Statement statement=admin.createStatement()){
   statement.execute("CREATE DATABASE "+schema);
  }
  try {
   var flyway = Flyway.configure().dataSource(targetUrl,user,password)
       .locations("classpath:db/migration","classpath:db/local-migration")
       .schemas(schema).defaultSchema(schema).createSchemas(false).load();
   assertThat(flyway.migrate().migrationsExecuted).isEqualTo(11);
   assertThat(flyway.migrate().migrationsExecuted).isZero();
   var dataSource=new org.springframework.jdbc.datasource.DriverManagerDataSource(targetUrl,user,password);
   JdbcTemplate db=new JdbcTemplate(dataSource);
   runLocalSeedWithImageForeignKeys(dataSource,db);
   assertThat(count(db,"""
       SELECT COUNT(*) FROM product_image_metadata m
       JOIN employees e ON e.tenant_id=m.tenant_id AND e.username=m.created_by
       WHERE m.tenant_id=910001 AND m.created_by='saumya.admin@somya.local'
       """)).isEqualTo(12);
   assertThat(db.queryForObject("SELECT plain_value FROM platform_configuration WHERE config_key='MARKETPLACE.ONLINE_VENDOR'",String.class))
       .isEqualTo("saumya-rooftops");
   assertThat(count(db,"SELECT COUNT(*) FROM products WHERE tenant_id IN (910001,920001,930001)")).isEqualTo(86);
   assertThat(count(db,"SELECT COUNT(*) FROM catalog_categories WHERE tenant_id IN (910001,920001,930001)")).isEqualTo(22);
   assertThat(count(db,"SELECT COUNT(*) FROM products WHERE tenant_id IN (910001,920001,930001) AND published=TRUE")).isEqualTo(86);
   assertThat(count(db,"SELECT COUNT(*) FROM products WHERE tenant_id=910001 AND id BETWEEN 951001 AND 951005")).isEqualTo(5);
   assertThat(count(db,"SELECT COUNT(*) FROM products WHERE tenant_id=910001 AND id BETWEEN 951101 AND 951130")).isEqualTo(30);
   assertThat(count(db,"SELECT COUNT(*) FROM products WHERE tenant_id=910001 AND id BETWEEN 951201 AND 951205")).isEqualTo(5);
   assertThat(count(db,"SELECT COUNT(*) FROM products WHERE tenant_id=910001 AND id BETWEEN 951301 AND 951304")).isEqualTo(4);
   assertThat(count(db,"SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=910001 AND command_key LIKE 'local-demo-solar-package-v1-%'")).isEqualTo(44);
   assertThat(count(db,"SELECT COUNT(*) FROM solar_packages WHERE tenant_id=910001")).isEqualTo(30);
   assertThat(count(db,"SELECT COUNT(*) FROM solar_packages WHERE tenant_id=910001 AND system_capacity_kw=3.000")).isEqualTo(15);
   assertThat(count(db,"SELECT COUNT(*) FROM solar_packages WHERE tenant_id=910001 AND system_capacity_kw=5.000")).isEqualTo(15);
   assertThat(count(db,"SELECT COUNT(*) FROM solar_packages WHERE tenant_id=910001 AND system_type='ON_GRID' AND battery_included=FALSE")).isEqualTo(10);
   assertThat(count(db,"SELECT COUNT(*) FROM solar_packages WHERE tenant_id=910001 AND system_type='OFF_GRID' AND battery_included=TRUE")).isEqualTo(10);
   assertThat(count(db,"SELECT COUNT(*) FROM solar_packages WHERE tenant_id=910001 AND system_type='HYBRID' AND battery_included=TRUE")).isEqualTo(10);
   assertThat(count(db,"SELECT COUNT(*) FROM solar_package_items WHERE tenant_id=910001")).isEqualTo(350);
   assertThat(count(db,"SELECT COUNT(*) FROM solar_package_items i JOIN solar_packages p ON p.tenant_id=i.tenant_id AND p.id=i.package_id WHERE p.tenant_id=910001 AND p.system_type='ON_GRID' AND i.component_role='BATTERY'")).isZero();
   assertThat(count(db,"SELECT COUNT(*) FROM solar_package_items WHERE tenant_id=910001 AND component_role='BATTERY'")).isEqualTo(20);
   assertThat(db.queryForObject("SELECT SUM(quantity) FROM solar_package_items WHERE tenant_id=910001 AND component_role='BATTERY'",Long.class)).isEqualTo(50L);
   assertThat(count(db,"""
       SELECT COUNT(*) FROM solar_package_items battery
       JOIN solar_packages package_row ON package_row.tenant_id=battery.tenant_id AND package_row.id=battery.package_id
       JOIN solar_package_items inverter ON inverter.tenant_id=battery.tenant_id
         AND inverter.package_id=battery.package_id
         AND inverter.component_role=CASE package_row.system_type
           WHEN 'OFF_GRID' THEN 'OFF_GRID_PCU' ELSE 'HYBRID_INVERTER' END
       WHERE package_row.tenant_id=910001 AND battery.component_role='BATTERY'
         AND (inverter.battery_bus_voltage_v<>48 OR battery.battery_bus_voltage_v<>48
           OR battery.nominal_capacity_wh<>5000
           OR battery.quantity<>CASE WHEN package_row.system_capacity_kw<=3.5 THEN 2 ELSE 3 END
           OR battery.datasheet_url NOT LIKE 'https://%')
       """)).isZero();

   assertThat(count(db,"""
       SELECT COUNT(*) FROM solar_packages p
       JOIN solar_package_items panel ON panel.tenant_id=p.tenant_id
         AND panel.package_id=p.id AND panel.component_role='PANEL'
       WHERE p.tenant_id=910001
         AND (panel.rated_power_watts IS NULL OR panel.datasheet_url NOT LIKE 'https://%'
           OR panel.rated_power_watts*panel.quantity < p.system_capacity_kw*900
           OR panel.rated_power_watts*panel.quantity > p.system_capacity_kw*1150)
       """)).isZero();

   assertThat(count(db,"""
       SELECT COUNT(*) FROM solar_packages p
       JOIN solar_package_items panel ON panel.tenant_id=p.tenant_id
         AND panel.package_id=p.id AND panel.component_role='PANEL'
       JOIN solar_package_items inverter ON inverter.tenant_id=p.tenant_id
         AND inverter.package_id=p.id
         AND inverter.component_role=CASE p.system_type
           WHEN 'ON_GRID' THEN 'ON_GRID_INVERTER'
           WHEN 'OFF_GRID' THEN 'OFF_GRID_PCU'
           ELSE 'HYBRID_INVERTER' END
       WHERE p.tenant_id=910001
         AND (inverter.rated_power_watts IS NULL OR inverter.max_pv_array_watts IS NULL
           OR inverter.datasheet_url NOT LIKE 'https://%'
           OR inverter.rated_power_watts < p.system_capacity_kw*900
           OR inverter.rated_power_watts > p.system_capacity_kw*1200
           OR inverter.max_pv_array_watts < panel.rated_power_watts*panel.quantity)
       """)).isZero();

   assertThat(count(db,"SELECT COUNT(*) FROM product_image_metadata WHERE tenant_id=910001 AND product_id BETWEEN 951001 AND 951005")).isEqualTo(5);
   assertThat(count(db,"SELECT COUNT(*) FROM (SELECT tenant_id,sku FROM solar_packages WHERE tenant_id=910001 GROUP BY tenant_id,sku HAVING COUNT(*)>1) duplicate_package_skus")).isZero();
   assertThat(count(db,"SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id IN (910001,920001,930001) AND command_key LIKE 'local-demo-catalog-v2-%'")).isEqualTo(42);
   assertThat(count(db,"""
       SELECT COUNT(*) FROM products p
       JOIN inventory i ON i.tenant_id=p.tenant_id AND i.product_id=p.id
       JOIN catalog_stock s ON s.tenant_id=i.tenant_id AND s.branch_id=i.branch_id AND s.product_id=i.product_id
       WHERE p.tenant_id=910001 AND i.branch_id=910001 AND p.published=TRUE AND i.quantity-i.reserved=100
         AND s.available=100 AND p.sku IN ('SS-MC4-PAIR','SS-CABLE-4SQMM-100M','SS-DCDB-ACDB-BOARD',
           'SS-GROWATT-INV-5K','SS-PANEL-580-TOPCON','SS-ROOF-MOUNTING-STRUCTURE','SS-SOLAR-COMBINER-BOX')
       """)).isEqualTo(7);
   assertThat(count(db,"SELECT COUNT(*) FROM inventory i JOIN products p ON p.tenant_id=i.tenant_id AND p.id=i.product_id WHERE i.tenant_id IN (910001,920001,930001) AND i.quantity-i.reserved<>100")).isZero();
   assertThat(count(db,"SELECT COUNT(*) FROM products p LEFT JOIN product_categories pc ON pc.tenant_id=p.tenant_id AND pc.product_id=p.id LEFT JOIN catalog_categories c ON c.tenant_id=pc.tenant_id AND c.id=pc.category_id WHERE p.tenant_id IN (910001,920001,930001) AND (pc.product_id IS NULL OR c.id IS NULL)")).isZero();
   assertThat(count(db,"SELECT COUNT(*) FROM (SELECT tenant_id,sku FROM products WHERE tenant_id IN (910001,920001,930001) GROUP BY tenant_id,sku HAVING COUNT(*)>1) duplicate_skus")).isZero();
   assertThat(count(db,"SELECT COUNT(*) FROM vendor_roles WHERE role_key LIKE 'standard:%'")).isEqualTo(27);
   // V14 adds installation grants; V15 adds service grants; V20 adds invoice-view grants; V22 adds INVENTORY_TRANSFER for each seeded Vendor Admin and Inventory Manager role.
   assertThat(count(db,"SELECT COUNT(*) FROM vendor_role_permissions")).isEqualTo(402);
   assertThat(count(db,"SELECT COUNT(*) FROM vendor_role_permissions WHERE permission='POS_SESSION_OPEN_MULTIPLE'")).isEqualTo(3);
   assertThat(count(db,"SELECT COUNT(*) FROM vendor_role_permissions WHERE permission='INVENTORY_TRANSFER'")).isEqualTo(6);
   assertThat(count(db,"SELECT COUNT(*) FROM vendor_role_permissions WHERE permission IN ('RETURN_VIEW','RETURN_APPROVE')")).isEqualTo(9);
   assertThat(count(db,"SELECT COUNT(*) FROM employee_role_assignments WHERE active=TRUE")).isEqualTo(27);
   assertThat(count(db,"SELECT COUNT(*) FROM employee_register_assignments WHERE active=TRUE")).isEqualTo(9);
   assertThat(count(db,"SELECT COUNT(*) FROM vendor_access_audit_events")).isGreaterThanOrEqualTo(39);
   assertThat(count(db,"SELECT COUNT(*) FROM platform_user_permissions")).isEqualTo(14);
   assertThat(count(db,"SELECT COUNT(*) FROM platform_user_permissions WHERE username='platform.superadmin@somya.local' AND permission IN ('PLATFORM_TENANT_VIEW','PLATFORM_CONFIG_MANAGE','PLATFORM_IDENTITY_MANAGE')")).isEqualTo(3);
   assertThat(count(db,"SELECT COUNT(*) FROM platform_user_permissions WHERE permission='PLATFORM_TENANT_REACTIVATE'")).isEqualTo(1);
   assertThat(count(db,"SELECT COUNT(*) FROM vendor_role_permissions WHERE permission LIKE 'PLATFORM_%'")).isZero();
   assertThat(count(db,"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='employee_permissions'")).isZero();
   assertThat(count(db,"SELECT COUNT(*) FROM vendor_roles WHERE template_key IS NULL OR template_version<>CASE WHEN template_key='VENDOR_ADMIN' THEN 2 ELSE 1 END")).isZero();
   assertThat(count(db,"SELECT COUNT(*) FROM employees e LEFT JOIN employee_role_assignments a ON a.tenant_id=e.tenant_id AND a.username=e.username AND a.active=TRUE WHERE (e.username LIKE '%.operations.manager@somya.local' OR e.username LIKE '%.service.manager@somya.local' OR e.username LIKE '%.service.engineer@somya.local' OR e.username LIKE '%.content.manager@somya.local') AND a.role_id IS NOT NULL")).isEqualTo(9);
  } finally {
   try(var admin=DriverManager.getConnection(baseUrl,user,password); Statement statement=admin.createStatement()){
    statement.execute("DROP DATABASE IF EXISTS "+schema);
   }
  }
 }
 private static void runLocalSeedWithImageForeignKeys(javax.sql.DataSource dataSource,JdbcTemplate db) throws Exception {
  var products=mock(ProductRepository.class);
  when(products.findByTenantIdAndId(anyLong(),anyLong())).thenAnswer(call->{
   long tenant=call.getArgument(0),id=call.getArgument(1);
   String sku=db.queryForObject("SELECT sku FROM products WHERE tenant_id=? AND id=?",String.class,tenant,id);
   var product=new Product(id,tenant);
   product.edit(sku,null,sku,BigDecimal.ZERO,BigDecimal.ZERO,true);
   return Optional.of(product);
  });
  var metadata=mock(ProductImageRepository.class);
  var saved=new HashMap<String,ProductImage>();
  when(metadata.findByTenantIdAndProductIdAndId(anyLong(),anyLong(),anyString()))
      .thenAnswer(call->Optional.ofNullable(saved.get(call.getArgument(2))));
  when(metadata.saveAndFlush(any(ProductImage.class))).thenAnswer(call->{
   ProductImage image=call.getArgument(0);
   db.update("""
       INSERT INTO product_image_metadata
         (id,tenant_id,product_id,object_key,content_type,byte_size,sha256,alt_text,created_by,created_at)
       VALUES (?,?,?,?,?,?,?,?,?,?)
       """,image.id(),image.tenantId(),image.productId(),image.objectKey(),image.contentType(),image.byteSize(),
       image.sha256(),image.altText(),image.createdBy(),java.sql.Timestamp.from(image.createdAt()));
   saved.put(image.id(),image);
   return image;
  });
  var seed=new LocalDemoSolarCatalogSeed(dataSource,products,metadata,mock(ObjectStoragePort.class),Clock.systemUTC(),"test");
  seed.run(null);
  seed.run(null);
 }
 private static int count(JdbcTemplate db,String sql){return db.queryForObject(sql,Integer.class);}
}
