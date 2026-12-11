package com.astudillo.billing.issuance.domain;

import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.domain.DocumentType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CommandFingerprintTest {
    @Test void decimalScaleAndObjectOrderNormalizeButArrayOrderAndTypesRemainMaterial(){
        UUID issuer=UUID.randomUUID(),point=UUID.randomUUID();
        var date=LocalDate.of(2025,2,7);
        var first=new LinkedHashMap<String,Object>();first.put("z",List.of("a","b"));first.put("a",new BigDecimal("12.50"));
        var second=new LinkedHashMap<String,Object>();second.put("a",new BigDecimal("12.5000"));second.put("z",List.of("a","b"));
        var a=new IssuanceCommand(issuer,point,DocumentType.INVOICE,date,first);
        var b=new IssuanceCommand(issuer,point,DocumentType.INVOICE,date,second);
        assertEquals(CommandFingerprint.fingerprint(a),CommandFingerprint.fingerprint(b));
        assertNotEquals(CommandFingerprint.fingerprint(a),CommandFingerprint.fingerprint(
                new IssuanceCommand(issuer,point,DocumentType.INVOICE,date,Map.of("a",new BigDecimal("12.5"),"z",List.of("b","a")))));
        assertNotEquals(CommandFingerprint.fingerprint(a),CommandFingerprint.fingerprint(
                new IssuanceCommand(issuer,point,DocumentType.INVOICE,date,Map.of("a","12.5","z",List.of("a","b")))));
        assertNotEquals(CommandFingerprint.fingerprint(a),CommandFingerprint.fingerprint(
                new IssuanceCommand(issuer,UUID.randomUUID(),DocumentType.INVOICE,date,second)));
        assertNotEquals(CommandFingerprint.keyDigest("key"),CommandFingerprint.keyDigest(" key"));
        assertEquals(UseCaseFailure.Kind.MALFORMED,assertThrows(UseCaseFailure.class,()->CommandFingerprint.keyDigest(" ")).kind());
    }
}
