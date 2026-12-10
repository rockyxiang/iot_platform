package com.iot.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "iot.mqtt")
public class MqttProperties {

    private boolean enabled = true;
    private String host = "localhost";
    private int port = 51883;
    private String clientId = "iot-backend-worker-1";
    private String username = "iot-backend";
    private String password = "backend_super_secret";
    private String shareGroup = "iot-backend";
    private long commandTimeoutMs = 5000L;
    private long offlineTimeoutSeconds = 180L;
    private long offlineCheckIntervalMs = 30000L;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getShareGroup() {
        return shareGroup;
    }

    public void setShareGroup(String shareGroup) {
        this.shareGroup = shareGroup;
    }

    public long getCommandTimeoutMs() {
        return commandTimeoutMs;
    }

    public void setCommandTimeoutMs(long commandTimeoutMs) {
        this.commandTimeoutMs = commandTimeoutMs;
    }

    public long getOfflineTimeoutSeconds() {
        return offlineTimeoutSeconds;
    }

    public void setOfflineTimeoutSeconds(long offlineTimeoutSeconds) {
        this.offlineTimeoutSeconds = offlineTimeoutSeconds;
    }

    public long getOfflineCheckIntervalMs() {
        return offlineCheckIntervalMs;
    }

    public void setOfflineCheckIntervalMs(long offlineCheckIntervalMs) {
        this.offlineCheckIntervalMs = offlineCheckIntervalMs;
    }
}
