package com.czit.ai;

import org.springframework.stereotype.Component;

/** Chooses the configured Spring AI model or the local demonstration engine. */
@Component
public class LlmRouter {
    private final AiProperties properties;
    private final LlmClient remoteClient;
    private final OfflineReplyClient offlineClient;

    public LlmRouter(AiProperties properties, OfflineReplyClient offlineClient) {
        this.properties = properties;
        this.offlineClient = offlineClient;
        this.remoteClient = properties.hasApiKey() ? new SpringAiDeepSeekClient(properties) : null;
    }

    public LlmClient active() {
        return remoteClient == null ? offlineClient : remoteClient;
    }

    public OfflineReplyClient offline() {
        return offlineClient;
    }

    public boolean isRemote() {
        return remoteClient != null;
    }

    public String describe() {
        return isRemote() ? "Spring AI · " + properties.getModel() : offlineDescription();
    }

    public String offlineDescription() {
        return "本地搭配策略";
    }
}
