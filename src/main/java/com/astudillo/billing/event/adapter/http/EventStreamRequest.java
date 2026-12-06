package com.astudillo.billing.event.adapter.http;

import com.astudillo.billing.event.application.EventFeedService.Start;
import jakarta.enterprise.context.RequestScoped;

@RequestScoped
public class EventStreamRequest {
    private Start start;
    void authorize(Start value){this.start=value;}
    Start start(){
        if(start==null)throw new IllegalStateException("Stream authorization did not run.");
        return start;
    }
}
