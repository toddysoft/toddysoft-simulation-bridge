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

package com.toddysoft.factoryio.bridge;

import com.toddysoft.factoryio.bridge.config.ConfigException;
import com.toddysoft.factoryio.bridge.config.ConfigService;
import com.toddysoft.factoryio.bridge.config.ConfigStore;
import com.toddysoft.factoryio.bridge.config.Settings;
import com.toddysoft.factoryio.bridge.config.SettingsStore;
import com.toddysoft.factoryio.bridge.engine.Drivers;
import com.toddysoft.factoryio.bridge.engine.Engine;
import com.toddysoft.factoryio.bridge.model.Config;
import com.toddysoft.factoryio.bridge.state.BridgeState;
import com.toddysoft.factoryio.bridge.state.StateStore;
import com.toddysoft.factoryio.bridge.web.Api;
import com.toddysoft.factoryio.bridge.web.Server;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

/**
 * The multi-PLC bridge: loads settings and configuration from the data directory, opens the
 * connections, bridges the mappings and serves the web UI.
 *
 * <pre>
 * java -jar factory-io-bridge.jar [run] [--data &lt;dir&gt;] [--port &lt;n&gt;]
 * java -jar factory-io-bridge.jar set-password [--data &lt;dir&gt;]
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
        StateStore state = new StateStore();
        Drivers drivers = new Drivers(dataDir.resolve("drivers"));
        Engine engine = new Engine(drivers, state);
        ConfigStore configStore = new ConfigStore(dataDir);
        Server server = new Server(settings.http().bind(), settings.http().port(), settings.remote().isEnabled(), null);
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
        Api.register(server, bridge.configService, engine, state);
        server.start();
        return bridge;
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
                System.err.println("error: set-password is not available yet");
                return 1;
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
            Usage: java -jar factory-io-bridge.jar [run] [--data <dir>] [--port <n>]
                   java -jar factory-io-bridge.jar set-password [--data <dir>]

              --data <dir>  data directory with config.json, settings.json and drivers/ (default ./bridge-data)
              --port <n>    HTTP port (default from settings.json, 8085)
            """;
    }
}
