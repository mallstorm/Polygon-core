package org.telegram.messenger.telepremium.aicenter;

import java.util.concurrent.atomic.AtomicBoolean;

/** An immutable UI/privacy boundary around a report, with cancellation owned by this request. */
public final class CenterReportRequest {
    private final int viewRevision;
    private final long privacyEpoch;
    public final AtomicBoolean cancelled = new AtomicBoolean();

    public CenterReportRequest(int viewRevision, long privacyEpoch) {
        this.viewRevision = viewRevision;
        this.privacyEpoch = privacyEpoch;
    }

    public boolean permits(int currentViewRevision, long currentPrivacyEpoch, boolean visible) {
        return visible && !cancelled.get() && viewRevision == currentViewRevision
                && privacyEpoch == currentPrivacyEpoch;
    }
}
