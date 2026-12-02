package space.saifun.sshtunnel.tunnel;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.server.MinecraftServer;

import space.saifun.sshtunnel.TunnelLog;
import space.saifun.sshtunnel.config.ForwardSpec;
import space.saifun.sshtunnel.config.TunnelConfig;

/**
 * Owns the tunnel lifecycle: picks a backend, keeps the connection up with exponential backoff and
 * exposes status for the {@code /sshtunnel} command.
 */
public final class TunnelManager {

    public enum State {
        STOPPED,
        DISABLED,
        NOT_CONFIGURED,
        CONNECTING,
        CONNECTED,
        WAITING_TO_RECONNECT
    }

    private final File configFile;
    private final MinecraftServer server;
    private final Object lock = new Object();

    private volatile TunnelConfig config;
    private volatile List<ForwardSpec> forwards = Collections.emptyList();
    private volatile State state = State.STOPPED;
    private volatile String backendName = "-";
    private volatile String lastError;
    private volatile long connectedSince;
    private volatile long nextAttemptAt;
    private volatile int consecutiveFailures;
    private volatile int connectionCount;

    private volatile boolean running;
    private volatile TunnelBackend current;
    private Thread worker;
    private Thread shutdownHook;

    public TunnelManager(File configFile, MinecraftServer server) {
        this.configFile = configFile;
        this.server = server;
    }

    /** (Re)loads the config and starts the tunnel if it is enabled and configured. */
    public synchronized void start() {
        if (worker != null && worker.isAlive()) return;
        TunnelConfig cfg = TunnelConfig.load(configFile);
        config = cfg;
        lastError = null;
        consecutiveFailures = 0;

        if (!cfg.enabled) {
            state = State.DISABLED;
            TunnelLog.LOG.info("SSH tunnel is disabled in {}", configFile.getName());
            return;
        }
        if (!cfg.isUsable()) {
            state = State.NOT_CONFIGURED;
            lastError = String.join("; ", cfg.errors);
            TunnelLog.LOG.warn("SSH tunnel is not configured: {}. Edit {}", lastError, configFile.getPath());
            return;
        }

        forwards = buildForwards(cfg);
        running = true;
        state = State.CONNECTING;
        worker = new Thread(this::run, "SSHTunnel");
        worker.setDaemon(true);
        worker.start();

        if (shutdownHook == null) {
            shutdownHook = new Thread(this::closeCurrent, "SSHTunnel-shutdown");
            Runtime.getRuntime()
                .addShutdownHook(shutdownHook);
        }
    }

    /** Stops the tunnel and waits for the worker thread to finish. */
    public synchronized void stop() {
        running = false;
        synchronized (lock) {
            lock.notifyAll();
        }
        closeCurrent();
        Thread w = worker;
        if (w != null) {
            w.interrupt();
            try {
                w.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread()
                    .interrupt();
            }
        }
        worker = null;
        if (state != State.DISABLED && state != State.NOT_CONFIGURED) state = State.STOPPED;
    }

    public synchronized void restart() {
        stop();
        start();
    }

    /** Final stop when the server shuts down. */
    public synchronized void shutdown() {
        stop();
        if (shutdownHook != null) {
            try {
                Runtime.getRuntime()
                    .removeShutdownHook(shutdownHook);
            } catch (IllegalStateException ignored) {
                // JVM is already shutting down
            }
            shutdownHook = null;
        }
    }

    private void closeCurrent() {
        TunnelBackend b = current;
        if (b != null) b.close();
    }

    private List<ForwardSpec> buildForwards(TunnelConfig cfg) {
        int localPort = cfg.localPort > 0 ? cfg.localPort : server.getServerPort();
        String localHost = cfg.localHost;
        if (localHost.isEmpty()) {
            String serverIp = server.getServerHostname();
            boolean wildcard = serverIp == null || serverIp.trim()
                .isEmpty() || serverIp.equals("0.0.0.0")
                || serverIp.equals("::");
            localHost = wildcard ? "127.0.0.1" : serverIp.trim();
        }
        int remotePort = cfg.remotePort > 0 ? cfg.remotePort : localPort;

        List<ForwardSpec> list = new ArrayList<ForwardSpec>();
        list.add(new ForwardSpec(cfg.remoteBindAddress, remotePort, localHost, localPort));
        list.addAll(cfg.extraForwards);
        return Collections.unmodifiableList(list);
    }

    private TunnelBackend createBackend(TunnelConfig cfg) {
        switch (cfg.backend) {
            case BUILTIN:
                return new JschBackend(cfg);
            case SYSTEM:
                return new SystemSshBackend(cfg);
            default:
                for (File key : KeyFiles.identities(cfg)) {
                    String type = KeyFiles.detectType(key);
                    if (!KeyFiles.builtinSupports(type)) {
                        TunnelLog.LOG.info(
                            "Key {} is {}, which this Java version ({}) cannot use without extra libraries. "
                                + "Using the system ssh client instead (run on Java 17+ to use the builtin client).",
                            key.getName(),
                            type,
                            System.getProperty("java.version"));
                        return new SystemSshBackend(cfg);
                    }
                }
                return new JschBackend(cfg);
        }
    }

