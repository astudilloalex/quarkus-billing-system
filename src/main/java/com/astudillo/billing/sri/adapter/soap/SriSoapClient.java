package com.astudillo.billing.sri.adapter.soap;

import com.astudillo.billing.numbering.domain.AccessKey;
import com.astudillo.billing.shared.domain.SriEnvironment;
import com.astudillo.billing.sri.application.SriGateway.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.Timeout;

/** Blocking SOAP transport, used exclusively on the worker boundary. */
final class SriSoapClient implements AutoCloseable {
    private final SoapSettings settings;
    private final CloseableHttpClient reception;
    private final CloseableHttpClient authorization;

    SriSoapClient(SoapSettings settings) {
        this.settings=settings;
        this.reception=client(settings.reception());
        this.authorization=client(settings.authorization());
    }

    ReceptionOutcome receive(SriEnvironment environment,String accessKey,byte[] signedXml) {
        var operation=SoapOperation.RECEPTION;
        if(!validKey(environment,accessKey) || signedXml==null || signedXml.length==0 ||
                signedXml.length>16*1024*1024)
            return failure(operation,FailureKind.INVALID_REQUEST,false,null,"A signed receipt and matching fiscal access key are required.");
        var identity=SoapXmlCodec.receiptIdentity(signedXml);
        if(identity==null || !accessKey.equals(identity.accessKey()) || !environment.code().equals(identity.environmentCode()))
            return failure(operation,FailureKind.INVALID_REQUEST,false,null,"The stored receipt identity does not match the selected environment and access key.");
        // Exactly one encoding of the original bytes; the XML is not reserialized.
        return execute(operation,environment,Base64.getEncoder().encodeToString(signedXml),
                response->SoapXmlCodec.reception(accessKey,response.status,response.bytes),
                failure->failure);
    }

    AuthorizationOutcome authorize(SriEnvironment environment,String accessKey) {
        var operation=SoapOperation.AUTHORIZATION;
        if(!validKey(environment,accessKey))
            return failure(operation,FailureKind.INVALID_REQUEST,false,null,"The access key and selected SRI environment do not match.");
        return execute(operation,environment,accessKey,
                response->SoapXmlCodec.authorization(accessKey,response.status,response.bytes),
                failure->failure);
    }

    private <T> T execute(SoapOperation operation,SriEnvironment environment,String value,
                          java.util.function.Function<WireResponse,T> decode,java.util.function.Function<Failure,T> onFailure) {
        HttpPost request=new HttpPost(settings.service(operation).address(environment));
        request.setHeader("SOAPAction","\""+operation.action+"\"");
        request.setHeader("Accept","text/xml");
        request.setEntity(new ByteArrayEntity(SoapXmlCodec.request(operation,value),
                ContentType.create("text/xml",StandardCharsets.UTF_8)));
        var client=operation==SoapOperation.RECEPTION?reception:authorization;
        try(var response=client.executeOpen(null,request,HttpClientContext.create())) {
            int status=response.getCode();
            byte[] bytes;
            if(response.getEntity()==null) bytes=new byte[0];
            else {
                long declared=response.getEntity().getContentLength();
                if(declared>settings.maxResponseBytes())
                    return onFailure.apply(failure(operation,FailureKind.RESPONSE_TOO_LARGE,true,status,"The SRI response exceeded the configured size limit."));
                try(var stream=response.getEntity().getContent()) {
                    bytes=stream.readNBytes(settings.maxResponseBytes()+1);
                }
                if(bytes.length>settings.maxResponseBytes())
                    return onFailure.apply(failure(operation,FailureKind.RESPONSE_TOO_LARGE,true,status,"The SRI response exceeded the configured size limit."));
            }
            return decode.apply(new WireResponse(status,bytes));
        } catch(ConnectTimeoutException timeout) {
            return onFailure.apply(failure(operation,FailureKind.CONNECT_TIMEOUT,false,null,"The SRI connection deadline expired."));
        } catch(SocketTimeoutException timeout) {
            return onFailure.apply(failure(operation,FailureKind.READ_TIMEOUT,true,null,"The SRI response deadline expired."));
        } catch(UnknownHostException|ConnectException|NoRouteToHostException unreachable) {
            return onFailure.apply(failure(operation,FailureKind.CONNECT_FAILURE,false,null,"The SRI service connection could not be established."));
        } catch(IOException interrupted) {
            return onFailure.apply(failure(operation,FailureKind.TRANSPORT_FAILURE,true,null,"The SRI exchange ended without a reliable response."));
        }
    }

    private static boolean validKey(SriEnvironment environment,String key) {
        return environment!=null && AccessKey.valid(key) && environment.code().charAt(0)==key.charAt(23);
    }

    private static Failure failure(SoapOperation operation,FailureKind kind,boolean mayHaveSent,Integer httpStatus,String detail) {
        return new Failure(operation.operation,kind,mayHaveSent && operation==SoapOperation.RECEPTION,httpStatus,detail);
    }

    private static CloseableHttpClient client(SoapSettings.Service configuration) {
        Timeout connect=Timeout.ofMilliseconds(configuration.connectTimeout().toMillis());
        Timeout read=Timeout.ofMilliseconds(configuration.readTimeout().toMillis());
        var connections=PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(connect).setSocketTimeout(read).build())
                .setMaxConnTotal(16).setMaxConnPerRoute(8).build();
        return HttpClients.custom().setConnectionManager(connections)
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(read).setConnectionRequestTimeout(connect)
                        .setAuthenticationEnabled(false).build())
                // A network or SOAP failure is returned, never replayed by the transport.
                .disableAutomaticRetries().disableRedirectHandling().disableCookieManagement().disableAuthCaching()
                .build();
    }

    @Override public void close() throws IOException {
        try {reception.close();} finally {authorization.close();}
    }

    private record WireResponse(int status,byte[] bytes) {}
}
