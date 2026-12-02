package space.saifun.sshtunnel;

import java.io.File;

import net.minecraft.server.MinecraftServer;

import org.apache.logging.log4j.Logger;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartedEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppingEvent;
import space.saifun.sshtunnel.config.TunnelConfig;
import space.saifun.sshtunnel.tunnel.TunnelManager;

/**
 * Server-side mod that exposes a Minecraft server to the internet through an SSH reverse tunnel
 * ({@code ssh -R}) to a VPS. Clients do not need this mod.
 */
@Mod(
    modid = SSHTunnelMod.MODID,
    name = SSHTunnelMod.NAME,
    version = Tags.VERSION,
    acceptableRemoteVersions = "*",
    acceptedMinecraftVersions = "[1.7.10]")
public class SSHTunnelMod {

    public static final String MODID = "sshtunnel";
    public static final String NAME = "SSH Tunnel";
    public static final Logger LOG = TunnelLog.LOG;

    @Mod.Instance(MODID)
    public static SSHTunnelMod instance;

    private File configFile;
    private TunnelManager manager;

    public TunnelManager getManager() {
        return manager;
    }

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        configFile = event.getSuggestedConfigurationFile();
        // Load once early so the config file (with all comments) is generated on first launch.
        TunnelConfig.load(configFile);
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        if (!isDedicated(event.getServer())) return;
        event.registerServerCommand(new CommandSSHTunnel());
    }

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        MinecraftServer server = MinecraftServer.getServer();
        if (!isDedicated(server)) {
            LOG.info("Not a dedicated server, SSH tunnel stays inactive.");
            return;
        }
        manager = new TunnelManager(configFile, server);
        manager.start();
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        if (manager != null) {
            manager.shutdown();
            manager = null;
        }
    }

    private static boolean isDedicated(MinecraftServer server) {
        return server != null && server.isDedicatedServer();
    }
}
