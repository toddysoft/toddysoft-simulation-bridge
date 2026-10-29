/*
 * Copyright 2026 Christofer Dutz
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.toddysoft.simulationbridge;

import com.toddysoft.simulationbridge.config.ConfigException;
import com.toddysoft.simulationbridge.config.ConfigService;
import com.toddysoft.simulationbridge.config.ConfigStore;
import com.toddysoft.simulationbridge.config.Settings;
import com.toddysoft.simulationbridge.config.SettingsStore;
import com.toddysoft.simulationbridge.engine.Drivers;
import com.toddysoft.simulationbridge.engine.Engine;
import com.toddysoft.simulationbridge.model.Config;
import com.toddysoft.simulationbridge.state.BridgeState;
import com.toddysoft.simulationbridge.state.StateStore;
import com.toddysoft.simulationbridge.web.Api;
import com.toddysoft.simulationbridge.web.Auth;
import com.toddysoft.simulationbridge.web.Server;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.concurrent.CountDownLatch;

/**
 * The multi-PLC bridge: loads settings and configuration from the data directory, opens the
 * connections, bridges the mappings and serves the web UI.
 *
 * <pre>
 * java -jar toddysoft-bridge-factory-io.jar [run] [--data &lt;dir&gt;] [--port &lt;n&gt;]
 * java -jar toddysoft-bridge-factory-io.jar set-password [--data &lt;dir&gt;]
 * </pre>
 *
 * Exit codes: 0 normal stop, 1 error, 2 usage error.
 */
