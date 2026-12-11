package com.fleetpro.document;

/** Indian vehicle and driver documents. {@code vehicle}/{@code driver}: who the type normally belongs to. */
public enum DocumentType {
    RC("Registration certificate (RC)", true, false),
    INSURANCE("Insurance", true, false),
    FITNESS("Fitness certificate", true, false),
    PUC("Pollution under control (PUC)", true, false),
    PERMIT("Permit", true, false),
    ROAD_TAX("Road tax", true, false),
    LICENCE("Driving licence", false, true),
    PHOTO("Photo", true, true),
    OTHER("Other", true, true);

    private final String label;
    private final boolean vehicle;
    private final boolean driver;

    DocumentType(String label, boolean vehicle, boolean driver) {
        this.label = label;
        this.vehicle = vehicle;
        this.driver = driver;
    }

    public String label() { return label; }
    public boolean forVehicle() { return vehicle; }
    public boolean forDriver() { return driver; }
}
