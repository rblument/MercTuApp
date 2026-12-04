package edu.regis.merc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@org.junit.jupiter.api.parallel.ResourceLock("console-and-loggers")
class TlsConfigTest {
    @TempDir Path directory;

    private String file(String text) throws IOException {
        Path file = Files.createTempFile(directory, "config-", ".properties");
        Files.writeString(file, text);
        return file.toString();
    }

    @Test void tutoringLimitsDefaultAndAllowServerOverridesIncludingZero() throws Exception {
        ServerConfig defaults = new ServerConfig();
        assertEquals(3, defaults.getMaxIncorrectAttempts());
        assertEquals(2, defaults.getMaxHints());
        String overrides = file("tutoring.maxIncorrectAttempts=0\ntutoring.maxHints=5\n");
        ServerConfig config = new ServerConfig(overrides);
        assertEquals(0, config.getMaxIncorrectAttempts());
        assertEquals(5, config.getMaxHints());
        assertEquals(ClientConfig.DEFAULT_PORT, new ClientConfig(overrides).getPort());
    }

    @Test void invalidTutoringLimitsFailAtStartup() throws Exception {
        for (String key : new String[] {"tutoring.maxIncorrectAttempts", "tutoring.maxHints"}) {
            for (String value : new String[] {"", "-1", "invalid", "2147483648"}) {
                String path = file(key + "=" + value);
                IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> new ServerConfig(path));
                assertTrue(ex.getMessage().contains(key));
            }
        }
    }

    @Test void defaultsPreservePlaintextAndTlsSelects53641() throws Exception {
        assertFalse(new ClientConfig().isTls());
        assertEquals(53640, new ClientConfig().getPort());
        assertEquals(53640, new ServerConfig().getPort());
        String tls = file("server.tls=true\n");
        assertTrue(new ClientConfig(tls).isTls());
        assertEquals(53641, new ClientConfig(tls).getPort());
        assertEquals(53641, new ServerConfig(tls).getPort());
    }

    @Test void externalDestinationAndExplicitPortOverrideTlsDefault() throws Exception {
        String file = file("server.tls=true\nserver.host=remote.example\nserver.port=12345\n");
        assertEquals("remote.example", new ClientConfig(file).getHost());
        assertEquals(12345, new ClientConfig(file).getPort());
        assertEquals(12345, new ServerConfig(file).getPort());
    }

    @Test
    void invalidTlsPortsAndHostsFailEarly() throws Exception {
        for (String text : new String[] {
                "server.tls=secret",
                "server.port=0",
                "server.port=65536",
                "server.port=secret",
                "server.host=bad host"
        }) {
            String path = file(text);
            IllegalArgumentException error = assertThrows(
                    IllegalArgumentException.class,
                    () -> new ClientConfig(path)
            );
            assertFalse(error.getMessage().contains("secret"));
        }
    }

    @Test void missingExternalConfigCannotFallBackToPlaintext() {
        String missing = directory.resolve("missing").toString();
        IOException client = assertThrows(IOException.class, () -> new ClientConfig(missing));
        IOException server = assertThrows(IOException.class, () -> new ServerConfig(missing));
        for (IOException failure : new IOException[] {client, server}) {
            assertTrue(failure.getMessage().contains(missing));
            assertInstanceOf(java.io.FileNotFoundException.class, failure.getCause());
        }
    }

    @Test void blankHostAndPortPreserveSeparationDefaultsForBothTransports() throws Exception {
        for (boolean tls : new boolean[] {false, true}) {
            String path = file("server.host=   \nserver.port=   \nserver.tls=" + tls + "\n");
            assertEquals("localhost", new ClientConfig(path).getHost());
            assertEquals(tls ? 53641 : 53640, new ClientConfig(path).getPort());
            assertEquals(tls ? 53641 : 53640, new ServerConfig(path).getPort());
        }
    }

    @Test void separationStillRejectsConflictingStartupModes() throws Exception {
        java.lang.reflect.Method parse = MercApp.class.getDeclaredMethod("parseArgs", String[].class);
        parse.setAccessible(true);
        for (String[] args : new String[][] {{"--server", "--client"}, {"--client", "--server"}}) {
            java.lang.reflect.InvocationTargetException error = assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> parse.invoke(null, (Object) args));
            assertInstanceOf(IllegalArgumentException.class, error.getCause());
        }
    }

    @Test void unknownTlsPropertiesFailForBothRolesWithoutExposingValues() throws Exception {
        for (String key : new String[] {"server.tsl", "server.ssl", "client.tls", "server.tls.enabled",
                "Server.TLS", "javax.net.ssl.trustStore", "tutoring.maxHint"}) {
            String path = file(key + "=sensitive-value\n");
            IllegalArgumentException client = assertThrows(IllegalArgumentException.class, () -> new ClientConfig(path));
            IllegalArgumentException server = assertThrows(IllegalArgumentException.class, () -> new ServerConfig(path));
            assertTrue(client.getMessage().contains("server.tls"));
            assertTrue(client.getMessage().contains("'" + key + "'"));
            assertTrue(server.getMessage().contains("'" + key + "'"));
            assertFalse(client.getMessage().contains("sensitive-value"));
            assertFalse(server.getMessage().contains("sensitive-value"));
        }
    }

    @Test void unsupportedTlsOptionsFailInsteadOfStartingPlaintext() throws Exception {
        java.lang.reflect.Method parse = MercApp.class.getDeclaredMethod("parseArgs", String[].class);
        parse.setAccessible(true);
        for (String option : new String[] {"--tls", "--tls=true", "--ssl", "--tsl", "--server.tls=true",
                "-Djavax.net.ssl.trustStore=sensitive-value"}) {
            java.lang.reflect.InvocationTargetException error = assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> parse.invoke(null, (Object) new String[] {"--client", option}));
            IllegalArgumentException cause = assertInstanceOf(IllegalArgumentException.class, error.getCause());
            assertTrue(cause.getMessage().contains("server.tls=true"));
            assertFalse(cause.getMessage().contains("sensitive-value"));
        }
    }

    @Test void sharedValidConfigurationPreservesPlaintextTlsAndAllStartupModes() throws Exception {
        java.lang.reflect.Method parse = MercApp.class.getDeclaredMethod("parseArgs", String[].class);
        parse.setAccessible(true);
        for (boolean tls : new boolean[] {false, true}) {
            String path = file("server.host=localhost\nserver.port=12345\nserver.tls=" + tls
                    + "\ntutoring.maxIncorrectAttempts=0\ntutoring.maxHints=5\n");
            assertEquals(tls, new ClientConfig(path).isTls());
            assertEquals(tls, new ServerConfig(path).isTls());
            assertEquals(12345, new ClientConfig(path).getPort());
            assertEquals(12345, new ServerConfig(path).getPort());
            assertEquals("BOTH", parse.invoke(null, (Object) new String[] {"--config=" + path}).toString());
            var field = MercApp.class.getDeclaredField("serverConfig");
            field.setAccessible(true);
            ServerConfig loaded = (ServerConfig) field.get(null);
            assertEquals(0, loaded.getMaxIncorrectAttempts());
            assertEquals(5, loaded.getMaxHints());
            assertEquals("CLIENT", parse.invoke(null, (Object) new String[] {"--client", "--config=" + path}).toString());
            assertEquals("SERVER", parse.invoke(null, (Object) new String[] {"--server", "--config=" + path}).toString());
        }
        assertEquals("BOTH", parse.invoke(null, (Object) new String[0]).toString());
    }
    @Test void existingStartupModesLoadExternalTlsConfigInEitherArgumentOrder() throws Exception {
        java.lang.reflect.Method parse = MercApp.class.getDeclaredMethod("parseArgs", String[].class);
        parse.setAccessible(true);
        String path = file("server.tls=true\nserver.host=remote.example\n");
        for (String mode : new String[] {"--client", "--server"}) {
            for (String[] args : new String[][] {{mode, "--config=" + path}, {"--config=" + path, mode}}) {
                Object result = parse.invoke(null, (Object) args);
                assertEquals(mode.equals("--client") ? "CLIENT" : "SERVER", result.toString());
                java.lang.reflect.Field field = MercApp.class.getDeclaredField(mode.equals("--client") ? "clientConfig" : "serverConfig");
                field.setAccessible(true);
                Config config = (Config) field.get(null);
                assertTrue(config.isTls());
                assertEquals(53641, config.getPort());
            }
        }
    }

}
