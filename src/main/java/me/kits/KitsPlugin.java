package me.kits;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class KitsPlugin extends JavaPlugin implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    /** A kit. Mutable because /kitadmin edits it. */
    private static final class Kit {
        String id;
        String name = "";
        Material icon = Material.CHEST;
        String permission = "";      // e.g. group.vip  ("" = no rank needed)
        String rankDisplay = "";
        long cooldownHours = 24;     // -1 = one time only, 0 = none
        boolean shopUnlock = false;  // must be bought from /shardshop first
        String voucher = "";         // plain name of the shop item that unlocks it
        long price = 0;              // shown in the menu only (real price is in shop.yml)
        List<ItemStack> items = new ArrayList<>();
        Kit(String id) { this.id = id; this.name = id; }
    }

    private static final class KitsHolder implements InventoryHolder {
        private final Map<Integer, Kit> slots = new LinkedHashMap<>();
        private Inventory inventory;
        @Override public @NotNull Inventory getInventory() { return inventory; }
    }

    private final Map<String, Kit> kits = new LinkedHashMap<>();
    private File kitsFile, dataFile;
    private YamlConfiguration data;
    private NamespacedKey protectKey;

    // ------------------------------------------------------------------ setup

    @Override
    public void onEnable() {
        saveDefaultConfig();
        protectKey = new NamespacedKey(this, "kit_item");
        kitsFile = new File(getDataFolder(), "kits.yml");
        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        if (!kitsFile.exists()) {
            createDefaultKits();
            saveKits();
        }
        loadKits();
        getServer().getPluginManager().registerEvents(this, this);
    }

    private void loadKits() {
        kits.clear();
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(kitsFile);
        ConfigurationSection sec = cfg.getConfigurationSection("kits");
        if (sec == null) return;
        for (String id : sec.getKeys(false)) {
            ConfigurationSection s = sec.getConfigurationSection(id);
            if (s == null) continue;
            Kit k = new Kit(id.toLowerCase(Locale.ROOT));
            k.name = s.getString("name", id);
            Material m = Material.matchMaterial(s.getString("icon", "CHEST"));
            k.icon = m == null ? Material.CHEST : m;
            k.permission = s.getString("permission", "");
            k.rankDisplay = s.getString("rank-display", "");
            k.cooldownHours = s.getLong("cooldown-hours", 24);
            k.shopUnlock = s.getBoolean("shop-unlock", false);
            k.voucher = s.getString("voucher", "");
            k.price = s.getLong("price-shards", 0);
            List<?> raw = s.getList("items", List.of());
            for (Object o : raw) if (o instanceof ItemStack is) k.items.add(is);
            kits.put(k.id, k);
        }
    }

    private void saveKits() {
        YamlConfiguration out = new YamlConfiguration();
        for (Kit k : kits.values()) {
            String b = "kits." + k.id + ".";
            out.set(b + "name", k.name);
            out.set(b + "icon", k.icon.name());
            out.set(b + "permission", k.permission);
            out.set(b + "rank-display", k.rankDisplay);
            out.set(b + "cooldown-hours", k.cooldownHours);
            out.set(b + "shop-unlock", k.shopUnlock);
            out.set(b + "voucher", k.voucher);
            out.set(b + "price-shards", k.price);
            out.set(b + "items", k.items);
        }
        try { out.save(kitsFile); } catch (IOException ex) { getLogger().warning("Could not save kits.yml: " + ex.getMessage()); }
    }

    private void saveData() {
        try { data.save(dataFile); } catch (IOException ex) { getLogger().warning("Could not save data.yml: " + ex.getMessage()); }
    }

    // --------------------------------------------------------- default kits

    private ItemStack mk(Material m, int amount, String name, Object... ench) {
        ItemStack it = new ItemStack(m, amount);
        ItemMeta meta = it.getItemMeta();
        if (name != null) meta.displayName(MM.deserialize(name).decoration(TextDecoration.ITALIC, false));
        for (int i = 0; i + 1 < ench.length; i += 2) meta.addEnchant((Enchantment) ench[i], (Integer) ench[i + 1], true);
        it.setItemMeta(meta);
        return it;
    }

    private Kit newKit(String id, String name, Material icon, String perm, String rank, long cd,
                       boolean shop, String voucher, long price) {
        Kit k = new Kit(id);
        k.name = name; k.icon = icon; k.permission = perm; k.rankDisplay = rank;
        k.cooldownHours = cd; k.shopUnlock = shop; k.voucher = voucher; k.price = price;
        kits.put(id, k);
        return k;
    }

    private void createDefaultKits() {
        // ---- Starter: free, one time, everyone
        Kit st = newKit("starter", "<green>Starter", Material.WOODEN_SWORD, "", "", -1, false, "", 0);
        st.items.add(mk(Material.STONE_SWORD, 1, null));
        st.items.add(mk(Material.STONE_PICKAXE, 1, null));
        st.items.add(mk(Material.STONE_AXE, 1, null));
        st.items.add(mk(Material.STONE_SHOVEL, 1, null));
        st.items.add(mk(Material.COOKED_BEEF, 16, null));
        st.items.add(mk(Material.OAK_LOG, 16, null));
        st.items.add(mk(Material.TORCH, 32, null));

        // ---- Member
        Kit me = newKit("member", "<aqua>Member", Material.IRON_CHESTPLATE, "group.member", "member", 24, false, "", 0);
        me.items.add(mk(Material.IRON_SWORD, 1, "<aqua>Member Sword", Enchantment.UNBREAKING, 2));
        me.items.add(mk(Material.IRON_PICKAXE, 1, "<aqua>Member Pickaxe", Enchantment.EFFICIENCY, 2, Enchantment.UNBREAKING, 2));
        me.items.add(mk(Material.IRON_HELMET, 1, null, Enchantment.PROTECTION, 1));
        me.items.add(mk(Material.IRON_CHESTPLATE, 1, null, Enchantment.PROTECTION, 1));
        me.items.add(mk(Material.IRON_LEGGINGS, 1, null, Enchantment.PROTECTION, 1));
        me.items.add(mk(Material.IRON_BOOTS, 1, null, Enchantment.PROTECTION, 1));
        me.items.add(mk(Material.COOKED_BEEF, 32, null));
        me.items.add(mk(Material.EXPERIENCE_BOTTLE, 16, null));

        // ---- Vip
        Kit vip = newKit("vip", "<gold>Vip", Material.DIAMOND_CHESTPLATE, "group.vip", "vip", 24, false, "", 0);
        vip.items.add(mk(Material.DIAMOND_SWORD, 1, "<gold>Vip Sword", Enchantment.SHARPNESS, 3, Enchantment.UNBREAKING, 3));
        vip.items.add(mk(Material.DIAMOND_PICKAXE, 1, "<gold>Vip Pickaxe", Enchantment.EFFICIENCY, 4, Enchantment.UNBREAKING, 3));
        vip.items.add(mk(Material.DIAMOND_HELMET, 1, null, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3));
        vip.items.add(mk(Material.DIAMOND_CHESTPLATE, 1, null, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3));
        vip.items.add(mk(Material.DIAMOND_LEGGINGS, 1, null, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3));
        vip.items.add(mk(Material.DIAMOND_BOOTS, 1, null, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3));
        vip.items.add(mk(Material.GOLDEN_APPLE, 8, null));
        vip.items.add(mk(Material.ENDER_PEARL, 8, null));
        vip.items.add(mk(Material.EXPERIENCE_BOTTLE, 32, null));
        vip.items.add(mk(Material.COOKED_BEEF, 64, null));

        // ---- Epic: bought from /shardshop
        Kit ep = newKit("epic", "<light_purple>Epic", Material.AMETHYST_SHARD, "", "", 48, true, "Epic Kit", 2500);
        ep.items.add(mk(Material.DIAMOND_SWORD, 1, "<light_purple>Epic Blade", Enchantment.SHARPNESS, 5, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1));
        ep.items.add(mk(Material.DIAMOND_PICKAXE, 1, "<light_purple>Epic Pickaxe", Enchantment.EFFICIENCY, 5, Enchantment.UNBREAKING, 3, Enchantment.FORTUNE, 3, Enchantment.MENDING, 1));
        ep.items.add(mk(Material.DIAMOND_HELMET, 1, "<light_purple>Epic Helmet", Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1));
        ep.items.add(mk(Material.DIAMOND_CHESTPLATE, 1, "<light_purple>Epic Chestplate", Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1));
        ep.items.add(mk(Material.DIAMOND_LEGGINGS, 1, "<light_purple>Epic Leggings", Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1));
        ep.items.add(mk(Material.DIAMOND_BOOTS, 1, "<light_purple>Epic Boots", Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1, Enchantment.FEATHER_FALLING, 4));
        ep.items.add(mk(Material.GOLDEN_APPLE, 16, null));
        ep.items.add(mk(Material.ENDER_PEARL, 16, null));
        ep.items.add(mk(Material.EXPERIENCE_BOTTLE, 64, null));
        ep.items.add(mk(Material.COOKED_BEEF, 64, null));

        // ---- Legend: bought from /shardshop, most expensive
        Kit lg = newKit("legend", "<gold><bold>Legend", Material.NETHER_STAR, "", "", 72, true, "Legend Kit", 10000);
        lg.items.add(mk(Material.NETHERITE_SWORD, 1, "<gold>Legend Blade", Enchantment.SHARPNESS, 5, Enchantment.FIRE_ASPECT, 2, Enchantment.LOOTING, 3, Enchantment.SWEEPING_EDGE, 3, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1));
        lg.items.add(mk(Material.NETHERITE_PICKAXE, 1, "<gold>Legend Pickaxe", Enchantment.EFFICIENCY, 5, Enchantment.FORTUNE, 3, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1));
        lg.items.add(mk(Material.NETHERITE_AXE, 1, "<gold>Legend Axe", Enchantment.SHARPNESS, 5, Enchantment.EFFICIENCY, 5, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1));
        lg.items.add(mk(Material.NETHERITE_HELMET, 1, "<gold>Legend Helmet", Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1, Enchantment.RESPIRATION, 3, Enchantment.AQUA_AFFINITY, 1));
        lg.items.add(mk(Material.NETHERITE_CHESTPLATE, 1, "<gold>Legend Chestplate", Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1));
        lg.items.add(mk(Material.NETHERITE_LEGGINGS, 1, "<gold>Legend Leggings", Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1));
        lg.items.add(mk(Material.NETHERITE_BOOTS, 1, "<gold>Legend Boots", Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.MENDING, 1, Enchantment.FEATHER_FALLING, 4, Enchantment.DEPTH_STRIDER, 3));
        lg.items.add(mk(Material.BOW, 1, "<gold>Legend Bow", Enchantment.POWER, 5, Enchantment.INFINITY, 1, Enchantment.UNBREAKING, 3));
        lg.items.add(mk(Material.ENCHANTED_GOLDEN_APPLE, 4, null));
        lg.items.add(mk(Material.GOLDEN_APPLE, 32, null));
        lg.items.add(mk(Material.TOTEM_OF_UNDYING, 2, null));
        lg.items.add(mk(Material.ENDER_PEARL, 16, null));
        lg.items.add(mk(Material.EXPERIENCE_BOTTLE, 64, null));
        lg.items.add(mk(Material.COOKED_BEEF, 64, null));
    }

    // --------------------------------------------------------------- messages

    private void send(CommandSender to, String key, Kit kit, String time) {
        String raw = getConfig().getString("messages." + key, key)
                .replace("%kit%", kit == null ? "" : plainName(kit))
                .replace("%rank%", kit == null ? "" : kit.rankDisplay)
                .replace("%time%", time == null ? "" : time);
        to.sendMessage(MM.deserialize(raw));
    }

    private void info(CommandSender to, String mini) {
        to.sendMessage(MM.deserialize(mini));
    }

    private String plainName(Kit k) {
        return PLAIN.serialize(MM.deserialize(k.name));
    }

    // --------------------------------------------------------------- commands

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command cmd, @NotNull String label, @NotNull String[] args) {
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        if (name.equals("kitadmin")) {
            if (!sender.hasPermission("kits.admin")) return true;
            admin(sender, args);
            return true;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage(getConfig().getString("messages.players-only", "Players only."));
            return true;
        }
        if (name.equals("kit") && args.length > 0) {
            Kit kit = kits.get(args[0].toLowerCase(Locale.ROOT));
            if (kit == null) { send(p, "unknown-kit", null, null); return true; }
            claim(p, kit);
            return true;
        }
        redeemVouchers(p, true);
        openMenu(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command cmd, @NotNull String alias, @NotNull String[] args) {
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        if (name.equals("kit") && args.length == 1) return filter(new ArrayList<>(kits.keySet()), args[0]);
        if (!name.equals("kitadmin") || !sender.hasPermission("kits.admin")) return List.of();
        if (args.length == 1) {
            return filter(List.of("help", "list", "create", "delete", "items", "additem", "setitem", "removeitem",
                    "setamount", "set", "unlock", "lock", "resetcooldown", "reload"), args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && List.of("delete", "items", "additem", "setitem", "removeitem", "setamount", "set").contains(sub))
            return filter(new ArrayList<>(kits.keySet()), args[1]);
        if (args.length == 2 && List.of("unlock", "lock", "resetcooldown").contains(sub))
            return filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        if (args.length == 3 && List.of("unlock", "lock", "resetcooldown").contains(sub))
            return filter(new ArrayList<>(kits.keySet()), args[2]);
        if (args.length == 3 && sub.equals("set"))
            return filter(List.of("name", "icon", "permission", "rank", "cooldown", "unlock", "voucher", "price"), args[2]);
        return List.of();
    }

    private List<String> filter(List<String> in, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return in.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(p)).toList();
    }

    // ------------------------------------------------------------ /kitadmin

    private void adminHelp(CommandSender s) {
        info(s, "<gold><bold>/kitadmin</bold> <gray>- hold the item in your hand for additem / setitem");
        info(s, "<yellow>list <gray>- all kits");
        info(s, "<yellow>create <id> <gray>/ <yellow>delete <id>");
        info(s, "<yellow>items <kit> <gray>- show the items with their numbers");
        info(s, "<yellow>additem <kit> <gray>- add the item in your hand (keeps enchants, name, amount)");
        info(s, "<yellow>setitem <kit> <number> <gray>- replace item with the one in your hand");
        info(s, "<yellow>removeitem <kit> <number>");
        info(s, "<yellow>setamount <kit> <number> <amount>");
        info(s, "<yellow>set <kit> name|icon|permission|rank|cooldown|unlock|voucher|price <value>");
        info(s, "<gray>  icon hand = use held item | permission none = no rank | cooldown -1 = one time only");
        info(s, "<gray>  unlock true = must be bought from /shardshop | voucher = shop item name");
        info(s, "<yellow>unlock <player> <kit> <gray>/ <yellow>lock <player> <kit> <gray>- give / take a bought kit");
        info(s, "<yellow>resetcooldown <player> <kit>  <gray>|  <yellow>reload");
    }

    private void admin(CommandSender s, String[] a) {
        if (a.length == 0 || a[0].equalsIgnoreCase("help")) { adminHelp(s); return; }
        String sub = a[0].toLowerCase(Locale.ROOT);

        switch (sub) {
            case "reload" -> {
                reloadConfig();
                loadKits();
                send(s, "reloaded", null, null);
            }
            case "list" -> {
                if (kits.isEmpty()) info(s, "<red>No kits.");
                for (Kit k : kits.values()) {
                    info(s, "<yellow>" + k.id + " <gray>- " + k.name + " <gray>(" + k.items.size() + " items, cooldown "
                            + k.cooldownHours + "h, perm: " + (k.permission.isEmpty() ? "none" : k.permission)
                            + ", shop: " + k.shopUnlock + ")");
                }
            }
            case "create" -> {
                if (a.length < 2) { info(s, "<red>/kitadmin create <id>"); return; }
                String id = a[1].toLowerCase(Locale.ROOT);
                if (kits.containsKey(id)) { info(s, "<red>That kit already exists."); return; }
                Kit k = new Kit(id);
                kits.put(id, k);
                saveKits();
                info(s, "<green>Created kit <white>" + id + "</white>. Add items with /kitadmin additem " + id);
            }
            case "delete" -> {
                Kit k = kitArg(s, a, 1);
                if (k == null) return;
                kits.remove(k.id);
                saveKits();
                info(s, "<green>Deleted kit <white>" + k.id);
            }
            case "items" -> {
                Kit k = kitArg(s, a, 1);
                if (k == null) return;
                info(s, "<gold>Items in " + k.id + ":");
                int i = 1;
                for (ItemStack it : k.items) {
                    info(s, "<yellow>" + i++ + ". <white>" + it.getAmount() + "x " + describe(it));
                }
            }
            case "additem" -> {
                Kit k = kitArg(s, a, 1);
                Player p = playerArg(s);
                if (k == null || p == null) return;
                ItemStack hand = heldItem(p);
                if (hand == null) return;
                k.items.add(untag(hand.clone()));
                saveKits();
                info(s, "<green>Added <white>" + hand.getAmount() + "x " + describe(hand) + "</white> to " + k.id + " (#" + k.items.size() + ")");
            }
            case "setitem" -> {
                Kit k = kitArg(s, a, 1);
                Player p = playerArg(s);
                if (k == null || p == null) return;
                int idx = indexArg(s, k, a, 2);
                ItemStack hand = heldItem(p);
                if (idx < 0 || hand == null) return;
                k.items.set(idx, untag(hand.clone()));
                saveKits();
                info(s, "<green>Item #" + (idx + 1) + " of " + k.id + " is now <white>" + hand.getAmount() + "x " + describe(hand));
            }
            case "removeitem" -> {
                Kit k = kitArg(s, a, 1);
                if (k == null) return;
                int idx = indexArg(s, k, a, 2);
                if (idx < 0) return;
                ItemStack removed = k.items.remove(idx);
                saveKits();
                info(s, "<green>Removed <white>" + describe(removed) + "</white> from " + k.id);
            }
            case "setamount" -> {
                Kit k = kitArg(s, a, 1);
                if (k == null) return;
                int idx = indexArg(s, k, a, 2);
                if (idx < 0) return;
                if (a.length < 4) { info(s, "<red>/kitadmin setamount <kit> <number> <amount>"); return; }
                try {
                    int amt = Integer.parseInt(a[3]);
                    ItemStack it = k.items.get(idx);
                    if (amt < 1 || amt > it.getMaxStackSize()) { info(s, "<red>Amount must be 1-" + it.getMaxStackSize()); return; }
                    it.setAmount(amt);
                    saveKits();
                    info(s, "<green>Item #" + (idx + 1) + " amount set to " + amt);
                } catch (NumberFormatException ex) { info(s, "<red>Not a number."); }
            }
            case "set" -> setField(s, a);
            case "unlock", "lock" -> {
                if (a.length < 3) { info(s, "<red>/kitadmin " + sub + " <player> <kit>"); return; }
                OfflinePlayer op = lookup(a[1]);
                Kit k = kits.get(a[2].toLowerCase(Locale.ROOT));
                if (op == null || k == null) { info(s, "<red>Unknown player or kit."); return; }
                setUnlocked(op.getUniqueId(), k, sub.equals("unlock"));
                info(s, "<green>" + (sub.equals("unlock") ? "Unlocked " : "Locked ") + k.id + " for " + a[1]);
            }
            case "resetcooldown" -> {
                if (a.length < 3) { info(s, "<red>/kitadmin resetcooldown <player> <kit>"); return; }
                OfflinePlayer op = lookup(a[1]);
                Kit k = kits.get(a[2].toLowerCase(Locale.ROOT));
                if (op == null || k == null) { info(s, "<red>Unknown player or kit."); return; }
                data.set("claimed." + op.getUniqueId() + "." + k.id, null);
                saveData();
                info(s, "<green>Cooldown reset.");
            }
            default -> adminHelp(s);
        }
    }

    private void setField(CommandSender s, String[] a) {
        Kit k = kitArg(s, a, 1);
        if (k == null) return;
        if (a.length < 4) { info(s, "<red>/kitadmin set <kit> <field> <value>"); return; }
        String field = a[2].toLowerCase(Locale.ROOT);
        String value = String.join(" ", java.util.Arrays.copyOfRange(a, 3, a.length));
        try {
            switch (field) {
                case "name" -> k.name = value;
                case "icon" -> {
                    if (value.equalsIgnoreCase("hand")) {
                        Player p = playerArg(s);
                        if (p == null) return;
                        ItemStack h = heldItem(p);
                        if (h == null) return;
                        k.icon = h.getType();
                    } else {
                        Material m = Material.matchMaterial(value);
                        if (m == null || m.isAir()) { info(s, "<red>Unknown material."); return; }
                        k.icon = m;
                    }
                }
                case "permission" -> k.permission = value.equalsIgnoreCase("none") ? "" : value;
                case "rank" -> k.rankDisplay = value;
                case "cooldown" -> k.cooldownHours = Long.parseLong(value);
                case "unlock" -> k.shopUnlock = Boolean.parseBoolean(value);
                case "voucher" -> k.voucher = value;
                case "price" -> k.price = Long.parseLong(value);
                default -> { info(s, "<red>Unknown field."); return; }
            }
        } catch (NumberFormatException ex) {
            info(s, "<red>Not a number.");
            return;
        }
        saveKits();
        info(s, "<green>Updated <white>" + field + "</white> of " + k.id);
    }

    private Kit kitArg(CommandSender s, String[] a, int i) {
        if (a.length <= i) { info(s, "<red>Missing kit name. Use /kitadmin list"); return null; }
        Kit k = kits.get(a[i].toLowerCase(Locale.ROOT));
        if (k == null) send(s, "unknown-kit", null, null);
        return k;
    }

    private Player playerArg(CommandSender s) {
        if (s instanceof Player p) return p;
        info(s, "<red>Only players can use this.");
        return null;
    }

    private ItemStack heldItem(Player p) {
        ItemStack h = p.getInventory().getItemInMainHand();
        if (h.getType().isAir()) { info(p, "<red>Hold an item in your main hand first."); return null; }
        return h;
    }

    private int indexArg(CommandSender s, Kit k, String[] a, int i) {
        if (a.length <= i) { info(s, "<red>Missing item number. Use /kitadmin items " + k.id); return -1; }
        try {
            int n = Integer.parseInt(a[i]);
            if (n < 1 || n > k.items.size()) { info(s, "<red>Item number must be 1-" + k.items.size()); return -1; }
            return n - 1;
        } catch (NumberFormatException ex) {
            info(s, "<red>Item number must be a number.");
            return -1;
        }
    }

    @SuppressWarnings("deprecation")
    private OfflinePlayer lookup(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        OfflinePlayer op = Bukkit.getOfflinePlayer(name);
        return op.hasPlayedBefore() ? op : null;
    }

    private String describe(ItemStack it) {
        ItemMeta m = it.getItemMeta();
        String n = (m != null && m.hasDisplayName()) ? PLAIN.serialize(m.displayName()) : pretty(it.getType());
        boolean ench = m != null && m.hasEnchants();
        return n + (ench ? " (" + m.getEnchants().size() + " enchants)" : "");
    }

    // -------------------------------------------------------------------- menu

    private void openMenu(Player p) {
        KitsHolder holder = new KitsHolder();
        int n = kits.size();
        int rows = Math.max(1, (n + 6) / 7);
        Inventory inv = Bukkit.createInventory(holder, (rows + 2) * 9, MM.deserialize(getConfig().getString("title", "Kits")));
        holder.inventory = inv;

        int i = 0;
        for (Kit kit : kits.values()) {
            int row = i / 7;
            int inRow = Math.min(7, n - row * 7);
            int slot = (1 + row) * 9 + (9 - inRow) / 2 + (i % 7);
            inv.setItem(slot, icon(p, kit));
            holder.slots.put(slot, kit);
            i++;
        }
        p.openInventory(inv);
    }

    private ItemStack icon(Player p, Kit kit) {
        ItemStack it = new ItemStack(kit.icon);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(MM.deserialize(kit.name).decoration(TextDecoration.ITALIC, false));

        List<Component> lore = new ArrayList<>();
        int shown = 0;
        for (ItemStack s : kit.items) {
            if (shown++ >= 14) {
                lore.add(plainLine("+" + (kit.items.size() - 14) + " more...", NamedTextColor.DARK_GRAY));
                break;
            }
            ItemMeta im = s.getItemMeta();
            String nm = (im != null && im.hasDisplayName()) ? PLAIN.serialize(im.displayName()) : pretty(s.getType());
            Component line = Component.text(s.getAmount() + "x ", NamedTextColor.GRAY)
                    .append(Component.text(nm, NamedTextColor.WHITE));
            if (im != null && im.hasEnchants()) line = line.append(Component.text(" \u2726", NamedTextColor.LIGHT_PURPLE));
            lore.add(line.decoration(TextDecoration.ITALIC, false));
        }
        lore.add(Component.empty());

        switch (status(p, kit)) {
            case NO_RANK -> lore.add(plainLine("Locked - requires the " + kit.rankDisplay + " rank", NamedTextColor.RED));
            case NOT_UNLOCKED -> {
                lore.add(plainLine("Locked - buy it from /shardshop", NamedTextColor.RED));
                if (kit.price > 0) lore.add(plainLine("Price: " + String.format("%,d", kit.price) + " shards", NamedTextColor.LIGHT_PURPLE));
            }
            case CLAIMED_ONCE -> lore.add(plainLine("Already claimed", NamedTextColor.RED));
            case COOLDOWN -> lore.add(plainLine("Cooldown: " + format(remainingMillis(p, kit)), NamedTextColor.RED));
            case OK -> lore.add(plainLine("Click to claim", NamedTextColor.GREEN));
        }
        meta.lore(lore);
        it.setItemMeta(meta);
        return it;
    }

    private Component plainLine(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private String pretty(Material m) {
        String[] parts = m.name().toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String s : parts) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(s.charAt(0))).append(s.substring(1));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ status

    private enum Status { OK, NO_RANK, NOT_UNLOCKED, CLAIMED_ONCE, COOLDOWN }

    private Status status(Player p, Kit kit) {
        if (!kit.permission.isEmpty() && !p.hasPermission(kit.permission)) return Status.NO_RANK;
        if (kit.shopUnlock && !isUnlocked(p.getUniqueId(), kit)) return Status.NOT_UNLOCKED;
        long left = remainingMillis(p, kit);
        if (left == Long.MAX_VALUE) return Status.CLAIMED_ONCE;
        if (left > 0) return Status.COOLDOWN;
        return Status.OK;
    }

    private boolean isUnlocked(UUID u, Kit k) {
        return data.getStringList("unlocked." + u).contains(k.id);
    }

    private void setUnlocked(UUID u, Kit k, boolean on) {
        List<String> list = new ArrayList<>(data.getStringList("unlocked." + u));
        list.remove(k.id);
        if (on) list.add(k.id);
        data.set("unlocked." + u, list.isEmpty() ? null : list);
        saveData();
    }

    /** 0 = can claim now, Long.MAX_VALUE = one-time kit already claimed, otherwise millis left. */
    private long remainingMillis(Player p, Kit kit) {
        String key = "claimed." + p.getUniqueId() + "." + kit.id;
        if (!data.contains(key)) return 0;
        if (kit.cooldownHours < 0) return Long.MAX_VALUE;
        if (kit.cooldownHours == 0) return 0;
        long next = data.getLong(key) + kit.cooldownHours * 3_600_000L;
        return Math.max(0, next - System.currentTimeMillis());
    }

    private void claim(Player p, Kit kit) {
        switch (status(p, kit)) {
            case NO_RANK -> { send(p, "no-rank", kit, null); return; }
            case NOT_UNLOCKED -> { send(p, "not-unlocked", kit, null); return; }
            case CLAIMED_ONCE -> { send(p, "already-claimed", kit, null); return; }
            case COOLDOWN -> { send(p, "cooldown", kit, format(remainingMillis(p, kit))); return; }
            case OK -> { }
        }
        boolean dropped = false;
        for (ItemStack item : kit.items) {
            ItemStack give = tag(item.clone());
            for (ItemStack rest : p.getInventory().addItem(give).values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), rest);
                dropped = true;
            }
        }
        data.set("claimed." + p.getUniqueId() + "." + kit.id, System.currentTimeMillis());
        saveData();
        send(p, "claimed", kit, null);
        if (dropped) send(p, "inventory-full", kit, null);
    }

    private String format(long millis) {
        long s = millis / 1000;
        long d = s / 86400, h = (s % 86400) / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (d > 0) return d + "d " + h + "h";
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m " + sec + "s";
        return sec + "s";
    }

    // ---------------------------------------------------- item tagging / sell

    private ItemStack tag(ItemStack it) {
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(protectKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack untag(ItemStack it) {
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().remove(protectKey);
            it.setItemMeta(meta);
        }
        return it;
    }

    /** Kit items (tagged when claimed) and unlock vouchers can't be sold. */
    private boolean isProtected(ItemStack s) {
        if (s == null || s.getType().isAir() || !s.hasItemMeta()) return false;
        if (s.getItemMeta().getPersistentDataContainer().has(protectKey, PersistentDataType.BYTE)) return true;
        for (Kit k : kits.values()) if (isVoucher(s, k)) return true;
        return false;
    }

    private boolean isVoucher(ItemStack s, Kit k) {
        if (!k.shopUnlock || k.voucher.isEmpty() || s == null || !s.hasItemMeta()) return false;
        ItemMeta m = s.getItemMeta();
        if (!m.hasDisplayName()) return false;
        if (!PLAIN.serialize(m.displayName()).trim().equalsIgnoreCase(k.voucher.trim())) return false;
        List<Component> lore = m.lore();
        if (lore == null) return false;
        String marker = getConfig().getString("voucher-marker", "Right-click to unlock").toLowerCase(Locale.ROOT);
        for (Component c : lore) if (PLAIN.serialize(c).toLowerCase(Locale.ROOT).contains(marker)) return true;
        return false;
    }

    private static boolean holderIs(Inventory inv, String className) {
        InventoryHolder h = inv.getHolder();
        return h != null && h.getClass().getName().equals(className);
    }

    // ---------------------------------------------------------------- vouchers

    /** Unlocks every kit whose shard-shop voucher the player is carrying. */
    private void redeemVouchers(Player p, boolean silentIfAlready) {
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack s = contents[i];
            if (s == null || s.getType().isAir()) continue;
            for (Kit k : kits.values()) {
                if (!isVoucher(s, k)) continue;
                if (isUnlocked(p.getUniqueId(), k)) {
                    if (!silentIfAlready) send(p, "already-unlocked", k, null);
                    break;
                }
                setUnlocked(p.getUniqueId(), k, true);
                int left = s.getAmount() - 1;
                if (left > 0) { ItemStack c = s.clone(); c.setAmount(left); p.getInventory().setItem(i, c); }
                else p.getInventory().setItem(i, null);
                send(p, "unlocked", k, null);
                break;
            }
        }
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack it = e.getItem();
        if (it == null) return;
        for (Kit k : kits.values()) {
            if (!isVoucher(it, k)) continue;
            e.setCancelled(true);
            Player p = e.getPlayer();
            if (isUnlocked(p.getUniqueId(), k)) { send(p, "already-unlocked", k, null); return; }
            setUnlocked(p.getUniqueId(), k, true);
            int left = it.getAmount() - 1;
            if (left > 0) { ItemStack c = it.clone(); c.setAmount(left); p.getInventory().setItemInMainHand(c); }
            else p.getInventory().setItemInMainHand(null);
            send(p, "unlocked", k, null);
            return;
        }
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();

        // kits menu
        if (top.getHolder() instanceof KitsHolder holder) {
            e.setCancelled(true);
            if (!(e.getWhoClicked() instanceof Player p)) return;
            if (e.getClickedInventory() != top) return;
            Kit kit = holder.slots.get(e.getSlot());
            if (kit == null) return;
            claim(p, kit);
            for (Map.Entry<Integer, Kit> en : holder.slots.entrySet()) {
                holder.inventory.setItem(en.getKey(), icon(p, en.getValue()));
            }
            return;
        }

        if (!(e.getWhoClicked() instanceof Player p)) return;

        // /shardshop purchase -> unlock right after the click is processed
        if (holderIs(top, "me.shop.ShopMenu")) {
            getServer().getScheduler().runTask(this, () -> redeemVouchers(p, true));
            return;
        }

        // /sell: block kit items
        if (holderIs(top, "me.shop.SellMenu")) {
            Inventory clicked = e.getClickedInventory();
            boolean into = false;
            if (clicked != null && clicked.equals(top)) {
                into = isProtected(e.getCursor());
                if (e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() >= 0)
                    into |= isProtected(p.getInventory().getItem(e.getHotbarButton()));
                if (e.getClick() == ClickType.SWAP_OFFHAND)
                    into |= isProtected(p.getInventory().getItemInOffHand());
            } else if (clicked != null && e.isShiftClick()) {
                into = isProtected(e.getCurrentItem());
            }
            if (into) {
                e.setCancelled(true);
                send(p, "sell-blocked", null, null);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (top.getHolder() instanceof KitsHolder) { e.setCancelled(true); return; }
        if (holderIs(top, "me.shop.SellMenu") && isProtected(e.getOldCursor())) {
            for (int raw : e.getRawSlots()) {
                if (raw < top.getSize()) {
                    e.setCancelled(true);
                    if (e.getWhoClicked() instanceof Player p) send(p, "sell-blocked", null, null);
                    return;
                }
            }
        }
    }

    /** Last line of defence: runs before ShopPlugin sells the contents, hands kit items back. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onSellClose(InventoryCloseEvent e) {
        Inventory inv = e.getInventory();
        if (!holderIs(inv, "me.shop.SellMenu")) return;
        if (!(e.getPlayer() instanceof Player p)) return;
        boolean returned = false;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!isProtected(s)) continue;
            inv.setItem(i, null);
            for (ItemStack rest : p.getInventory().addItem(s).values())
                p.getWorld().dropItemNaturally(p.getLocation(), rest);
            returned = true;
        }
        if (returned) send(p, "sell-blocked", null, null);
    }
}
