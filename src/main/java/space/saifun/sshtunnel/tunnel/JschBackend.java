package space.saifun.sshtunnel.tunnel;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Logger;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;

import space.saifun.sshtunnel.TunnelLog;
import space.saifun.sshtunnel.config.ForwardSpec;
import space.saifun.sshtunnel.config.TunnelConfig;

/** Tunnel backed by the bundled pure-Java SSH client (JSch). */
final class JschBackend implements TunnelBackend {

    private final TunnelConfig cfg;
    private volatile Session session;
    private volatile boolean closed;

    JschBackend(TunnelConfig cfg) {
        this.cfg = cfg;
    }

    @Override
    public String name() {
        return "builtin";
    }

    @Override
    public void open(List<ForwardSpec> forwards) throws Exception {
        JSch jsch = new JSch();
        jsch.setInstanceLogger(new Log4jBridge(cfg.verboseLogging));

        for (File key : KeyFiles.identities(cfg)) {
            try {
                if (cfg.hasPassphrase()) {
                    jsch.addIdentity(key.getPath(), cfg.privateKeyPassphrase.getBytes(StandardCharsets.UTF_8));
                } else {
                    jsch.addIdentity(key.getPath());
                }
            } catch (JSchException e) {
                if (cfg.privateKey != null) {
                    throw new JSchException(
                        "cannot load private key " + key + ": " + e.getMessage()
                            + " (wrong auth.privateKeyPassphrase?)",
                        e);
                }
                TunnelLog.LOG.debug("Skipping default key {}: {}", key, e.getMessage());
            }
        }

        File knownHosts = cfg.knownHostsFile;
        File parent = knownHosts.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            TunnelLog.LOG.warn("Could not create folder {}", parent);
        }
        if (!knownHosts.exists() && !knownHosts.createNewFile()) {
            TunnelLog.LOG.warn("Could not create {}", knownHosts);
        }
        jsch.setKnownHosts(knownHosts.getPath());
        jsch.setHostKeyRepository(
            new HostKeyVerifier(jsch.getHostKeyRepository(), cfg.hostKeyMode, cfg.hostKeyFingerprint));

        Session s = jsch.getSession(cfg.user, cfg.host, cfg.port);
        s.setUserInfo(new Credentials(cfg));
        if (cfg.hasPassword()) s.setPassword(cfg.password);
        s.setConfig("StrictHostKeyChecking", "yes"); // policy is enforced by HostKeyVerifier
        s.setConfig("PreferredAuthentications", "publickey,keyboard-interactive,password");
        s.setServerAliveInterval(cfg.keepAliveIntervalSeconds * 1000);
        s.setServerAliveCountMax(cfg.keepAliveMaxCount);
        s.setDaemonThread(true);
        session = s;
        if (closed) throw new InterruptedException("tunnel stopped");

        s.connect(cfg.connectTimeoutSeconds * 1000);
        for (ForwardSpec f : forwards) {
            String bind = f.bindAddress == null || f.bindAddress.isEmpty() ? null : f.bindAddress;
            try {
                s.setPortForwardingR(bind, f.remotePort, f.localHost, f.localPort);
            } catch (JSchException e) {
                throw new JSchException(
                    "VPS refused forward " + f
                        + " (port already in use, or not permitted by the VPS sshd_config): "
                        + e.getMessage(),
                    e);
            }
        }
    }

    @Override
    public boolean isAlive() {
        Session s = session;
        return s != null && s.isConnected();
    }

    @Override
    public void close() {
        closed = true;
        Session s = session;
        if (s != null) s.disconnect();
    }

    /** Supplies configured secrets to JSch without ever prompting. */
    private static final class Credentials implements UserInfo, UIKeyboardInteractive {

        private final TunnelConfig cfg;

        Credentials(TunnelConfig cfg) {
            this.cfg = cfg;
        }

        @Override
        public String getPassphrase() {
            return cfg.privateKeyPassphrase;
        }

        @Override
        public String getPassword() {
            return cfg.password;
        }

        @Override
        public boolean promptPassword(String message) {
            return cfg.hasPassword();
        }

        @Override
        public boolean promptPassphrase(String message) {
            if (!cfg.hasPassphrase()) {
                TunnelLog.LOG.warn("{} - set auth.privateKeyPassphrase to use this key", message);
                return false;
            }
            return true;
        }

        @Override
        public boolean promptYesNo(String message) {
            return false;
        }

        @Override
        public void showMessage(String message) {
            TunnelLog.LOG.info("VPS message: {}", message);
        }

        @Override
        public String[] promptKeyboardInteractive(String destination, String name, String instruction,
            String[] prompt, boolean[] echo) {
            if (cfg.hasPassword() && prompt.length == 1 && !echo[0]) return new String[] { cfg.password };
            return null;
        }
    }

    /** Routes JSch log output into the server log. */
    private static final class Log4jBridge implements Logger {

        private final boolean verbose;

        Log4jBridge(boolean verbose) {
            this.verbose = verbose;
        }

        @Override
        public boolean isEnabled(int level) {
            return verbose || level >= WARN || TunnelLog.LOG.isDebugEnabled();
        }

        @Override
        public void log(int level, String message) {
            if (level >= ERROR) {
                TunnelLog.LOG.error("[ssh] {}", message);
            } else if (level == WARN) {
                TunnelLog.LOG.warn("[ssh] {}", message);
            } else if (verbose) {
                TunnelLog.LOG.info("[ssh] {}", message);
            } else {
                TunnelLog.LOG.debug("[ssh] {}", message);
            }
        }
    }
}
