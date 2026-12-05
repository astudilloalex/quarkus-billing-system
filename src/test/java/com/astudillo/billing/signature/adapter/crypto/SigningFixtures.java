package com.astudillo.billing.signature.adapter.crypto;

import com.astudillo.billing.certificate.adapter.crypto.Pkcs12Inspector;
import com.astudillo.billing.certificate.domain.SigningIdentity;
import com.astudillo.billing.numbering.domain.AccessKey;
import com.astudillo.billing.shared.domain.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

final class SigningFixtures {
    private static final String PASSWORD="disposable-signing-fixture-only";
    static final String TAX_A="0100000000001",TAX_B="0100000000002";
    private SigningFixtures(){}

    static Path create(Path location,String name)throws Exception {
        Path path=location.resolve(name+".p12");
        var command=List.of(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),
                "-genkeypair","-alias","signer","-keyalg","RSA","-keysize","2048","-sigalg","SHA256withRSA",
                "-dname","CN=Synthetic "+name,"-validity","365","-storetype","PKCS12",
                "-keystore",path.toString(),"-storepass",PASSWORD,"-keypass",PASSWORD,"-noprompt");
        var process=new ProcessBuilder(command).redirectErrorStream(true).start();
        if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();fail("keytool timed out");}
        assertEquals(0,process.exitValue(),"Generating a disposable PKCS#12 fixture failed.");
        return path;
    }

    static SigningIdentity identity(Path path)throws Exception {
        byte[] bytes=Files.readAllBytes(path);char[] password=password();
        try {return Pkcs12Inspector.parse(UUID.randomUUID(),bytes,password,Clock.systemUTC());}
        finally {Arrays.fill(bytes,(byte)0);Arrays.fill(password,'\0');}
    }

    static char[] password(){return PASSWORD.toCharArray();}

    static String key(String taxId){
        return AccessKey.generate(LocalDate.of(2025,2,7),DocumentType.INVOICE,taxId,SriEnvironment.TEST,"001","002",1,"01234567");
    }
    static byte[] xml(String taxId) {
        // Synthetic fiscal-shaped unsigned input. Official fiscal schema
        // acceptance is an additional gate after #13's original XSDs arrive.
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><factura id=\"comprobante\" version=\"1.1.0\">"+
                "<infoTributaria><ambiente>1</ambiente><ruc>"+taxId+"</ruc><claveAcceso>"+key(taxId)+
                "</claveAcceso><codDoc>01</codDoc></infoTributaria><infoFactura><razonSocialComprador>Café &amp; libros &lt;edición&gt;"+
                "</razonSocialComprador><importeTotal>12.50</importeTotal></infoFactura></factura>").getBytes(StandardCharsets.UTF_8);
    }

    static String fingerprint(X509Certificate cert)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
    }
}
