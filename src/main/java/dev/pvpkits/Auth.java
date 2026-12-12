package dev.pvpkits;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Built-in login/register system for offline-mode (cracked) servers.
 * Replaces AuthMC: remove that plugin when using this one.
 *
 * - Passwords are hashed with PBKDF2-HMAC-SHA256 (random salt), never stored in plain text.
 * - Unauthenticated players are frozen and can't chat, run commands (other than login/register),
 *   interact, take damage or deal damage.
 * - Login/register screen (dialog) on join, or /login /register commands.
 * - Wrong-password lockout, login timeout, exact-name enforcement, no duplicate logins.
 */
public class Auth implements Listener {

    private static final String NS = "pvpkits";
    private static final int ITERATIONS = 310_000;
    private static final SecureRandom RNG = new SecureRandom();
    private static final Set<String> ALLOWED_CMDS = Set.of("login", "register");

    private record Account(String name, String hash, String ip, long registered, long lastLogin) {}
    private record Fail(int count, long lockedUntil, long last) {}

    private final PvpKits plugin;
    private final File file;

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();
    private final Map<String, Fail> fails = new ConcurrentHashMap<>();
    private final Set<UUID> authed = ConcurrentHashMap.newKeySet();
    private final Set<String> authedNames = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> joinTime = new ConcurrentHashMap<>();
    private final Set<UUID> busy = ConcurrentHashMap.newKeySet();

