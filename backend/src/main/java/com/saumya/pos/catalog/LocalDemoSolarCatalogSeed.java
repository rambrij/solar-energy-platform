package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.ProductImage;
import com.saumya.pos.catalog.internal.ProductImageRepository;
import com.saumya.pos.catalog.internal.ProductRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Applies local demo catalogue data after Flyway. The seed never runs in other profiles. */
@Component
@Profile("local")
public class LocalDemoSolarCatalogSeed implements ApplicationRunner {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(LocalDemoSolarCatalogSeed.class);
    private static final String SEED_SCRIPT = "db/local-seed/local_demo_solar_catalog.sql";
    private static final String PACKAGE_SEED_SCRIPT = "db/local-seed/local_demo_solar_packages.sql";
    private static final long SAUMYA_TENANT = 910001;
    private static final String IMAGE_NAMESPACE = "local-demo-seed";
    private static final String IMAGE_CREATOR = "saumya.admin@somya.local";
    private static final List<Photo> PHOTOS = List.of(
        new Photo(910310, "SS-MC4-PAIR", "A pair of mating solar DC connectors"),
        new Photo(910313, "SS-CABLE-4SQMM-100M", "Red and black solar DC cable coils"),
        new Photo(910314, "SS-DCDB-ACDB-BOARD", "Solar distribution board with breakers and transparent cover"),
        new Photo(910315, "SS-GROWATT-INV-5K", "Growatt grid-tied solar inverter"),
        new Photo(910316, "SS-PANEL-580-TOPCON", "Framed monocrystalline solar panel"),
        new Photo(910317, "SS-ROOF-MOUNTING-STRUCTURE", "Fixed-tilt rooftop frame shown supporting solar panels"),
        new Photo(910318, "SS-SOLAR-COMBINER-BOX", "Enclosed solar PV DC combiner box"),
        new Photo(951001, "SOL-TATA-PANEL-550", "SS-PANEL-580-TOPCON", "Representative N-type rooftop PV module for Tata Power Solar package"),
        new Photo(951002, "SOL-ADANI-PANEL-620", "SS-PANEL-580-TOPCON", "Representative N-type rooftop PV module for Adani Solar package"),
        new Photo(951003, "SOL-WAAREE-PANEL-560", "SS-PANEL-580-TOPCON", "Representative Waaree 550Wp Mono-PERC bifacial PV module image; exact model appearance may vary"),
        new Photo(951004, "SOL-LIVGUARD-PANEL-550", "SS-PANEL-580-TOPCON", "Representative Livguard 550Wp Mono-PERC halfcut PV module image; exact model appearance may vary"),
        new Photo(951005, "SOL-MICROTEK-PANEL-550", "SS-PANEL-580-TOPCON", "Representative illustrative 550Wp PV module image; exact Microtek model is to be confirmed")
    );

    private record Photo(long productId, String sku, String assetSku, String altText) {
        private Photo(long productId,String sku,String altText){this(productId,sku,sku,altText);}
    }

    private final DataSource dataSource;
    private final ProductRepository products;
    private final ProductImageRepository images;
    private final ObjectStoragePort storage;
    private final Clock clock;
    private final String storageEndpoint;

    public LocalDemoSolarCatalogSeed(DataSource dataSource, ProductRepository products,
            ProductImageRepository images, ObjectStoragePort storage, Clock clock,
            @Value("${app.object-storage.endpoint:}") String storageEndpoint) {
        this.dataSource = dataSource;
        this.products = products;
        this.images = images;
        this.storage = storage;
        this.clock = clock;
        this.storageEndpoint = storageEndpoint;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        new ResourceDatabasePopulator(new ClassPathResource(SEED_SCRIPT)).execute(dataSource);
        new ResourceDatabasePopulator(new ClassPathResource(PACKAGE_SEED_SCRIPT)).execute(dataSource);
        seedPhotos();
    }

    void seedPhotos() throws IOException {
        if (storageEndpoint.isBlank()) return;

        try {
            for (Photo photo : PHOTOS) seedPhoto(photo);
        } catch (ResponseStatusException unavailable) {
            if (!unavailable.getStatusCode().equals(HttpStatus.SERVICE_UNAVAILABLE)) throw unavailable;
            LOG.warn(
                "Local demo product photos were not fully imported. Check object storage and restart the backend.");
        }
    }

    private void seedPhoto(Photo photo) throws IOException {
        long tenantId = SAUMYA_TENANT;
        var product = products.findByTenantIdAndId(tenantId, photo.productId()).orElseThrow();
        if (!photo.sku().equals(product.sku())) {
            throw new IllegalStateException("Demo image SKU does not match product " + photo.productId());
        }
        var id = UUID.nameUUIDFromBytes((IMAGE_NAMESPACE + ":" + SAUMYA_TENANT + ":" + photo.sku())
            .getBytes(StandardCharsets.UTF_8)).toString();
        String key = "tenants/" + SAUMYA_TENANT + "/products/" + photo.productId() + "/images/" + id;
        var existing = images.findByTenantIdAndProductIdAndId(tenantId, photo.productId(), id);
        if (existing.isPresent() && existing.get().deletedAt() != null) return;

        byte[] bytes;
        try (var input = new ClassPathResource("images/" + photo.assetSku() + ".jpg").getInputStream()) {
            bytes = input.readAllBytes();
        }
        String contentType = ProductImageService.detectedType(bytes);
        String digest = ProductImageService.hash(bytes);
        if (existing.isPresent() && (!key.equals(existing.get().objectKey()) || !digest.equals(existing.get().sha256()))) {
            throw new IllegalStateException("Existing demo image does not match the bundled asset for " + photo.sku());
        }
        // A stable object key also restores the preview if the local object volume was recreated.
        storage.put(key, bytes, contentType);
        if (existing.isEmpty()) {
            images.saveAndFlush(new ProductImage(id, tenantId, photo.productId(), key, contentType,
                bytes.length, digest, photo.altText(), IMAGE_CREATOR, clock.instant()));
        }
    }
}
