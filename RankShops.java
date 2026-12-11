package net.flaronmc.rankshops;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class RankShops extends JavaPlugin implements Listener {

    private static final int[] AUTO = {
        10, 11, 12, 13, 14, 15, 16,
        19, 20, 21, 22, 23, 24, 25,
        28, 29, 30, 31, 32, 33, 34,
        37, 38, 39, 40, 41, 42, 43};
    private static final int[] MENU_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 23, 24, 25};
    private static final int MENU_EXCLUSIVE_SLOT = 22;
    private static final int MENU_CLOSE_SLOT = 31;
    private static final int CAT_BACK_SLOT = 49;

    /* ============ الموديلات ============ */
    static final class Item {
        ItemStack give;
        boolean giveItem = true;
        boolean spawner = false;
        double price = -1;   // سعر الكمية المكتوبة (amount). -1 = ما ينشرى
        double sell = -1;    // سعر بيع القطعة. -1 = ما ينباع
        int slot = -1;
        final List<String> baseLore = new ArrayList<>();
        final List<String> commands = new ArrayList<>();
    }

    static final class Category {
        String id;
        String title;
        Material icon = Material.CHEST;
        boolean exclusive;
        boolean quantityGui;
        final List<Item> items = new ArrayList<>();
    }

    static final class Shop {
        String id;
        String title;
        String permission;
        double discount;
        double sellBonus;
        final List<Category> cats = new ArrayList<>();
    }

    static final class MenuH implements InventoryHolder {
        Inventory inv; Shop shop;
        final Map<Integer, Category> map = new HashMap<>();
        @Override public Inventory getInventory() { return inv; }
    }
    static final class CatH implements InventoryHolder {
        Inventory inv; Shop shop; Category cat;
        final Map<Integer, Item> map = new HashMap<>();
        @Override public Inventory getInventory() { return inv; }
    }
    static final class QtyH implements InventoryHolder {
        Inventory inv; Shop shop; Category cat; Item item;
        boolean buy; int qty = 1; int max = 64;
        @Override public Inventory getInventory() { return inv; }
    }

    private final Map<String, Category> regular = new LinkedHashMap<>();
    private final Map<String, Shop> shops = new LinkedHashMap<>();
    private Method getUserMethod;

    /* ============ lifecycle ============ */
    @Override public void onEnable() {
        saveDefaultConfig();
        loadAll();
        getServer().getPluginManager().registerEvents(this, this);
    }

    private void loadAll() {
        reloadConfig();
        regular.clear();
        shops.clear();

        ConfigurationSection rs = getConfig().getConfigurationSection("regular-items");
        if (rs != null) {
            for (String id : rs.getKeys(false)) {
                Category c = parseCategory(id, rs.getConfigurationSection(id), false);
                if (c != null) regular.put(id.toLowerCase(Locale.ROOT), c);
            }
        }

        ConfigurationSection ss = getConfig().getConfigurationSection("shops");
        if (ss == null) { getLogger().warning("No 'shops' section in config.yml"); return; }
        for (String id : ss.getKeys(false)) {
            ConfigurationSection s = ss.getConfigurationSection(id);
            if (s == null) continue;
            Shop sh = new Shop();
            sh.id = id.toLowerCase(Locale.ROOT);
            sh.title = color(s.getString("title", id));
            sh.permission = s.getString("permission", "");
            sh.discount = Math.max(0, Math.min(100, s.getDouble("discount-percent", 0)));
            sh.sellBonus = Math.max(-100, s.getDouble("sell-bonus-percent", 0));
            if (s.getBoolean("include-regular", true)) sh.cats.addAll(regular.values());
            Category ex = parseCategory(id + "-exclusive", s.getConfigurationSection("exclusive"), true);
            if (ex != null) sh.cats.add(ex);
            shops.put(sh.id, sh);
            getLogger().info("Shop '" + sh.id + "': " + sh.cats.size() + " categories, discount " + sh.discount + "%");
        }
    }

    private Category parseCategory(String id, ConfigurationSection s, boolean exclusive) {
        if (s == null) return null;
        Category c = new Category();
        c.id = id;
        c.title = color(s.getString("title", id));
        Material icon = Material.matchMaterial(s.getString("icon", "CHEST"));
        c.icon = icon != null ? icon : Material.CHEST;
        c.exclusive = exclusive;
        c.quantityGui = s.getBoolean("quantity-gui", !exclusive);
        for (Map<?, ?> m : s.getMapList("items")) {
            Item it = parseItem(m, id);
            if (it != null) c.items.add(it);
        }
        return c;
    }

    private Item parseItem(Map<?, ?> m, String where) {
        String spawner = str(m, "spawner");
        String matName = str(m, "material");
        if (spawner != null && matName == null) matName = "SPAWNER";
        Material mat = matName == null ? null : Material.matchMaterial(matName);
        if (mat == null) {
            getLogger().warning("[" + where + "] skipped item, unknown material: " + matName);
            return null;
        }
        double price = num(m, "price", -1);
        double sell = num(m, "sell", -1);
        if (price < 0 && sell < 0) {
            getLogger().warning("[" + where + "] skipped " + mat + ": needs 'price' or 'sell'");
            return null;
        }
        int amount = (int) Math.max(1, num(m, "amount", 1));

        ItemStack stack = new ItemStack(mat, amount);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) { getLogger().warning("[" + where + "] skipped " + mat + ": no item meta"); return null; }

        Item it = new Item();
        if (spawner != null) {
            try {
                EntityType et = EntityType.valueOf(spawner.toUpperCase(Locale.ROOT));
                if (meta instanceof BlockStateMeta bsm && bsm.getBlockState() instanceof CreatureSpawner cs) {
                    cs.setSpawnedType(et);
                    bsm.setBlockState(cs);
                    it.spawner = true;
                }
            } catch (IllegalArgumentException ex) {
                getLogger().warning("[" + where + "] unknown spawner type: " + spawner);
            }
        }

        String name = str(m, "name");
        if (name != null) meta.setDisplayName(color(name));

        Object lo = m.get("lore");
        if (lo instanceof List<?> ll) for (Object o : ll) it.baseLore.add(color(String.valueOf(o)));

        Object eo = m.get("enchants");
        if (eo instanceof Map<?, ?> em) {
            for (Map.Entry<?, ?> e : em.entrySet()) {
                Enchantment en = enchant(String.valueOf(e.getKey()));
                int lvl = e.getValue() instanceof Number n ? n.intValue() : 1;
                if (en == null) {
                    getLogger().warning("[" + where + "] unknown enchantment: " + e.getKey());
                    continue;
                }
                if (meta instanceof EnchantmentStorageMeta esm) esm.addStoredEnchant(en, lvl, true);
                else meta.addEnchant(en, lvl, true);
            }
        }
        stack.setItemMeta(meta);

        it.give = stack;
        it.price = price;
        it.sell = sell;
        it.slot = (int) num(m, "slot", -1);
        Object gi = m.get("give-item");
        if (gi instanceof Boolean b) it.giveItem = b;
        Object cm = m.get("commands");
        if (cm instanceof List<?> cl) for (Object o : cl) it.commands.add(String.valueOf(o));
        return it;
    }

    private static String str(Map<?, ?> m, String k) {
        Object o = m.get(k);
        return o == null ? null : String.valueOf(o);
    }

    private static double num(Map<?, ?> m, String k, double def) {
        Object o = m.get(k);
        if (o instanceof Number n) return n.doubleValue();
        if (o != null) {
            try { return Double.parseDouble(String.valueOf(o)); } catch (NumberFormatException ignored) { }
        }
        return def;
    }

    @SuppressWarnings("deprecation")
    private static Enchantment enchant(String name) {
        Enchantment e = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(name.toLowerCase(Locale.ROOT)));
        if (e != null) return e;
        return Enchantment.getByName(name.toUpperCase(Locale.ROOT));
    }

    /* ============ الأوامر ============ */
    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        switch (c.getName().toLowerCase(Locale.ROOT)) {
            case "plusshop" -> open(s, "plus");
            case "premiumshop" -> open(s, "premium");
            case "rankshop" -> {
                if (a.length == 0) { s.sendMessage("§eShops: §f" + String.join(", ", shops.keySet())); return true; }
                if (a[0].equalsIgnoreCase("reload")) {
                    if (!s.hasPermission("rankshop.admin")) { s.sendMessage("§cNo permission."); return true; }
                    loadAll();
                    s.sendMessage(msg("reloaded"));
                    return true;
                }
                open(s, a[0].toLowerCase(Locale.ROOT));
            }
            default -> { return false; }
        }
        return true;
    }

    private void open(CommandSender s, String id) {
        if (!(s instanceof Player p)) { s.sendMessage("Players only."); return; }
        Shop sh = shops.get(id);
        if (sh == null) { p.sendMessage(msg("unknown-shop")); return; }
        if (!hasAccess(p, sh) && !getConfig().getBoolean("settings.view-without-permission", true)) {
            p.sendMessage(msg("no-permission"));
            return;
        }
        openMenu(p, sh);
    }

    private boolean hasAccess(Player p, Shop s) {
        return s.permission == null || s.permission.isEmpty() || p.hasPermission(s.permission);
    }

    /* ============ الأسعار ============ */
    private double buyPrice(Shop s, Category c, Item it) {
        return c.exclusive ? it.price : round2(it.price * (100.0 - s.discount) / 100.0);
    }

    private double sellPrice(Shop s, Item it) {
        return it.sell < 0 ? -1 : round2(it.sell * (100.0 + s.sellBonus) / 100.0);
    }

    private double buyUnit(Shop s, Category c, Item it) {
        return buyPrice(s, c, it) / it.give.getAmount();
    }

    /* ============ القائمة الرئيسية ============ */
    private void openMenu(Player p, Shop sh) {
        MenuH h = new MenuH();
        h.shop = sh;
        h.inv = Bukkit.createInventory(h, 36, sh.title);
        int ri = 0;
        for (Category c : sh.cats) {
            int slot;
            if (c.exclusive) slot = MENU_EXCLUSIVE_SLOT;
            else if (ri < MENU_SLOTS.length) slot = MENU_SLOTS[ri++];
            else continue;
            List<String> lore = new ArrayList<>();
            if (c.exclusive) lore.add(msg("menu-exclusive"));
            else if (sh.discount > 0) lore.add(ph(msg("menu-discount"), "{percent}", fmt(sh.discount)));
            lore.add("");
            lore.add(msg("menu-click"));
            h.inv.setItem(slot, named(c.icon, "§e" + c.title, lore));
            h.map.put(slot, c);
        }
        h.inv.setItem(MENU_CLOSE_SLOT, named(Material.BARRIER, msg("back-button"), List.of()));
        p.openInventory(h.inv);
    }

    /* ============ واجهة القسم ============ */
    private void openCat(Player p, Shop sh, Category cat) {
        CatH h = new CatH();
        h.shop = sh;
        h.cat = cat;
        h.inv = Bukkit.createInventory(h, 54, cat.title);
        boolean access = hasAccess(p, sh);

        Set<Integer> used = new HashSet<>();
        used.add(CAT_BACK_SLOT);
        List<Item> pending = new ArrayList<>();
        for (Item it : cat.items) {
            if (it.slot >= 0 && it.slot < 54 && !used.contains(it.slot)) {
                placeItem(h, it.slot, it, access);
                used.add(it.slot);
            } else {
                pending.add(it);
            }
        }
        int ai = 0;
        for (Item it : pending) {
            int slot = -1;
            while (ai < AUTO.length) {
                int cand = AUTO[ai++];
                if (!used.contains(cand)) { slot = cand; break; }
            }
            if (slot < 0) {
                for (int i = 0; i < 54; i++) if (!used.contains(i)) { slot = i; break; }
            }
            if (slot < 0) break;
            placeItem(h, slot, it, access);
            used.add(slot);
        }
        h.inv.setItem(CAT_BACK_SLOT, named(Material.BARRIER, msg("back-to-menu"), List.of()));
        p.openInventory(h.inv);
    }

    private void placeItem(CatH h, int slot, Item it, boolean access) {
        Shop s = h.shop;
        Category c = h.cat;
        ItemStack icon = it.give.clone();
        icon.setAmount(Math.min(icon.getAmount(), Math.max(1, icon.getMaxStackSize())));
        ItemMeta m = icon.getItemMeta();
        List<String> lore = new ArrayList<>(it.baseLore);
        if (!lore.isEmpty()) lore.add("");
        lore.add(ph(msg("lore-amount"), "{amount}", String.valueOf(it.give.getAmount())));
        if (it.price >= 0) {
            double now = buyPrice(s, c, it);
            if (!c.exclusive && s.discount > 0)
                lore.add(ph(msg("lore-buy-discount"), "{price}", fmt(now), "{old}", fmt(it.price), "{percent}", fmt(s.discount)));
            else
                lore.add(ph(msg("lore-buy"), "{price}", fmt(now)));
        } else {
            lore.add(msg("lore-cant-buy"));
        }
        if (c.quantityGui) {
            double sp = sellPrice(s, it);
            if (sp >= 0 && !it.spawner) lore.add(ph(msg("lore-sell"), "{sell}", fmt(sp)));
        }
        lore.add("");
        if (!access) lore.add(msg("lore-locked"));
        else if (c.quantityGui) lore.add(msg("lore-click-gui"));
        else lore.add(msg("lore-click-buy"));
        m.setLore(lore);
        icon.setItemMeta(m);
        h.inv.setItem(slot, icon);
        h.map.put(slot, it);
    }

    /* ============ واجهة تحديد الكمية ============ */
    private void openQty(Player p, Shop sh, Category cat, Item it, boolean buy) {
        QtyH q = new QtyH();
        q.shop = sh; q.cat = cat; q.item = it; q.buy = buy;
        if (buy) {
            q.max = 64;
        } else {
            int have = count(p, it.give.getType());
            if (have == 0) { p.sendMessage(ph(msg("dont-have"), "{item}", pretty(it.give.getType()))); return; }
            q.max = Math.min(64, have);
        }
        String name = itemName(it);
        q.inv = Bukkit.createInventory(q, 54, (buy ? msg("title-buying") : msg("title-selling")) + " " + name);
        fillQty(q);
        p.openInventory(q.inv);
    }

    private double qtyUnit(QtyH q) {
        return q.buy ? buyUnit(q.shop, q.cat, q.item) : sellPrice(q.shop, q.item);
    }

    private void fillQty(QtyH q) {
        Inventory inv = q.inv;
        inv.clear();
        double unit = qtyUnit(q);
        double total = round2(unit * q.qty);

        inv.setItem(10, named(Material.RED_CONCRETE, msg("qty-cancel"), List.of()));
        inv.setItem(16, named(Material.LIME_CONCRETE, q.buy ? msg("qty-confirm-buy") : msg("qty-confirm-sell"),
            List.of("§7" + msg("qty-quantity") + ": §f" + q.qty, "§7" + msg("qty-total") + ": §f" + symbol() + fmt(total))));

        ItemStack disp = q.item.give.clone();
        disp.setAmount(q.qty);
        ItemMeta dm = disp.getItemMeta();
        dm.setLore(List.of("§7" + msg("qty-each") + ": §f" + symbol() + fmt(unit),
            "§7" + msg("qty-quantity") + ": §f" + q.qty, "§7" + msg("qty-total") + ": §f" + symbol() + fmt(total)));
        disp.setItemMeta(dm);
        inv.setItem(13, disp);

        inv.setItem(22, named(Material.LIGHT_GRAY_STAINED_GLASS_PANE,
            "§e" + (q.buy ? msg("qty-cost") : msg("qty-you-get")) + ": §f" + symbol() + fmt(total),
            List.of("§7" + msg("qty-quantity") + ": §f" + q.qty + " §7(max " + q.max + ")")));

        int[] redSlots = {27, 28, 29};
        int[] redVals = {64, 10, 1};
        int[] greenSlots = {33, 34, 35};
        int[] greenVals = {1, 10, 64};
        for (int i = 0; i < 3; i++) {
            ItemStack r = named(Material.RED_STAINED_GLASS_PANE, "§c-" + redVals[i], List.of());
            r.setAmount(redVals[i]);
            inv.setItem(redSlots[i], r);
            ItemStack g = named(Material.LIME_STAINED_GLASS_PANE, "§a+" + greenVals[i], List.of());
            g.setAmount(greenVals[i]);
            inv.setItem(greenSlots[i], g);
        }
    }

    private static int delta(int slot) {
        return switch (slot) {
            case 27 -> -64;
            case 28 -> -10;
            case 29 -> -1;
            case 33 -> 1;
            case 34 -> 10;
            case 35 -> 64;
            default -> 0;
        };
    }

    /* ============ كليكات ============ */
    @EventHandler
    public void onDrag(InventoryDragEvent ev) {
        InventoryHolder h = ev.getView().getTopInventory().getHolder();
        if (h instanceof MenuH || h instanceof CatH || h instanceof QtyH) ev.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent ev) {
        Inventory top = ev.getView().getTopInventory();
        InventoryHolder h = top.getHolder();
        if (!(h instanceof MenuH) && !(h instanceof CatH) && !(h instanceof QtyH)) return;
        ev.setCancelled(true);
        if (!(ev.getWhoClicked() instanceof Player p)) return;
        int slot = ev.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) return;

        if (h instanceof MenuH mh) {
            if (slot == MENU_CLOSE_SLOT) { p.closeInventory(); return; }
            Category c = mh.map.get(slot);
            if (c != null) openCat(p, mh.shop, c);
            return;
        }

        if (h instanceof QtyH q) {
            if (slot == 10) { openCat(p, q.shop, q.cat); return; }
            if (slot == 16) {
                if (q.buy) purchase(p, q.shop, q.cat, q.item, q.qty);
                else sellItems(p, q.shop, q.item, q.qty);
                openCat(p, q.shop, q.cat);
                return;
            }
            int d = delta(slot);
            if (d != 0) {
                q.qty = Math.max(1, Math.min(q.max, q.qty + d));
                fillQty(q);
            }
            return;
        }

        CatH ch = (CatH) h;
        if (slot == CAT_BACK_SLOT) { openMenu(p, ch.shop); return; }
        Item it = ch.map.get(slot);
        if (it == null) return;

        switch (ev.getClick()) {
            case LEFT, SHIFT_LEFT -> {
                if (!hasAccess(p, ch.shop)) { p.sendMessage(msg("no-permission")); return; }
                if (it.price < 0) { p.sendMessage(msg("cant-buy")); return; }
                if (ch.cat.quantityGui) openQty(p, ch.shop, ch.cat, it, true);
                else purchase(p, ch.shop, ch.cat, it, it.give.getAmount());
            }
            case RIGHT, SHIFT_RIGHT -> {
                if (!ch.cat.quantityGui) {
                    if (!hasAccess(p, ch.shop)) { p.sendMessage(msg("no-permission")); return; }
                    if (it.price < 0) { p.sendMessage(msg("cant-buy")); return; }
                    purchase(p, ch.shop, ch.cat, it, it.give.getAmount());
                    return;
                }
                if (!hasAccess(p, ch.shop)) { p.sendMessage(msg("no-permission")); return; }
                if (it.spawner || sellPrice(ch.shop, it) < 0) { p.sendMessage(msg("cant-sell")); return; }
                openQty(p, ch.shop, ch.cat, it, false);
            }
            default -> { }
        }
    }

    /* ============ الشراء والبيع ============ */
    private void purchase(Player p, Shop sh, Category cat, Item it, int n) {
        if (!hasAccess(p, sh)) { p.sendMessage(msg("no-permission")); return; }
        double total = round2(buyUnit(sh, cat, it) * n);
        int st = withdraw(p, total);
        if (st == 1) { p.sendMessage(ph(msg("not-enough-money"), "{price}", fmt(total))); return; }
        if (st == 2) { p.sendMessage(msg("economy-error")); return; }

        if (it.giveItem) {
            int maxStack = Math.max(1, it.give.getMaxStackSize());
            int left = n;
            while (left > 0) {
                int c = Math.min(left, maxStack);
                ItemStack give = it.give.clone();
                give.setAmount(c);
                Map<Integer, ItemStack> over = p.getInventory().addItem(give);
                over.values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
                left -= c;
            }
        }
        if (!cat.quantityGui)
            for (String cmd : it.commands)
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("{player}", p.getName()));
        p.sendMessage(ph(msg("bought"), "{amount}", String.valueOf(n), "{item}", itemName(it), "{price}", fmt(total)));
    }

    private void sellItems(Player p, Shop sh, Item it, int n) {
        if (!hasAccess(p, sh)) { p.sendMessage(msg("no-permission")); return; }
        Material mat = it.give.getType();
        int have = count(p, mat);
        if (have == 0) { p.sendMessage(ph(msg("dont-have"), "{item}", pretty(mat))); return; }
        n = Math.min(n, have);
        double gain = round2(sellPrice(sh, it) * n);
        if (!deposit(p, gain)) { p.sendMessage(msg("economy-error")); return; }
        p.getInventory().removeItem(new ItemStack(mat, n));
        p.sendMessage(ph(msg("sold"), "{amount}", String.valueOf(n), "{item}", pretty(mat), "{price}", fmt(gain)));
    }

    private int count(Player p, Material m) {
        int have = 0;
        for (ItemStack it : p.getInventory().getStorageContents())
            if (it != null && it.getType() == m) have += it.getAmount();
        return have;
    }

    /* ============ الاقتصاد (EssentialsX) ============ */
    private Object essUser(Player p) throws Exception {
        Plugin ess = getServer().getPluginManager().getPlugin("Essentials");
        if (ess == null) return null;
        if (getUserMethod == null) {
            for (Class<?> pt : new Class<?>[]{Player.class, Object.class}) {
                try { getUserMethod = ess.getClass().getMethod("getUser", pt); break; } catch (NoSuchMethodException ignored) { }
            }
        }
        if (getUserMethod == null) return null;
        return getUserMethod.invoke(ess, p);
    }

    /** 0 = تم، 1 = رصيد ما يكفي، 2 = خطأ اقتصاد */
    private int withdraw(Player p, double amount) {
        try {
            Object u = essUser(p);
            if (u == null) return 2;
            BigDecimal bal = (BigDecimal) u.getClass().getMethod("getMoney").invoke(u);
            BigDecimal amt = BigDecimal.valueOf(amount);
            if (bal.compareTo(amt) < 0) return 1;
            u.getClass().getMethod("setMoney", BigDecimal.class).invoke(u, bal.subtract(amt));
            return 0;
        } catch (Throwable t) {
            getLogger().warning("Economy error: " + t);
            getUserMethod = null;
            return 2;
        }
    }

    private boolean deposit(Player p, double amount) {
        try {
            Object u = essUser(p);
            if (u == null) return false;
            BigDecimal bal = (BigDecimal) u.getClass().getMethod("getMoney").invoke(u);
            u.getClass().getMethod("setMoney", BigDecimal.class).invoke(u, bal.add(BigDecimal.valueOf(amount)));
            return true;
        } catch (Throwable t) {
            getLogger().warning("Economy error: " + t);
            getUserMethod = null;
            return false;
        }
    }

    /* ============ أدوات ============ */
    private String msg(String key) {
        return color(getConfig().getString("messages." + key, key));
    }

    private String symbol() { return getConfig().getString("settings.currency-symbol", "$"); }

    private String ph(String s, String... kv) {
        String out = s.replace("{symbol}", symbol());
        for (int i = 0; i + 1 < kv.length; i += 2) out = out.replace(kv[i], kv[i + 1]);
        return out;
    }

    private String itemName(Item it) {
        ItemMeta m = it.give.getItemMeta();
        return (m != null && m.hasDisplayName()) ? m.getDisplayName() : pretty(it.give.getType());
    }

    private static ItemStack named(Material mat, String name, List<String> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta mt = it.getItemMeta();
        mt.setDisplayName(name);
        if (!lore.isEmpty()) mt.setLore(lore);
        it.setItemMeta(mt);
        return it;
    }

    private static String color(String s) { return ChatColor.translateAlternateColorCodes('&', s); }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    private static String fmt(double d) {
        if (d == Math.floor(d)) return String.format(Locale.US, "%,d", (long) d);
        return String.format(Locale.US, "%,.2f", d);
    }

    private static String pretty(Material m) {
        StringBuilder sb = new StringBuilder();
        for (String w : m.name().toLowerCase(Locale.ROOT).split("_"))
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');
        return sb.toString().trim();
    }
                       }              
            
