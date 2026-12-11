package com.astudillo.billing.issuance.domain;

import com.astudillo.billing.shared.application.UseCaseFailure;
import java.io.*;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Stable typed canonical encoding, independent of JSON object order or decimal scale. */
public final class CommandFingerprint {
    private CommandFingerprint(){}

    public static String keyDigest(String key) {
        if(key==null||key.isBlank()||key.length()>256||key.codePoints().anyMatch(c->Character.isISOControl(c)||(c>=0xD800&&c<=0xDFFF)))
            throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,"IDEMPOTENCY_KEY_REQUIRED",
                    "A nonblank Idempotency-Key of at most 256 characters is required.");
        return digest(key.getBytes(StandardCharsets.UTF_8));
    }

    public static String fingerprint(IssuanceCommand command) {
        try {
            var bytes=new ByteArrayOutputStream();
            try(var out=new DataOutputStream(bytes)) {
                out.writeByte(1); // canonical format version
                writeString(out,command.issuerId().toString());
                writeString(out,command.emissionPointId().toString());
                writeString(out,command.documentType().name());
                writeString(out,command.issueDate().toString());
                write(out,command.businessData());
            }
            return digest(bytes.toByteArray());
        } catch(IOException impossible){throw new IllegalStateException("Cannot encode the normalized command.");}
    }

    static Map<String,Object> freeze(Map<?,?> map) {
        var sorted=new TreeMap<String,Object>();
        map.forEach((key,value)->{
            if(!(key instanceof String name)||!validUnicode(name))throw invalid();
            sorted.put(name,immutable(value));
        });
        return Collections.unmodifiableMap(sorted);
    }

    private static Object immutable(Object value) {
        if(value==null||value instanceof Boolean)return value;
        if(value instanceof String text){if(!validUnicode(text))throw invalid();return text;}
        if(value instanceof BigDecimal decimal)return decimal.stripTrailingZeros();
        if(value instanceof BigInteger integer)return new BigDecimal(integer).stripTrailingZeros();
        if(value instanceof Byte||value instanceof Short||value instanceof Integer||value instanceof Long)
            return BigDecimal.valueOf(((Number)value).longValue()).stripTrailingZeros();
        if(value instanceof Map<?,?> map)return freeze(map);
        if(value instanceof List<?> list){
            var copy=new ArrayList<Object>();list.forEach(item->copy.add(immutable(item)));
            return Collections.unmodifiableList(copy);
        }
        throw invalid();
    }

    private static boolean validUnicode(String value){return value.codePoints().noneMatch(c->c>=0xD800&&c<=0xDFFF);}

    private static void write(DataOutputStream out,Object value)throws IOException {
        if(value==null){out.writeByte(0);return;}
        if(value instanceof String text){out.writeByte(1);writeString(out,text);return;}
        if(value instanceof BigDecimal number){
            out.writeByte(2);writeString(out,number.toString());return;
        }
        if(value instanceof Boolean bool){out.writeByte(bool?3:4);return;}
        if(value instanceof Map<?,?> object){
            out.writeByte(5);out.writeInt(object.size());
            for(var field:object.entrySet()){writeString(out,(String)field.getKey());write(out,field.getValue());}
            return;
        }
        if(value instanceof List<?> array){
            out.writeByte(6);out.writeInt(array.size());
            for(var item:array)write(out,item);
            return;
        }
        throw invalid();
    }

    private static void writeString(DataOutputStream out,String value)throws IOException {
        byte[] utf8=value.getBytes(StandardCharsets.UTF_8);out.writeInt(utf8.length);out.write(utf8);
    }
    private static String digest(byte[] bytes) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException("SHA-256 unavailable.");}
    }
    private static UseCaseFailure invalid(){return new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,"MALFORMED_REQUEST",
            "The business command must contain exact JSON-compatible values.");}
}
