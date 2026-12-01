package com.astudillo.billing.document.adapter.persistence;

import com.astudillo.billing.document.domain.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.List;

final class DocumentJson {
    private DocumentJson() {}

    static String write(ObjectMapper mapper,Object value) {
        try { return mapper.writeValueAsString(value); }
        catch(Exception e) { throw new IllegalStateException("Unable to encode document data."); }
    }
    static FiscalSnapshot snapshot(ObjectMapper mapper,String json) {
        try { return mapper.readerFor(FiscalSnapshot.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readValue(json); }
        catch(Exception e) { throw new IllegalStateException("Stored fiscal snapshot is invalid."); }
    }
    static List<SriMessage> messages(ObjectMapper mapper,String json) {
        try { return mapper.readValue(json,new TypeReference<List<SriMessage>>(){}); }
        catch(Exception e) { throw new IllegalStateException("Stored fiscal messages are invalid."); }
    }
}
