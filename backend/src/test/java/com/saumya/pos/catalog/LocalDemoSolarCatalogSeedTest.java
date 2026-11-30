package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.Product;
import com.saumya.pos.catalog.internal.ProductImage;
import com.saumya.pos.catalog.internal.ProductImageRepository;
import com.saumya.pos.catalog.internal.ProductRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LocalDemoSolarCatalogSeedTest {
    @Test
    void importsExistingAndBrandPanelPhotosIdempotentlyUsingBundledPanelArtwork() throws Exception {
        var skus=Map.ofEntries(
            Map.entry(910310L,"SS-MC4-PAIR"),Map.entry(910313L,"SS-CABLE-4SQMM-100M"),
            Map.entry(910314L,"SS-DCDB-ACDB-BOARD"),Map.entry(910315L,"SS-GROWATT-INV-5K"),
            Map.entry(910316L,"SS-PANEL-580-TOPCON"),Map.entry(910317L,"SS-ROOF-MOUNTING-STRUCTURE"),
            Map.entry(910318L,"SS-SOLAR-COMBINER-BOX"),Map.entry(951001L,"SOL-TATA-PANEL-550"),
            Map.entry(951002L,"SOL-ADANI-PANEL-620"),Map.entry(951003L,"SOL-WAAREE-PANEL-560"),
            Map.entry(951004L,"SOL-LIVGUARD-PANEL-550"),Map.entry(951005L,"SOL-MICROTEK-PANEL-550"));
        var assets=new HashMap<Long,String>();
        skus.keySet().forEach(id->assets.put(id,id>=951001L?"SS-PANEL-580-TOPCON":skus.get(id)));
        var products=mock(ProductRepository.class);var images=mock(ProductImageRepository.class);var storage=mock(ObjectStoragePort.class);
        Map<String,ProductImage> records=new HashMap<>();Map<String,byte[]> blobs=new HashMap<>();
        when(products.findByTenantIdAndId(eq(910001L),anyLong())).thenAnswer(call->{
            long id=call.getArgument(1);var product=new Product(id,910001);
            product.edit(skus.get(id),"000","Demo",BigDecimal.ONE,BigDecimal.ZERO,true);return Optional.of(product);
        });
        when(images.findByTenantIdAndProductIdAndId(eq(910001L),anyLong(),anyString()))
            .thenAnswer(call->Optional.ofNullable(records.get(call.getArgument(2))));
        when(images.saveAndFlush(any(ProductImage.class))).thenAnswer(call->{ProductImage row=call.getArgument(0);records.put(row.id(),row);return row;});
        doAnswer(call->{blobs.put(call.getArgument(0),call.getArgument(1));return null;})
            .when(storage).put(anyString(),any(byte[].class),eq("image/jpeg"));
        var seed=new LocalDemoSolarCatalogSeed(null,products,images,storage,Clock.systemUTC(),"configured");
        seed.seedPhotos();
        assertThat(records.values()).extracting(ProductImage::productId).containsExactlyInAnyOrderElementsOf(skus.keySet());
        for(var row:records.values()) {
            assertThat(row.tenantId()).isEqualTo(910001);
            assertThat(row.createdBy()).isEqualTo("saumya.admin@somya.local");
            try(var source=new ClassPathResource("images/"+assets.get(row.productId())+".jpg").getInputStream()) {
                assertThat(blobs.get(row.objectKey())).isEqualTo(source.readAllBytes());
            }
        }
        var removed=records.values().iterator().next();removed.deactivate(Clock.systemUTC().instant());blobs.clear();
        seed.seedPhotos();
        verify(images,times(12)).saveAndFlush(any(ProductImage.class));
        assertThat(blobs).hasSize(11).doesNotContainKey(removed.objectKey());
    }
}
