package com.astudillo.billing.certificate.adapter.crypto;

import com.astudillo.billing.certificate.application.*;
import com.astudillo.billing.certificate.domain.*;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.shared.adapter.crypto.ApplicationEncryption;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.*;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;

@ApplicationScoped
public class JdkCertificateProtector implements CertificateProtector {
    private final ApplicationEncryption encryption;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public JdkCertificateProtector(ApplicationEncryption encryption,Clock clock) {
        this.encryption=encryption;
        this.clock=clock;
    }

    @Override
    public Uni<ProtectedCertificate> protect(UUID tenant, UUID issuer, UUID version, byte[] archive, char[] password) {
        return VertxContextSupport.executeBlocking(() -> {
            var signer=Pkcs12Inspector.parse(version,archive,password,clock);
            var cert=signer.certificate();
            var meta=new CertificateMetadata(version,issuer,true,cert.getSubjectX500Principal().getName(),
                    cert.getSerialNumber().toString(16),cert.getNotBefore().toInstant(),cert.getNotAfter().toInstant(),
                    Pkcs12Inspector.fingerprint(cert));
            byte[] nonce=new byte[12]; random.nextBytes(nonce);
            // A single versioned encrypted envelope contains the password and original PKCS#12 bytes.
            byte[] clear = new byte[4 + password.length * 2 + archive.length];
            try {
                var buffer=java.nio.ByteBuffer.wrap(clear);
                buffer.putInt(password.length);
                for(char c:password) buffer.putChar(c);
                buffer.put(archive);
                return new ProtectedCertificate(tenant,meta,nonce,encryption.encrypt(nonce,scope(tenant,issuer,version),clear));
            } finally { Arrays.fill(clear,(byte)0); }
        });
    }

    @Override
    public Uni<SigningIdentity> unlock(ProtectedCertificate stored) {
        return VertxContextSupport.executeBlocking(() -> {
            byte[] clear = null, archive = null;
            char[] password = null;
            try {
                var meta=stored.metadata();
                clear=encryption.decrypt(stored.nonce(),scope(stored.tenantId(),meta.issuerId(),meta.id()),stored.ciphertext());
                var buffer=java.nio.ByteBuffer.wrap(clear);
                int length=buffer.getInt();
                if(length<0 || length>4096 || length>buffer.remaining()/2) throw new IllegalArgumentException();
                password=new char[length];
                for(int i=0;i<length;i++) password[i]=buffer.getChar();
                archive=new byte[buffer.remaining()]; buffer.get(archive);
                var signer=Pkcs12Inspector.parse(meta.id(),archive,password,clock);
                if(!meta.sha256Fingerprint().equals(Pkcs12Inspector.fingerprint(signer.certificate())))
                    throw new IllegalArgumentException();
                return signer;
            } catch (Exception failure) {
                throw new UseCaseFailure(UseCaseFailure.Kind.CONFLICT,"SIGNER_UNAVAILABLE",
                        "The active signing credential is not usable.");
            } finally {
                if(clear!=null) Arrays.fill(clear,(byte)0);
                if(archive!=null) Arrays.fill(archive,(byte)0);
                if(password!=null) Arrays.fill(password,'\0');
            }
        });
    }

    private static String scope(UUID tenant,UUID issuer,UUID version){
        return "billing-pkcs12-v1/"+tenant+"/"+issuer+"/"+version;
    }
}
