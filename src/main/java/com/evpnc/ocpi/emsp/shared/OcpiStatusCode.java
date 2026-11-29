package com.evpnc.ocpi.emsp.shared;

/**
 * Standard OCPI 2.2.1 status codes returned inside the OCPI response envelope.
 */
public final class OcpiStatusCode {

    public static final int SUCCESS = 1000;
    public static final int CLIENT_ERROR = 2000;
    public static final int INVALID_PARAMETERS = 2001;
    public static final int NOT_ENOUGH_INFORMATION = 2002;
    public static final int UNKNOWN_LOCATION = 2003;
    public static final int UNKNOWN_TOKEN = 2004;
    public static final int SERVER_ERROR = 3000;
    public static final int CREDENTIALS_ERROR = 4001;

    private OcpiStatusCode() {
    }
}
