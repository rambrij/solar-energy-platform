package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.SolarPackageItem;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SolarPackageRulesTest {
    private static SolarPackageItem item(long id,String role,int quantity,String watts,String maxPv,Integer bus,String wh) {
        return new SolarPackageItem(910001,1,id,quantity,role,"SKU-"+id,"component "+id,
            BigDecimal.ONE,BigDecimal.ZERO,decimal(watts),decimal(maxPv),bus,decimal(wh),
            "https://manufacturer.example/datasheet/"+id);
    }
    private static BigDecimal decimal(String value){return value==null?null:new BigDecimal(value);}
    private static List<SolarPackageItem> base(String type,int panelWatts,int panelQty,int inverterWatts,int maxPv) {
        var rows=new ArrayList<SolarPackageItem>();
        rows.add(item(1,"PANEL",panelQty,String.valueOf(panelWatts),null,null,null));
        String role=switch(type){case "ON_GRID"->"ON_GRID_INVERTER";case "OFF_GRID"->"OFF_GRID_PCU";default->"HYBRID_INVERTER";};
        rows.add(item(2,role,1,String.valueOf(inverterWatts),String.valueOf(maxPv),
            type.equals("ON_GRID")?null:48,null));
        rows.add(item(3,"ACDB",1,null,null,null,null));
        rows.add(item(4,"DCDB",1,null,null,null,null));
        rows.add(item(5,"DC_CABLE",1,null,null,null,null));
        rows.add(item(6,"AC_CABLE",1,null,null,null,null));
        rows.add(item(7,"MC4_CONNECTOR",2,null,null,null,null));
        rows.add(item(8,"EARTHING_KIT",1,null,null,null,null));
        rows.add(item(9,"LIGHTNING_ARRESTER",1,null,null,null,null));
        rows.add(item(10,"MOUNTING_STRUCTURE",1,null,null,null,null));
        rows.add(item(11,"INSTALLATION_ACCESSORY",1,null,null,null,null));
        return rows;
    }
    @Test void acceptsPublishedThreeKwGridSystemWithDocumentedComponentRatings() {
        assertThatCode(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",false,
            base("ON_GRID",550,6,3000,4200))).doesNotThrowAnyException();
    }
    @Test void acceptsOffGridAndHybridPackagesWhenBatteryBusMatchesTheInverter() {
        for(String type:List.of("OFF_GRID","HYBRID")){
            var rows=base(type,560,6,3000,6000);
            rows.add(item(12,"BATTERY",2,null,null,48,"5000"));
            assertThatCode(()->SolarPackageRules.validate(new BigDecimal("3.000"),type,true,rows)).doesNotThrowAnyException();
        }
    }
    @Test void rejectsBatteriesInOnGridPackagesAndMissingBatteryInHybridPackages() {
        var onGrid=base("ON_GRID",550,6,3000,4200);
        onGrid.add(item(12,"BATTERY",2,null,null,48,"5000"));
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",true,onGrid))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("On-grid");
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"HYBRID",true,
            base("HYBRID",550,6,3000,6000))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("battery");
    }
    @Test void rejectsAnUndersizedArrayAndAnInverterWithInsufficientPvHeadroom() {
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",
            false,base("ON_GRID",550,4,3000,4200)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("90%-115%");
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",
            false,base("ON_GRID",550,6,3000,3000)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("maximum PV array");
    }
    @Test void rejectsInverterOutputOutsidePackageCapacityTolerance() {
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",
            false,base("ON_GRID",550,6,5000,7000)))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Inverter rated output");
    }
    @Test void rejectsBatteryBusMismatchAndMissingManufacturerReference() {
        var hybrid=base("HYBRID",550,6,3000,6000);
        hybrid.add(item(12,"BATTERY",2,null,null,24,"5000"));
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"HYBRID",true,hybrid))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("must match");
        var noReference=base("ON_GRID",550,6,3000,4200);
        noReference.set(0,new SolarPackageItem(910001,1,1,6,"PANEL","PV","PV module",
            BigDecimal.ONE,BigDecimal.ZERO,new BigDecimal("550"),null,null,null,null));
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",false,noReference))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("HTTPS manufacturer");
    }
    @Test void acceptsFiveKwSystemsAndChecksOffGridPvArrayLimit() {
        assertThatCode(()->SolarPackageRules.validate(new BigDecimal("5.000"),"ON_GRID",false,
            base("ON_GRID",550,9,5000,7000))).doesNotThrowAnyException();
        var offGrid=base("OFF_GRID",560,9,5000,6000);
        offGrid.add(item(12,"BATTERY",3,null,null,48,"5000"));
        assertThatCode(()->SolarPackageRules.validate(new BigDecimal("5.000"),"OFF_GRID",true,offGrid)).doesNotThrowAnyException();
    }
}
