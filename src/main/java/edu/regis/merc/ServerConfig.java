package edu.regis.merc;

import java.io.IOException;

public class ServerConfig extends Config {
    public static final String DEFAULT_RESOURCE = "/server.properties";
    public static final int DEFAULT_PORT = 53640;
    public static final int TLS_PORT = 53641;
    public static final int DEFAULT_MAX_INCORRECT_ATTEMPTS = 3;
    public static final int DEFAULT_MAX_HINTS = 2;
    private static final String MAX_INCORRECT_ATTEMPTS = "tutoring.maxIncorrectAttempts";
    private static final String MAX_HINTS = "tutoring.maxHints";

    public ServerConfig() throws IOException {
        this(null);
    }

    public ServerConfig(String externalFile) throws IOException {
        load(DEFAULT_RESOURCE, externalFile);
        getPort();
        getMaxIncorrectAttempts();
        getMaxHints();
    }

    public int getPort() {
        return getPort("server.port", isTls() ? TLS_PORT : DEFAULT_PORT);
    }

    @Override
    protected boolean acceptsAdditionalKey(String key) {
        return MAX_INCORRECT_ATTEMPTS.equals(key) || MAX_HINTS.equals(key);
    }

    public int getMaxIncorrectAttempts() {
        return limit(MAX_INCORRECT_ATTEMPTS, DEFAULT_MAX_INCORRECT_ATTEMPTS);
    }

    public int getMaxHints() {
        return limit(MAX_HINTS, DEFAULT_MAX_HINTS);
    }

    private int limit(String key, int defaultValue) {
        try {
            int value = Integer.parseInt(props.getProperty(key, Integer.toString(defaultValue)).trim());
            if (value >= 0) return value;
        } catch (NumberFormatException ex) {
            // Report the property rather than echoing the invalid input.
        }
        throw new IllegalArgumentException(key + " must be a non-negative integer.");
    }
}
