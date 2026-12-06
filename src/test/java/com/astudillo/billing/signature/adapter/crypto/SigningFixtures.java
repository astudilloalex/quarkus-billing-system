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
    static final String TAX_A="0100000000001",TAX_B="0100000001001";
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
        // Complete synthetic invoice satisfying the original selected 1.1.0 schema.
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><factura id=\"comprobante\" version=\"1.1.0\">"+
                "<infoTributaria><ambiente>1</ambiente><tipoEmision>1</tipoEmision><razonSocial>Synthetic issuer</razonSocial>"+
                "<ruc>"+taxId+"</ruc><claveAcceso>"+key(taxId)+"</claveAcceso><codDoc>01</codDoc><estab>001</estab>"+
                "<ptoEmi>002</ptoEmi><secuencial>000000001</secuencial><dirMatriz>Cuenca</dirMatriz></infoTributaria>"+
                "<infoFactura><fechaEmision>07/02/2025</fechaEmision><tipoIdentificacionComprador>05</tipoIdentificacionComprador>"+
                "<razonSocialComprador>Café &amp; libros &lt;edición&gt;</razonSocialComprador><identificacionComprador>0100000000</identificacionComprador>"+
                "<totalSinImpuestos>12.50</totalSinImpuestos><totalDescuento>0.00</totalDescuento><totalConImpuestos><totalImpuesto>"+
                "<codigo>2</codigo><codigoPorcentaje>0</codigoPorcentaje><baseImponible>12.50</baseImponible><valor>0.00</valor>"+
                "</totalImpuesto></totalConImpuestos><importeTotal>12.50</importeTotal><moneda>DOLAR</moneda></infoFactura>"+
                "<detalles><detalle><descripcion>Synthetic book</descripcion><cantidad>1.000000</cantidad>"+
                "<precioUnitario>12.500000</precioUnitario><descuento>0.00</descuento><precioTotalSinImpuesto>12.50</precioTotalSinImpuesto>"+
                "<impuestos><impuesto><codigo>2</codigo><codigoPorcentaje>0</codigoPorcentaje><tarifa>0.00</tarifa>"+
                "<baseImponible>12.50</baseImponible><valor>0.00</valor></impuesto></impuestos></detalle></detalles></factura>").getBytes(StandardCharsets.UTF_8);
    }

    static String fingerprint(X509Certificate cert)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
    }
}
