package dev.pvpkits;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Display;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class PvpKits extends JavaPlugin implements Listener {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final String NS = "pvpkits";

    private record Kit(String id, String display, int kills, List<ItemStack> items) {}
    private record BlockKey(UUID world, int x, int y, int z) {}
    private record Req(int id, String from, String message, long time) {}
    private record Dest(String key, String display, Location loc) {}
    private record GMsg(int id, String text, String by, long time) {}

    private final List<Kit> kits = new ArrayList<>();
    private final Map<String, Kit> kitsById = new HashMap<>();
    private final Map<UUID, Integer> kills = new HashMap<>();
    // when each player last accepted the guide (millis). New players have no entry.
    private final Map<UUID, Long> guideAccepted = new HashMap<>();
    private final Map<UUID, Integer> deaths = new HashMap<>();
    private final Map<UUID, Integer> streak = new HashMap<>();
    private final Map<UUID, Integer> bestStreak = new HashMap<>();

    // playtime (seconds, finished sessions) + start time of the current session
    private final Map<UUID, Long> playtime = new HashMap<>();
    private final Map<UUID, Long> sessionStart = new HashMap<>();

    // /globalmessage
    private final List<GMsg> gmessages = new ArrayList<>();
    private final Map<UUID, Set<Integer>> seen = new HashMap<>();
    private final Map<UUID, Long> msgStart = new HashMap<>();
    private int nextMsgId = 1;
    private File messageFile;

    // kits used since last death (only enforced if equip-once-per-life is on)
    private final Set<UUID> usedKit = new HashSet<>();

    // joining players are hidden + invulnerable until login, the guide and any global message are done
    private final Set<UUID> hidden = new HashSet<>();
    private final Map<UUID, Component> pendingJoin = new HashMap<>();
    private final Map<UUID, Set<Integer>> msgShown = new HashMap<>();

    // /home
    private final Map<UUID, Location> homes = new HashMap<>();
    private final Map<UUID, BukkitTask> homeTasks = new HashMap<>();
    private final Map<UUID, Location> homeFrom = new HashMap<>();

    // combat mode
    private static class Combat {
        final Set<UUID> opponents = new HashSet<>();
        long until;
    }
    private final Map<UUID, Combat> combat = new HashMap<>();
    private boolean shuttingDown = false;

    // teleport block
    private NamespacedKey tpItemKey;
    private NamespacedKey tpRecipeKey;
    private final Map<String, Dest> destinations = new LinkedHashMap<>();
    private final Set<BlockKey> tpBlocks = new HashSet<>();
    private final Map<UUID, Long> tpOpened = new HashMap<>();
    // each player's own private spots: uuid -> (key -> spot)
    private final Map<UUID, Map<String, Dest>> privateSpots = new HashMap<>();
    private File tpFile;
    private static final String TAG_CUBE = "pvpkits_tp_cube";
    private static final String TAG_CRYSTAL = "pvpkits_tp_crystal";
    private final Map<BlockKey, UUID> crystals = new HashMap<>();   // block -> its spinning crystal entity
    private int spinStep = 0;

    // players who turned fullbright on (saved)
    private final Set<UUID> fullbright = new HashSet<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> requestCooldowns = new HashMap<>();

    // crystal PvP repair
    private final Map<BlockKey, BlockData> broken = new HashMap<>();
    private boolean repairing = false;

    // requests
    private final List<Req> requests = new ArrayList<>();
    private int nextRequestId = 1;

    private File dataFile;
    private File requestFile;

    private Auth auth; // null when auth.enabled is false

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadKits();
        loadData();
        loadRequests();
        loadMessages();
        tpItemKey = new NamespacedKey(this, "tp_block");
        tpRecipeKey = new NamespacedKey(this, "teleport_block");
        loadTpData();
        registerTpRecipe();
        getServer().getPluginManager().registerEvents(this, this);
        if (getConfig().getBoolean("auth.enabled", true)) {
            auth = new Auth(this);
            getServer().getPluginManager().registerEvents(auth, this);
        }
        registerCommands();
        getServer().getScheduler().runTaskTimer(this, this::combatTick, 20L, 20L);
        getServer().getScheduler().runTaskTimer(this, this::pumpkinTick, 20L, 5L);
        getServer().getScheduler().runTaskTimer(this, this::spinTick, 40L, 20L);
        getServer().getScheduler().runTaskTimer(this, this::fullbrightTick, 100L, 100L);
        getServer().getScheduler().runTaskLater(this, this::refreshModels, 100L);

        if (getConfig().getBoolean("repair.enabled", true)) {
            long ticks = Math.max(10, getConfig().getLong("repair.interval-seconds", 300)) * 20L;
            getServer().getScheduler().runTaskTimer(this, this::startRepair, ticks, ticks);
        }
    }

    @Override
    public void onDisable() {
        getServer().removeRecipe(tpRecipeKey);
        shuttingDown = true;   // never punish combat logging caused by a server stop
        combat.clear();
        for (UUID id : new ArrayList<>(sessionStart.keySet())) endSession(id);
        saveData();
        saveRequests();
        saveMessages();
    }

    // ------------------------------------------------------------ commands

    private void registerCommands() {
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            var registrar = event.registrar();
            if (auth != null) auth.registerCommands(registrar);

            registrar.register("kits", "Open the PvP kit menu", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    if (stack.getSender() instanceof Player p) openMenu(p);
                    else stack.getSender().sendMessage("Players only.");
                }
            });

            registrar.register("guide", "How the server works", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    if (stack.getSender() instanceof Player p && isAuthed(p)) p.showDialog(buildGuide(false));
                }
            });

            registrar.register("stats", "View your stats or another player's", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    CommandSender sender = stack.getSender();
                    UUID id;
                    String name;
                    if (args.length > 0) {
                        Player online = getServer().getPlayerExact(args[0]);
                        if (online != null) {
                            id = online.getUniqueId();
                            name = online.getName();
                        } else {
                            OfflinePlayer op = getServer().getOfflinePlayerIfCached(args[0]);
                            if (op == null) { sender.sendMessage("Player not found."); return; }
                            id = op.getUniqueId();
                            name = op.getName() != null ? op.getName() : args[0];
                        }
                    } else if (sender instanceof Player self) {
                        id = self.getUniqueId();
                        name = self.getName();
                    } else {
                        sender.sendMessage("Usage: /stats <player>");
                        return;
                    }

                    if (sender instanceof Player viewer) {
                        if (isAuthed(viewer)) viewer.showDialog(buildStats(id, name));
                    } else {
                        for (String line : statsLines(id, name)) sender.sendMessage(LEGACY.deserialize(line));
                    }
                }
            });

            registrar.register("globalmessage", "Set THE message every player sees on their next login (admin)", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    CommandSender sender = stack.getSender();
                    if (!sender.hasPermission("pvpkits.admin")) { sender.sendMessage("No permission."); return; }
                    if (args.length == 0) {
                        sender.sendMessage("/globalmessage <message>       - replaces the current message");
                        sender.sendMessage("/stackglobalmessage <message>  - adds to the current message(s)");
                        sender.sendMessage("/clearglobalmessage            - removes it");
                        sender.sendMessage(gmessages.isEmpty() ? "Current: (none)" : "Current:");
                        for (GMsg m : gmessages) sender.sendMessage(" #" + m.id() + ": " + m.text());
                        return;
                    }
                    queueMessage(sender, String.join(" ", args).trim(), false);
                }
            });

            registrar.register("stackglobalmessage", "Add to the current global message (admin)", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    CommandSender sender = stack.getSender();
                    if (!sender.hasPermission("pvpkits.admin")) { sender.sendMessage("No permission."); return; }
                    if (args.length == 0) { sender.sendMessage("Usage: /stackglobalmessage <message>"); return; }
                    queueMessage(sender, String.join(" ", args).trim(), true);
                }
            });

            registrar.register("clearglobalmessage", "Remove the global message (admin)", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    CommandSender sender = stack.getSender();
                    if (!sender.hasPermission("pvpkits.admin")) { sender.sendMessage("No permission."); return; }
                    gmessages.clear();
                    saveMessages();
                    sender.sendMessage("Global message cleared.");
                }
            });

            registrar.register("tpblockchange", "Manage teleport block destinations (admin)", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    CommandSender sender = stack.getSender();
                    if (!sender.hasPermission("pvpkits.admin")) { sender.sendMessage("No permission."); return; }
                    String sub = args.length > 0 ? args[0].toLowerCase() : "";

                    switch (sub) {
                        case "add", "set" -> {
                            if (!(sender instanceof Player p)) { sender.sendMessage("Players only (it uses your position)."); return; }
                            if (args.length < 2) { sender.sendMessage("Usage: /tpblockchange add <name>"); return; }
                            String display = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
                            if (display.length() > 32) { sender.sendMessage("Name too long (max 32)."); return; }
                            String key = tpKey(display);
                            boolean existed = destinations.containsKey(key);
                            destinations.put(key, new Dest(key, display, p.getLocation()));
                            saveTpData();
                            sender.sendMessage((existed ? "Updated" : "Added") + " destination '" + display + "' at your position.");
                        }
                        case "remove", "delete" -> {
                            if (args.length < 2) { sender.sendMessage("Usage: /tpblockchange remove <name>"); return; }
                            String key = tpKey(String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                            boolean removed = destinations.remove(key) != null;
                            if (removed) saveTpData();
                            sender.sendMessage(removed ? "Removed destination." : "No destination called that.");
                        }
                        case "list" -> {
                            if (destinations.isEmpty()) { sender.sendMessage("No destinations set."); return; }
                            for (Dest d : destinations.values()) {
                                Location l = d.loc();
                                sender.sendMessage("- " + d.display() + " (" + (l.getWorld() == null ? "?" : l.getWorld().getName())
                                        + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ() + ")");
                            }
                        }
                        case "refresh" -> {
                            int n = refreshModels();
                            sender.sendMessage("Re-created the models of " + n + " teleport block(s) in loaded chunks.");
                        }
                        case "give" -> {
                            Player target = args.length > 1 ? getServer().getPlayerExact(args[1])
                                    : (sender instanceof Player self ? self : null);
                            if (target == null) { sender.sendMessage("Player not found."); return; }
                            give(target, tpBlockItem());
                            sender.sendMessage("Gave a teleport block to " + target.getName() + ".");
                        }
                        default -> {
                            sender.sendMessage("/tpblockchange add <name>   - add (or move) a destination to where you stand");
                            sender.sendMessage("/tpblockchange remove <name>");
                            sender.sendMessage("/tpblockchange list");
                            sender.sendMessage("/tpblockchange give [player] - give a teleport block");
                            sender.sendMessage("/tpblockchange refresh       - re-create block models (if one looks wrong)");
                        }
                    }
                }

                @Override
                public Collection<String> suggest(CommandSourceStack stack, String[] args) {
                    if (args.length <= 1) return List.of("add", "remove", "list", "give", "refresh");
                    if (args.length == 2 && (args[0].equalsIgnoreCase("remove") || args[0].equalsIgnoreCase("delete"))) {
                        return new ArrayList<>(destinations.keySet());
                    }
                    return List.of();
                }
            });

            registrar.register("tpspot", "Manage your own private teleport block spots", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    if (!(stack.getSender() instanceof Player p) || !isAuthed(p)) return;
                    UUID id = p.getUniqueId();
                    String sub = args.length > 0 ? args[0].toLowerCase() : "";
                    int max = getConfig().getInt("tpblock.max-private-spots", 5);

                    switch (sub) {
                        case "add", "set" -> {
                            if (args.length < 2) { p.sendMessage(Component.text("Usage: /tpspot add <name>", NamedTextColor.RED)); return; }
                            String display = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
                            if (display.length() > 24) { p.sendMessage(Component.text("Name too long (max 24).", NamedTextColor.RED)); return; }
                            String key = tpKey(display);
                            if (key.isEmpty() || key.equals("_")) { p.sendMessage(Component.text("Pick a name with letters or numbers.", NamedTextColor.RED)); return; }
                            Map<String, Dest> mine = privateSpots.computeIfAbsent(id, k -> new LinkedHashMap<>());
                            boolean existed = mine.containsKey(key);
                            if (!existed && mine.size() >= max) {
                                p.sendMessage(Component.text("You can only have " + max + " private spots. Remove one with /tpspot remove <name>.", NamedTextColor.RED));
                                return;
                            }
                            mine.put(key, new Dest(key, display, p.getLocation()));
                            saveTpData();
                            p.sendMessage(Component.text((existed ? "Updated" : "Saved") + " your private spot '" + display
                                    + "'. It will show up in teleport blocks, for you only.", NamedTextColor.GREEN));
                        }
                        case "remove", "delete" -> {
                            if (args.length < 2) { p.sendMessage(Component.text("Usage: /tpspot remove <name>", NamedTextColor.RED)); return; }
                            Map<String, Dest> mine = privateSpots.get(id);
                            String key = tpKey(String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                            boolean removed = mine != null && mine.remove(key) != null;
                            if (removed) saveTpData();
                            p.sendMessage(Component.text(removed ? "Spot removed." : "You have no spot called that.",
                                    removed ? NamedTextColor.GREEN : NamedTextColor.RED));
                        }
                        case "list" -> {
                            Map<String, Dest> mine = privateSpots.getOrDefault(id, Map.of());
                            if (mine.isEmpty()) { p.sendMessage(Component.text("You have no private spots. Use /tpspot add <name>.", NamedTextColor.GRAY)); return; }
                            p.sendMessage(Component.text("Your spots (" + mine.size() + "/" + max + "):", NamedTextColor.GOLD));
                            for (Dest d : mine.values()) {
                                Location l = d.loc();
                                p.sendMessage(Component.text("- ", NamedTextColor.GRAY).append(LEGACY.deserialize(d.display()))
                                        .append(Component.text(" (" + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ() + ")", NamedTextColor.GRAY)));
                            }
                        }
                        default -> {
                            p.sendMessage(Component.text("/tpspot add <name>    save where you stand as a private spot", NamedTextColor.YELLOW));
                            p.sendMessage(Component.text("/tpspot remove <name>", NamedTextColor.YELLOW));
                            p.sendMessage(Component.text("/tpspot list", NamedTextColor.YELLOW));
                            p.sendMessage(Component.text("Use a teleport block to go to them. Max " + max + " spots.", NamedTextColor.GRAY));
                        }
                    }
                }

                @Override
                public Collection<String> suggest(CommandSourceStack stack, String[] args) {
                    if (args.length <= 1) return List.of("add", "remove", "list");
                    if (args.length == 2 && args[0].equalsIgnoreCase("remove")
                            && stack.getSender() instanceof Player p) {
                        return new ArrayList<>(privateSpots.getOrDefault(p.getUniqueId(), Map.of()).keySet());
                    }
                    return List.of();
                }
            });

            registrar.register("fullbright", "Toggle fullbright (night vision)", List.of("fb"), new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    if (stack.getSender() instanceof Player p && isAuthed(p)) toggleFullbright(p);
                }
            });

            registrar.register("sethome", "Set your home", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    if (!(stack.getSender() instanceof Player p) || !isAuthed(p)) return;
                    homes.put(p.getUniqueId(), p.getLocation());
                    saveData();
                    p.sendMessage(Component.text("Home set. Use /home to come back.", NamedTextColor.GREEN));
                }
            });

            registrar.register("delhome", "Delete your home", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    if (!(stack.getSender() instanceof Player p) || !isAuthed(p)) return;
                    boolean had = homes.remove(p.getUniqueId()) != null;
                    if (had) saveData();
                    p.sendMessage(Component.text(had ? "Home deleted." : "You don't have a home.",
                            had ? NamedTextColor.GREEN : NamedTextColor.RED));
                }
            });

            registrar.register("home", "Teleport to your home", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    if (stack.getSender() instanceof Player p && isAuthed(p)) goHome(p);
                }
            });

            registrar.register("setkills", "Set a player's kill count (admin)", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    CommandSender sender = stack.getSender();
                    if (!sender.hasPermission("pvpkits.admin")) { sender.sendMessage("No permission."); return; }
                    if (args.length < 2) { sender.sendMessage("Usage: /setkills <player> <amount>"); return; }
                    Player target = getServer().getPlayer(args[0]);
                    if (target == null) { sender.sendMessage("Player not found."); return; }
                    try {
                        kills.put(target.getUniqueId(), Math.max(0, Integer.parseInt(args[1])));
                        saveData();
                        sender.sendMessage("Set " + target.getName() + "'s kills to " + args[1] + ".");
                    } catch (NumberFormatException ex) {
                        sender.sendMessage("Amount must be a number.");
                    }
                }
            });

            registrar.register("repairworld", "Repair crystal damage now (admin)", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    CommandSender sender = stack.getSender();
                    if (!sender.hasPermission("pvpkits.admin")) { sender.sendMessage("No permission."); return; }
                    if (broken.isEmpty()) { sender.sendMessage("Nothing to repair."); return; }
                    startRepair();
                }
            });

            registrar.register("request", "Send a request to the server owner", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    if (!(stack.getSender() instanceof Player p)) { stack.getSender().sendMessage("Players only."); return; }
                    if (args.length == 0) {
                        p.sendMessage(Component.text("Usage: /request <your message>", NamedTextColor.RED));
                        return;
                    }
                    String msg = String.join(" ", args).trim();
                    int max = getConfig().getInt("request.max-length", 200);
                    if (msg.length() > max) {
                        p.sendMessage(Component.text("Too long (max " + max + " characters).", NamedTextColor.RED));
                        return;
                    }
                    long now = System.currentTimeMillis();
                    long cd = getConfig().getLong("request.cooldown-seconds", 30) * 1000L;
                    Long last = requestCooldowns.get(p.getUniqueId());
                    if (last != null && now - last < cd) {
                        long left = (cd - (now - last) + 999) / 1000;
                        p.sendMessage(Component.text("Wait " + left + "s before sending another request.", NamedTextColor.RED));
                        return;
                    }
                    requestCooldowns.put(p.getUniqueId(), now);

                    requests.add(new Req(nextRequestId++, p.getName(), msg, now));
                    saveRequests();
                    p.sendMessage(Component.text("Request sent to " + adminName() + "!", NamedTextColor.GREEN));

                    for (Player online : getServer().getOnlinePlayers()) {
                        if (isRequestAdmin(online)) {
                            online.sendMessage(Component.text("New request from " + p.getName()
                                    + ". Use /viewrequests", NamedTextColor.GOLD));
                        }
                    }
                }
            });

            registrar.register("viewrequests", "View player requests (owner only)", new BasicCommand() {
                @Override
                public void execute(CommandSourceStack stack, String[] args) {
                    CommandSender sender = stack.getSender();
                    if (!isRequestAdmin(sender)) {
                        sender.sendMessage(Component.text("You can't use this command.", NamedTextColor.RED));
                        return;
                    }
                    if (args.length >= 1 && args[0].equalsIgnoreCase("clear")) {
                        requests.clear();
                        saveRequests();
                        sender.sendMessage(Component.text("All requests cleared.", NamedTextColor.GREEN));
                        return;
                    }
                    if (args.length >= 2 && args[0].equalsIgnoreCase("done")) {
                        try {
                            int id = Integer.parseInt(args[1].replace("#", ""));
                            boolean removed = requests.removeIf(r -> r.id() == id);
                            if (removed) saveRequests();
                            sender.sendMessage(Component.text(removed ? "Removed request #" + id + "."
                                    : "No request with id " + id + ".", removed ? NamedTextColor.GREEN : NamedTextColor.RED));
                        } catch (NumberFormatException ex) {
                            sender.sendMessage(Component.text("Usage: /viewrequests done <id>", NamedTextColor.RED));
                        }
                        return;
                    }
                    sender.sendMessage(Component.text("--- Requests (" + requests.size() + ") ---", NamedTextColor.GOLD));
                    if (requests.isEmpty()) {
                        sender.sendMessage(Component.text("No requests.", NamedTextColor.GRAY));
                        return;
                    }
                    for (Req r : requests) {
                        sender.sendMessage(Component.text("#" + r.id() + " ", NamedTextColor.YELLOW)
                                .append(Component.text(r.from(), NamedTextColor.AQUA))
                                .append(Component.text(" (" + TIME.format(Instant.ofEpochMilli(r.time())) + "): ", NamedTextColor.GRAY))
                                .append(Component.text(r.message(), NamedTextColor.WHITE)));
                    }
                    sender.sendMessage(Component.text("/viewrequests done <id>  |  /viewrequests clear", NamedTextColor.DARK_GRAY));
                }
            });
        });
    }

    private String adminName() {
        return getConfig().getString("request.admin-name", "KidsInABox_2");
    }

    /** Console, anyone with pvpkits.requests, or the player named in config. */
    private boolean isRequestAdmin(CommandSender s) {
        if (s instanceof Player p) {
            return p.getName().equalsIgnoreCase(adminName()) || p.hasPermission("pvpkits.requests");
        }
        return true; // console
    }

    // ------------------------------------------------------------ loading / saving

    private void loadKits() {
        kits.clear();
        kitsById.clear();
        ConfigurationSection sec = getConfig().getConfigurationSection("kits");
        if (sec == null) return;
        for (String rawId : sec.getKeys(false)) {
            ConfigurationSection k = sec.getConfigurationSection(rawId);
            if (k == null) continue;
            String id = rawId.toLowerCase().replaceAll("[^a-z0-9_-]", "_");
            List<ItemStack> items = new ArrayList<>();
            for (String line : k.getStringList("items")) {
                ItemStack it = parseItem(line);
                if (it != null) items.add(it);
                else getLogger().warning("Bad item '" + line + "' in kit " + rawId);
            }
            Kit kit = new Kit(id, k.getString("display", rawId), k.getInt("kills", 0), items);
            kits.add(kit);
            kitsById.put(id, kit);
        }
        kits.sort(Comparator.comparingInt(Kit::kills));
    }

    private ItemStack parseItem(String line) {
        String[] p = line.split(",");
        Material m = Material.matchMaterial(p[0].trim());
        if (m == null || m.isAir()) return null;
        int amount = 1;
        if (p.length > 1) {
            try { amount = Integer.parseInt(p[1].trim()); } catch (NumberFormatException ignored) {}
        }
        ItemStack item = new ItemStack(m, Math.max(1, amount));
        for (int i = 2; i < p.length; i++) {
            String[] e = p[i].trim().split(":");
            if (e.length != 2) continue;
            String name = e[0].toLowerCase();
            if (name.equals("potion")) {
                PotionType type = Registry.POTION.get(NamespacedKey.minecraft(e[1].toLowerCase()));
                if (type == null) { getLogger().warning("Unknown potion '" + e[1] + "' in: " + line); continue; }
                if (item.getItemMeta() instanceof PotionMeta pm) {
                    pm.setBasePotionType(type);
                    item.setItemMeta(pm);
                }
                continue;
            }
            Enchantment ench = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(name));
            if (ench == null) { getLogger().warning("Unknown enchantment '" + e[0] + "' in: " + line); continue; }
            try { item.addUnsafeEnchantment(ench, Integer.parseInt(e[1])); } catch (NumberFormatException ignored) {}
        }
        return item;
    }

    private void loadData() {
        dataFile = new File(getDataFolder(), "data.yml");
        if (!dataFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection s = y.getConfigurationSection("kills");
        if (s != null) {
            for (String key : s.getKeys(false)) {
                try { kills.put(UUID.fromString(key), s.getInt(key)); } catch (IllegalArgumentException ignored) {}
            }
        }
        loadIntMap(y, "deaths", deaths);
        loadIntMap(y, "streak", streak);
        loadIntMap(y, "best-streak", bestStreak);
        ConfigurationSection hs = y.getConfigurationSection("homes");
        if (hs != null) {
            for (String key : hs.getKeys(false)) {
                try {
                    Location loc = hs.getLocation(key);
                    if (loc != null) homes.put(UUID.fromString(key), loc);
                } catch (RuntimeException ignored) {}
            }
        }
        ConfigurationSection pt = y.getConfigurationSection("playtime");
        if (pt != null) {
            for (String key : pt.getKeys(false)) {
                try { playtime.put(UUID.fromString(key), pt.getLong(key)); } catch (IllegalArgumentException ignored) {}
            }
        }
        ConfigurationSection sn = y.getConfigurationSection("seen");
        if (sn != null) {
            for (String key : sn.getKeys(false)) {
                try { seen.put(UUID.fromString(key), new HashSet<>(sn.getIntegerList(key))); } catch (IllegalArgumentException ignored) {}
            }
        }
        for (String u : y.getStringList("fullbright")) {
            try { fullbright.add(UUID.fromString(u)); } catch (IllegalArgumentException ignored) {}
        }
        ConfigurationSection ga = y.getConfigurationSection("guide-accepted");
        if (ga != null) {
            for (String key : ga.getKeys(false)) {
                try { guideAccepted.put(UUID.fromString(key), ga.getLong(key)); } catch (IllegalArgumentException ignored) {}
            }
        }
        // old versions stored a plain list of players who had accepted: count them as "accepted now"
        for (String u : y.getStringList("accepted")) {
            try { guideAccepted.putIfAbsent(UUID.fromString(u), System.currentTimeMillis()); } catch (IllegalArgumentException ignored) {}
        }
    }

    private void loadMessages() {
        messageFile = new File(getDataFolder(), "messages.yml");
        if (!messageFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(messageFile);
        nextMsgId = y.getInt("next-id", 1);
        ConfigurationSection sec = y.getConfigurationSection("messages");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            ConfigurationSection m = sec.getConfigurationSection(key);
            if (m == null) continue;
            try {
                gmessages.add(new GMsg(Integer.parseInt(key), m.getString("text", ""), m.getString("by", "?"), m.getLong("time")));
            } catch (NumberFormatException ignored) {}
        }
        gmessages.sort(Comparator.comparingInt(GMsg::id));
    }

    private void saveMessages() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next-id", nextMsgId);
        for (GMsg m : gmessages) {
            y.set("messages." + m.id() + ".text", m.text());
            y.set("messages." + m.id() + ".by", m.by());
            y.set("messages." + m.id() + ".time", m.time());
        }
        try { y.save(messageFile); } catch (IOException e) { getLogger().warning("Could not save messages.yml: " + e.getMessage()); }
    }

    private void loadIntMap(YamlConfiguration y, String path, Map<UUID, Integer> into) {
        ConfigurationSection sec = y.getConfigurationSection(path);
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            try { into.put(UUID.fromString(key), sec.getInt(key)); } catch (IllegalArgumentException ignored) {}
        }
    }

    private void saveData() {
        YamlConfiguration y = new YamlConfiguration();
        kills.forEach((u, k) -> y.set("kills." + u, k));
        deaths.forEach((u, v) -> y.set("deaths." + u, v));
        streak.forEach((u, v) -> y.set("streak." + u, v));
        bestStreak.forEach((u, v) -> y.set("best-streak." + u, v));
        playtime.forEach((u, v) -> y.set("playtime." + u, v));
        homes.forEach((u, l) -> y.set("homes." + u, l));
        seen.forEach((u, v) -> y.set("seen." + u, new ArrayList<>(v)));
        guideAccepted.forEach((u, t) -> y.set("guide-accepted." + u, t));
        y.set("fullbright", fullbright.stream().map(UUID::toString).toList());
        try { y.save(dataFile); } catch (IOException e) { getLogger().warning("Could not save data.yml: " + e.getMessage()); }
    }

    private void loadRequests() {
        requestFile = new File(getDataFolder(), "requests.yml");
        if (!requestFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(requestFile);
        nextRequestId = y.getInt("next-id", 1);
        ConfigurationSection s = y.getConfigurationSection("requests");
        if (s == null) return;
        for (String key : s.getKeys(false)) {
            ConfigurationSection r = s.getConfigurationSection(key);
            if (r == null) continue;
            try {
                requests.add(new Req(Integer.parseInt(key), r.getString("from", "?"),
                        r.getString("message", ""), r.getLong("time")));
            } catch (NumberFormatException ignored) {}
        }
    }

    private void saveRequests() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next-id", nextRequestId);
        for (Req r : requests) {
            y.set("requests." + r.id() + ".from", r.from());
            y.set("requests." + r.id() + ".message", r.message());
            y.set("requests." + r.id() + ".time", r.time());
        }
        try { y.save(requestFile); } catch (IOException e) { getLogger().warning("Could not save requests.yml: " + e.getMessage()); }
    }

    private int getKills(UUID id) { return kills.getOrDefault(id, 0); }

    // ------------------------------------------------------------ join / welcome screen

    @EventHandler(priority = EventPriority.LOW)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // hold the join message back until the player is revealed
        Component jm = e.joinMessage();
        if (jm != null) pendingJoin.put(p.getUniqueId(), jm);
        e.joinMessage(null);
        p.discoverRecipe(tpRecipeKey);
        hideNewPlayer(p);

        // With auth enabled, afterAuth() runs once the player has logged in.
        if (auth == null) afterAuth(p);
    }

    boolean isAuthed(Player p) {
        return auth == null || auth.isAuthed(p);
    }

    /** Called when a player is fully logged in (or immediately on join if auth is disabled). */
    void afterAuth(Player p) {
        UUID id = p.getUniqueId();
        sessionStart.put(id, System.currentTimeMillis());
        msgStart.remove(id);
        msgShown.remove(id);

        // New players always see the guide. Returning players only see it again once
        // welcome.repeat-days have passed since they last accepted it (0 = never again).
        boolean showGuide = false;
        if (getConfig().getBoolean("welcome.enabled", true)) {
            long days = getConfig().getLong("welcome.repeat-days", 3);
            Long at = guideAccepted.get(id);
            showGuide = at == null
                    || (days > 0 && System.currentTimeMillis() - at >= days * 86_400_000L);
        }
        final boolean guide = showGuide;
        long delay = Math.max(1, getConfig().getLong("welcome.delay-ticks", 40));
        getServer().getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            // guide -> (accept) -> global message -> reveal. Without a guide: global message -> reveal.
            if (guide) p.showDialog(buildGuide(true));
            else showNextMessage(p);
        }, delay);

        if (isRequestAdmin(p) && !requests.isEmpty()) {
            getServer().getScheduler().runTaskLater(this, () -> {
                if (p.isOnline()) p.sendMessage(Component.text("You have " + requests.size()
                        + " pending request(s). Use /viewrequests", NamedTextColor.GOLD));
            }, 60L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();

        // combat logging: wipe the inventory
        if (!shuttingDown && inCombat(p)) {
            PlayerInventory inv = p.getInventory();
            inv.clear();
            inv.setArmorContents(new ItemStack[4]);
            inv.setItemInOffHand(new ItemStack(Material.AIR));
            getServer().sendMessage(Component.text(p.getName() + " logged out during combat and lost their inventory!",
                    NamedTextColor.RED));
        }
        combatOpponentGone(id);

        // never announce someone who was never revealed
        if (hidden.remove(id)) e.quitMessage(null);
        pendingJoin.remove(id);

        BukkitTask t = homeTasks.remove(id);
        if (t != null) t.cancel();
        homeFrom.remove(id);

        endSession(id);
        msgStart.remove(id);
        msgShown.remove(id);
        saveData();
    }

    private void endSession(UUID id) {
        Long start = sessionStart.remove(id);
        if (start != null) playtime.merge(id, (System.currentTimeMillis() - start) / 1000L, Long::sum);
    }

    private long playtimeSeconds(UUID id) {
        long total = playtime.getOrDefault(id, 0L);
        Long start = sessionStart.get(id);
        if (start != null) total += (System.currentTimeMillis() - start) / 1000L;
        return total;
    }

    private static String formatDuration(long sec) {
        long d = sec / 86400, h = (sec % 86400) / 3600, m = (sec % 3600) / 60;
        if (d > 0) return d + "d " + h + "h " + m + "m";
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m";
        return sec + "s";
    }

    // ------------------------------------------------------------ global messages

    /** replace=false (stack=false): this becomes THE message. stack=true: add it to the current ones. */
    private void queueMessage(CommandSender sender, String text, boolean stack) {
        if (text.isEmpty()) { sender.sendMessage("Message is empty."); return; }
        if (text.length() > 800) { sender.sendMessage("Message too long (max 800 characters)."); return; }
        int wait = getConfig().getInt("globalmessage.wait-seconds", 10);
        if (!stack) gmessages.clear();
        GMsg m = new GMsg(nextMsgId++, text, sender.getName(), System.currentTimeMillis());
        gmessages.add(m);
        saveMessages();
        sender.sendMessage((stack ? "Added to the global message (#" : "Global message set (#") + m.id() + "). "
                + "Every player sees it on their next login and must wait " + wait + "s. Use & for colors.");
    }

    private void showNextMessage(Player p) {
        UUID id = p.getUniqueId();
        Set<Integer> done = seen.getOrDefault(id, Set.of());
        List<GMsg> pending = gmessages.stream().filter(m -> !done.contains(m.id())).toList();
        if (pending.isEmpty()) {
            msgStart.remove(id);
            msgShown.remove(id);
            reveal(p);          // all done: show the player to everyone
            return;
        }
        Set<Integer> ids = new HashSet<>();
        for (GMsg m : pending) ids.add(m.id());
        msgShown.put(id, ids);
        msgStart.putIfAbsent(id, System.currentTimeMillis());
        p.showDialog(buildMessage(pending, secondsLeft(id)));
    }

    private long secondsLeft(UUID id) {
        long wait = getConfig().getLong("globalmessage.wait-seconds", 10);
        long start = msgStart.getOrDefault(id, System.currentTimeMillis());
        long elapsed = (System.currentTimeMillis() - start) / 1000L;
        return Math.max(0, wait - elapsed);
    }

    private Dialog buildMessage(List<GMsg> list, long left) {
        long wait = getConfig().getLong("globalmessage.wait-seconds", 10);
        List<DialogBody> body = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) body.add(DialogBody.plainMessage(Component.text("- - - - - - - - - -", NamedTextColor.DARK_GRAY)));
            body.add(DialogBody.plainMessage(LEGACY.deserialize(list.get(i).text())));
        }
        body.add(DialogBody.plainMessage(left > 0
                ? Component.text("Please read this. You can continue in " + left + " seconds.", NamedTextColor.RED)
                : Component.text("You can continue now.", NamedTextColor.GREEN)));
        Component title = Component.text(list.size() > 1 ? "Server announcements" : "Server announcement", NamedTextColor.GOLD);
        return Dialog.create(b -> b.empty()
                .base(DialogBase.builder(title)
                        .body(body)
                        .canCloseWithEscape(false)
                        .build())
                .type(DialogType.notice(ActionButton.create(
                        Component.text("Continue", NamedTextColor.GREEN),
                        Component.text("Available after " + wait + " seconds"),
                        200,
                        DialogAction.customClick(Key.key(NS, "msg/continue"), null)))));
    }

    private void handleMessageContinue(Player p) {
        UUID id = p.getUniqueId();
        Set<Integer> shown = msgShown.get(id);
        if (shown == null) { showNextMessage(p); return; }

        List<GMsg> list = gmessages.stream().filter(m -> shown.contains(m.id())).toList();
        long left = secondsLeft(id);
        if (!list.isEmpty() && left > 0) {
            p.sendMessage(Component.text("Please read the message first (" + left + "s left).", NamedTextColor.RED));
            p.showDialog(buildMessage(list, left));
            return;
        }
        seen.computeIfAbsent(id, k -> new HashSet<>()).addAll(shown);
        msgShown.remove(id);
        msgStart.remove(id);
        saveData();
        showNextMessage(p);   // anything new that was added meanwhile, otherwise reveal
    }

    // ------------------------------------------------------------ hidden + invulnerable until onboarding is done

    private void hideNewPlayer(Player p) {
        UUID id = p.getUniqueId();
        hidden.add(id);
        p.setCollidable(false);
        for (Player o : getServer().getOnlinePlayers()) {
            if (!o.equals(p)) o.hidePlayer(this, p);
        }
        // a new player must not see people who are still hidden either
        for (UUID h : hidden) {
            if (h.equals(id)) continue;
            Player hp = getServer().getPlayer(h);
            if (hp != null) p.hidePlayer(this, hp);
        }
    }

    private void reveal(Player p) {
        UUID id = p.getUniqueId();
        if (!hidden.remove(id)) return;
        p.setCollidable(true);
        for (Player o : getServer().getOnlinePlayers()) {
            if (!o.equals(p)) o.showPlayer(this, p);
        }
        Component jm = pendingJoin.remove(id);
        if (jm != null) getServer().sendMessage(jm);
        if (fullbright.contains(id)) applyFullbright(p);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onProtectedDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !hidden.contains(p.getUniqueId())) return;
        e.setCancelled(true);
        p.setFireTicks(0);
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            p.teleport(p.getWorld().getSpawnLocation());
        }
    }

    @EventHandler
    public void onMobTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player p && hidden.contains(p.getUniqueId())) e.setCancelled(true);
    }

    // ------------------------------------------------------------ combat mode

    private boolean combatEnabled() {
        return getConfig().getBoolean("combat.enabled", true);
    }

    private boolean inCombat(Player p) {
        return combatEnabled() && combat.containsKey(p.getUniqueId());
    }

    private void enterCombat(Player p, UUID opponent, long until) {
        Combat c = combat.get(p.getUniqueId());
        if (c == null) {
            c = new Combat();
            combat.put(p.getUniqueId(), c);
            p.sendMessage(Component.text("You are in combat! Logging out now will wipe your inventory.", NamedTextColor.RED));
        }
        c.opponents.add(opponent);
        c.until = until;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCombatHit(EntityDamageByEntityEvent e) {
        if (!combatEnabled() || !(e.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player a) attacker = a;
        else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player a) attacker = a;
        if (attacker == null || attacker.equals(victim)) return;

        long until = System.currentTimeMillis() + Math.max(1, getConfig().getInt("combat.seconds", 15)) * 1000L;
        enterCombat(attacker, victim.getUniqueId(), until);
        enterCombat(victim, attacker.getUniqueId(), until);
        cancelHome(attacker, "Teleport cancelled: you are in combat.");
        cancelHome(victim, "Teleport cancelled: you are in combat.");
    }

    /** A player died or left: everyone who was fighting them is free again (unless they have other opponents). */
    private void combatOpponentGone(UUID gone) {
        Combat c = combat.remove(gone);
        if (c == null) return;
        for (UUID o : c.opponents) {
            Combat oc = combat.get(o);
            if (oc == null) continue;
            oc.opponents.remove(gone);
            if (oc.opponents.isEmpty()) {
                combat.remove(o);
                Player op = getServer().getPlayer(o);
                if (op != null) {
                    op.sendMessage(Component.text("Your opponent is gone. You are out of combat.", NamedTextColor.GREEN));
                    op.sendActionBar(Component.empty());
                }
            }
        }
    }

    private void combatTick() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<UUID, Combat>> it = combat.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Combat> en = it.next();
            Player p = getServer().getPlayer(en.getKey());
            if (p == null) { it.remove(); continue; }
            long until = en.getValue().until;
            if (now >= until) {
                it.remove();
                p.sendMessage(Component.text("You are no longer in combat.", NamedTextColor.GREEN));
                p.sendActionBar(Component.empty());
                continue;
            }
            p.sendActionBar(Component.text("In combat: " + ((until - now + 999) / 1000) + "s - don't log out!", NamedTextColor.RED));
        }
    }

    // ------------------------------------------------------------ /home

    private void goHome(Player p) {
        Location home = homes.get(p.getUniqueId());
        if (home == null || home.getWorld() == null) {
            p.sendMessage(Component.text("You don't have a home. Set one with /sethome.", NamedTextColor.RED));
            return;
        }
        startTeleport(p, home, getConfig().getInt("home.warmup-seconds", 3), "Welcome home!");
    }

    /** Teleport with a warm-up. Cancelled by moving, taking damage or entering combat. */
    private void startTeleport(Player p, Location dest, int warmup, String arrivedMessage) {
        UUID id = p.getUniqueId();
        if (inCombat(p)) {
            p.sendMessage(Component.text("You can't teleport while in combat.", NamedTextColor.RED));
            return;
        }
        if (homeTasks.containsKey(id)) {
            p.sendMessage(Component.text("You're already teleporting.", NamedTextColor.RED));
            return;
        }
        if (warmup <= 0) {
            p.teleport(dest);
            p.sendMessage(Component.text(arrivedMessage, NamedTextColor.GREEN));
            return;
        }
        homeFrom.put(id, p.getLocation());
        p.sendMessage(Component.text("Teleporting in " + warmup + " seconds. Don't move!", NamedTextColor.YELLOW));
        homeTasks.put(id, getServer().getScheduler().runTaskLater(this, () -> {
            homeTasks.remove(id);
            homeFrom.remove(id);
            if (!p.isOnline()) return;
            if (inCombat(p)) {
                p.sendMessage(Component.text("Teleport cancelled: you are in combat.", NamedTextColor.RED));
                return;
            }
            p.teleport(dest);
            p.sendMessage(Component.text(arrivedMessage, NamedTextColor.GREEN));
        }, warmup * 20L));
    }

    private void cancelHome(Player p, String reason) {
        BukkitTask t = homeTasks.remove(p.getUniqueId());
        homeFrom.remove(p.getUniqueId());
        if (t != null) {
            t.cancel();
            p.sendMessage(Component.text(reason, NamedTextColor.RED));
        }
    }

    @EventHandler
    public void onHomeMove(PlayerMoveEvent e) {
        Location start = homeFrom.get(e.getPlayer().getUniqueId());
        if (start == null || e.getTo() == null) return;
        if (e.getTo().getBlockX() != start.getBlockX() || e.getTo().getBlockY() != start.getBlockY()
                || e.getTo().getBlockZ() != start.getBlockZ()) {
            cancelHome(e.getPlayer(), "Teleport cancelled: you moved.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHomeHurt(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) cancelHome(p, "Teleport cancelled: you took damage.");
    }

    // ------------------------------------------------------------ teleport block

    private static String tpKey(String name) {
        return name.trim().toLowerCase().replaceAll("[^a-z0-9_-]+", "_");
    }

    private BlockKey keyOf(Block b) {
        return new BlockKey(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ());
    }

    private ItemStack tpBlockItem() {
        // The resource pack restyles crying obsidian that carries custom_model_data 1.
        ItemStack it = new ItemStack(Material.CRYING_OBSIDIAN);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text("Teleport Block", NamedTextColor.LIGHT_PURPLE)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(Component.text("Place it, then right-click to teleport", NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false)));
        meta.getPersistentDataContainer().set(tpItemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        it.setData(DataComponentTypes.CUSTOM_MODEL_DATA, CustomModelData.customModelData().addFloat(1f).build());
        return it;
    }

    private boolean isTpItem(ItemStack it) {
        return it != null && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(tpItemKey, PersistentDataType.BYTE);
    }

    private void registerTpRecipe() {
        ShapedRecipe r = new ShapedRecipe(tpRecipeKey, tpBlockItem());
        r.shape("OOO", "OMO", "OOO");
        r.setIngredient('O', Material.OBSIDIAN);
        r.setIngredient('M', Material.MINECART);
        getServer().removeRecipe(tpRecipeKey);
        getServer().addRecipe(r);
    }

    private void loadTpData() {
        tpFile = new File(getDataFolder(), "tpblocks.yml");
        if (!tpFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(tpFile);
        ConfigurationSection d = y.getConfigurationSection("destinations");
        if (d != null) {
            for (String key : d.getKeys(false)) {
                ConfigurationSection sec = d.getConfigurationSection(key);
                if (sec == null) continue;
                try {
                    Location loc = sec.getLocation("location");
                    if (loc != null) destinations.put(key, new Dest(key, sec.getString("display", key), loc));
                } catch (RuntimeException ignored) {}
            }
        }
        ConfigurationSection ps = y.getConfigurationSection("private");
        if (ps != null) {
            for (String uid : ps.getKeys(false)) {
                ConfigurationSection mine = ps.getConfigurationSection(uid);
                if (mine == null) continue;
                try {
                    UUID id = UUID.fromString(uid);
                    for (String key : mine.getKeys(false)) {
                        ConfigurationSection sec = mine.getConfigurationSection(key);
                        if (sec == null) continue;
                        Location loc = sec.getLocation("location");
                        if (loc != null) {
                            privateSpots.computeIfAbsent(id, k -> new LinkedHashMap<>())
                                    .put(key, new Dest(key, sec.getString("display", key), loc));
                        }
                    }
                } catch (RuntimeException ignored) {}
            }
        }
        for (String line : y.getStringList("blocks")) {
            String[] p = line.split(",");
            try {
                tpBlocks.add(new BlockKey(UUID.fromString(p[0]), Integer.parseInt(p[1]),
                        Integer.parseInt(p[2]), Integer.parseInt(p[3])));
            } catch (RuntimeException ignored) {}
        }
    }

    private void saveTpData() {
        YamlConfiguration y = new YamlConfiguration();
        for (Dest d : destinations.values()) {
            y.set("destinations." + d.key() + ".display", d.display());
            y.set("destinations." + d.key() + ".location", d.loc());
        }
        for (var en : privateSpots.entrySet()) {
            for (Dest d : en.getValue().values()) {
                y.set("private." + en.getKey() + "." + d.key() + ".display", d.display());
                y.set("private." + en.getKey() + "." + d.key() + ".location", d.loc());
            }
        }
        List<String> blocks = new ArrayList<>();
        for (BlockKey k : tpBlocks) blocks.add(k.world() + "," + k.x() + "," + k.y() + "," + k.z());
        y.set("blocks", blocks);
        try { y.save(tpFile); } catch (IOException e) { getLogger().warning("Could not save tpblocks.yml: " + e.getMessage()); }
    }

    private Dialog buildTeleportMenu(Player p) {
        Map<String, Dest> mine = privateSpots.getOrDefault(p.getUniqueId(), Map.of());
        boolean none = destinations.isEmpty() && mine.isEmpty();
        ActionButton close = ActionButton.create(Component.text("Close"), null, 220, null);

        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(none
                ? Component.text("No destinations yet. Ask an operator to add some, or save your own.")
                : Component.text("Choose where to go.")));
        body.add(DialogBody.plainMessage(Component.text(
                "Save your own private spots with /tpspot add <name>. Only you can see them.", NamedTextColor.GRAY)));
        DialogBase base = DialogBase.builder(Component.text("Teleport Block", NamedTextColor.LIGHT_PURPLE))
                .body(body)
                .canCloseWithEscape(true)
                .build();

        if (none) {
            return Dialog.create(b -> b.empty().base(base).type(DialogType.notice(close)));
        }
        List<ActionButton> buttons = new ArrayList<>();
        for (Dest d : destinations.values()) {
            buttons.add(ActionButton.create(LEGACY.deserialize(d.display()),
                    Component.text("Click to teleport"), 220,
                    DialogAction.customClick(Key.key(NS, "tp/" + d.key()), null)));
        }
        for (Dest d : mine.values()) {
            buttons.add(ActionButton.create(
                    LEGACY.deserialize(d.display()).append(Component.text("  (yours)", NamedTextColor.GRAY)),
                    Component.text("Your private spot - click to teleport"), 220,
                    DialogAction.customClick(Key.key(NS, "ptp/" + d.key()), null)));
        }
        return Dialog.create(b -> b.empty().base(base)
                .type(DialogType.multiAction(buttons, close, buttons.size() > 6 ? 2 : 1)));
    }

    private void handleTeleportChoice(Player p, String key, boolean priv) {
        if (hidden.contains(p.getUniqueId())) return;
        Long opened = tpOpened.get(p.getUniqueId());
        if (opened == null || System.currentTimeMillis() - opened > 300_000L) return; // must have opened a block recently
        Dest d = priv ? privateSpots.getOrDefault(p.getUniqueId(), Map.of()).get(key) : destinations.get(key);
        if (d == null || d.loc().getWorld() == null) {
            p.sendMessage(Component.text("That destination no longer exists.", NamedTextColor.RED));
            return;
        }
        startTeleport(p, d.loc(), getConfig().getInt("tpblock.warmup-seconds", 3), "Teleported to " + d.display() + ".");
    }

    // ---- 3D model: an item display covering the block + a spinning crystal above it ----

    private ItemStack crystalItem() {
        ItemStack it = new ItemStack(Material.AMETHYST_SHARD);   // fallback look if the player has no pack
        it.setData(DataComponentTypes.CUSTOM_MODEL_DATA, CustomModelData.customModelData().addFloat(1f).build());
        return it;
    }

    private void spawnModels(Block b) {
        World w = b.getWorld();

        w.spawn(b.getLocation().add(0.5, 0.5, 0.5), ItemDisplay.class, d -> {
            d.setItemStack(tpBlockItem());
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBrightness(new Display.Brightness(15, 15));   // it sits inside a solid block, which would be dark
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(1.002f, 1.002f, 1.002f), new AxisAngle4f()));
            d.setViewRange(0.6f);
            d.addScoreboardTag(TAG_CUBE);
            d.setPersistent(true);
        });

        ItemDisplay crystal = w.spawn(b.getLocation().add(0.5, 1.5, 0.5), ItemDisplay.class, d -> {
            d.setItemStack(crystalItem());
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(0.55f, 0.55f, 0.55f), new AxisAngle4f()));
            d.setViewRange(0.6f);
            d.addScoreboardTag(TAG_CRYSTAL);
            d.setPersistent(true);
        });
        crystals.put(keyOf(b), crystal.getUniqueId());
    }

    private void removeModels(Block b) {
        crystals.remove(keyOf(b));
        int x = b.getX(), y = b.getY(), z = b.getZ();
        for (Entity e : b.getWorld().getNearbyEntities(b.getLocation().add(0.5, 1.0, 0.5), 1.0, 2.5, 1.0)) {
            if (!(e instanceof ItemDisplay)) continue;
            Location l = e.getLocation();
            boolean cube = e.getScoreboardTags().contains(TAG_CUBE)
                    && l.getBlockX() == x && l.getBlockY() == y && l.getBlockZ() == z;
            boolean crystal = e.getScoreboardTags().contains(TAG_CRYSTAL)
                    && l.getBlockX() == x && l.getBlockY() == y + 1 && l.getBlockZ() == z;
            if (cube || crystal) e.remove();
        }
    }

    /** Re-create the models of every teleport block in loaded chunks (also drops registrations of blocks that are gone). */
    private int refreshModels() {
        int count = 0;
        boolean changed = false;
        for (Iterator<BlockKey> it = tpBlocks.iterator(); it.hasNext(); ) {
            BlockKey k = it.next();
            World w = getServer().getWorld(k.world());
            if (w == null || !w.isChunkLoaded(k.x() >> 4, k.z() >> 4)) continue;
            Block b = w.getBlockAt(k.x(), k.y(), k.z());
            removeModels(b);
            if (b.getType() != Material.CRYING_OBSIDIAN) {
                it.remove();
                changed = true;
                continue;
            }
            spawnModels(b);
            count++;
        }
        if (changed) saveTpData();
        return count;
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if (en instanceof ItemDisplay && en.getScoreboardTags().contains(TAG_CRYSTAL)) {
                Location l = en.getLocation();
                crystals.put(new BlockKey(l.getWorld().getUID(), l.getBlockX(), l.getBlockY() - 1, l.getBlockZ()), en.getUniqueId());
            }
        }
    }

    /** Every second: turn each crystal a quarter turn (smoothly) and bob it up/down. */
    private void spinTick() {
        if (crystals.isEmpty()) return;
        spinStep++;
        float angle = (float) Math.toRadians((spinStep % 4) * 90.0);
        float bob = (spinStep % 2 == 0) ? 0.0f : 0.12f;
        for (Iterator<Map.Entry<BlockKey, UUID>> it = crystals.entrySet().iterator(); it.hasNext(); ) {
            Entity en = getServer().getEntity(it.next().getValue());
            if (en == null) continue;                    // chunk not loaded right now
            if (!(en instanceof ItemDisplay d) || !d.isValid()) { it.remove(); continue; }
            d.setTransformation(new Transformation(new Vector3f(0f, bob, 0f), new AxisAngle4f(angle, 0f, 1f, 0f),
                    new Vector3f(0.55f, 0.55f, 0.55f), new AxisAngle4f()));
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(20);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTpBlockUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Block b = e.getClickedBlock();
        if (b == null || !tpBlocks.contains(keyOf(b))) return;
        Player p = e.getPlayer();
        // sneaking with something in hand = build against the block as usual
        if (p.isSneaking() && !p.getInventory().getItemInMainHand().getType().isAir()) return;

        e.setCancelled(true);
        if (!isAuthed(p) || hidden.contains(p.getUniqueId())) return;
        if (inCombat(p)) {
            p.sendMessage(Component.text("You can't use a teleport block while in combat.", NamedTextColor.RED));
            return;
        }
        tpOpened.put(p.getUniqueId(), System.currentTimeMillis());
        p.showDialog(buildTeleportMenu(p));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTpBlockPlace(BlockPlaceEvent e) {
        if (!isTpItem(e.getItemInHand())) return;
        tpBlocks.add(keyOf(e.getBlockPlaced()));
        saveTpData();
        spawnModels(e.getBlockPlaced());
        e.getPlayer().sendMessage(Component.text("Teleport block placed. Right-click it to choose a destination.",
                NamedTextColor.LIGHT_PURPLE));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTpBlockBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        BlockKey k = keyOf(b);
        if (!tpBlocks.contains(k)) return;
        tpBlocks.remove(k);
        saveTpData();
        removeModels(b);
        e.setDropItems(false);
        if (e.getPlayer().getGameMode() != GameMode.CREATIVE) {
            b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.5, 0.5), tpBlockItem());
        }
    }

    // explosions and pistons can't destroy or move teleport blocks
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTpExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> tpBlocks.contains(keyOf(b)));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTpBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> tpBlocks.contains(keyOf(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onTpPistonExtend(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> tpBlocks.contains(keyOf(b)))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTpPistonRetract(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> tpBlocks.contains(keyOf(b)))) e.setCancelled(true);
    }

    // ------------------------------------------------------------ fullbright

    /** Permanent night vision without particles or an icon; stays on until toggled off. */
    private void applyFullbright(Player p) {
        PotionEffect cur = p.getPotionEffect(PotionEffectType.NIGHT_VISION);
        if (cur != null && cur.isInfinite()) return;
        p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, PotionEffect.INFINITE_DURATION,
                0, true, false, false));
    }

    private void toggleFullbright(Player p) {
        UUID id = p.getUniqueId();
        if (fullbright.remove(id)) {
            p.removePotionEffect(PotionEffectType.NIGHT_VISION);
            p.sendMessage(Component.text("Fullbright off.", NamedTextColor.YELLOW));
        } else {
            fullbright.add(id);
            applyFullbright(p);
            p.sendMessage(Component.text("Fullbright on.", NamedTextColor.GREEN));
        }
        saveData();
    }

    /** Milk, totems and death clear effects, so put it back when it goes missing. */
    private void fullbrightTick() {
        for (UUID id : fullbright) {
            Player p = getServer().getPlayer(id);
            if (p != null && !hidden.contains(id)) applyFullbright(p);
        }
    }

    @EventHandler
    public void onFullbrightRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        if (!fullbright.contains(p.getUniqueId())) return;
        getServer().getScheduler().runTask(this, () -> { if (p.isOnline()) applyFullbright(p); });
    }

    // ------------------------------------------------------------ pumpkin overlay

    /**
     * The pumpkin "blur" overlay comes from the item's equippable component. Items worn on the head
     * get that component rewritten without a camera overlay, so the screen stays clear.
     */
    private void pumpkinTick() {
        for (Player p : getServer().getOnlinePlayers()) {
            ItemStack helmet = p.getInventory().getHelmet();
            if (helmet == null || helmet.getType() != Material.CARVED_PUMPKIN) continue;

            Equippable eq = helmet.getData(DataComponentTypes.EQUIPPABLE);
            if (eq != null && eq.cameraOverlay() == null) continue; // already clean

            Equippable fixed = eq != null
                    ? eq.toBuilder().cameraOverlay(null).build()
                    : Equippable.equippable(EquipmentSlot.HEAD).build();
            ItemStack copy = helmet.clone();
            copy.setData(DataComponentTypes.EQUIPPABLE, fixed);
            p.getInventory().setHelmet(copy);
        }
    }

    /**
     * The server guide. required=true is the join screen (tick box + Continue, can't be closed);
     * required=false is the /guide version that can be closed freely.
     */
    private Dialog buildGuide(boolean required) {
        long minutes = Math.max(1, getConfig().getLong("repair.interval-seconds", 300) / 60);

        StringBuilder kitList = new StringBuilder();
        for (Kit k : kits) {
            if (kitList.length() > 0) kitList.append("&8, ");
            kitList.append(k.display()).append(" &7").append(k.kills());
        }

        List<DialogBody> body = new ArrayList<>();
        for (String line : getConfig().getStringList("welcome.lines")) {
            body.add(DialogBody.plainMessage(LEGACY.deserialize(line
                    .replace("%repair_minutes%", String.valueOf(minutes))
                    .replace("%combat_seconds%", String.valueOf(getConfig().getInt("combat.seconds", 15)))
                    .replace("%kit_list%", kitList.toString()))));
        }
        Component title = LEGACY.deserialize(getConfig().getString("welcome.title", "&6&lWelcome!"));

        var bb = DialogBase.builder(title).body(body).canCloseWithEscape(!required);
        DialogType type;
        if (required) {
            bb = bb.inputs(List.of(DialogInput.bool("agree",
                    Component.text("I have read and understand the above")).build()));
            type = DialogType.notice(ActionButton.create(
                    Component.text("Continue", NamedTextColor.GREEN),
                    Component.text("Tick the box first"),
                    200,
                    DialogAction.customClick(Key.key(NS, "accept"), null)));
        } else {
            type = DialogType.notice(ActionButton.create(
                    Component.text("Got it", NamedTextColor.GREEN), null, 200, null));
        }
        final var base = bb.build();
        final DialogType finalType = type;
        return Dialog.create(b -> b.empty().base(base).type(finalType));
    }

    // ------------------------------------------------------------ stats

    private List<String> statsLines(UUID id, String name) {
        int k = getKills(id);
        int d = deaths.getOrDefault(id, 0);
        int st = streak.getOrDefault(id, 0);
        int best = bestStreak.getOrDefault(id, 0);
        long unlocked = kits.stream().filter(x -> k >= x.kills()).count();
        Kit next = kits.stream().filter(x -> x.kills() > k).findFirst().orElse(null);

        int rank = 1;
        for (int other : kills.values()) if (other > k) rank++;

        List<String> l = new ArrayList<>();
        l.add("&6Player: &f" + name);
        l.add("&6Kills: &f" + k);
        l.add("&6Deaths: &f" + d);
        l.add("&6K/D: &f" + String.format(Locale.US, "%.2f", d == 0 ? (double) k : (double) k / d));
        l.add("&6Playtime: &f" + formatDuration(playtimeSeconds(id)));
        l.add("&6Current streak: &f" + st);
        l.add("&6Best streak: &f" + best);
        l.add("&6Rank: &f" + (k > 0 ? "#" + rank : "unranked"));
        l.add("&6Kits unlocked: &f" + unlocked + "/" + kits.size());
        l.add(next == null ? "&aAll kits unlocked!"
                : "&6Next kit: " + next.display() + " &7(" + (next.kills() - k) + " more kills)");
        return l;
    }

    private Dialog buildStats(UUID id, String name) {
        List<DialogBody> body = new ArrayList<>();
        for (String line : statsLines(id, name)) {
            body.add(DialogBody.plainMessage(LEGACY.deserialize(line)));
        }
        return Dialog.create(b -> b.empty()
                .base(DialogBase.builder(Component.text("Stats", NamedTextColor.GOLD))
                        .body(body)
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.notice(ActionButton.create(
                        Component.text("Close"), null, 200, null))));
    }

    // ------------------------------------------------------------ kit menu

    private void openMenu(Player p) {
        if (!isAuthed(p)) return;
        p.showDialog(buildMenu(p));
    }

    private Dialog buildMenu(Player p) {
        int myKills = getKills(p.getUniqueId());
        List<ActionButton> buttons = new ArrayList<>();

        for (Kit kit : kits) {
            boolean unlocked = myKills >= kit.kills();
            Component status = unlocked
                    ? Component.text("  Unlocked", NamedTextColor.GREEN)
                    : Component.text("  Locked " + myKills + "/" + kit.kills(), NamedTextColor.RED);
            Component label = LEGACY.deserialize(kit.display()).append(status);

            List<Component> tip = new ArrayList<>();
            tip.add(unlocked ? Component.text("Click to equip", NamedTextColor.YELLOW)
                             : Component.text("Needs " + kit.kills() + " kills", NamedTextColor.RED));
            for (ItemStack it : kit.items()) {
                tip.add(Component.text(it.getAmount() + "x ", NamedTextColor.GRAY)
                        .append(Component.translatable(it.getType().translationKey(), NamedTextColor.WHITE)));
            }
            Component tooltip = Component.join(JoinConfiguration.newlines(), tip);

            buttons.add(ActionButton.create(label, tooltip, 220,
                    DialogAction.customClick(Key.key(NS, "kit/" + kit.id()), null)));
        }

        buttons.add(ActionButton.create(Component.text("How the server works", NamedTextColor.YELLOW),
                Component.text("Read the server guide"), 220,
                DialogAction.customClick(Key.key(NS, "guide"), null)));

        ActionButton close = ActionButton.create(Component.text("Close"), null, 220, null);

        return Dialog.create(b -> b.empty()
                .base(DialogBase.builder(Component.text("PvP Kits", NamedTextColor.GOLD))
                        .body(List.of(DialogBody.plainMessage(
                                Component.text("Your kills: " + myKills, NamedTextColor.YELLOW))))
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.multiAction(buttons, close, kits.size() > 6 ? 2 : 1)));
    }

    @EventHandler
    public void onDialogClick(PlayerCustomClickEvent e) {
        Key id = e.getIdentifier();
        if (!id.namespace().equals(NS)) return;
        if (!(e.getCommonConnection() instanceof PlayerGameConnection conn)) return;
        Player p = conn.getPlayer();
        String value = id.value();

        DialogResponseView view = e.getDialogResponseView();
        Boolean agreed = view == null ? null : view.getBoolean("agree");
        String pw = view == null ? null : view.getText("password");
        String pw2 = view == null ? null : view.getText("confirm");

        getServer().getScheduler().runTask(this, () -> {
            if (value.startsWith("auth_")) {
                if (auth != null) auth.handleDialog(p, value, pw == null ? "" : pw, pw2 == null ? "" : pw2);
                return;
            }
            if (!isAuthed(p)) return;

            if (value.equals("open")) {
                openMenu(p);
            } else if (value.equals("guide")) {
                p.showDialog(buildGuide(false));
            } else if (value.equals("fullbright")) {
                toggleFullbright(p);
            } else if (value.equals("stats")) {
                p.showDialog(buildStats(p.getUniqueId(), p.getName()));
            } else if (value.equals("accept")) {
                if (agreed == null || !agreed) {
                    p.sendMessage(Component.text("Tick the box to confirm you've read it.", NamedTextColor.RED));
                    p.showDialog(buildGuide(true));
                    return;
                }
                guideAccepted.put(p.getUniqueId(), System.currentTimeMillis());
                saveData();
                p.sendMessage(Component.text("Thanks! Press ESC and click PvP Kits to get started.", NamedTextColor.GREEN));
                showNextMessage(p);
            } else if (value.equals("msg/continue")) {
                handleMessageContinue(p);
            } else if (value.startsWith("tp/")) {
                handleTeleportChoice(p, value.substring(3), false);
            } else if (value.startsWith("ptp/")) {
                handleTeleportChoice(p, value.substring(4), true);
            } else if (value.startsWith("kit/")) {
                Kit kit = kitsById.get(value.substring(4));
                if (kit == null) return;
                int have = getKills(p.getUniqueId());
                if (have < kit.kills()) {
                    p.sendMessage(Component.text("You need " + kit.kills() + " kills for this kit (you have "
                            + have + ").", NamedTextColor.RED));
                    p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                    openMenu(p);
                    return;
                }
                equip(p, kit);
            }
        });
    }

    /** Add to inventory; anything that doesn't fit is dropped at the player's feet. */
    private void give(Player p, ItemStack item) {
        for (ItemStack left : p.getInventory().addItem(item).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
    }

    private void giveBack(Player p, ItemStack old) {
        if (old != null && !old.getType().isAir()) give(p, old);
    }

    private void equip(Player p, Kit kit) {
        if (inCombat(p)) {
            p.sendMessage(Component.text("You can't equip a kit while in combat.", NamedTextColor.RED));
            return;
        }
        if (getConfig().getBoolean("equip-once-per-life", false) && usedKit.contains(p.getUniqueId())) {
            p.sendMessage(Component.text("You already used a kit this life. Die to pick another.", NamedTextColor.RED));
            return;
        }
        long now = System.currentTimeMillis();
        long cd = getConfig().getLong("equip-cooldown-seconds", 30) * 1000L;
        Long last = cooldowns.get(p.getUniqueId());
        if (last != null && now - last < cd) {
            long left = (cd - (now - last) + 999) / 1000;
            p.sendMessage(Component.text("Wait " + left + "s before equipping another kit.", NamedTextColor.RED));
            return;
        }
        cooldowns.put(p.getUniqueId(), now);
        usedKit.add(p.getUniqueId());

        // Your inventory is NOT cleared. Kit items are added; armor you were wearing is swapped
        // into your inventory; anything that doesn't fit drops at your feet.
        PlayerInventory inv = p.getInventory();
        for (ItemStack proto : kit.items()) {
            ItemStack it = proto.clone();
            String n = it.getType().name();
            if (n.endsWith("_HELMET")) { ItemStack old = inv.getHelmet(); inv.setHelmet(it); giveBack(p, old); }
            else if (n.endsWith("_CHESTPLATE")) { ItemStack old = inv.getChestplate(); inv.setChestplate(it); giveBack(p, old); }
            else if (n.endsWith("_LEGGINGS")) { ItemStack old = inv.getLeggings(); inv.setLeggings(it); giveBack(p, old); }
            else if (n.endsWith("_BOOTS")) { ItemStack old = inv.getBoots(); inv.setBoots(it); giveBack(p, old); }
            else if ((it.getType() == Material.SHIELD || it.getType() == Material.TOTEM_OF_UNDYING)
                    && inv.getItemInOffHand().getType().isAir()) {
                if (it.getType() == Material.TOTEM_OF_UNDYING && it.getAmount() > 1) {
                    ItemStack one = it.clone();
                    one.setAmount(1);
                    inv.setItemInOffHand(one);
                    it.setAmount(it.getAmount() - 1);
                    give(p, it);
                } else {
                    inv.setItemInOffHand(it);
                }
            }
            else give(p, it);
        }
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 1f, 1f);
        p.sendMessage(Component.text("Equipped kit ", NamedTextColor.GREEN).append(LEGACY.deserialize(kit.display())));
    }

    // ------------------------------------------------------------ kills

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        deaths.merge(victim.getUniqueId(), 1, Integer::sum);
        streak.remove(victim.getUniqueId());
        usedKit.remove(victim.getUniqueId());
        combatOpponentGone(victim.getUniqueId());

        Player killer = victim.getKiller();
        if (killer != null && !killer.equals(victim)) {
            UUID kid = killer.getUniqueId();
            int before = getKills(kid);
            int after = before + 1;
            kills.put(kid, after);
            int st = streak.merge(kid, 1, Integer::sum);
            bestStreak.merge(kid, st, Math::max);

            killer.sendMessage(Component.text("Kills: " + after + "  (streak: " + st + ")", NamedTextColor.GRAY));
            for (Kit kit : kits) {
                if (kit.kills() > before && kit.kills() <= after) {
                    killer.sendMessage(Component.text("Kit unlocked: ", NamedTextColor.GOLD)
                            .append(LEGACY.deserialize(kit.display())));
                    killer.playSound(killer.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
                }
            }
        }
        saveData();
    }

    // ------------------------------------------------------------ crystal repair

    /**
     * Remember every block an end crystal is about to destroy (the first, original
     * state wins), and stop those blocks from dropping items since they get restored.
     * Containers (chests, barrels, ...) are skipped so their items can't be duplicated.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrystalExplode(EntityExplodeEvent e) {
        if (!(e.getEntity() instanceof EnderCrystal)) return;
        if (!getConfig().getBoolean("repair.enabled", true)) return;

        int cap = getConfig().getInt("repair.max-tracked-blocks", 200000);
        for (Block b : e.blockList()) {
            if (b.getType().isAir()) continue;
            BlockState st = b.getState();
            if (st instanceof Container) continue;
            if (broken.size() >= cap) break;
            broken.putIfAbsent(new BlockKey(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ()), b.getBlockData());
        }
        e.setYield(0f);
    }

    private void startRepair() {
        if (repairing || broken.isEmpty()) return;
        repairing = true;

        List<Map.Entry<BlockKey, BlockData>> queue = new ArrayList<>(broken.size());
        broken.forEach((k, v) -> queue.add(Map.entry(k, v)));
        broken.clear();
        queue.sort(Comparator.comparingInt(en -> en.getKey().y()));

        int perTick = Math.max(1, getConfig().getInt("repair.blocks-per-tick", 300));
        boolean announce = getConfig().getBoolean("repair.announce", true);
        int total = queue.size();

        if (announce) {
            getServer().sendMessage(Component.text("Repairing crystal damage...", NamedTextColor.LIGHT_PURPLE));
        }

        new BukkitRunnable() {
            int idx = 0;

            @Override
            public void run() {
                int end = Math.min(idx + perTick, queue.size());
                for (; idx < end; idx++) {
                    var en = queue.get(idx);
                    BlockKey k = en.getKey();
                    World w = getServer().getWorld(k.world());
                    if (w == null) continue;
                    w.getBlockAt(k.x(), k.y(), k.z()).setBlockData(en.getValue(), false);
                }
                if (idx >= queue.size()) {
                    cancel();
                    repairing = false;
                    if (announce) {
                        getServer().sendMessage(Component.text("World repaired (" + total + " blocks restored).",
                                NamedTextColor.LIGHT_PURPLE));
                    }
                }
            }
        }.runTaskTimer(PvpKits.this, 1L, 1L);
    }
}
