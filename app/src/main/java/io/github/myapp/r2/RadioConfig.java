package io.github.myapp.r2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class RadioConfig {
    private final String publicDomain;
    private final String marqueeText;
    private final long marqueeStartSec;
    private final int intervalMin;
    private final int intervalMax;
    private final String sessionId;
    private final String sessionTitle;
    private final long mainStartSec;
    private final long mainEndSec;
    private final int warmupLeadSeconds;
    private final List<PlaylistItem> playlist;
    private final String warmupVideoKey;
    private final String mainVideoKey;
    private final String cooldownVideoKey;

    public RadioConfig(String publicDomain, String marqueeText, long marqueeStartSec, int intervalMin,
            int intervalMax, String sessionId, String sessionTitle, long mainStartSec, long mainEndSec,
            int warmupLeadSeconds, List<PlaylistItem> playlist, String warmupVideoKey,
            String mainVideoKey, String cooldownVideoKey) {
        this.publicDomain = safe(publicDomain);
        this.marqueeText = safe(marqueeText);
        this.marqueeStartSec = marqueeStartSec;
        this.intervalMin = intervalMin;
        this.intervalMax = intervalMax;
        this.sessionId = safe(sessionId);
        this.sessionTitle = safe(sessionTitle);
        this.mainStartSec = mainStartSec;
        this.mainEndSec = mainEndSec;
        this.warmupLeadSeconds = warmupLeadSeconds;
        this.playlist = playlist == null
                ? Collections.<PlaylistItem>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(playlist));
        this.warmupVideoKey = safe(warmupVideoKey);
        this.mainVideoKey = safe(mainVideoKey);
        this.cooldownVideoKey = safe(cooldownVideoKey);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    public String getPublicDomain() { return publicDomain; }
    public String getMarqueeText() { return marqueeText; }
    public long getMarqueeStartSec() { return marqueeStartSec; }
    public int getIntervalMin() { return intervalMin; }
    public int getIntervalMax() { return intervalMax; }
    public String getSessionId() { return sessionId; }
    public String getSessionTitle() { return sessionTitle; }
    public long getMainStartSec() { return mainStartSec; }
    public long getMainEndSec() { return mainEndSec; }
    public int getWarmupLeadSeconds() { return warmupLeadSeconds; }
    public List<PlaylistItem> getPlaylist() { return playlist; }
    public String getWarmupVideoKey() { return warmupVideoKey; }
    public String getMainVideoKey() { return mainVideoKey; }
    public String getCooldownVideoKey() { return cooldownVideoKey; }
}
