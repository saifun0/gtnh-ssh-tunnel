package space.saifun.sshtunnel.config;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import net.minecraftforge.common.config.Configuration;

import space.saifun.sshtunnel.TunnelLog;

/**
 * Immutable snapshot of {@code config/sshtunnel.cfg}. Secrets can also be supplied through
 * environment variables, which take precedence over the file (see {@link #ENV_PREFIX}).
 */
public final class TunnelConfig {

    public static final String ENV_PREFIX = "SSHTUNNEL_";

    public enum Backend {
        AUTO,
        BUILTIN,
        SYSTEM
    }

    public enum HostKeyMode {
        ACCEPT_NEW,
        YES,
        NO
    }

    private static final String CAT_GENERAL = "general";
    private static final String CAT_SSH = "ssh";
    private static final String CAT_AUTH = "auth";
    private static final String CAT_TUNNEL = "tunnel";
    private static final String CAT_CONNECTION = "connection";
    private static final String CAT_ADVANCED = "advanced";

    // general
    public boolean enabled;
    public Backend backend;
    public String publicAddress;
    public boolean verboseLogging;

    // ssh
    public String host;
    public int port;
    public String user;
    public HostKeyMode hostKeyMode;
    public String hostKeyFingerprint;
    public File knownHostsFile;

    // auth
    public File privateKey;
    public String privateKeyPassphrase;
    public String password;

    // tunnel
    public String remoteBindAddress;
    public int remotePort;
    public String localHost;
    public int localPort;
    public List<ForwardSpec> extraForwards;

    // connection
    public int connectTimeoutSeconds;
    public int keepAliveIntervalSeconds;
    public int keepAliveMaxCount;
    public int reconnectDelaySeconds;
    public int maxReconnectDelaySeconds;

    // advanced
    public String sshExecutable;
    public List<String> extraSshOptions;

    /** Configuration problems that prevent the tunnel from starting. */
    public final List<String> errors = new ArrayList<String>();

    private TunnelConfig() {}

    public boolean isUsable() {
        return errors.isEmpty();
    }

    public boolean hasPassword() {
        return password != null && !password.isEmpty();
    }

    public boolean hasPassphrase() {
        return privateKeyPassphrase != null && !privateKeyPassphrase.isEmpty();
    }

