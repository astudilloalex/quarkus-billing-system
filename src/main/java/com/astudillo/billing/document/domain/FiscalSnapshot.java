package com.astudillo.billing.document.domain;

import com.astudillo.billing.location.domain.EmissionSite;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

/** Immutable accepted data; type-specific operations construct fiscalData from validated inputs. */
public record FiscalSnapshot(IssuerSnapshot issuer, Map<String,Object> fiscalData) {
    public FiscalSnapshot {
        Objects.requireNonNull(issuer);
        fiscalData=immutableMap(fiscalData);
    }

    public record IssuerSnapshot(String taxId,String legalName,String tradeName,String headOfficeAddress,
                                 String establishmentAddress,String establishmentCode,String emissionPointCode,
                                 boolean accountingRequired,String specialTaxpayerNumber,String withholdingAgentCode,
                                 boolean rimpeTaxpayer) {
        public static IssuerSnapshot from(EmissionSite site) {
            var i=site.issuer();
            return new IssuerSnapshot(i.taxId(),i.legalName(),i.tradeName(),i.headOfficeAddress(),site.establishment().address(),
                    site.establishment().code(),site.point().code(),i.accountingRequired(),i.specialTaxpayerNumber(),
                    i.withholdingAgentCode(),i.rimpeTaxpayer());
        }
    }

    private static Map<String,Object> immutableMap(Map<?,?> original) {
        Objects.requireNonNull(original);
        var copy=new LinkedHashMap<String,Object>();
        original.forEach((key,value) -> {
            if(!(key instanceof String name)) throw new IllegalArgumentException("Fiscal snapshot keys must be strings.");
            if(Set.of("password","certificatepassword","privatekey","pkcs12","credentials")
                    .contains(name.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("Signing secrets cannot be stored in a fiscal snapshot.");
            copy.put(name,immutableValue(value));
        });
        return Collections.unmodifiableMap(copy);
    }

    private static Object immutableValue(Object value) {
        if(value==null || value instanceof String || value instanceof Boolean || value instanceof BigDecimal) return value;
        if(value instanceof BigInteger integer) return new BigDecimal(integer);
        if(value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte)
            return BigDecimal.valueOf(((Number)value).longValue());
        if(value instanceof Map<?,?> map) return immutableMap(map);
        if(value instanceof List<?> list) {
            var copy=new ArrayList<Object>();
            list.forEach(item -> copy.add(immutableValue(item)));
            return Collections.unmodifiableList(copy);
        }
        throw new IllegalArgumentException("Fiscal snapshot must contain exact decimal and JSON-compatible values.");
    }
}
