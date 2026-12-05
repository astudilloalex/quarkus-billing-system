package com.astudillo.billing.signature.adapter.crypto;

import com.astudillo.billing.certificate.application.CertificateProtector;
import com.astudillo.billing.certificate.application.CertificateRepository;
import com.astudillo.billing.shared.application.UseCaseFailure;
import com.astudillo.billing.signature.application.FiscalSigner;
import com.astudillo.billing.signature.application.SigningFailure;
import static com.astudillo.billing.signature.application.SigningFailure.Kind.*;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.util.UUID;

@ApplicationScoped
public class JdkXadesBesSigner implements FiscalSigner {
    private final CertificateRepository credentials;
    private final CertificateProtector protector;
    private final XadesBesEngine engine;

    public JdkXadesBesSigner(CertificateRepository credentials,CertificateProtector protector,Clock clock){
        this.credentials=credentials;this.protector=protector;this.engine=new XadesBesEngine(clock);
    }

    @Override public Uni<Signed> sign(UUID tenant,UUID issuer,UUID certificateVersion,byte[] unsignedXml) {
        if(tenant==null||issuer==null||certificateVersion==null)return Uni.createFrom().failure(unavailable());
        byte[] copy=unsignedXml==null?null:unsignedXml.clone();
        // The exact selected version must remain usable. Rotation/deactivation
        // never silently replaces it with another issuer credential.
        return credentials.activeVersion(tenant,issuer,certificateVersion)
                .chain(value->value.isEmpty()?Uni.createFrom().failure(unavailable()):
                        protector.unlock(value.get()).onFailure(UseCaseFailure.class).transform(failure->unavailable()))
                .chain(identity->{
                    if(!certificateVersion.equals(identity.certificateId()))return Uni.createFrom().failure(unavailable());
                    return VertxContextSupport.executeBlocking(()->engine.sign(identity,copy));
                });
    }

    private static SigningFailure unavailable() {
        return new SigningFailure(CREDENTIAL_UNAVAILABLE,"The selected issuer signing credential is unavailable or no longer usable.");
    }
}
