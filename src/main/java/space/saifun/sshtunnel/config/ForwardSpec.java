package space.saifun.sshtunnel.config;

/**
 * One remote port forward: connections to {@code bindAddress:remotePort} on the VPS are forwarded
 * to {@code localHost:localPort} on the machine running the Minecraft server.
 */
public final class ForwardSpec {

    public final String bindAddress;
    public final int remotePort;
    public final String localHost;
    public final int localPort;

    public ForwardSpec(String bindAddress, int remotePort, String localHost, int localPort) {
        this.bindAddress = bindAddress;
        this.remotePort = remotePort;
        this.localHost = localHost;
        this.localPort = localPort;
    }

    /**
     * Parses an OpenSSH-style {@code -R} spec: {@code [bindAddress:]remotePort:localHost:localPort}.
     * IPv6 addresses may be written in square brackets, e.g. {@code [::]:25565:[::1]:25565}.
     */
    public static ForwardSpec parse(String spec, String defaultBindAddress) {
        String s = spec.trim();
        java.util.List<String> parts = new java.util.ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        boolean inBrackets = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '[') {
                inBrackets = true;
            } else if (c == ']') {
                inBrackets = false;
            } else if (c == ':' && !inBrackets) {
                parts.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        parts.add(cur.toString());

        String bind;
        int offset;
        if (parts.size() == 4) {
            bind = parts.get(0);
            offset = 1;
        } else if (parts.size() == 3) {
            bind = defaultBindAddress;
            offset = 0;
        } else {
            throw new IllegalArgumentException(
                "Invalid forward '" + spec + "', expected [bindAddress:]remotePort:localHost:localPort");
        }
        int remotePort = parsePort(parts.get(offset), spec);
        String host = parts.get(offset + 1);
        int localPort = parsePort(parts.get(offset + 2), spec);
        if (host.isEmpty()) throw new IllegalArgumentException("Invalid forward '" + spec + "': empty local host");
        return new ForwardSpec(bind, remotePort, host, localPort);
    }

    private static int parsePort(String value, String spec) {
        try {
            int port = Integer.parseInt(value.trim());
            if (port < 1 || port > 65535) throw new NumberFormatException();
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid port '" + value + "' in forward '" + spec + "'");
        }
    }

    private static String bracket(String host) {
        return host.indexOf(':') >= 0 ? "[" + host + "]" : host;
    }

    /** Argument for the OpenSSH {@code -R} option. */
    public String toOpenSshArg() {
        String remote = (bindAddress == null || bindAddress.isEmpty()) ? "" : bracket(bindAddress) + ":";
        return remote + remotePort + ":" + bracket(localHost) + ":" + localPort;
    }

    @Override
    public String toString() {
        String bind = (bindAddress == null || bindAddress.isEmpty()) ? "localhost" : bindAddress;
        return "VPS " + bracket(bind) + ":" + remotePort + " -> " + bracket(localHost) + ":" + localPort;
    }
}