public final class Bridge implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(Bridge.class);

    private final Path dataDir;
    private final Settings settings;
    private final ConfigStore configStore;
    private final StateStore state;
    private final Drivers drivers;
    private final Engine engine;
    private final ConfigService configService;
    private final Server server;

    private Bridge(Path dataDir, Settings settings, StateStore state, Drivers drivers, Engine engine,
                   ConfigStore configStore, Server server) {
        this.dataDir = dataDir;
        this.settings = settings;
        this.state = state;
        this.configStore = configStore;
        this.drivers = drivers;
        this.engine = engine;
        this.configService = new ConfigService(configStore, engine, state);
        this.server = server;
    }

    /**
     * Starts a bridge.
     *
     * @param port the HTTP port, {@code 0} for an ephemeral one, negative for the one in the settings
     */
    public static Bridge start(Path dataDir, int port) throws IOException, ConfigException {
        Settings settings = new SettingsStore(dataDir).load();
        if (port >= 0) {
            settings = settings.withPort(port);
        }
        SSLContext tls = access(dataDir, settings);
        StateStore state = new StateStore();
        Drivers drivers = new Drivers(dataDir.resolve("drivers"));
        Engine engine = new Engine(drivers, state);
        ConfigStore configStore = new ConfigStore(dataDir);
        Server server = new Server(settings.http().bind(), settings.http().port(), settings.remote().isEnabled(), tls);
        Auth auth = settings.remote().isEnabled() ? new Auth(dataDir, settings) : null;
        Bridge bridge = new Bridge(dataDir, settings, state, drivers, engine, configStore, server);
        try {
            Config config = configStore.load().orElse(Config.empty());
            engine.apply(config);
            LOGGER.info("configuration: {} connection(s), {} mapping(s){}", config.connections().size(),
                config.mappings().size(), config.paused() ? ", paused" : "");
        } catch (ConfigException e) {
            LOGGER.error("configuration not loaded, bridging stopped: {}", e.getMessage());
            state.bridge(new BridgeState(false, null, e.getMessage()));
        }
        Api.register(server, bridge.configService, engine, state, auth);
        server.start();
        return bridge;
    }

    /**
     * Checks the access settings: local only unless remote access is enabled; remote
     * access needs a password and HTTPS, plain HTTP only as an explicit, warned downgrade.
     *
     * @return the TLS context, or {@code null} for HTTP
     */
    private static SSLContext access(Path dataDir, Settings settings) throws ConfigException {
        String bind = settings.http().bind();
        if (!settings.remote().isEnabled()) {
            if (!isLoopback(bind)) {
                throw new ConfigException("http.bind is " + bind + " but remote access is off; set remote.enabled "
                    + "(with a password and HTTPS) to accept connections from other machines");
            }
            return null;
        }
        if (settings.auth().passwordHash() == null) {
            throw new ConfigException("remote.enabled needs a password: run 'toddysoft-bridge-factory-io set-password' first");
        }
        if (settings.tls().keyStore() == null) {
            if (!settings.remote().isAllowHttp()) {
                throw new ConfigException("remote.enabled needs HTTPS: set tls.keyStore and tls.keyStorePassword, or "
                    + "allow plain HTTP explicitly with remote.allowHttp");
            }
            LOGGER.warn("remote access without HTTPS (remote.allowHttp): the password and all values cross the "
                + "network unencrypted");
            return null;
        }
        Path keyStore = dataDir.resolve(settings.tls().keyStore());
        try (InputStream in = Files.newInputStream(keyStore)) {
            char[] password = settings.tls().keyStorePassword() == null ? new char[0]
                : settings.tls().keyStorePassword().toCharArray();
            KeyStore store = KeyStore.getInstance(settings.tls().keyStoreType());
            store.load(in, password);
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(store, password);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(kmf.getKeyManagers(), null, null);
            return context;
        } catch (IOException | GeneralSecurityException e) {
            throw new ConfigException("cannot use the key store " + keyStore + ": " + e.getMessage(), e);
        }
    }

    private static boolean isLoopback(String bind) throws ConfigException {
        try {
            return InetAddress.getByName(bind).isLoopbackAddress();
        } catch (UnknownHostException e) {
            throw new ConfigException("http.bind: unknown address " + bind, e);
        }
    }

    public URI uri() {
        return server.uri();
    }

    public InetSocketAddress address() {
        return server.address();
    }

    public StateStore state() {
        return state;
    }

    public Engine engine() {
        return engine;
    }

    public ConfigService configService() {
        return configService;
    }

    public Path dataDir() {
        return dataDir;
    }

    @Override
    public void close() {
        server.close();
        engine.close();
        try {
            drivers.close();
        } catch (IOException e) {
            LOGGER.warn("closing the driver class loader: {}", e.toString());
        }
    }

    // ---------------------------------------------------------------------------------------------

    public static void main(String[] args) {
        System.exit(run(args));
    }

    static int run(String[] args) {
        String command = "run";
        Path data = Path.of("bridge-data");
        int port = -1;
        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "run", "set-password" -> command = args[i];
                    case "--data" -> data = Path.of(value(args, ++i, "--data"));
                    case "--port" -> port = Integer.parseInt(value(args, ++i, "--port"));
                    case "--help", "-h" -> {
                        System.out.println(usage());
                        return 0;
                    }
                    default -> throw new IllegalArgumentException("unknown argument '" + args[i] + "'");
                }
            }
        } catch (IllegalArgumentException e) {
            System.err.println("error: " + e.getMessage());
            System.err.println(usage());
            return 2;
        }
        try {
            if (command.equals("set-password")) {
                return BridgeCommands.setPassword(data);
            }
            Bridge bridge = start(data, port);
            CountDownLatch stopped = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                bridge.close();
                stopped.countDown();
            }, "bridge-shutdown"));
            stopped.await();
            return 0;
        } catch (Exception e) {
            System.err.println("error: " + e.getMessage());
            return 1;
        }
    }

    private static String value(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[index];
    }

    static String usage() {
        return """
            Usage: toddysoft-bridge-factory-io [run] [--data <dir>] [--port <n>]
                   toddysoft-bridge-factory-io set-password [--data <dir>]
            (or: java --enable-native-access=ALL-UNNAMED -cp "lib/*:drivers/*" com.toddysoft.simulationbridge.Bridge ...)

              --data <dir>  data directory with config.json, settings.json and drivers/ (default ./bridge-data)
              --port <n>    HTTP port (default from settings.json, 8085)
            """;
    }
}
