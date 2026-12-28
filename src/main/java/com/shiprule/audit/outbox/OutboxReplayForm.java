package com.shiprule.audit.outbox;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class OutboxReplayForm {

    @NotBlank(message = "Operational replay reason is required")
    @Size(max = 250, message = "Replay reason must be at most 250 characters")
    private String reason = "";

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason == null ? "" : reason.trim();
    }
}