    public static TunnelConfig load(File file) {
        Configuration cfg = new Configuration(file);
        cfg.load();
        TunnelConfig c = new TunnelConfig();

        cfg.setCategoryComment(
            CAT_GENERAL,
            "SSH Tunnel exposes this server through a reverse SSH tunnel (ssh -R) to a VPS.\n"
                + "Players connect to the VPS address; the VPS forwards the traffic to this machine.\n"
                + "Secrets can also be provided via environment variables, which override this file:\n"
                + "  SSHTUNNEL_HOST, SSHTUNNEL_PORT, SSHTUNNEL_USER, SSHTUNNEL_PASSWORD,\n"
                + "  SSHTUNNEL_PRIVATE_KEY, SSHTUNNEL_PRIVATE_KEY_PASSPHRASE\n"
                + "Use '/sshtunnel reload' to apply changes without restarting the server.");
        c.enabled = cfg.getBoolean("enabled", CAT_GENERAL, true, "Master switch for the tunnel.");
        c.backend = parseEnum(
            Backend.class,
            cfg.getString(
                "backend",
                CAT_GENERAL,
                "auto",
                "SSH implementation to use:\n"
                    + "  builtin - bundled pure-Java SSH client (supports passwords and encrypted keys)\n"
                    + "  system  - the OpenSSH 'ssh' executable installed on this machine (key auth only)\n"
                    + "  auto    - builtin, but falls back to system ssh when the JVM cannot handle the key\n"
                    + "            type (e.g. ed25519 keys on Java 8 - use Java 17+ or an RSA/ECDSA key)",
                new String[] { "auto", "builtin", "system" }),
            Backend.AUTO,
            "backend",
            c);
        c.publicAddress = cfg.getString(
            "publicAddress",
            CAT_GENERAL,
            "",
            "Optional address players use to join (e.g. play.example.com). Only shown in logs and /sshtunnel status.")
            .trim();
        c.verboseLogging = cfg.getBoolean(
            "verboseLogging",
            CAT_GENERAL,
            false,
            "Log detailed SSH protocol messages. Useful for troubleshooting connection problems.");

        cfg.setCategoryComment(CAT_SSH, "The VPS (SSH server) to connect to.");
        c.host = env("HOST", cfg.getString("host", CAT_SSH, "", "Hostname or IP address of the VPS.")).trim();
        c.port = envInt("PORT", cfg.getInt("port", CAT_SSH, 22, 1, 65535, "SSH port of the VPS."), c);
        c.user = env("USER", cfg.getString("user", CAT_SSH, "", "SSH user name on the VPS.")).trim();
        c.hostKeyMode = parseEnum(
            HostKeyMode.class,
            cfg.getString(
                "strictHostKeyChecking",
                CAT_SSH,
                "accept-new",
                "How to verify the VPS host key (protects against man-in-the-middle attacks):\n"
                    + "  accept-new - trust the key on first connect, refuse if it changes later (recommended)\n"
                    + "  yes        - only connect if the key is already in knownHostsFile\n"
                    + "  no         - never verify (insecure)",
                new String[] { "accept-new", "yes", "no" }),
            HostKeyMode.ACCEPT_NEW,
            "strictHostKeyChecking",
            c);
        c.hostKeyFingerprint = cfg.getString(
            "hostKeyFingerprint",
            CAT_SSH,
            "",
            "Optional pinned host key fingerprint, e.g. SHA256:AbC123... (see 'ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub'\n"
                + "on the VPS). When set, only a host key with this fingerprint is accepted. Builtin backend only.")
            .trim();
        c.knownHostsFile = resolvePath(
            cfg.getString(
                "knownHostsFile",
                CAT_SSH,
                "config/sshtunnel/known_hosts",
                "File where trusted host keys are stored (OpenSSH known_hosts format). Relative to the server folder."));

        cfg.setCategoryComment(
            CAT_AUTH,
            "Credentials for the VPS. Key authentication is recommended. If neither a key nor a password is set,\n"
                + "the default keys from ~/.ssh (id_ed25519, id_ecdsa, id_rsa) are tried.");
        String key = env(
            "PRIVATE_KEY",
            cfg.getString(
                "privateKeyPath",
                CAT_AUTH,
                "",
                "Path to the private key file (OpenSSH, PEM or PuTTY format). '~' means the user's home folder;\n"
                    + "relative paths are relative to the server folder, e.g. config/sshtunnel/id_ed25519"))
            .trim();
        c.privateKey = key.isEmpty() ? null : resolvePath(key);
        c.privateKeyPassphrase = env(
            "PRIVATE_KEY_PASSPHRASE",
            cfg.getString("privateKeyPassphrase", CAT_AUTH, "", "Passphrase of the private key, if it is encrypted."));
        c.password = env(
            "PASSWORD",
            cfg.getString("password", CAT_AUTH, "", "SSH password (only if the VPS allows password login)."));

        cfg.setCategoryComment(CAT_TUNNEL, "Which ports are forwarded from the VPS to this server.");
        c.remoteBindAddress = cfg.getString(
            "remoteBindAddress",
            CAT_TUNNEL,
            "0.0.0.0",
            "Address the VPS listens on. 0.0.0.0 = all interfaces (requires 'GatewayPorts clientspecified' or\n"
                + "'GatewayPorts yes' in the VPS sshd_config); 'localhost' = only reachable from the VPS itself.")
            .trim();
        c.remotePort = cfg.getInt(
            "remotePort",
            CAT_TUNNEL,
            -1,
            -1,
            65535,
            "Port opened on the VPS for players. -1 = same as the Minecraft server port.");
        c.localHost = cfg.getString(
            "localHost",
            CAT_TUNNEL,
            "",
            "Address the tunnel connects to on this machine. Empty = server-ip from server.properties, or 127.0.0.1.")
            .trim();
        c.localPort = cfg.getInt(
            "localPort",
            CAT_TUNNEL,
            -1,
            -1,
            65535,
            "Local Minecraft port. -1 = detect automatically from the running server.");
        String[] extra = cfg.getStringList(
            "extraForwards",
            CAT_TUNNEL,
            new String[0],
            "Additional forwards in OpenSSH -R syntax: [bindAddress:]remotePort:localHost:localPort\n"
                + "e.g. 25575:127.0.0.1:25575 for RCON or 24454:127.0.0.1:24454 for a voice chat server.\n"
                + "Note: SSH forwards TCP only; UDP-based services cannot be tunneled.");
        List<ForwardSpec> forwards = new ArrayList<ForwardSpec>();
        for (String spec : extra) {
            if (spec.trim().isEmpty()) continue;
            try {
                forwards.add(ForwardSpec.parse(spec, c.remoteBindAddress));
            } catch (IllegalArgumentException e) {
                c.errors.add(e.getMessage());
            }
        }
        c.extraForwards = Collections.unmodifiableList(forwards);

        cfg.setCategoryComment(CAT_CONNECTION, "Timeouts, keep-alive and reconnect behaviour.");
        c.connectTimeoutSeconds = cfg
            .getInt("connectTimeoutSeconds", CAT_CONNECTION, 15, 1, 600, "Timeout for establishing the SSH connection.");
        c.keepAliveIntervalSeconds = cfg.getInt(
            "keepAliveIntervalSeconds",
            CAT_CONNECTION,
            15,
            1,
            3600,
            "Send a keep-alive every N seconds (like ServerAliveInterval).");
        c.keepAliveMaxCount = cfg.getInt(
            "keepAliveMaxCount",
            CAT_CONNECTION,
            3,
            1,
            100,
            "Reconnect after this many unanswered keep-alives (like ServerAliveCountMax).");
        c.reconnectDelaySeconds = cfg.getInt(
            "reconnectDelaySeconds",
            CAT_CONNECTION,
            5,
            1,
            3600,
            "Delay before the first reconnect attempt. Doubles on each consecutive failure.");
        c.maxReconnectDelaySeconds = cfg
            .getInt("maxReconnectDelaySeconds", CAT_CONNECTION, 60, 1, 86400, "Upper limit for the reconnect delay.");

        cfg.setCategoryComment(CAT_ADVANCED, "Settings for the 'system' backend.");
        c.sshExecutable = cfg.getString(
            "sshExecutable",
            CAT_ADVANCED,
            "ssh",
            "OpenSSH client executable, e.g. ssh or C:\\Windows\\System32\\OpenSSH\\ssh.exe").trim();
        List<String> opts = new ArrayList<String>();
        for (String o : cfg.getStringList(
            "extraSshOptions",
            CAT_ADVANCED,
            new String[0],
            "Extra arguments passed to the ssh executable, one per line, e.g. -o and Ciphers=aes128-gcm@openssh.com")) {
            if (!o.trim().isEmpty()) opts.add(o.trim());
        }
        c.extraSshOptions = Collections.unmodifiableList(opts);

        if (cfg.hasChanged()) cfg.save();

        if (c.enabled) {
            if (c.host.isEmpty()) c.errors.add("ssh.host is not set");
            if (c.user.isEmpty()) c.errors.add("ssh.user is not set");
            if (c.privateKey != null && !c.privateKey.isFile()) {
                c.errors.add("private key file not found: " + c.privateKey.getPath());
            }
        }
        return c;
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(ENV_PREFIX + name);
        return (v != null && !v.isEmpty()) ? v : fallback;
    }

    private static int envInt(String name, int fallback, TunnelConfig c) {
        String v = System.getenv(ENV_PREFIX + name);
        if (v == null || v.trim().isEmpty()) return fallback;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            c.errors.add("environment variable " + ENV_PREFIX + name + " is not a number: " + v);
            return fallback;
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, E fallback, String key,
        TunnelConfig c) {
        try {
            return Enum.valueOf(
                type,
                value.trim()
                    .toUpperCase(Locale.ROOT)
                    .replace('-', '_'));
        } catch (IllegalArgumentException e) {
            TunnelLog.LOG.warn("Unknown value '{}' for {}, using {}", value, key, fallback);
            return fallback;
        }
    }

    /** Expands a leading '~' and resolves relative paths against the server folder. */
    public static File resolvePath(String path) {
        String p = path.trim();
        if (p.equals("~") || p.startsWith("~/") || p.startsWith("~\\")) {
            p = System.getProperty("user.home") + p.substring(1);
        }
        return new File(p).getAbsoluteFile();
    }
}
