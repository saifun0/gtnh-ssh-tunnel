package space.saifun.sshtunnel.tunnel;

import java.security.MessageDigest;
import java.util.Base64;

import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.UserInfo;

import space.saifun.sshtunnel.TunnelLog;
import space.saifun.sshtunnel.config.TunnelConfig.HostKeyMode;

/**
 * Wraps JSch's known_hosts repository and implements the configured host key policy, including
 * OpenSSH-like {@code accept-new} and optional fingerprint pinning. The session itself always runs
 * with {@code StrictHostKeyChecking=yes}, so anything this class does not approve is rejected.
 */
final class HostKeyVerifier implements HostKeyRepository {

    private final HostKeyRepository delegate;
    private final HostKeyMode mode;
    private final String pinnedFingerprint;

    HostKeyVerifier(HostKeyRepository delegate, HostKeyMode mode, String pinnedFingerprint) {
        this.delegate = delegate;
        this.mode = mode;
        this.pinnedFingerprint = normalize(pinnedFingerprint);
    }

    @Override
    public int check(String host, byte[] key) {
        String fingerprint = fingerprint(key);
        if (!pinnedFingerprint.isEmpty()) {
            if (pinnedFingerprint.equals(normalize(fingerprint))) return OK;
            TunnelLog.LOG.error(
                "Host key of {} does not match ssh.hostKeyFingerprint! Expected SHA256:{}, got {}. Refusing to connect.",
                host,
                pinnedFingerprint,
                fingerprint);
            return CHANGED;
        }

        if (mode == HostKeyMode.NO) return OK;

        int result = delegate.check(host, key);
        if (result == CHANGED) {
            TunnelLog.LOG.error(
                "WARNING: the host key of {} has CHANGED (now {}). This could be a man-in-the-middle attack. "
                    + "If the VPS was reinstalled on purpose, remove its line from {} and reconnect.",
                host,
                fingerprint,
                delegate.getKnownHostsRepositoryID());
        } else if (result == NOT_INCLUDED) {
            if (mode == HostKeyMode.ACCEPT_NEW) {
                try {
                    delegate.add(new HostKey(host, key), null);
                    TunnelLog.LOG.info("Trusting new host key for {}: {}", host, fingerprint);
                    return OK;
                } catch (Exception e) {
                    TunnelLog.LOG.error("Could not store host key for {}", host, e);
                }
            } else {
                TunnelLog.LOG.error(
                    "Host key of {} ({}) is not in {} and strictHostKeyChecking=yes. Refusing to connect.",
                    host,
                    fingerprint,
                    delegate.getKnownHostsRepositoryID());
            }
        }
        return result;
    }

    static String fingerprint(byte[] key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(key);
            return "SHA256:" + Base64.getEncoder()
                .withoutPadding()
                .encodeToString(digest);
        } catch (Exception e) {
            return "<unknown>";
        }
    }

    private static String normalize(String fp) {
        String s = fp == null ? "" : fp.trim();
        if (s.regionMatches(true, 0, "SHA256:", 0, 7)) s = s.substring(7);
        while (s.endsWith("="))
            s = s.substring(0, s.length() - 1);
        return s;
    }

    @Override
    public void add(HostKey hostkey, UserInfo ui) {
        delegate.add(hostkey, ui);
    }

    @Override
    public void remove(String host, String type) {
        delegate.remove(host, type);
    }

    @Override
    public void remove(String host, String type, byte[] key) {
        delegate.remove(host, type, key);
    }

    @Override
    public String getKnownHostsRepositoryID() {
        return delegate.getKnownHostsRepositoryID();
    }

    @Override
    public HostKey[] getHostKey() {
        return delegate.getHostKey();
    }

    @Override
    public HostKey[] getHostKey(String host, String type) {
        return delegate.getHostKey(host, type);
    }
}
