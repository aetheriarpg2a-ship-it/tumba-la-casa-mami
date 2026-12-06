package com.ejemplo.tumbas;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class TumbasPlugin extends JavaPlugin implements Listener {

    private static final int DURACION_TUMBA_SEG = 300;
    private static final int TIEMPO_REVIVIR_SEG = 5;
    private static final double VIDA_REVIVIR = 6.0;

    private final Map<UUID, Tumba> tumbasPorJugador = new HashMap<>();
    private final Map<UUID, BukkitRunnable> revividores = new HashMap<>();

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("Tumbas activado");
    }

    @Override
    public void onDisable() {
        for (Tumba t : tumbasPorJugador.values()) {
            t.limpiar();
        }
        tumbasPorJugador.clear();
    }

    @EventHandler
    public void alMorir(PlayerDeathEvent event) {
        Player jugador = event.getEntity();
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.getDrops().clear();
        event.setDroppedExp(0);

        ItemStack[] contenido = jugador.getInventory().getContents().clone();
        jugador.getInventory().clear();

        Location muerte = jugador.getLocation().clone();
        ArmorStand cuerpo = muerte.getWorld().spawn(muerte, ArmorStand.class, as -> {
            as.setVisible(false);
            as.setGravity(false);
            as.setInvulnerable(true);
            as.setCustomName("§e" + jugador.getName() + " (clic derecho)");
            as.setCustomNameVisible(true);
            as.getEquipment().setHelmet(crearCabeza(jugador));
        });

        Tumba tumba = new Tumba(jugador.getUniqueId(), jugador.getName(), muerte, contenido, cuerpo);
        tumbasPorJugador.put(jugador.getUniqueId(), tumba);

        jugador.getInventory().addItem(crearBrujula(muerte, DURACION_TUMBA_SEG));

        tumba.iniciarExpiracion(this);
    }

    @EventHandler
    public void alInteractuar(PlayerInteractAtEntityEvent event) {
        if (!(event.getRightClicked() instanceof ArmorStand as)) return;
        Player revividor = event.getPlayer();

        Tumba tumba = buscarTumbaPorCuerpo(as);
        if (tumba == null) return;
        event.setCancelled(true);

        if (revividores.containsKey(revividor.getUniqueId())) return;

        BukkitRunnable tarea = new BukkitRunnable() {
            int segundos = 0;

            @Override
            public void run() {
                if (!revividor.isOnline() || !revividor.getWorld().equals(as.getWorld())
                        || revividor.getLocation().distance(as.getLocation()) > 3
                        || !tumba.cuerpo.isValid()) {
                    revividores.remove(revividor.getUniqueId());
                    cancel();
                    return;
                }
                segundos++;
                revividor.sendActionBar(net.kyori.adventure.text.Component.text(
                        "Reviviendo... " + segundos + "/" + TIEMPO_REVIVIR_SEG));
                if (segundos >= TIEMPO_REVIVIR_SEG) {
                    revivir(tumba);
                    revividores.remove(revividor.getUniqueId());
                    cancel();
                }
            }
        };
        revividores.put(revividor.getUniqueId(), tarea);
        tarea.runTaskTimer(this, 0L, 20L);
    }

    @EventHandler
    public void alDesconectar(PlayerQuitEvent event) {
        BukkitRunnable r = revividores.remove(event.getPlayer().getUniqueId());
        if (r != null) r.cancel();
    }

    private void revivir(Tumba tumba) {
        Player muerto = Bukkit.getPlayer(tumba.dueno);
        tumba.limpiarCuerpo();
        tumba.cancelarExpiracion();
        tumbasPorJugador.remove(tumba.dueno);

        if (muerto != null && muerto.isOnline()) {
            muerto.teleport(tumba.ubicacion);
            muerto.setHealth(Math.min(VIDA_REVIVIR, muerto.getMaxHealth()));
            muerto.getInventory().setContents(tumba.contenido);
            muerto.sendMessage("§aHas sido revivido.");
        } else {
            tumba.convertirACofre();
        }
    }

    private Tumba buscarTumbaPorCuerpo(ArmorStand as) {
        for (Tumba t : tumbasPorJugador.values()) {
            if (t.cuerpo != null && t.cuerpo.getUniqueId().equals(as.getUniqueId())) return t;
        }
        return null;
    }

    private ItemStack crearCabeza(Player jugador) {
        ItemStack cabeza = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) cabeza.getItemMeta();
        meta.setOwningPlayer(jugador);
        cabeza.setItemMeta(meta);
        return cabeza;
    }

    private ItemStack crearBrujula(Location destino, int segundos) {
        ItemStack brujula = new ItemStack(Material.COMPASS);
        CompassMeta meta = (CompassMeta) brujula.getItemMeta();
        meta.setDisplayName("§cBrújula de tu muerte");
        meta.setLodestone(destino);
        meta.setLodestoneTracked(false);
        List<String> lore = new ArrayList<>();
        lore.add("§7X: " + destino.getBlockX() + " Y: " + destino.getBlockY() + " Z: " + destino.getBlockZ());
        lore.add("§7Tiempo de la tumba: " + segundos + "s");
        meta.setLore(lore);
        brujula.setItemMeta(meta);
        return brujula;
    }

    /** Estado de una tumba activa. */
    private class Tumba {
        final UUID dueno;
        final String nombre;
        final Location ubicacion;
        final ItemStack[] contenido;
        final ArmorStand cuerpo;
        private BukkitRunnable expiracion;

        Tumba(UUID dueno, String nombre, Location ubicacion, ItemStack[] contenido, ArmorStand cuerpo) {
            this.dueno = dueno;
            this.nombre = nombre;
            this.ubicacion = ubicacion;
            this.contenido = contenido;
            this.cuerpo = cuerpo;
        }

        void iniciarExpiracion(TumbasPlugin plugin) {
            expiracion = new BukkitRunnable() {
                int restante = DURACION_TUMBA_SEG;

                @Override
                public void run() {
                    restante--;
                    if (restante <= 0) {
                        convertirACofre();
                        tumbasPorJugador.remove(dueno);
                        cancel();
                    }
                }
            };
            expiracion.runTaskTimer(plugin, 20L, 20L);
        }

        void cancelarExpiracion() {
            if (expiracion != null) expiracion.cancel();
        }

        void limpiarCuerpo() {
            if (cuerpo != null && cuerpo.isValid()) cuerpo.remove();
        }

        void limpiar() {
            cancelarExpiracion();
            limpiarCuerpo();
        }

        /** Coloca un cofre con el loot en la ubicación de la muerte. */
        void convertirACofre() {
            limpiarCuerpo();
            Block bloque = ubicacion.getBlock();
            if (bloque.getType().isAir()) {
                bloque.setType(Material.CHEST);
                if (bloque.getState() instanceof Chest chest) {
                    Inventory inv = chest.getBlockInventory();
                    for (ItemStack it : contenido) {
                        if (it != null) {
                            inv.addItem(it).values().forEach(
                                    resto -> ubicacion.getWorld().dropItemNaturally(ubicacion, resto));
                        }
                    }
                }
            } else {
                for (ItemStack it : contenido) {
                    if (it != null) ubicacion.getWorld().dropItemNaturally(ubicacion, it);
                }
            }
        }
    }
}
