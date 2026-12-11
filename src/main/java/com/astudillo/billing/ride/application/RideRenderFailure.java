package com.astudillo.billing.ride.application;

/** No fiscal payload, file path or renderer diagnostic is included in the message. */
public final class RideRenderFailure extends RuntimeException {
    public enum Kind { INVALID_EVIDENCE, RENDER_FAILED }
    private final Kind kind;
    public RideRenderFailure(Kind kind){super("Local RIDE rendering could not complete.");this.kind=kind;}
    public Kind kind(){return kind;}
}
