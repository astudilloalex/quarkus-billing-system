package com.astudillo.billing.email.application;

import com.astudillo.billing.email.domain.EmailDelivery;
import io.smallrye.mutiny.Uni;
import java.util.*;

public interface EmailDeliveryRepository {
    Uni<Optional<EmailDelivery>> findDelivery(UUID tenant,UUID document,UUID id);
    Uni<Optional<EmailDelivery>> findByKey(UUID tenant,UUID document,String digest);
    Uni<Optional<EmailDelivery>> lockForJob(UUID tenant,UUID job);
    Uni<EmailDelivery> insert(EmailDelivery delivery);
    Uni<EmailDelivery> update(EmailDelivery delivery);
}
