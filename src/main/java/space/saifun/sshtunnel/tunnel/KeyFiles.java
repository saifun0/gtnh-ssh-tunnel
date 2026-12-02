package space.saifun.sshtunnel.tunnel;

import java.io.DataInputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Signature;

import space.saifun.sshtunnel.config.TunnelConfig;

/** Helpers for locating private keys and checking whether the builtin client can use them. */
final class KeyFiles {

    private static final String[] DEFAULT_KEYS = { "id_ed25519", "id_ecdsa", "id_rsa" };

    private KeyFiles() {}

    /** The configured key, or the default keys from ~/.ssh when no key and no password is configured. */
    static List<File> identities(TunnelConfig cfg) {
        List<File> keys = new ArrayList<File>();
        if (cfg.privateKey != null) {
            keys.add(cfg.privateKey);
        } else if (!cfg.hasPassword()) {
            File sshDir = new File(System.getProperty("user.home"), ".ssh");
            for (String name : DEFAULT_KEYS) {
                File f = new File(sshDir, name);
                if (f.isFile()) keys.add(f);
            }
        }
        return keys;
    }

    /**
     * Best-effort detection of the key algorithm (e.g. "ssh-ed25519", "ssh-rsa") without decrypting
     * the key. Returns null if unknown.
     */
    static String detectType(File key) {
        try {
            String text = new String(Files.readAllBytes(key.toPath()), StandardCharsets.UTF_8);
            if (text.contains("BEGIN RSA PRIVATE KEY")) return "ssh-rsa";
            if (text.contains("BEGIN EC PRIVATE KEY")) return "ecdsa";
            if (text.contains("BEGIN DSA PRIVATE KEY")) return "ssh-dss";
            if (text.startsWith("PuTTY-User-Key-File-")) {
                int colon = text.indexOf(':');
                int eol = text.indexOf('\n');
                return text.substring(colon + 1, eol)
                    .trim();
            }
            String begin = "-----BEGIN OPENSSH PRIVATE KEY-----";
            String end = "-----END OPENSSH PRIVATE KEY-----";
            int b = text.indexOf(begin);
            int e = text.indexOf(end);
            if (b < 0 || e < 0) return null;
            String body = text.substring(b + begin.length(), e)
                .replaceAll("\\s", "");
            DataInputStream in = new DataInputStream(
                new ByteArrayInputStream(
                    Base64.getDecoder()
                        .decode(body)));
            byte[] magic = new byte[15];
            in.readFully(magic);
            if (!"openssh-key-v1\0".equals(new String(magic, StandardCharsets.US_ASCII))) return null;
            readString(in); // cipher name
            readString(in); // kdf name
            readString(in); // kdf options
            in.readInt(); // number of keys
            byte[] publicKey = readString(in);
            DataInputStream pub = new DataInputStream(new ByteArrayInputStream(publicKey));
            return new String(readString(pub), StandardCharsets.US_ASCII);
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readString(DataInputStream in) throws java.io.IOException {
        int len = in.readInt();
        if (len < 0 || len > 1 << 20) throw new java.io.IOException("bad length");
        byte[] buf = new byte[len];
        in.readFully(buf);
        return buf;
    }

    /** Whether the bundled SSH client can produce signatures of the given algorithm on this JVM. */
    static boolean builtinSupports(String algorithm) {
        if (algorithm == null || !algorithm.startsWith("ssh-ed")) return true;
        try {
            String cls = JSch.getConfig(algorithm);
            if (cls == null) return false;
            Signature sig = (Signature) Class.forName(cls)
                .newInstance();
            sig.init();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
