package com.mikrolink.app.net;

/** Real values read from the router. A null field means "not available" (UI shows "--"). */
public final class RouterSnapshot {
    public String identity;
    public String version;
    public String boardName;
    public String uptime;
    public Integer cpuLoad;          // percent
    public Long freeMemory;          // bytes
    public Long totalMemory;         // bytes
    public Integer connectedUsers;   // /ip/hotspot/active
    public Integer activeBoxes;      // distinct hotspot profiles with at least one active user
    public boolean hotspotAvailable = true;
}
