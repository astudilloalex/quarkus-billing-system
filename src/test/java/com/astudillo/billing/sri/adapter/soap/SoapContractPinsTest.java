package com.astudillo.billing.sri.adapter.soap;

import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated synthetic contract mechanics; these are not the official SRI WSDLs. */
class SoapContractPinsTest {
    @Test void matchesOperationAndParameterTypesAndRequiresEveryDeclaredImport()throws Exception {
        var resources=new HashMap<String,byte[]>();
        var pins=new Properties();
        for(var op:SoapOperation.values()){
            String prefix=op.operation.name().toLowerCase(Locale.ROOT);
            String wsdl="sri/test/"+prefix+".wsdl",schema="sri/test/"+prefix+".xsd";
            pin(pins,resources,prefix+".",wsdl,syntheticWsdl(op));
            pin(pins,resources,"import."+prefix+".",schema,syntheticSchema(op));
            pins.setProperty("import."+prefix+".from",wsdl);
            pins.setProperty("import."+prefix+".system-id","fixture.xsd");
        }
        pins.setProperty("imports","reception,authorization");
        assertTrue(SoapContractPins.verify(pins,path->read(resources,path)));
        var missing=new Properties();missing.putAll(pins);missing.setProperty("imports","reception");
        assertFalse(SoapContractPins.verify(missing,path->read(resources,path)));
        assertFalse(SoapContractPins.verify(new Properties(),path->read(resources,path)));
        String path="sri/test/reception.xsd";
        resources.put(path,new String(resources.get(path),StandardCharsets.UTF_8).replace("base64Binary","string").getBytes(StandardCharsets.UTF_8));
        assertFalse(SoapContractPins.verify(pins,p->read(resources,p)),"A changed file cannot match the pinned digest.");
        pins.setProperty("import.reception.sha256",hash(resources.get(path)));
        assertFalse(SoapContractPins.verify(pins,p->read(resources,p)),"The pinned type must still match the manual SOAP binding.");
    }

    private static String syntheticWsdl(SoapOperation op){
        return """
            <wsdl:definitions xmlns:wsdl="http://schemas.xmlsoap.org/wsdl/"
              xmlns:soap="http://schemas.xmlsoap.org/wsdl/soap/" xmlns:xs="http://www.w3.org/2001/XMLSchema"
              xmlns:tns="%1$s" targetNamespace="%1$s">
              <wsdl:types><xs:schema><xs:import namespace="%1$s" schemaLocation="fixture.xsd"/></xs:schema></wsdl:types>
              <wsdl:portType name="Fixture"><wsdl:operation name="%2$s"/></wsdl:portType>
              <wsdl:binding name="FixtureBinding" type="tns:Fixture">
              <soap:binding style="document" transport="http://schemas.xmlsoap.org/soap/http"/>
              <wsdl:operation name="%2$s">
                <soap:operation soapAction=""/>
                <wsdl:input><soap:body use="literal"/></wsdl:input>
                <wsdl:output><soap:body use="literal"/></wsdl:output>
              </wsdl:operation></wsdl:binding>
            </wsdl:definitions>
            """.formatted(op.namespace,op.method);
    }
    private static String syntheticSchema(SoapOperation op){
        return """
            <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:tns="%1$s" targetNamespace="%1$s">
              <xs:element name="%2$s" type="tns:request"/>
              <xs:complexType name="request"><xs:sequence><xs:element name="%3$s" type="xs:%4$s"/></xs:sequence></xs:complexType>
              <xs:element name="%5$s"><xs:complexType><xs:sequence>
                <xs:element name="%6$s" type="xs:string"/></xs:sequence></xs:complexType>
              </xs:element>
            </xs:schema>
            """.formatted(op.namespace,op.method,op.parameter,op==SoapOperation.RECEPTION?"base64Binary":"string",
                op.responseMethod(),op.result);
    }
    private static void pin(Properties pins,Map<String,byte[]> resources,String prefix,String path,String content)throws Exception {
        byte[] bytes=content.getBytes(StandardCharsets.UTF_8);resources.put(path,bytes);
        pins.setProperty(prefix+"resource",path);pins.setProperty(prefix+"sha256",hash(bytes));
    }
    private static byte[] read(Map<String,byte[]> resources,String path)throws FileNotFoundException {
        var bytes=resources.get(path);if(bytes==null)throw new FileNotFoundException();return bytes;
    }
    private static String hash(byte[] bytes)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