    private void run() {
        TunnelConfig cfg = config;
        TunnelLog.LOG.info("Starting SSH tunnel to {}@{}:{}", cfg.user, cfg.host, cfg.port);
        while (running) {
            TunnelBackend backend = createBackend(cfg);
            backendName = backend.name();
            current = backend;
            state = State.CONNECTING;
            boolean wasConnected = false;
            try {
                backend.open(forwards);
                if (!running) break;
                wasConnected = true;
                connectedSince = System.currentTimeMillis();
                consecutiveFailures = 0;
                connectionCount++;
                lastError = null;
                state = State.CONNECTED;
                logConnected(cfg);

                while (running && backend.isAlive()) {
                    synchronized (lock) {
                        if (running) lock.wait(1000);
                    }
                }
                if (running) {
                    lastError = "connection lost";
                    TunnelLog.LOG.warn("SSH tunnel connection lost.");
                }
            } catch (InterruptedException e) {
                break;
            } catch (Throwable t) {
                if (running) {
                    lastError = describe(t);
                    TunnelLog.LOG.warn("SSH tunnel failed: {}", lastError);
                    TunnelLog.LOG.debug("SSH tunnel failure details", t);
                }
            } finally {
                backend.close();
                current = null;
            }
            if (!running) break;

            if (!wasConnected) consecutiveFailures++;
            long delay = backoffSeconds(cfg) * 1000L;
            nextAttemptAt = System.currentTimeMillis() + delay;
            state = State.WAITING_TO_RECONNECT;
            TunnelLog.LOG.info("Reconnecting in {} s...", delay / 1000);
            try {
                synchronized (lock) {
                    while (running && System.currentTimeMillis() < nextAttemptAt) {
                        lock.wait(Math.max(1, nextAttemptAt - System.currentTimeMillis()));
                    }
                }
            } catch (InterruptedException e) {
                break;
            }
        }
        TunnelLog.LOG.info("SSH tunnel stopped.");
    }

    private long backoffSeconds(TunnelConfig cfg) {
        int exp = Math.min(Math.max(consecutiveFailures - 1, 0), 16);
        long delay = (long) cfg.reconnectDelaySeconds << exp;
        return Math.min(delay, Math.max(cfg.maxReconnectDelaySeconds, cfg.reconnectDelaySeconds));
    }

    private void logConnected(TunnelConfig cfg) {
        for (ForwardSpec f : forwards) {
            TunnelLog.LOG.info("Tunnel up ({}): {}", backendName, f);
        }
        TunnelLog.LOG.info("Players can now join via {}", joinAddress());
    }

    /** The address players should use to connect. */
    public String joinAddress() {
        TunnelConfig cfg = config;
        if (cfg == null) return "-";
        if (!cfg.publicAddress.isEmpty()) return cfg.publicAddress;
        if (forwards.isEmpty()) return cfg.host;
        int port = forwards.get(0).remotePort;
        return port == 25565 ? cfg.host : cfg.host + ":" + port;
    }

    private static String describe(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.isEmpty()) msg = t.getClass()
            .getSimpleName();
        if ("Auth fail".equals(msg) || msg.startsWith("Auth fail")) {
            msg += " (check ssh.user, auth.privateKeyPath / auth.password and the key in ~/.ssh/authorized_keys on the VPS)";
        }
        return msg;
    }

    /** Lines describing the current state, for the status command. */
    public List<String> statusLines() {
        List<String> lines = new ArrayList<String>();
        TunnelConfig cfg = config;
        lines.add("State: " + state + (state == State.CONNECTED ? " for " + formatDuration(System.currentTimeMillis() - connectedSince) : ""));
        if (state == State.WAITING_TO_RECONNECT) {
            long left = Math.max(0, nextAttemptAt - System.currentTimeMillis()) / 1000;
            lines.add("Next attempt in " + left + " s (failed attempts in a row: " + consecutiveFailures + ")");
        }
        if (cfg != null && cfg.enabled && cfg.isUsable()) {
            lines.add("VPS: " + cfg.user + "@" + cfg.host + ":" + cfg.port + ", backend: " + backendName);
            for (ForwardSpec f : forwards)
                lines.add("Forward: " + f);
            lines.add("Join address: " + joinAddress());
            lines.add("Connections since start: " + connectionCount);
        }
        if (lastError != null) lines.add("Last error: " + lastError);
        return lines;
    }

    private static String formatDuration(long millis) {
        long s = millis / 1000;
        long h = s / 3600, m = (s % 3600) / 60;
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m " + (s % 60) + "s";
        return s + "s";
    }
}
