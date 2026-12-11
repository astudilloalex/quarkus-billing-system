package com.astudillo.billing.numbering.domain;

import com.astudillo.billing.shared.domain.DocumentType;
import com.astudillo.billing.shared.domain.FieldViolation;
import com.astudillo.billing.shared.domain.SriEnvironment;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class AccessKey {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("ddMMuuuu",Locale.ROOT);
    private AccessKey() {}

    public static String generate(LocalDate date,DocumentType type,String taxId,SriEnvironment environment,
                                  String establishment,String point,int sequence,String numericCode) {
        if(date==null || date.getYear()<1 || date.getYear()>9999) throw new FieldViolation("issueDate","A four-digit fiscal year is required.");
        check(taxId,13,"taxId"); check(establishment,3,"establishmentCode"); check(point,3,"emissionPointCode");
        check(numericCode,8,"numericCode");
        if(sequence<1 || sequence>FiscalSeries.MAX_SEQUENCE)
            throw new FieldViolation("sequence","Sequence must be between 1 and 999999999.");
        String base=date.format(DATE)+type.code()+taxId+environment.code()+establishment+point
                +String.format(Locale.ROOT,"%09d",sequence)+numericCode+"1";
        return base+checkDigit(base);
    }

    public static int checkDigit(String base) {
        check(base,48,"accessKeyBase");
        int sum=0, factor=2;
        for(int i=base.length()-1;i>=0;i--) {
            sum+=(base.charAt(i)-'0')*factor;
            factor=factor==7?2:factor+1;
        }
        int digit=11-sum%11;
        return digit==11?0:digit==10?1:digit;
    }

    public static boolean valid(String key) {
        return key!=null && key.matches("[0-9]{49}") && key.charAt(48)-'0'==checkDigit(key.substring(0,48));
    }

    private static void check(String value,int width,String field) {
        if(value==null || !value.matches("[0-9]{"+width+"}"))
            throw new FieldViolation(field,"Exactly "+width+" ASCII digits are required.");
    }
}
