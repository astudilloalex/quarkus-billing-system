package com.astudillo.billing.email.domain;

import com.astudillo.billing.document.domain.FiscalDocument;
import java.util.*;
import java.util.regex.Pattern;

/** Conservative single ASCII mailbox, never a submitted override or address list. */
public final class RecordedRecipient {
    private RecordedRecipient(){}
    private static final Pattern LOCAL=Pattern.compile("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}");
    private static final Pattern LABEL=Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?");
    public static Optional<String> resolve(FiscalDocument document){
        var data=document.snapshot().fiscalData();Object party=switch(document.identity().series().documentType()){
            case INVOICE,CREDIT_NOTE,DEBIT_NOTE -> data.get("buyer");
            case PURCHASE_SETTLEMENT -> data.get("supplier");
            case WITHHOLDING_CERTIFICATE -> data.get("withheldParty");
            case DISPATCH_GUIDE -> data.get("recipients") instanceof List<?> rows&&rows.size()==1?rows.getFirst():null;
        };
        if(!(party instanceof Map<?,?> map)||!(map.get("email") instanceof String address)||!valid(address))return Optional.empty();
        return Optional.of(address);
    }
    public static boolean valid(String address){
        if(address==null||address.length()>254||!address.equals(address.strip()))return false;
        int at=address.indexOf('@');if(at<1||at!=address.lastIndexOf('@'))return false;
        String local=address.substring(0,at),domain=address.substring(at+1);
        if(!LOCAL.matcher(local).matches()||local.startsWith(".")||local.endsWith(".")||local.contains(".."))return false;
        String[] labels=domain.split("\\.",-1);
        if(labels.length<2||labels[labels.length-1].length()<2)return false;
        return Arrays.stream(labels).allMatch(label->LABEL.matcher(label).matches());
    }
}
