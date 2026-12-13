package com.swiftletcare.backend.modules.notification.service;

/**
 * A delivery channel for bird tracking threat alerts.
 *
 * <p>Implementations report success only when the remote API accepted the
 * message. Callers use that result to decide whether to retry.</p>
 */
public interface AlertNotifier {

    /** Human readable name used in log lines and delivery results. */
    String channelName();

    /** Sends alert text. Returns true only when the provider accepted it. */
    boolean sendText(String text);

    /** Sends the alert snapshot. Returns true only when the provider accepted it. */
    boolean sendImage(String imageUrl);

    /**
     * Whether this channel has enough configuration to deliver at all. The UI uses
     * it to hide channels that would only lead users into a dead end.
     */
    default boolean isConfigured() {
        return true;
    }

    /**
     * Sends text followed by its snapshot, reporting success only when both were
     * accepted. Used by the operator-facing test endpoint.
     */
    default boolean sendAlertWithImage(String text, String imageUrl) {
        return sendText(text) && sendImage(imageUrl);
    }
}
