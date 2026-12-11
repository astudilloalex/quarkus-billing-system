package com.astudillo.billing.sri.adapter.soap;

import com.astudillo.billing.shared.domain.SriEnvironment;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;

record SoapSettings(Service reception,Service authorization,int maxResponseBytes) {
    SoapSettings {
        Objects.requireNonNull(reception);Objects.requireNonNull(authorization);
        if(maxResponseBytes<1024 || maxResponseBytes>32*1024*1024)
            throw new IllegalArgumentException("Invalid SRI response size limit.");
    }
    Service service(SoapOperation operation){return operation==SoapOperation.RECEPTION?reception:authorization;}

    record Service(URI test,URI production,Duration connectTimeout,Duration readTimeout) {
        Service {
            validateAddress(test);validateAddress(production);
            validateTimeout(connectTimeout);validateTimeout(readTimeout);
        }
        URI address(SriEnvironment environment){return environment==SriEnvironment.TEST?test:production;}
        private static void validateAddress(URI uri) {
            if(uri==null || uri.getHost()==null || uri.getUserInfo()!=null || uri.getFragment()!=null ||
                    !("https".equalsIgnoreCase(uri.getScheme())||"http".equalsIgnoreCase(uri.getScheme())))
                throw new IllegalArgumentException("Invalid trusted SRI service address.");
        }
        private static void validateTimeout(Duration value) {
            if(value==null || value.toMillis()<1 || value.compareTo(Duration.ofMinutes(10))>0)
                throw new IllegalArgumentException("SRI deadlines must be positive and at most ten minutes.");
        }
    }
}
