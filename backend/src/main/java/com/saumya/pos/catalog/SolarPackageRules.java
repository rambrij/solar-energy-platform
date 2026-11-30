package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.SolarPackageItem;
import java.math.BigDecimal;
import java.util.*;

/** Validates published package topology using typed, auditable component specifications. */
final class SolarPackageRules {
    private static final Set<String> COMMON=Set.of("PANEL","ACDB","DCDB","DC_CABLE","AC_CABLE",
            "MC4_CONNECTOR","EARTHING_KIT","LIGHTNING_ARRESTER","MOUNTING_STRUCTURE","INSTALLATION_ACCESSORY");
    private static final Set<String> INVERTER_ROLES=Set.of("ON_GRID_INVERTER","OFF_GRID_PCU","HYBRID_INVERTER");

    private SolarPackageRules() {}

    static void validate(BigDecimal capacityKw,String systemType,boolean batteryIncluded,List<SolarPackageItem> items) {
        Map<String,List<SolarPackageItem>> byRole=new HashMap<>();
        for(var item:items)byRole.computeIfAbsent(item.componentRole(),ignored->new ArrayList<>()).add(item);
        String inverterRole=switch(systemType) {
            case "ON_GRID" -> "ON_GRID_INVERTER";
            case "OFF_GRID" -> "OFF_GRID_PCU";
            case "HYBRID" -> "HYBRID_INVERTER";
            default -> throw new IllegalArgumentException("Choose ON_GRID, OFF_GRID or HYBRID system type");
        };
        for(String role:COMMON)requireOne(byRole,role);
        var panel=requireOne(byRole,"PANEL");
        var inverter=requireOne(byRole,inverterRole);
        for(String role:INVERTER_ROLES) {
            if(!role.equals(inverterRole)&&byRole.containsKey(role))
                throw new IllegalArgumentException("The selected system type cannot contain a "+role.replace('_',' ').toLowerCase(Locale.ROOT));
        }

        boolean hasBattery=byRole.containsKey("BATTERY");
        if(batteryIncluded!=hasBattery || batteryIncluded==systemType.equals("ON_GRID"))
            throw new IllegalArgumentException("On-grid packages must not include batteries; off-grid and hybrid packages require a battery bank");

        requireHttpsReference(panel,"PV module");
        requireHttpsReference(inverter,"inverter");
        requirePositive(panel.ratedPowerWatts(),"PV module rated power must be provided in watts");
        requirePositive(inverter.ratedPowerWatts(),"Inverter AC rating must be provided in watts");
        requirePositive(inverter.maxPvArrayWatts(),"Inverter maximum PV array power must be provided in watts");

        BigDecimal arrayWatts=panel.ratedPowerWatts().multiply(BigDecimal.valueOf(panel.quantity()));
        BigDecimal nominalWatts=capacityKw.multiply(BigDecimal.valueOf(1000));
        if(arrayWatts.compareTo(nominalWatts.multiply(new BigDecimal("0.90")))<0 ||
                arrayWatts.compareTo(nominalWatts.multiply(new BigDecimal("1.15")))>0)
            throw new IllegalArgumentException("Panel rated watts × quantity must be within 90%-115% of the package capacity");
        if(arrayWatts.compareTo(inverter.maxPvArrayWatts())>0)
            throw new IllegalArgumentException("PV array power exceeds the selected inverter's maximum PV array rating");

        BigDecimal inverterWatts=inverter.ratedPowerWatts();
        if(inverterWatts.compareTo(nominalWatts.multiply(new BigDecimal("0.90")))<0 ||
                inverterWatts.compareTo(nominalWatts.multiply(new BigDecimal("1.20")))>0)
            throw new IllegalArgumentException("Inverter rated output is not compatible with the package capacity");

        if(batteryIncluded) {
            var battery=requireOne(byRole,"BATTERY");
            requireHttpsReference(battery,"Battery");
            requirePositive(battery.nominalCapacityWh(),"Battery module nominal energy capacity must be provided in Wh");
            if(inverter.batteryBusVoltageV()==null||inverter.batteryBusVoltageV()<1)
                throw new IllegalArgumentException("Off-grid and hybrid inverter battery bus voltage must be provided");
            if(battery.batteryBusVoltageV()==null||battery.batteryBusVoltageV()<1)
                throw new IllegalArgumentException("Battery nominal voltage must be provided");
            if(!inverter.batteryBusVoltageV().equals(battery.batteryBusVoltageV()))
                throw new IllegalArgumentException("Battery nominal voltage must match the selected inverter battery bus");
        }
    }

    private static void requirePositive(BigDecimal value,String message) {
        if(value==null||value.signum()<=0)throw new IllegalArgumentException(message);
    }

    private static void requireHttpsReference(SolarPackageItem item,String label) {
        String url=item.datasheetUrl();
        if(url==null||!url.matches("(?i)^https://[^\\s]+$"))
            throw new IllegalArgumentException(label+" component must include an HTTPS manufacturer product/datasheet reference");
    }

    private static SolarPackageItem requireOne(Map<String,List<SolarPackageItem>> byRole,String role) {
        var lines=byRole.get(role);
        if(lines==null||lines.size()!=1)
            throw new IllegalArgumentException("A published package requires exactly one "+role.replace('_',' ').toLowerCase(Locale.ROOT));
        return lines.getFirst();
    }
}
