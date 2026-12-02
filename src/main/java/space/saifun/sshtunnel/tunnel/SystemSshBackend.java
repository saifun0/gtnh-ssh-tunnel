package space.saifun.sshtunnel.tunnel;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import space.saifun.sshtunnel.TunnelLog;
import space.saifun.sshtunnel.config.ForwardSpec;
import space.saifun.sshtunnel.config.TunnelConfig;

/**
 * Tunnel backed by the OpenSSH client installed on the machine (equivalent to running
 * {@code ssh -N -R ...} in a loop). Supports every key type OpenSSH supports, but only
 * non-interactive key authentication.
 */
final class SystemSshBackend implements TunnelBackend {

    private static final int OUTPUT_TAIL = 15;

    private final TunnelConfig cfg;
    private final Deque<String> tail = new ArrayDeque<String>();
    private final AtomicInteger forwardsUp = new AtomicInteger();
    private volatile Process process;
    private volatile boolean closed;

    SystemSshBackend(TunnelConfig cfg) {
        this.cfg = cfg;
    }

    @Override
    public String name() {
        return "system (" + cfg.sshExecutable + ")";
    }

    @Override
    public void open(List<ForwardSpec> forwards) throws Exception {
        if (cfg.hasPassword()) {
            TunnelLog.LOG.warn("auth.password is ignored by the system backend (key authentication only).");
        }
        if (cfg.hasPassphrase()) {
            TunnelLog.LOG.warn(
                "auth.privateKeyPassphrase is ignored by the system backend; use an unencrypted key or ssh-agent.");
        }
        if (!cfg.hostKeyFingerprint.isEmpty()) {
            TunnelLog.LOG.warn("ssh.hostKeyFingerprint is ignored by the system backend; known_hosts is used.");
        }

        File parent = cfg.knownHostsFile.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();

        List<String> cmd = new ArrayList<String>();
        cmd.add(cfg.sshExecutable);
        cmd.add("-N"); // no remote command
        cmd.add("-n"); // no stdin
        cmd.add("-v"); // needed to detect "remote forward success"
        cmd.add("-p");
        cmd.add(String.valueOf(cfg.port));
        option(cmd, "BatchMode=yes");
        option(cmd, "ExitOnForwardFailure=yes");
        option(cmd, "ConnectTimeout=" + cfg.connectTimeoutSeconds);
        option(cmd, "ServerAliveInterval=" + cfg.keepAliveIntervalSeconds);
        option(cmd, "ServerAliveCountMax=" + cfg.keepAliveMaxCount);
        option(cmd, "StrictHostKeyChecking=" + cfg.hostKeyMode.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'));
        option(cmd, "UserKnownHostsFile=\"" + cfg.knownHostsFile.getPath().replace('\\', '/') + "\"");
        if (cfg.privateKey != null) {
            cmd.add("-i");
            cmd.add(cfg.privateKey.getPath());
            option(cmd, "IdentitiesOnly=yes");
        }
        for (ForwardSpec f : forwards) {
            cmd.add("-R");
            cmd.add(f.toOpenSshArg());
        }
        cmd.addAll(cfg.extraSshOptions);
        cmd.add("-l");
        cmd.add(cfg.user);
        cmd.add(cfg.host);

        TunnelLog.LOG.debug("Running {}", cmd);
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            throw new IOException(
                "cannot run '" + cfg.sshExecutable + "' - is the OpenSSH client installed? (" + e.getMessage() + ")",
                e);
        }
        process = p;
        if (closed) {
            close();
            throw new InterruptedException("tunnel stopped");
        }

        Thread reader = new Thread(() -> pump(p), "SSHTunnel-ssh-output");
        reader.setDaemon(true);
        reader.start();

        long deadline = System.currentTimeMillis() + (cfg.connectTimeoutSeconds + 20) * 1000L;
        while (forwardsUp.get() < forwards.size()) {
            if (!p.isAlive()) {
                reader.join(1000);
                throw new IOException("ssh exited with code " + p.exitValue() + ": " + tailText());
            }
            if (System.currentTimeMillis() > deadline) {
                TunnelLog.LOG.warn("Could not confirm all forwards within the timeout, assuming the tunnel is up.");
                return;
            }
            Thread.sleep(100);
        }
    }

    private static void option(List<String> cmd, String value) {
        cmd.add("-o");
        cmd.add(value);
    }

    private void pump(Process p) {
        try (BufferedReader r = new BufferedReader(
            new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                handleLine(line.trim());
            }
        } catch (IOException ignored) {
            // process ended
        }
    }

    private void handleLine(String line) {
        if (line.isEmpty()) return;
        boolean debug = line.startsWith("debug");
        if (line.contains("remote forward success")) {
            forwardsUp.incrementAndGet();
        }
        if (!debug || line.contains("Authenticated to") || line.contains("remote forward")) {
            synchronized (tail) {
                tail.addLast(line);
                while (tail.size() > OUTPUT_TAIL)
                    tail.removeFirst();
            }
        }
        if (cfg.verboseLogging) {
            TunnelLog.LOG.info("[ssh] {}", line);
        } else if (debug) {
            TunnelLog.LOG.debug("[ssh] {}", line);
        } else {
            TunnelLog.LOG.warn("[ssh] {}", line);
        }
    }

    private String tailText() {
        synchronized (tail) {
            return tail.isEmpty() ? "(no output)" : String.join(" | ", tail);
        }
    }

    @Override
    public boolean isAlive() {
        Process p = process;
        return p != null && p.isAlive();
    }

    @Override
    public void close() {
        closed = true;
        Process p = process;
        if (p == null) return;
        p.destroy();
        try {
            if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread()
                .interrupt();
        }
    }
}
