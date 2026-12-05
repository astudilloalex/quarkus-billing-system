package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.xml.application.FiscalXmlFailure;
import static com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.INVALID_WIRE_DATA;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Adapter-only ordered wire tree. Mappers, not request clients, select names
 * and child order. Text and attributes are always written through an XML API.
 */
public record WireElement(String name,Map<String,String> attributes,String value,List<WireElement> children) {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd/MM/uuuu",Locale.ROOT);

    public WireElement {
        checkName(name);
        Objects.requireNonNull(attributes); Objects.requireNonNull(children);
        var copy=new LinkedHashMap<String,String>();
        attributes.forEach((key,text)-> {
            checkName(key);checkText(text);copy.put(key,text);
        });
        attributes=Collections.unmodifiableMap(copy);
        children=List.copyOf(children);
        if(value!=null) {
            if(!children.isEmpty()) throw invalid("A fiscal element cannot contain mixed content.");
            checkText(value);
        }
    }

    public static WireElement text(String name,String value) {
        if(value==null) throw invalid("A required fiscal text value is missing.");
        return new WireElement(name,Map.of(),value,List.of());
    }

    public static WireElement decimal(String name,BigDecimal decimal,int places) {
        if(decimal==null || places<0 || places>6) throw invalid("An exact fiscal decimal is required.");
        try {return text(name,decimal.setScale(places,RoundingMode.UNNECESSARY).toPlainString());}
        catch(ArithmeticException invalid) {throw invalid("A fiscal decimal exceeds its selected wire scale.");}
    }

    public static WireElement date(String name,LocalDate date) {
        if(date==null || date.getYear()<1 || date.getYear()>9999) throw invalid("A four-digit fiscal date is required.");
        return text(name,DATE.format(date));
    }

    public static WireElement group(String name,List<WireElement> children) {
        return new WireElement(name,Map.of(),null,children);
    }

    public static WireElement group(String name,WireElement... children) {
        return group(name,List.of(children));
    }

    public static WireElement withAttributes(String name,Map<String,String> attributes,String value) {
        return new WireElement(name,attributes,value,List.of());
    }

    private static void checkName(String name) {
        if(name==null || !name.matches("[A-Za-z][A-Za-z0-9]*"))
            throw invalid("Invalid internal fiscal element or attribute name.");
    }

    private static void checkText(String text) {
        if(text==null || text.codePoints().anyMatch(c -> !(c==0x9 || c==0xA || c==0xD ||
                (c>=0x20 && c<=0xD7FF) || (c>=0xE000 && c<=0xFFFD) || (c>=0x10000 && c<=0x10FFFF)))) {
            throw invalid("Fiscal text contains an unsupported XML character.");
        }
    }

    private static FiscalXmlFailure invalid(String detail) {
        return new FiscalXmlFailure(INVALID_WIRE_DATA,detail);
    }
}
