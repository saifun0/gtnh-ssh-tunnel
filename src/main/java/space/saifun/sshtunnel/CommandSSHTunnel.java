package space.saifun.sshtunnel;

import java.util.List;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;

import space.saifun.sshtunnel.tunnel.TunnelManager;

/** {@code /sshtunnel <status|restart|stop|start|reload>} for operators and the server console. */
public class CommandSSHTunnel extends CommandBase {

    private static final String[] SUBCOMMANDS = { "status", "restart", "reload", "stop", "start" };

    @Override
    public String getCommandName() {
        return "sshtunnel";
    }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "/sshtunnel <status|restart|reload|stop|start>";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 3;
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(java.util.Locale.ROOT);
        TunnelManager manager = SSHTunnelMod.instance.getManager();
        if (manager == null) {
            reply(sender, EnumChatFormatting.RED, "SSH tunnel is not active yet.");
            return;
        }
        switch (sub) {
            case "status":
                reply(sender, EnumChatFormatting.GOLD, "--- SSH Tunnel ---");
                for (String line : manager.statusLines())
                    reply(sender, EnumChatFormatting.GRAY, line);
                break;
            case "restart":
            case "reload":
                reply(sender, EnumChatFormatting.YELLOW, "Reloading config and restarting the SSH tunnel...");
                runAsync(manager::restart);
                break;
            case "stop":
                reply(sender, EnumChatFormatting.YELLOW, "Stopping the SSH tunnel.");
                runAsync(manager::stop);
                break;
            case "start":
                reply(sender, EnumChatFormatting.YELLOW, "Starting the SSH tunnel.");
                runAsync(manager::start);
                break;
            default:
                throw new WrongUsageException(getCommandUsage(sender));
        }
    }

    /** Stopping waits for the worker thread, so keep it off the server tick thread. */
    private static void runAsync(Runnable action) {
        Thread t = new Thread(action, "SSHTunnel-command");
        t.setDaemon(true);
        t.start();
    }

    private static void reply(ICommandSender sender, EnumChatFormatting color, String text) {
        ChatComponentText msg = new ChatComponentText(text);
        msg.getChatStyle()
            .setColor(color);
        sender.addChatMessage(msg);
    }

    @Override
    @SuppressWarnings("rawtypes")
    public List addTabCompletionOptions(ICommandSender sender, String[] args) {
        return args.length == 1 ? getListOfStringsMatchingLastWord(args, SUBCOMMANDS) : null;
    }
}
