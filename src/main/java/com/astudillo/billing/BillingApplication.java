package com.astudillo.billing;

import jakarta.ws.rs.ApplicationPath;
import jakarta.ws.rs.core.Application;

/** Reserves the versioned base path for business resources. */
@ApplicationPath("/api/v1")
public class BillingApplication extends Application {
}
