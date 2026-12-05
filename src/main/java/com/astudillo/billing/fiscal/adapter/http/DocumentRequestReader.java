package com.astudillo.billing.fiscal.adapter.http;

import com.astudillo.billing.fiscal.application.FiscalFields;
import com.astudillo.billing.issuance.domain.IssuanceCommand;
import com.astudillo.billing.shared.adapter.http.HttpInputs;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.DocumentType;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

/** Parse the common envelope and preserve exact business field types for the shared fingerprint. */
public final class DocumentRequestReader {
    private DocumentRequestReader(){}
    public record Request(IssuanceCommand command,String previewSequence){}

    public static Request read(JsonNode body,DocumentType type,boolean preview){
        if(body==null||!body.isObject())throw malformed();
        Map<String,Object> all=object(body,"");
        var fields=new FiscalFields(all);
        UUID issuer=HttpInputs.uuid(fields.optionalText("issuerId",36),"issuerId");
        UUID point=HttpInputs.uuid(fields.optionalText("emissionPointId",36),"emissionPointId");
        var date=fields.date("issueDate");
        String sequence=null;
        if(preview){
            sequence=fields.code("previewSequence","[0-9]{9}",9);
            if(sequence.equals("000000000"))throw fields.invalid("previewSequence","The preview sequence must be positive.");
        }else if(all.containsKey("previewSequence"))throw fields.invalid("previewSequence","Preview numbering is not allowed for issuance.");
        var business=new LinkedHashMap<String,Object>(all);
        for(String field:List.of("issuerId","emissionPointId","issueDate","previewSequence"))business.remove(field);
        return new Request(new IssuanceCommand(issuer,point,type,date,business),sequence);
    }
    private static Map<String,Object> object(JsonNode node,String path){
        var fields=new LinkedHashMap<String,Object>();
        node.fields().forEachRemaining(entry->{
            String name=entry.getKey(),child=path.isEmpty()?name:path+"."+name;
            fields.put(name,value(entry.getValue(),child));
        });
        return fields;
    }
    private static Object value(JsonNode node,String path){
        if(node.isNull())return null;
        if(node.isTextual())return node.textValue();
        if(node.isBoolean())return node.booleanValue();
        if(node.isNumber())return JsonNumbers.decimal(node,path);
        if(node.isObject())return object(node,path);
        if(node.isArray()){
            var items=new ArrayList<Object>();
            for(int i=0;i<node.size();i++)items.add(value(node.get(i),path+"["+i+"]"));
            return items;
        }
        throw malformed();
    }
    private static UseCaseFailure malformed(){
        return new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,"MALFORMED_REQUEST","A JSON object is required.");
    }
}
