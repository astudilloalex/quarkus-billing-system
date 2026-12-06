package com.astudillo.billing.fiscal.application;

import com.astudillo.billing.shared.application.UseCaseFailure;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Path-aware access to exact, JSON-compatible business commands. Never coerces strings or numbers. */
public final class FiscalFields {
    private final Map<String,Object> values;
    private final String path;

    public FiscalFields(Map<String,Object> values){this(values,"");}
    private FiscalFields(Map<String,Object> values,String path){this.values=Objects.requireNonNull(values);this.path=path;}
    public String path(){return path.isEmpty()?"body":path;}
    public String field(String name){return path.isEmpty()?name:path+"."+name;}
    public boolean present(String name){return values.containsKey(name)&&values.get(name)!=null;}

    public FiscalFields only(String... allowed){
        var accepted=Set.of(allowed);
        for(String key:values.keySet())if(!accepted.contains(key))throw invalid(key,"This field is not accepted.");
        return this;
    }

    public String text(String name,int max){
        String value=optionalText(name,max);
        if(value==null)throw invalid(name,"A nonblank string is required.");
        return value;
    }
    public String optionalText(String name,int max){
        Object value=values.get(name);
        if(value==null)return null;
        if(!(value instanceof String text)||text.isBlank()||text.codePointCount(0,text.length())>max)
            throw invalid(name,"A nonblank string of at most "+max+" characters is required.");
        if(text.codePoints().anyMatch(c->!(c==0x9||c==0xA||c==0xD||c>=0x20&&c<=0xD7FF||
                c>=0xE000&&c<=0xFFFD||c>=0x10000&&c<=0x10FFFF)))
            throw invalid(name,"This text contains a character not allowed in fiscal XML.");
        return text;
    }
    public String code(String name,String pattern,int max){
        String value=text(name,max);
        if(!value.matches(pattern))throw invalid(name,"The value does not match the required fiscal format.");
        return value;
    }
    public String optionalCode(String name,String pattern,int max){
        return present(name)?code(name,pattern,max):null;
    }
    public BigDecimal decimal(String name,int scale,int integralDigits,boolean positive){
        Object value=values.get(name);
        if(!(value instanceof BigDecimal decimal)||decimal.signum()<0||positive&&decimal.signum()==0)
            throw invalid(name,positive?"A positive JSON decimal is required.":"A nonnegative JSON decimal is required.");
        if(decimal.scale()>scale||decimal.precision()-(long)decimal.scale()>integralDigits)
            throw invalid(name,"Use at most "+integralDigits+" integer digits and "+scale+" decimal places.");
        return decimal;
    }
    public BigDecimal money(String name){return decimal(name,2,12,false).setScale(2);}
    public LocalDate date(String name){
        String value=code(name,"[0-9]{4}-[0-9]{2}-[0-9]{2}",10);
        try {
            var date=LocalDate.parse(value);
            if(date.getYear()<1)throw new DateTimeParseException("Invalid year",value,0);
            return date;
        }catch(DateTimeParseException invalid){throw invalid(name,"A valid ISO calendar date is required.");}
    }
    public boolean bool(String name,boolean fallback){
        if(!present(name))return fallback;
        if(values.get(name) instanceof Boolean value)return value;
        throw invalid(name,"A JSON boolean is required.");
    }
    public FiscalFields object(String name){return objectValue(values.get(name),field(name));}
    public Optional<FiscalFields> optionalObject(String name){return present(name)?Optional.of(object(name)):Optional.empty();}
    public List<FiscalFields> objects(String name,int minimum,int maximum){
        Object value=values.get(name);
        if(value==null&&minimum==0)return List.of();
        if(!(value instanceof List<?> items)||items.size()<minimum||items.size()>maximum)
            throw invalid(name,"An array of "+minimum+" to "+maximum+" objects is required.");
        var result=new ArrayList<FiscalFields>();
        for(int index=0;index<items.size();index++)result.add(objectValue(items.get(index),field(name)+"["+index+"]"));
        return List.copyOf(result);
    }
    @SuppressWarnings("unchecked")
    private static FiscalFields objectValue(Object value,String path){
        if(!(value instanceof Map<?,?> map)||map.keySet().stream().anyMatch(key->!(key instanceof String)))
            throw UseCaseFailure.invalid(path,"A JSON object is required.");
        return new FiscalFields((Map<String,Object>)map,path);
    }
    public UseCaseFailure invalid(String name,String message){return UseCaseFailure.invalid(field(name),message);}

    /** Snapshot values have already been typed and validated; omit absent optional fields. */
    public static Map<String,Object> values(Object... keyValues){
        if(keyValues.length%2!=0)throw new IllegalArgumentException("Field/value pairs required.");
        var result=new LinkedHashMap<String,Object>();
        for(int index=0;index<keyValues.length;index+=2)if(keyValues[index+1]!=null)
            result.put((String)keyValues[index],keyValues[index+1]);
        return Collections.unmodifiableMap(result);
    }
}
