package space.saifun.sshtunnel.tunnel;

import java.util.List;

import space.saifun.sshtunnel.config.ForwardSpec;

/** One SSH connection carrying a set of remote port forwards. Instances are single-use. */
public interface TunnelBackend {

    /** Human readable backend name for logs and status output. */
    String name();

    /**
     * Connects and sets up all forwards. Blocks until the tunnel is established.
     *
     * @throws Exception if the connection or any forward could not be established
     */
    void open(List<ForwardSpec> forwards) throws Exception;

    /** @return whether the connection is still up */
    boolean isAlive();

    /** Tears the connection down. Safe to call multiple times and from other threads. */
    void close();
}
