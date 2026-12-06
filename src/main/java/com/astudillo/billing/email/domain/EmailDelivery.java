package com.astudillo.billing.email.domain;

import java.time.Instant;
import java.util.UUID;

/** No recipient or attachment is duplicated in delivery metadata. */
public record EmailDelivery(UUID id,UUID tenantId,UUID documentId,UUID jobId,String idempotencyHash,String messageId,
                            Status status,int attempts,Instant createdAt,Instant updatedAt,Instant lastAttemptAt,
                            Instant sentAt,UUID sendToken,Instant sendStartedAt){
    public enum Status{QUEUED,SENT,FAILED,REVIEW_REQUIRED}
    public static EmailDelivery queued(UUID id,UUID tenant,UUID document,UUID job,String digest,String messageId,Instant now){
        return new EmailDelivery(id,tenant,document,job,digest,messageId,Status.QUEUED,0,now,now,null,null,null,null);
    }
    public EmailDelivery start(UUID token,Instant at){
        if(status!=Status.QUEUED||sendToken!=null)throw new IllegalStateException("Email is not available for a new handoff.");
        return new EmailDelivery(id,tenantId,documentId,jobId,idempotencyHash,messageId,status,attempts+1,createdAt,at,at,null,token,at);
    }
    /** Clear the marker only for a proven pre-handoff transient failure. */
    public EmailDelivery safelyRetry(Instant at){
        if(status!=Status.QUEUED||sendToken==null)throw new IllegalStateException("Email handoff marker is unavailable.");
        return new EmailDelivery(id,tenantId,documentId,jobId,idempotencyHash,messageId,status,attempts,createdAt,at,lastAttemptAt,null,null,null);
    }
    public EmailDelivery terminal(Status next,Instant at){
        if(status!=Status.QUEUED||next==Status.QUEUED)throw new IllegalStateException("Invalid delivery state transition.");
        return new EmailDelivery(id,tenantId,documentId,jobId,idempotencyHash,messageId,next,attempts,createdAt,at,lastAttemptAt,
                next==Status.SENT?at:null,sendToken,sendStartedAt);
    }
}
