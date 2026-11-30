package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.SolarPackageItem;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SolarPackageRulesTest {
    private static SolarPackageItem item(long id,String role,int quantity,String name) {
        return new SolarPackageItem(910001,1,id,quantity,role,"SKU-"+id,name,BigDecimal.ONE,BigDecimal.ZERO);
    }
    private static List<SolarPackageItem> base(String type) {
        var rows=new ArrayList<SolarPackageItem>();
        rows.add(item(1,"PANEL",6,"Waaree 560Wp N-Type bifacial PV module"));
        rows.add(item(2,type.equals("ON_GRID")?"ON_GRID_INVERTER":type.equals("OFF_GRID")?"OFF_GRID_PCU":"HYBRID_INVERTER",
            1,type.equals("ON_GRID")?"RoofVolt 3kW On-grid string inverter":
                type.equals("OFF_GRID")?"Microtek 3kVA 24V Off-grid PCU":"Microtek 3kW 24V Hybrid inverter"));
        rows.add(item(3,"ACDB",1,"Single phase ACDB"));rows.add(item(4,"DCDB",1,"2-string DCDB"));
        rows.add(item(5,"DC_CABLE",1,"6mm DC cable"));rows.add(item(6,"AC_CABLE",1,"6mm AC cable"));
        rows.add(item(7,"MC4_CONNECTOR",2,"MC4 connector pair"));rows.add(item(8,"EARTHING_KIT",1,"Earthing kit"));
        rows.add(item(9,"LIGHTNING_ARRESTER",1,"Type II lightning arrester"));
        rows.add(item(10,"MOUNTING_STRUCTURE",1,"Rooftop mounting structure"));
        rows.add(item(11,"INSTALLATION_ACCESSORY",1,"Installation accessory kit"));
        return rows;
    }
    @Test void acceptsSix560WpModulesWithAThreeKvaGridInverterAndNoBattery() {
        assertThatCode(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",false,base("ON_GRID"))).doesNotThrowAnyException();
    }
    @Test void requiresOffGridAndHybridTopologiesToHaveTheirOwnInverterAndBatteryBank() {
        var off=base("OFF_GRID");off.add(item(12,"BATTERY",2,"Livguard 12.8V 300Ah LFP battery module"));
        assertThatCode(()->SolarPackageRules.validate(new BigDecimal("3.000"),"OFF_GRID",true,off)).doesNotThrowAnyException();
        var hybrid=base("HYBRID");hybrid.add(item(12,"BATTERY",2,"Livguard 12.8V 300Ah LFP battery module"));
        assertThatCode(()->SolarPackageRules.validate(new BigDecimal("3.000"),"HYBRID",true,hybrid)).doesNotThrowAnyException();
    }
    @Test void rejectsBatteriesInOnGridPackagesAndMissingBatteryInHybridPackages() {
        var onGrid=base("ON_GRID");onGrid.add(item(12,"BATTERY",2,"Livguard 12.8V 300Ah LFP battery module"));
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",true,onGrid))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("On-grid");
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"HYBRID",true,base("HYBRID")))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("battery");
    }
    @Test void rejectsUndersizedArrayAndMismatchedInverterRating() {
        var small=base("ON_GRID");small.set(0,item(1,"PANEL",4,"Waaree 560Wp N-Type bifacial PV module"));
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",false,small))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("90%-115%");
        var wrong=base("ON_GRID");wrong.set(1,item(2,"ON_GRID_INVERTER",1,"RoofVolt 5kW On-grid string inverter"));
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"ON_GRID",false,wrong))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Inverter rating");
    }
    @Test void acceptsFiveKwArrayAndFourBatteryModulesOnThe48VoltBus() {
        var grid=base("ON_GRID");
        grid.set(0,item(1,"PANEL",9,"Waaree 560Wp N-Type bifacial PV module"));
        grid.set(1,item(2,"ON_GRID_INVERTER",1,"RoofVolt 5kW On-grid string inverter"));
        assertThatCode(()->SolarPackageRules.validate(new BigDecimal("5.000"),"ON_GRID",false,grid)).doesNotThrowAnyException();
        var offGrid=base("OFF_GRID");
        offGrid.set(0,item(1,"PANEL",9,"Waaree 560Wp N-Type bifacial PV module"));
        offGrid.set(1,item(2,"OFF_GRID_PCU",1,"Microtek 5kW 48V Off-grid solar PCU"));
        offGrid.add(item(12,"BATTERY",4,"Livguard 12.8V 300Ah LFP battery module"));
        assertThatCode(()->SolarPackageRules.validate(new BigDecimal("5.000"),"OFF_GRID",true,offGrid)).doesNotThrowAnyException();
    }

    @Test void rejectsOffGridAndHybridBatteryBanksWithTheWrongInverterDcBus() {
        var offGrid=base("OFF_GRID");
        offGrid.set(1,item(2,"OFF_GRID_PCU",1,"Microtek 3kW 48V Off-grid solar PCU"));
        offGrid.add(item(12,"BATTERY",2,"Livguard 12.8V 300Ah LFP battery module"));
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("3.000"),"OFF_GRID",true,offGrid))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("24V");

        var hybrid=base("HYBRID");
        hybrid.set(1,item(2,"HYBRID_INVERTER",1,"Microtek 5kW 24V Hybrid inverter"));
        hybrid.set(0,item(1,"PANEL",9,"Waaree 560Wp N-Type bifacial PV module"));
        hybrid.add(item(12,"BATTERY",4,"Livguard 12.8V 300Ah LFP battery module"));
        assertThatThrownBy(()->SolarPackageRules.validate(new BigDecimal("5.000"),"HYBRID",true,hybrid))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("48V");
    }

}
