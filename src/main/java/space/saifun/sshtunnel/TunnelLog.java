package space.saifun.sshtunnel;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Shared logger, kept separate from the @Mod class so the tunnel code has no Minecraft dependencies. */
public final class TunnelLog {

    public static final Logger LOG = LogManager.getLogger("SSH Tunnel");

    private TunnelLog() {}
}
