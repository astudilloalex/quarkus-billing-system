package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.xml.application.FiscalXmlFailure;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static com.astudillo.billing.xml.application.FiscalXmlFailure.Kind.INVALID_WIRE_DATA;

/** Read the validated, immutable English document snapshot without accepting arbitrary wire names. */
public final class SnapshotValues {
    private final Map<?,?> values;
    public SnapshotValues(Map<?,?> values){this.values=Objects.requireNonNull(values);}
    public String text(String key){
        if(values.get(key) instanceof String value&&!value.isBlank())return value;
        throw missing();
    }
    public Optional<String> optionalText(String key){return values.get(key)==null?Optional.empty():Optional.of(text(key));}
    public BigDecimal decimal(String key){
        if(values.get(key) instanceof BigDecimal value)return value;
        throw missing();
    }
    public Optional<BigDecimal> optionalDecimal(String key){return values.get(key)==null?Optional.empty():Optional.of(decimal(key));}
    public LocalDate date(String key){
        try{return LocalDate.parse(text(key));}catch(java.time.DateTimeException invalid){throw missing();}
    }
    public boolean bool(String key){
        if(values.get(key) instanceof Boolean value)return value;
        throw missing();
    }
    public SnapshotValues object(String key){
        if(values.get(key) instanceof Map<?,?> map)return new SnapshotValues(map);
        throw missing();
    }
    public Optional<SnapshotValues> optionalObject(String key){return values.get(key)==null?Optional.empty():Optional.of(object(key));}
    public List<SnapshotValues> rows(String key){
        if(!(values.get(key) instanceof List<?> items))throw missing();
        var result=new ArrayList<SnapshotValues>();
        for(Object item:items){
            if(!(item instanceof Map<?,?> row))throw missing();
            result.add(new SnapshotValues(row));
        }
        return List.copyOf(result);
    }
    public List<FiscalWireMapper.AdditionalField> additional(){
        return rows("additionalFields").stream().map(row->new FiscalWireMapper.AdditionalField(row.text("name"),row.text("value"))).toList();
    }
    private static FiscalXmlFailure missing(){return new FiscalXmlFailure(INVALID_WIRE_DATA,"The accepted fiscal snapshot is incomplete or invalid.");}
}