    public Auth(PvpKits plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "auth.yml");
        load();
        // reminders + timeout, every 5 seconds
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 100L, 100L);
    }

    public boolean isAuthed(Player p) {
        return authed.contains(p.getUniqueId());
    }

    // ------------------------------------------------------------ storage

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("accounts");
        if (s == null) return;
        for (String key : s.getKeys(false)) {
            ConfigurationSection a = s.getConfigurationSection(key);
            if (a == null) continue;
            String hash = a.getString("hash");
            if (hash == null) continue;
            accounts.put(key, new Account(a.getString("name", key), hash, a.getString("ip", "?"),
                    a.getLong("registered"), a.getLong("last-login")));
        }
    }

    private synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (var en : accounts.entrySet()) {
            String base = "accounts." + en.getKey();
            Account a = en.getValue();
            y.set(base + ".name", a.name());
            y.set(base + ".hash", a.hash());
            y.set(base + ".ip", a.ip());
            y.set(base + ".registered", a.registered());
            y.set(base + ".last-login", a.lastLogin());
        }
        try { y.save(file); } catch (IOException e) { plugin.getLogger().warning("Could not save auth.yml: " + e.getMessage()); }
    }

    // ------------------------------------------------------------ hashing

    private static byte[] pbkdf2(char[] pw, byte[] salt, int iter, int bits) {
        try {
            SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return f.generateSecret(new PBEKeySpec(pw, salt, iter, bits)).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hash(String pw) {
        byte[] salt = new byte[16];
        RNG.nextBytes(salt);
        byte[] h = pbkdf2(pw.toCharArray(), salt, ITERATIONS, 256);
        Base64.Encoder b = Base64.getEncoder();
        return "pbkdf2$" + ITERATIONS + "$" + b.encodeToString(salt) + "$" + b.encodeToString(h);
    }

    private static boolean verify(String pw, String stored) {
        try {
            String[] p = stored.split("\\$");
            if (p.length != 4 || !p[0].equals("pbkdf2")) return false;
            int iter = Integer.parseInt(p[1]);
            byte[] salt = Base64.getDecoder().decode(p[2]);
            byte[] expected = Base64.getDecoder().decode(p[3]);
            byte[] actual = pbkdf2(pw.toCharArray(), salt, iter, expected.length * 8);
            return MessageDigest.isEqual(expected, actual);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Hash off the main thread, then continue on the main thread. */
    private void hashAsync(String pw, Consumer<String> done) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String h = hash(pw);
            Bukkit.getScheduler().runTask(plugin, () -> done.accept(h));
        });
    }

    // ------------------------------------------------------------ helpers

    private static String key(Player p) { return p.getName().toLowerCase(); }

    private static String ip(Player p) {
        return p.getAddress() != null ? p.getAddress().getAddress().getHostAddress() : "?";
    }

    private void msg(Player p, String text, NamedTextColor color) {
        p.sendMessage(Component.text(text, color));
    }

    private int cfgInt(String path, int def) { return plugin.getConfig().getInt(path, def); }

    // ------------------------------------------------------------ pre-login checks

    @EventHandler
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        String lower = e.getName().toLowerCase();

        Account a = accounts.get(lower);
        if (a != null && !a.name().equals(e.getName())) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    Component.text("Join with your exact registered name: " + a.name(), NamedTextColor.RED));
            return;
        }
        Fail f = fails.get(lower);
        long now = System.currentTimeMillis();
        if (f != null && f.lockedUntil() > now) {
            long mins = (f.lockedUntil() - now + 59_999) / 60_000;
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    Component.text("Too many wrong passwords for this name. Try again in " + mins + " min.", NamedTextColor.RED));
            return;
        }
        if (authedNames.contains(lower)) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    Component.text("This account is already online.", NamedTextColor.RED));
        }
    }

    // ------------------------------------------------------------ join / quit

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        long now = System.currentTimeMillis();

        Account a = accounts.get(key(p));
        long sessionMs = cfgInt("auth.session-minutes", 0) * 60_000L;
        if (a != null && sessionMs > 0 && a.ip().equals(ip(p)) && now - a.lastLogin() < sessionMs) {
            authenticate(p, "Welcome back! (session resumed)");
            return;
        }

        joinTime.put(p.getUniqueId(), now);
        boolean registered = a != null;
        p.showTitle(Title.title(Component.text("Login required", NamedTextColor.RED),
                Component.text(registered ? "Enter your password" : "Create a password", NamedTextColor.GRAY)));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && !isAuthed(p)) showAuthDialog(p, null);
        }, 10L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        authed.remove(p.getUniqueId());
        authedNames.remove(key(p));
        joinTime.remove(p.getUniqueId());
        busy.remove(p.getUniqueId());
    }

    private void tick() {
        long now = System.currentTimeMillis();
        long timeout = cfgInt("auth.timeout-seconds", 90) * 1000L;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isAuthed(p)) continue;
            Long jt = joinTime.putIfAbsent(p.getUniqueId(), now);
            if (jt != null && now - jt > timeout) {
                p.kick(Component.text("Login timed out. Rejoin and log in.", NamedTextColor.RED));
                continue;
            }
            msg(p, accounts.containsKey(key(p))
                    ? "Please log in: /login <password> (or type /login to open the login screen)"
                    : "Please register: /register <password> <password> (or type /register to open the screen)",
                    NamedTextColor.GOLD);
        }
    }

    // ------------------------------------------------------------ the login screen

    private void showAuthDialog(Player p, String note) {
        boolean registered = accounts.containsKey(key(p));

        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(Component.text(registered
                ? "Enter your password to log in."
                : "This server needs an account. Create a password to register.")));
        if (!registered) {
            body.add(DialogBody.plainMessage(Component.text(
                    "Don't reuse a password from another site. Your password is stored hashed.", NamedTextColor.GRAY)));
        }
        if (note != null) body.add(DialogBody.plainMessage(Component.text(note, NamedTextColor.RED)));

        List<DialogInput> inputs = new ArrayList<>();
        inputs.add(DialogInput.text("password", Component.text("Password")).build());
        if (!registered) inputs.add(DialogInput.text("confirm", Component.text("Confirm password")).build());

        Dialog d = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(Component.text(registered ? "Log in" : "Register", NamedTextColor.GOLD))
                        .body(body)
                        .inputs(inputs)
                        .canCloseWithEscape(true)
                        .build())
                .type(DialogType.notice(ActionButton.create(
                        Component.text(registered ? "Log in" : "Register", NamedTextColor.GREEN),
                        null,
                        200,
                        DialogAction.customClick(Key.key(NS, registered ? "auth_login" : "auth_register"), null)))));
        p.showDialog(d);
    }

    /** Called by PvpKits when a login/register dialog button is clicked. */
    public void handleDialog(Player p, String id, String pw, String confirm) {
        if (isAuthed(p)) return;
        if (id.equals("auth_login")) attemptLogin(p, pw, true);
        else if (id.equals("auth_register")) attemptRegister(p, pw, confirm, true);
    }

    // ------------------------------------------------------------ login / register logic

    private void attemptLogin(Player p, String pw, boolean dialog) {
        if (isAuthed(p)) return;
        Account a = accounts.get(key(p));
        if (a == null) {
            msg(p, "You aren't registered yet. Use /register.", NamedTextColor.RED);
            if (dialog) showAuthDialog(p, null);
            return;
        }
        if (pw.isEmpty()) {
            if (dialog) showAuthDialog(p, "Enter your password.");
            return;
        }
        if (!busy.add(p.getUniqueId())) return;

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = verify(pw, a.hash());
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(p.getUniqueId());
                if (!p.isOnline() || isAuthed(p)) return;
                if (ok) authenticate(p, "Logged in. Welcome back!");
                else failed(p, dialog);
            });
        });
    }

    private void failed(Player p, boolean dialog) {
        String lower = key(p);
        long now = System.currentTimeMillis();
        int max = Math.max(1, cfgInt("auth.max-attempts", 5));
        int lockMin = Math.max(1, cfgInt("auth.lock-minutes", 5));

        Fail old = fails.get(lower);
        int count = (old == null || now - old.last() > 30 * 60_000L) ? 0 : old.count();
        count++;

        if (count >= max) {
            fails.put(lower, new Fail(0, now + lockMin * 60_000L, now));
            p.kick(Component.text("Too many wrong passwords. Try again in " + lockMin + " minutes.", NamedTextColor.RED));
            return;
        }
        fails.put(lower, new Fail(count, 0, now));
        String note = "Wrong password (" + count + "/" + max + ")";
        msg(p, note, NamedTextColor.RED);
        if (dialog) showAuthDialog(p, note);
    }

    private String validate(Player p, String pw, String confirm) {
        int min = Math.max(4, cfgInt("auth.min-password-length", 6));
        if (pw.length() < min) return "Password must be at least " + min + " characters.";
        if (pw.length() > 64) return "Password is too long (max 64).";
        if (pw.equalsIgnoreCase(p.getName())) return "Password can't be your username.";
        if (!pw.equals(confirm)) return "The two passwords don't match.";
        return null;
    }

    private void attemptRegister(Player p, String pw, String confirm, boolean dialog) {
        if (isAuthed(p)) return;
        String lower = key(p);
        if (accounts.containsKey(lower)) {
            msg(p, "You're already registered. Use /login.", NamedTextColor.RED);
            if (dialog) showAuthDialog(p, null);
            return;
        }
        String err = validate(p, pw, confirm);
        if (err != null) {
            msg(p, err, NamedTextColor.RED);
            if (dialog) showAuthDialog(p, err);
            return;
        }
        int maxPerIp = cfgInt("auth.max-accounts-per-ip", 5);
        if (maxPerIp > 0) {
            String myIp = ip(p);
            long same = accounts.values().stream().filter(a -> a.ip().equals(myIp)).count();
            if (same >= maxPerIp) {
                String m = "Too many accounts registered from your connection.";
                msg(p, m, NamedTextColor.RED);
                if (dialog) showAuthDialog(p, m);
                return;
            }
        }
        if (!busy.add(p.getUniqueId())) return;

        hashAsync(pw, h -> {
            busy.remove(p.getUniqueId());
            if (!p.isOnline() || isAuthed(p) || accounts.containsKey(lower)) return;
            long now = System.currentTimeMillis();
            accounts.put(lower, new Account(p.getName(), h, ip(p), now, now));
            save();
            authenticate(p, "Registered! Remember your password.");
        });
    }

    private void authenticate(Player p, String message) {
        String lower = key(p);
        authed.add(p.getUniqueId());
        authedNames.add(lower);
        joinTime.remove(p.getUniqueId());
        fails.remove(lower);

        Account a = accounts.get(lower);
        if (a != null) {
            accounts.put(lower, new Account(a.name(), a.hash(), ip(p), a.registered(), System.currentTimeMillis()));
            save();
        }
        p.clearTitle();
        p.closeDialog();
        msg(p, message, NamedTextColor.GREEN);
        plugin.afterAuth(p);
    }

    // ------------------------------------------------------------ commands

    public void registerCommands(Commands registrar) {
        registrar.register("login", "Log in", new BasicCommand() {
            @Override
            public void execute(CommandSourceStack stack, String[] args) {
                if (!(stack.getSender() instanceof Player p)) return;
                if (isAuthed(p)) { msg(p, "You're already logged in.", NamedTextColor.RED); return; }
                if (args.length == 0) { showAuthDialog(p, null); return; }
                attemptLogin(p, args[0], false);
            }
        });

        registrar.register("register", "Create an account", new BasicCommand() {
            @Override
            public void execute(CommandSourceStack stack, String[] args) {
                if (!(stack.getSender() instanceof Player p)) return;
                if (isAuthed(p)) { msg(p, "You're already logged in.", NamedTextColor.RED); return; }
                if (args.length == 0) { showAuthDialog(p, null); return; }
                if (args.length < 2) { msg(p, "Usage: /register <password> <password>", NamedTextColor.RED); return; }
                attemptRegister(p, args[0], args[1], false);
            }
        });

        registrar.register("changepassword", "Change your password", new BasicCommand() {
            @Override
            public void execute(CommandSourceStack stack, String[] args) {
                if (!(stack.getSender() instanceof Player p)) return;
                if (!isAuthed(p)) return;
                if (args.length < 2) { msg(p, "Usage: /changepassword <old> <new>", NamedTextColor.RED); return; }
                Account a = accounts.get(key(p));
                if (a == null) return;
                String oldPw = args[0], newPw = args[1];
                String err = validate(p, newPw, newPw);
                if (err != null) { msg(p, err, NamedTextColor.RED); return; }
                if (!busy.add(p.getUniqueId())) return;

                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    boolean ok = verify(oldPw, a.hash());
                    String h = ok ? hash(newPw) : null;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        busy.remove(p.getUniqueId());
                        if (!p.isOnline()) return;
                        if (!ok) { msg(p, "Old password is wrong.", NamedTextColor.RED); return; }
                        Account cur = accounts.get(key(p));
                        if (cur == null) return;
                        accounts.put(key(p), new Account(cur.name(), h, cur.ip(), cur.registered(), cur.lastLogin()));
                        save();
                        msg(p, "Password changed.", NamedTextColor.GREEN);
                    });
                });
            }
        });

        registrar.register("authadmin", "Manage accounts (admin)", new BasicCommand() {
            @Override
            public void execute(CommandSourceStack stack, String[] args) {
                CommandSender s = stack.getSender();
                if (!s.hasPermission("pvpkits.admin")) { s.sendMessage("No permission."); return; }
                if (args.length >= 2 && args[0].equalsIgnoreCase("unregister")) {
                    String lower = args[1].toLowerCase();
                    boolean had = accounts.remove(lower) != null;
                    fails.remove(lower);
                    if (had) save();
                    s.sendMessage(had ? "Unregistered " + args[1] + ". They can register again on next join."
                            : "No account named " + args[1] + ".");
                } else if (args.length >= 3 && args[0].equalsIgnoreCase("setpass")) {
                    String lower = args[1].toLowerCase();
                    Account a = accounts.get(lower);
                    if (a == null) { s.sendMessage("No account named " + args[1] + "."); return; }
                    hashAsync(args[2], h -> {
                        accounts.put(lower, new Account(a.name(), h, a.ip(), a.registered(), a.lastLogin()));
                        fails.remove(lower);
                        save();
                        s.sendMessage("Password for " + a.name() + " updated.");
                    });
                } else if (args.length >= 1 && args[0].equalsIgnoreCase("unlock") && args.length >= 2) {
                    fails.remove(args[1].toLowerCase());
                    s.sendMessage("Cleared login lockout for " + args[1] + ".");
                } else {
                    s.sendMessage("/authadmin unregister <name> | setpass <name> <password> | unlock <name>");
                }
            }
        });
    }

    // ------------------------------------------------------------ freeze unauthenticated players

    private boolean locked(Player p) { return !isAuthed(p); }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (!locked(e.getPlayer()) || e.getTo() == null) return;
        var f = e.getFrom();
        var t = e.getTo();
        if (f.getX() != t.getX() || f.getY() != t.getY() || f.getZ() != t.getZ()) e.setCancelled(true);
    }

    @EventHandler
    public void onChat(AsyncChatEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!locked(e.getPlayer())) return;
        String m = e.getMessage().toLowerCase();
        if (m.startsWith("/")) m = m.substring(1);
        String label = m.split(" ")[0];
        if (label.contains(":")) label = label.substring(label.indexOf(':') + 1);
        if (!ALLOWED_CMDS.contains(label)) {
            e.setCancelled(true);
            msg(e.getPlayer(), "Log in first.", NamedTextColor.RED);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler
    public void onBreak(BlockBreakEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler
    public void onConsume(PlayerItemConsumeEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && locked(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onInvOpen(InventoryOpenEvent e) {
        if (e.getPlayer() instanceof Player p && locked(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onInvClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && locked(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && locked(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onDamageBy(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && locked(p)) e.setCancelled(true);
    }
}
