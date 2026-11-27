package com.monstermilitia.command;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.world.MilitiaWorld;

import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;

/**
 * {@code /militia on|off|status} - global switch of the mod.
 *
 * <p>The command needs permission level 2, but in a single player world the creative mode of the
 * host is accepted as well, so the mod can be switched off in a world that was created without
 * cheats. The value is stored in {@code config/monstermilitia.cfg}, so it survives a restart.</p>
 */
public class CommandMilitia extends CommandBase {

    private static final String[] ACTIONS = {"on", "off", "status"};

    @Override
    public String getName() {
        return "militia";
    }

    @Override
    public String getUsage(ICommandSender sender) {
        return "/militia <on|off|status>";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 2;
    }

    /**
     * Allows creative players of a single player world to use the command without enabling
     * cheats (they can already change the world with the creative inventory anyway).
     */
    @Override
    public boolean checkPermission(MinecraftServer server, ICommandSender sender) {
        if (server != null && server.isSinglePlayer() && sender instanceof EntityPlayerMP
                && ((EntityPlayerMP) sender).isCreative()) {
            return true;
        }
        return super.checkPermission(server, sender);
    }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args)
            throws CommandException {
        if (args.length > 1) {
            throw new WrongUsageException(getUsage(sender));
        }
        String action = (args.length == 0) ? "status" : args[0].toLowerCase(Locale.ROOT);
        if ("on".equals(action)) {
            boolean changed = MonsterMilitiaMod.setModEnabled(true);
            send(sender, changed ? TextFormatting.GREEN : TextFormatting.GRAY, changed
                    ? "Monster Militia enabled."
                    : "Monster Militia is already enabled.");
        } else if ("off".equals(action)) {
            boolean changed = MonsterMilitiaMod.setModEnabled(false);
            send(sender, changed ? TextFormatting.RED : TextFormatting.GRAY, changed
                    ? "Monster Militia disabled, the active militia was cleared."
                    : "Monster Militia is already disabled.");
        } else if ("status".equals(action)) {
            sendStatus(sender);
        } else {
            throw new WrongUsageException(getUsage(sender));
        }
    }

    @Override
    public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender,
            String[] args, BlockPos targetPos) {
        return (args.length == 1) ? getListOfStringsMatchingLastWord(args, ACTIONS)
                : Collections.emptyList();
    }

    private void sendStatus(ICommandSender sender) {
        World world = sender.getEntityWorld();
        boolean enabled = MonsterMilitiaConfig.isModEnabled();
        boolean active = MonsterMilitiaConfig.isActiveNow(world);
        send(sender, TextFormatting.GOLD,
                "Monster Militia " + MonsterMilitiaMod.VERSION);
        send(sender, enabled ? TextFormatting.GREEN : TextFormatting.RED,
                "Mod enabled: " + (enabled ? "yes" : "no"));
        send(sender, active ? TextFormatting.GREEN : TextFormatting.YELLOW,
                "Militia active here: " + (active ? "yes" : "no"));
        MilitiaWorld militiaWorld = MonsterMilitiaMod.getMilitiaWorld(world);
        if (militiaWorld == null) {
            send(sender, TextFormatting.GRAY, "No server militia state for this world.");
            return;
        }
        send(sender, TextFormatting.GRAY, "Tracked attackers: " + militiaWorld.attackers.size());
        send(sender, TextFormatting.GRAY, "Tracked targets: " + militiaWorld.targets.size());
        send(sender, TextFormatting.GRAY,
                "Retaliating mobs: " + militiaWorld.getRetaliation().size());
    }

    private static void send(ICommandSender sender, TextFormatting color, String message) {
        TextComponentString text = new TextComponentString(message);
        text.getStyle().setColor(color);
        sender.sendMessage(text);
    }
}
