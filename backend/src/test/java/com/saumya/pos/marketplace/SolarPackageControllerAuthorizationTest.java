package com.saumya.pos.marketplace;

import com.saumya.pos.AuthorizationTestSecurityConfiguration;
import com.saumya.pos.catalog.ProductImageService;
import com.saumya.pos.catalog.SolarPackageService;
import com.saumya.pos.security.AuthorizationContext;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(SolarPackageController.class)
@Import(AuthorizationTestSecurityConfiguration.class)
class SolarPackageControllerAuthorizationTest {
    @Autowired MockMvc mvc;
    @MockBean SolarPackageService service;
    @MockBean AuthorizationContext authorization;

    private static SolarPackageService.View sample() {
        var component=new SolarPackageService.ItemView(951003L,"SOL-WAAREE-PANEL-550",
            "Waaree 550Wp N-Type TOPCon Solar Module",6,"PANEL",
            new BigDecimal("8900.00"),new BigDecimal("5.00"));
        return new SolarPackageService.View(961013L,"SOL-WAAREE-3KW-ON",
            "Waaree 3 kW ON_GRID Solar Package","Waaree","ON_GRID",false,
            "Panel and inverter warranties are model-specific.",
            "PV array: 6 x 550Wp = 3.30kWp; 3kW single-phase grid inverter.",
            "Indicative demo package.",new BigDecimal("3.000"),new BigDecimal("189500.00"),
            new BigDecimal("5.00"),true,true,1L,
            new ProductImageService.ImagePreview(
                "/api/v1/marketplace/vendors/saumya-rooftops/products/951003/images/demo",
                "Representative N-type solar panel"),
            List.of(component));
    }

    @Test
    @WithMockUser(authorities={"PRODUCT_VIEW"})
    void vendorPackageListRequiresProductViewAndReturnsPackageDetails() throws Exception {
        when(service.list(0,20)).thenReturn(new SolarPackageService.Page(List.of(sample()),0,20,1,1));
        mvc.perform(get("/api/v1/vendor/packages"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].brand").value("Waaree"))
            .andExpect(jsonPath("$.items[0].systemType").value("ON_GRID"))
            .andExpect(jsonPath("$.items[0].batteryIncluded").value(false))
            .andExpect(jsonPath("$.items[0].items[0].componentRole").value("PANEL"));
        verify(service).list(0,20);
    }

    @Test
    @WithMockUser(authorities={"PRODUCT_VIEW"})
    void creatingPackageWithoutProductCreateIsForbidden() throws Exception {
        mvc.perform(post("/api/v1/vendor/packages").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"sku":"SOL-WAAREE-3KW-ON","name":"Waaree 3 kW On-Grid",
                     "brand":"Waaree","systemType":"ON_GRID","batteryIncluded":false,
                     "warrantySummary":"Model-specific warranty cards apply.",
                     "technicalSpecifications":"6 x 550Wp panels and a 3kW grid inverter.",
                     "systemCapacityKw":3.000,"packagePrice":189500.00,"taxRate":5.00,
                     "published":true,"expectedVersion":0,"reason":"Create test package",
                     "items":[{"productId":951003,"quantity":6,"componentRole":"PANEL","ratedPowerWatts":550,"datasheetUrl":"https://shop.waaree.com/waaree-550wp-144cells-44-volts-framed-dual-glass-mono-perc-bifacial-solar-module/"}]}
                    """))
            .andExpect(status().isForbidden());
        verify(service,never()).create(any());
    }

    @Test
    @WithMockUser(authorities={"PRODUCT_CREATE"})
    void creatingPackagePassesTypedPackageFieldsToTheService() throws Exception {
        when(service.create(any(SolarPackageService.Input.class))).thenReturn(sample());
        mvc.perform(post("/api/v1/vendor/packages").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"sku":"SOL-WAAREE-3KW-ON","name":"Waaree 3 kW On-Grid",
                     "brand":"Waaree","systemType":"ON_GRID","batteryIncluded":false,
                     "warrantySummary":"Model-specific warranty cards apply.",
                     "technicalSpecifications":"6 x 550Wp panels and a 3kW grid inverter.",
                     "systemCapacityKw":3.000,"packagePrice":189500.00,"taxRate":5.00,
                     "published":true,"expectedVersion":0,"reason":"Create test package",
                     "items":[{"productId":951003,"quantity":6,"componentRole":"PANEL",
                               "ratedPowerWatts":550,"datasheetUrl":"https://shop.waaree.com/waaree-550wp-144cells-44-volts-framed-dual-glass-mono-perc-bifacial-solar-module/"}]}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.brand").value("Waaree"))
            .andExpect(jsonPath("$.batteryIncluded").value(false));
        var captured=org.mockito.ArgumentCaptor.forClass(SolarPackageService.Input.class);
        verify(service).create(captured.capture());
        org.assertj.core.api.Assertions.assertThat(captured.getValue().systemType()).isEqualTo("ON_GRID");
        org.assertj.core.api.Assertions.assertThat(captured.getValue().items().getFirst().componentRole()).isEqualTo("PANEL");
        org.assertj.core.api.Assertions.assertThat(captured.getValue().items().getFirst().ratedPowerWatts()).isEqualByComparingTo("550");
        org.assertj.core.api.Assertions.assertThat(captured.getValue().items().getFirst().datasheetUrl()).startsWith("https://");
    }

    @Test
    void publicPackageDetailIsAnonymousAndReturnsTheSelectedPublishedPackage() throws Exception {
        when(service.publicPackage("saumya-rooftops",961013L,1)).thenReturn(sample());
        mvc.perform(get("/api/v1/marketplace/vendors/saumya-rooftops/packages/961013"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(961013))
            .andExpect(jsonPath("$.systemType").value("ON_GRID"))
            .andExpect(jsonPath("$.items[0].componentRole").value("PANEL"));
        verify(service).publicPackage("saumya-rooftops",961013L,1);
    }

    @Test
    void publicPackageListIsAnonymousAndReturnsTheSelectedVendorPackageProjection() throws Exception {
        when(service.publicList("saumya-rooftops")).thenReturn(List.of(sample()));
        mvc.perform(get("/api/v1/marketplace/vendors/saumya-rooftops/packages"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].name").value("Waaree 3 kW ON_GRID Solar Package"))
            .andExpect(jsonPath("$[0].image.url").value(
                "/api/v1/marketplace/vendors/saumya-rooftops/products/951003/images/demo"))
            .andExpect(jsonPath("$[0].items[0].quantity").value(6));
        verify(service).publicList("saumya-rooftops");
    }
}
