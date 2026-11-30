package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.SolarPackageItem;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Validates the electrical topology recorded by a published package. */
final class SolarPackageRules {
    private static final Pattern PANEL_WATTAGE=Pattern.compile("(?i)(\\d{3,4})\\s*W(?:p)?");
    private static final Pattern INVERTER_KVA=Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s*k(?:W|VA)\\b");
    private static final Set<String> COMMON=Set.of("PANEL","ACDB","DCDB","DC_CABLE","AC_CABLE",
            "MC4_CONNECTOR","EARTHING_KIT","LIGHTNING_ARRESTER","MOUNTING_STRUCTURE","INSTALLATION_ACCESSORY");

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
        requireOne(byRole,inverterRole);
        for(String role:List.of("ON_GRID_INVERTER","OFF_GRID_PCU","HYBRID_INVERTER")) {
            if(!role.equals(inverterRole)&&byRole.containsKey(role))
                throw new IllegalArgumentException("The selected system type cannot contain a "+role.replace('_',' ').toLowerCase(Locale.ROOT));
        }
        boolean hasBattery=byRole.containsKey("BATTERY");
        if(batteryIncluded!=hasBattery || batteryIncluded==systemType.equals("ON_GRID"))
            throw new IllegalArgumentException("On-grid packages must not include batteries; off-grid and hybrid packages require a battery bank");
        if(batteryIncluded) {
            var battery=requireOne(byRole,"BATTERY");
            if(!battery.productNameSnapshot().toUpperCase(Locale.ROOT).contains("12.8V"))
                throw new IllegalArgumentException("Battery bank modules must be 12.8V series-compatible modules");
            int expected=capacityKw.compareTo(new BigDecimal("3.5"))<=0?2:4;
            if(battery.quantity()!=expected)
                throw new IllegalArgumentException("The 24V/48V battery bank requires "+expected+" matching 12.8V modules for this capacity");
        }
        var panel=requireOne(byRole,"PANEL");
        Matcher panelMatch=PANEL_WATTAGE.matcher(panel.productNameSnapshot());
        if(!panelMatch.find())throw new IllegalArgumentException("Panel product name must state its rated Wp output");
        BigDecimal arrayWatts=new BigDecimal(panelMatch.group(1)).multiply(BigDecimal.valueOf(panel.quantity()));
        BigDecimal nominalWatts=capacityKw.multiply(BigDecimal.valueOf(1000));
        if(arrayWatts.compareTo(nominalWatts.multiply(new BigDecimal("0.90")))<0 ||
                arrayWatts.compareTo(nominalWatts.multiply(new BigDecimal("1.15")))>0)
            throw new IllegalArgumentException("Panel wattage × quantity must be within 90%-115% of the package capacity");
        var inverter=requireOne(byRole,inverterRole);
        Matcher inverterMatch=INVERTER_KVA.matcher(inverter.productNameSnapshot());
        if(!inverterMatch.find())throw new IllegalArgumentException("Inverter product name must state its kW/kVA rating");
        BigDecimal inverterRating=new BigDecimal(inverterMatch.group(1));
        if(inverterRating.compareTo(capacityKw.multiply(new BigDecimal("0.90")))<0 ||
                inverterRating.compareTo(capacityKw.multiply(new BigDecimal("1.20")))>0)
            throw new IllegalArgumentException("Inverter rating is not compatible with the package capacity");
    }

    private static SolarPackageItem requireOne(Map<String,List<SolarPackageItem>> byRole,String role) {
        var lines=byRole.get(role);
        if(lines==null||lines.size()!=1)throw new IllegalArgumentException("A published package requires exactly one "+role.replace('_',' ').toLowerCase(Locale.ROOT));
        return lines.getFirst();
    }
}
